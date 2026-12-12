package com.prism.gateway.logstore;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/** Response records for the read APIs (serialized snake_case). */
public final class Views {
  private Views() {}

  public record LogEntry(UUID requestId, Instant createdAt, String team, String keyHint, String requestedModel,
      String routeTier, JsonNode routeReason, String resolvedProvider, String resolvedModel, String status,
      int httpStatus, String errorType, boolean stream, int promptTokens, int completionTokens, int tokensSaved,
      BigDecimal costUsd, String cache, Double cacheSimilarity, String cacheBypassReason, boolean fallback,
      int retries, boolean escalated, boolean usageEstimated, JsonNode attempts, int latencyMs,
      Integer upstreamLatencyMs, String promptPreview) {}

  public record LogPage(List<LogEntry> items, Instant nextBefore) {}

  public record UsageSummary(UUID keyId, String team, String keyHint, Instant from, Instant to, long requests,
      long cacheHits, long rejected, long errors, long promptTokens, long completionTokens, long tokensSaved,
      BigDecimal costUsd, double cacheHitRate, BigDecimal monthlyBudgetUsd, BigDecimal monthSpendUsd) {}

  public record Items<T>(List<T> items) {}

  public record SeriesPoint(Instant bucket, long requests, BigDecimal costUsd, long cacheHits, long rejected) {}

  public record Overview(Instant from, Instant to, String bucket, long requests, BigDecimal costUsd, long cacheHits,
      double cacheHitRate, long fallbacks, long rejected, long errors, long avgLatencyMs, long p95LatencyMs,
      long avgOverheadMs, List<SeriesPoint> series) {}

  public record CacheOverall(long hits, long lookups, double hitRate, long entries, long tokensSaved) {}

  public record CacheKeyStats(UUID keyId, String team, String keyHint, boolean cacheEnabled, BigDecimal cacheThreshold,
      long hits, long lookups, double hitRate, long entries, long tokensSaved) {}

  public record CacheEntryView(UUID id, String team, String model, String promptText, int hitCount, Instant createdAt,
      Instant lastHitAt, Instant expiresAt) {}

  public record CacheStats(CacheOverall overall, List<CacheKeyStats> perKey, List<CacheEntryView> topEntries) {}

  public record ProviderStats(int windowSeconds, long attempts, long successes, long failures, double successRate,
      long avgLatencyMs) {}

  public record AliasTargetView(int position, String model, String provider,
      @JsonProperty("input_per_1m") BigDecimal inputPer1m, @JsonProperty("output_per_1m") BigDecimal outputPer1m) {}

  public record AliasView(String alias, String kind, List<AliasTargetView> targets, Map<String, String> routerConfig) {}
}
