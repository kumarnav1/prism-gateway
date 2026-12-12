package com.prism.gateway.routing;

import com.prism.gateway.provider.ProviderAdapter;
import com.prism.gateway.provider.UpstreamException;
import com.prism.gateway.provider.UpstreamResponse;
import com.prism.gateway.provider.UpstreamStream;
import com.prism.gateway.registry.GatewayRegistry;
import com.prism.gateway.registry.GatewayRegistry.Target;
import com.prism.gateway.registry.RetryPolicy;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;
import tools.jackson.databind.node.ObjectNode;

/**
 * Walks an alias's ordered chain (primary, then fallbacks) under a total request deadline.
 *
 * <pre>
 * outcome                                   action
 * 200                                       success
 * 500/502/504, I/O reset, malformed body    retry same provider (exponential backoff, max_attempts)
 * 503 (down), 429 (rate-limited), timeout,  fail over to next provider immediately
 *   connection refused, other 4xx
 * 400/422 (request invalid)                 stop: the request itself is bad
 * </pre>
 * Every attempt is recorded. For streams this happens before any byte reaches the client, so outputs
 * of two providers are never spliced.
 */
@Component
public class FailoverExecutor {
  private final ProviderAdapter adapter;
  private final GatewayRegistry registry;

  public FailoverExecutor(ProviderAdapter adapter, GatewayRegistry registry) {
    this.adapter = adapter;
    this.registry = registry;
  }

  enum Action { RETRY, FAILOVER, STOP }

  static Action decide(UpstreamException e) {
    return switch (e.kind()) {
      case TIMEOUT, CONNECT -> Action.FAILOVER;
      case IO, MALFORMED -> Action.RETRY;
      case HTTP -> switch (e.status()) {
        case 500, 502, 504 -> Action.RETRY;
        case 400, 422 -> Action.STOP;
        default -> Action.FAILOVER; // 503, 429, 401/403/404 (provider misconfigured), anything else
      };
    };
  }

  public ExecutionResult execute(List<Target> chain, ObjectNode body, boolean stream, long deadlineNanos)
      throws AllProvidersFailedException {
    RetryPolicy policy = registry.retry();
    List<Attempt> attempts = new ArrayList<>();
    int retries = 0;
    boolean allTimeouts = true;
    for (int i = 0; i < chain.size(); i++) {
      Target t = chain.get(i);
      if (!t.provider().enabled()) {
        attempts.add(new Attempt(t.provider().name(), t.model().name(), 0,
            "provider disabled: " + t.provider().disabledReason(), 0));
        continue;
      }
      for (int attempt = 1; attempt <= policy.maxAttempts(); attempt++) {
        long remainingMs = (deadlineNanos - System.nanoTime()) / 1_000_000;
        if (remainingMs <= 50) {
          attempts.add(new Attempt(t.provider().name(), t.model().name(), 0, "request deadline exceeded", 0));
          throw new AllProvidersFailedException("Request deadline exceeded before a provider succeeded",
              attempts, retries, true, false);
        }
        Duration timeout = Duration.ofMillis(Math.min(t.provider().timeoutMs(), remainingMs));
        try {
          if (stream) {
            UpstreamStream s = adapter.openStream(t, body, timeout);
            attempts.add(new Attempt(t.provider().name(), t.model().name(), 200, null, s.latencyToHeadersMs()));
            return new ExecutionResult(t, i > 0, retries, attempts, null, s);
          }
          UpstreamResponse r = adapter.complete(t, body, timeout);
          attempts.add(new Attempt(t.provider().name(), t.model().name(), 200, null, r.latencyMs()));
          return new ExecutionResult(t, i > 0, retries, attempts, r, null);
        } catch (UpstreamException e) {
          attempts.add(new Attempt(t.provider().name(), t.model().name(), e.status(), e.getMessage(), e.latencyMs()));
          if (e.kind() != UpstreamException.Kind.TIMEOUT) {
            allTimeouts = false;
          }
          Action action = decide(e);
          if (action == Action.STOP) {
            throw new AllProvidersFailedException("Provider rejected the request as invalid: " + e.getMessage(),
                attempts, retries, false, true);
          }
          if (action == Action.FAILOVER || attempt == policy.maxAttempts()) {
            break; // next provider in the chain
          }
          long backoff = policy.backoffMs(attempt + 1);
          long left = (deadlineNanos - System.nanoTime()) / 1_000_000;
          if (backoff >= left) {
            break;
          }
          sleep(backoff);
          retries++;
        }
      }
    }
    throw new AllProvidersFailedException("All providers failed for this request", attempts, retries,
        allTimeouts && !attempts.isEmpty(), false);
  }

  private static void sleep(long ms) {
    try {
      Thread.sleep(ms); // virtual thread: cheap
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }
}
