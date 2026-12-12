package com.prism.gateway.limits;

import java.util.UUID;

/**
 * Requests-per-minute limiter. The in-memory implementation is exact for a single gateway instance;
 * a Postgres/Redis implementation can replace it behind this interface for horizontal scaling.
 */
public interface RateLimiter {
  RateDecision tryAcquire(UUID keyId, int limitPerMinute);
}
