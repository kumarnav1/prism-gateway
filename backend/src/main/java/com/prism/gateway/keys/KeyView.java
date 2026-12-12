package com.prism.gateway.keys;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Public, secret-free view of a key (API.md "KeyView"). */
public record KeyView(
    UUID id,
    String team,
    String keyHint,
    String status,
    String description,
    BigDecimal monthlyBudgetUsd,
    BigDecimal monthSpendUsd,
    int rpmLimit,
    List<String> modelAllowlist,
    boolean cacheEnabled,
    BigDecimal cacheThreshold,
    int cacheTtlSeconds,
    Instant createdAt,
    Instant rotatedAt) {

  public static KeyView of(VirtualKey k, BigDecimal monthSpend) {
    return new KeyView(k.id(), k.team(), k.keyHint(), k.status(), k.description(),
        k.monthlyBudgetUsd().stripTrailingZeros(), monthSpend.stripTrailingZeros(), k.rpmLimit(),
        k.modelAllowlist(), k.cacheEnabled(),
        k.cacheThreshold() == null ? null : k.cacheThreshold().stripTrailingZeros(),
        k.cacheTtlSeconds(), k.createdAt(), k.rotatedAt());
  }
}
