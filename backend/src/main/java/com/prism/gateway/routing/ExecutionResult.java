package com.prism.gateway.routing;

import com.prism.gateway.provider.UpstreamResponse;
import com.prism.gateway.provider.UpstreamStream;
import com.prism.gateway.registry.GatewayRegistry.Target;
import java.util.List;

/** Successful execution: which target served it, whether that was a fallback, and every attempt made. */
public record ExecutionResult(Target servedBy, boolean fallback, int retries, List<Attempt> attempts,
    UpstreamResponse response, UpstreamStream stream) {

  public long upstreamLatencyMs() {
    return attempts.stream().mapToLong(Attempt::latencyMs).sum();
  }
}
