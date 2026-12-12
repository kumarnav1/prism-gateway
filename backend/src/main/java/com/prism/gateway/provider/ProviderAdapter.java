package com.prism.gateway.provider;

import com.prism.gateway.registry.GatewayRegistry.Target;
import java.time.Duration;
import tools.jackson.databind.node.ObjectNode;

/**
 * Provider integration boundary. The gateway only talks to providers through this interface, so tests
 * can point it at mocks (MockWebServer, the provided mock providers) and new wire formats can be added.
 */
public interface ProviderAdapter {
  /** Non-streaming completion. Throws on non-200, timeout, connection failure or malformed body. */
  UpstreamResponse complete(Target target, ObjectNode body, Duration timeout) throws UpstreamException;

  /** Opens a streaming completion; throws before any byte is relayed if the provider fails to start. */
  UpstreamStream openStream(Target target, ObjectNode body, Duration timeout) throws UpstreamException;
}
