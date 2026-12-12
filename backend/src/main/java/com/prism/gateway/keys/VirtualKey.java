package com.prism.gateway.keys;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record VirtualKey(
    UUID id,
    String team,
    String keyHint,
    String status,
    String description,
    BigDecimal monthlyBudgetUsd,
    int rpmLimit,
    Integer tpmLimit,
    List<String> modelAllowlist,
    boolean cacheEnabled,
    BigDecimal cacheThreshold,
    int cacheTtlSeconds,
    Instant createdAt,
    Instant rotatedAt) {

  public boolean active() {
    return "active".equals(status);
  }
}
