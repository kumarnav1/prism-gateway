package com.prism.gateway.registry;

import java.util.List;

/** Runtime provider config. {@code apiKey} is a secret: never serialize or log it. */
public record ProviderInfo(
    String name,
    String baseUrl,
    String apiKeyEnv,
    String apiKey,
    int timeoutMs,
    boolean enabled,
    String chaosUrl,
    List<String> models,
    Integer maxTokensCap,
    java.util.Map<String, String> headers,
    String disabledReason) {

  @Override
  public String toString() {
    return "ProviderInfo[name=" + name + ", baseUrl=" + baseUrl + ", timeoutMs=" + timeoutMs + "]";
  }
}
