package com.prism.gateway.common;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/** Small null-safe helpers over Jackson 3 trees. */
public final class Json {
  /** Plain mapper (no naming strategy) used for wire-format JSON (OpenAI bodies, JSONB columns). */
  public static final ObjectMapper MAPPER = JsonMapper.builder().build();

  private Json() {}

  public static String text(JsonNode node, String field) {
    if (node == null) {
      return null;
    }
    JsonNode v = node.get(field);
    return v != null && v.isString() ? v.stringValue() : null;
  }

  public static Integer integer(JsonNode node, String field) {
    if (node == null) {
      return null;
    }
    JsonNode v = node.get(field);
    return v != null && v.isNumber() ? v.asInt() : null;
  }

  public static Double number(JsonNode node, String field) {
    if (node == null) {
      return null;
    }
    JsonNode v = node.get(field);
    return v != null && v.isNumber() ? v.asDouble() : null;
  }

  public static String write(Object value) {
    return MAPPER.writeValueAsString(value);
  }

  public static JsonNode read(String json) {
    return MAPPER.readTree(json);
  }
}
