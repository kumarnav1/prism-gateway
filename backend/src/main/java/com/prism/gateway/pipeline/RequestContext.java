package com.prism.gateway.pipeline;

import com.prism.gateway.keys.VirtualKey;
import com.prism.gateway.routerai.RouteDecision;
import com.prism.gateway.routing.Attempt;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Everything learned about one data-plane request; becomes exactly one request_logs row. */
public class RequestContext {
  public final UUID requestId = UUID.randomUUID();
  public final long startNanos = System.nanoTime();

  public VirtualKey key;
  public String keyHint;
  public String requestedModel;
  public boolean stream;
  public String promptPreview;

  public RouteDecision route;
  public String resolvedProvider;
  public String resolvedModel;

  public String status;
  public int httpStatus;
  public String errorType;

  public int promptTokens;
  public int completionTokens;
  public int tokensSaved;
  public boolean usageEstimated;
  public BigDecimal cost = BigDecimal.ZERO;

  public boolean cacheHit;
  public boolean cacheLookup;
  public Double cacheSimilarity;
  public String cacheBypassReason;

  public boolean fallback;
  public int retries;
  public boolean escalated;
  public List<Attempt> attempts = new ArrayList<>();
  public Long upstreamNanos;

  /** True once the request_logs row + usage increment are committed (exactly once per request). */
  public boolean logged;

  public Integer rateLimit;
  public Integer rateRemaining;

  public long latencyMs() {
    return (System.nanoTime() - startNanos) / 1_000_000;
  }

  public Integer upstreamLatencyMs() {
    return upstreamNanos == null ? null : (int) (upstreamNanos / 1_000_000);
  }

  public String providerLabel() {
    if (cacheHit) {
      return "cache";
    }
    return resolvedProvider == null ? "none" : resolvedProvider + "/" + resolvedModel;
  }
}
