package com.prism.gateway.limits;

import java.time.Clock;
import java.util.ArrayDeque;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Sliding-window log: for each key keep the timestamps of admitted requests in the last 60 s. A
 * request is admitted only if fewer than {@code limit} timestamps remain after evicting old ones.
 *
 * <p>Race safety: evict + check + add run under one per-key lock, so there is no read-then-write
 * window — N concurrent requests can never admit more than {@code limit}. Unlike a fixed window, a
 * burst straddling a minute boundary cannot admit 2x the limit.
 */
@Component
public class SlidingWindowRateLimiter implements RateLimiter {
  static final long WINDOW_MS = 60_000;

  private final Clock clock;
  private final ConcurrentHashMap<UUID, Window> windows = new ConcurrentHashMap<>();

  @Autowired
  public SlidingWindowRateLimiter() {
    this(Clock.systemUTC());
  }

  public SlidingWindowRateLimiter(Clock clock) {
    this.clock = clock;
  }

  private static final class Window {
    final ReentrantLock lock = new ReentrantLock();
    final ArrayDeque<Long> admitted = new ArrayDeque<>();
  }

  @Override
  public RateDecision tryAcquire(UUID keyId, int limit) {
    Window w = windows.computeIfAbsent(keyId, k -> new Window());
    w.lock.lock();
    try {
      long now = clock.millis();
      while (!w.admitted.isEmpty() && w.admitted.peekFirst() <= now - WINDOW_MS) {
        w.admitted.pollFirst();
      }
      if (w.admitted.size() < limit) {
        w.admitted.addLast(now);
        return new RateDecision(true, limit, limit - w.admitted.size(), 0);
      }
      long oldest = w.admitted.peekFirst();
      long retryMs = Math.max(0, oldest + WINDOW_MS - now);
      return new RateDecision(false, limit, 0, Math.max(1, (retryMs + 999) / 1000));
    } finally {
      w.lock.unlock();
    }
  }
}
