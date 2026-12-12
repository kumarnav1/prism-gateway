package com.prism.gateway.unit;

import static org.assertj.core.api.Assertions.assertThat;

import com.prism.gateway.limits.RateDecision;
import com.prism.gateway.limits.SlidingWindowRateLimiter;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

class SlidingWindowRateLimiterTest {

  /** A clock we can move by hand. */
  static final class MutableClock extends Clock {
    final AtomicLong millis = new AtomicLong(1_000_000);
    @Override public ZoneOffset getZone() { return ZoneOffset.UTC; }
    @Override public Clock withZone(java.time.ZoneId zone) { return this; }
    @Override public Instant instant() { return Instant.ofEpochMilli(millis.get()); }
    @Override public long millis() { return millis.get(); }
    void advance(long ms) { millis.addAndGet(ms); }
  }

  @RepeatedTest(5)
  void neverOverAdmitsUnderConcurrency() throws Exception {
    SlidingWindowRateLimiter limiter = new SlidingWindowRateLimiter();
    UUID key = UUID.randomUUID();
    int limit = 10;
    int attempts = 200;
    CountDownLatch start = new CountDownLatch(1);
    List<Future<Boolean>> results = new ArrayList<>();
    try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
      for (int i = 0; i < attempts; i++) {
        results.add(pool.submit(() -> {
          start.await();
          return limiter.tryAcquire(key, limit).allowed();
        }));
      }
      start.countDown(); // release all 200 at once
      long admitted = 0;
      for (Future<Boolean> f : results) {
        admitted += f.get() ? 1 : 0;
      }
      assertThat(admitted).isEqualTo(limit);
    }
  }

  @Test
  void windowSlidesInsteadOfResettingOnMinuteBoundary() {
    MutableClock clock = new MutableClock();
    SlidingWindowRateLimiter limiter = new SlidingWindowRateLimiter(clock);
    UUID key = UUID.randomUUID();
    for (int i = 0; i < 5; i++) {
      assertThat(limiter.tryAcquire(key, 5).allowed()).isTrue();
    }
    clock.advance(30_000); // half a minute later: still full
    RateDecision denied = limiter.tryAcquire(key, 5);
    assertThat(denied.allowed()).isFalse();
    assertThat(denied.retryAfterSeconds()).isBetween(29L, 31L);
    clock.advance(30_001); // first five are now older than 60 s
    assertThat(limiter.tryAcquire(key, 5).allowed()).isTrue();
  }

  @Test
  void keysAreIndependent() {
    SlidingWindowRateLimiter limiter = new SlidingWindowRateLimiter();
    UUID a = UUID.randomUUID();
    UUID b = UUID.randomUUID();
    assertThat(limiter.tryAcquire(a, 1).allowed()).isTrue();
    assertThat(limiter.tryAcquire(a, 1).allowed()).isFalse();
    assertThat(limiter.tryAcquire(b, 1).allowed()).isTrue();
  }

  @Test
  void reportsRemaining() {
    SlidingWindowRateLimiter limiter = new SlidingWindowRateLimiter();
    UUID k = UUID.randomUUID();
    assertThat(limiter.tryAcquire(k, 3).remaining()).isEqualTo(2);
    assertThat(limiter.tryAcquire(k, 3).remaining()).isEqualTo(1);
    assertThat(limiter.tryAcquire(k, 3).remaining()).isEqualTo(0);
  }
}
