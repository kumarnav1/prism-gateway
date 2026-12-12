package com.prism.gateway.config;

import java.util.Arrays;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("prism")
public record PrismProperties(
    String adminToken,
    String corsOrigins,
    String dataDir,
    String embedder,
    int keyCacheSeconds,
    boolean logPromptPreview,
    Cache cache,
    Router router,
    Features features) {

  public record Cache(int maxEntriesPerKey, long cleanupIntervalMs) {}

  public record Router(
      boolean judgeEnabled,
      String judgeModel,
      String judgeBaseUrl,
      String judgeApiKey,
      int judgeTimeoutMs,
      int judgeDailyCap) {}

  public record Features(boolean escalation) {}

  public List<String> corsOriginList() {
    return Arrays.stream(corsOrigins == null ? new String[0] : corsOrigins.split(","))
        .map(String::trim)
        .filter(s -> !s.isEmpty())
        .toList();
  }
}
