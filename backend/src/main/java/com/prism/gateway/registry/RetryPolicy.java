package com.prism.gateway.registry;

public record RetryPolicy(int maxAttempts, long initialBackoffMs, double backoffMultiplier) {
  /** Backoff before re-attempt number {@code attempt} (attempt 2 waits initial, attempt 3 waits initial*multiplier...). */
  public long backoffMs(int attempt) {
    return Math.round(initialBackoffMs * Math.pow(backoffMultiplier, Math.max(0, attempt - 2)));
  }
}
