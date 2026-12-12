package com.prism.gateway.error;

import com.prism.gateway.common.Json;
import tools.jackson.databind.node.ObjectNode;

public final class ErrorBodies {
  private ErrorBodies() {}

  /** OpenAI error shape: {"error":{"message","type","code"}}. */
  public static ObjectNode of(String type, String message) {
    ObjectNode root = Json.MAPPER.createObjectNode();
    ObjectNode err = root.putObject("error");
    err.put("message", message);
    err.put("type", type);
    err.put("code", type);
    return root;
  }
}
