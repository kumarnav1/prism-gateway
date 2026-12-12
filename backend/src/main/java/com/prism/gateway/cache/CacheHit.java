package com.prism.gateway.cache;

import java.util.UUID;
import tools.jackson.databind.JsonNode;

public record CacheHit(UUID entryId, JsonNode response, String originProvider, String originModel,
    double similarity, int promptTokens, int completionTokens) {

  public int tokensSaved() {
    return promptTokens + completionTokens;
  }

  public String originLabel() {
    return originProvider + "/" + originModel;
  }
}
