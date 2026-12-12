package com.prism.gateway.cache;

import com.prism.gateway.keys.VirtualKey;
import com.prism.gateway.pipeline.ChatRequest;
import java.util.Optional;
import java.util.regex.Pattern;

/** Decides whether a request may use the semantic cache; returns the bypass reason if not. */
public final class CacheabilityPolicy {
  /** Time-sensitive prompts must not be served from cache (e.g. "What is the current status of payments?"). */
  static final Pattern TIME_SENSITIVE = Pattern.compile(
      "\\b(current|currently|now|today|tonight|tomorrow|yesterday|latest|right now|this (week|month|year|morning|afternoon|evening)"
          + "|at the moment|as of now|real[- ]?time|up[- ]to[- ]date|breaking|status of|live score|stock price|weather)\\b",
      Pattern.CASE_INSENSITIVE);

  private CacheabilityPolicy() {}

  public static Optional<String> bypassReason(VirtualKey key, ChatRequest req, String cacheControlHeader) {
    if (!key.cacheEnabled()) {
      return Optional.of("cache_disabled");
    }
    if (cacheControlHeader != null && cacheControlHeader.toLowerCase().contains("no-cache")) {
      return Optional.of("client_no_cache");
    }
    if (req.lastUserText() == null || req.lastUserText().isBlank()) {
      return Optional.of("no_user_message");
    }
    if (req.n() > 1) {
      return Optional.of("n_gt_1");
    }
    if (req.hasTools()) {
      return Optional.of("tools_requested");
    }
    if (req.temperature() != null && req.temperature() > 1.0) {
      return Optional.of("high_temperature");
    }
    if (TIME_SENSITIVE.matcher(req.lastUserText()).find()) {
      return Optional.of("time_sensitive");
    }
    return Optional.empty();
  }
}
