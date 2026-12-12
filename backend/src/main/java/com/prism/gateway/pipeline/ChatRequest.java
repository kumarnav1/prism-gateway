package com.prism.gateway.pipeline;

import com.prism.gateway.common.Hashing;
import com.prism.gateway.common.Json;
import com.prism.gateway.error.PrismException;
import java.nio.charset.StandardCharsets;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Parsed + validated OpenAI chat request. The original body is kept and passed through to the provider
 * (only {@code model}/{@code stream} are rewritten by the adapter).
 *
 * <p>Cache key decision for multi-turn: the LAST user message is what gets embedded; everything before it
 * (system prompt + earlier turns) is hashed into {@code contextHash}, so a paraphrased follow-up can hit only
 * within the identical conversation context.
 */
public record ChatRequest(
    ObjectNode body,
    String model,
    boolean stream,
    String lastUserText,
    String contextHash,
    int n,
    Double temperature,
    boolean hasTools,
    int promptWords) {

  public static ChatRequest parse(byte[] raw) {
    if (raw == null || raw.length == 0) {
      throw PrismException.invalid("Request body is required");
    }
    JsonNode root;
    try {
      root = Json.MAPPER.readTree(new String(raw, StandardCharsets.UTF_8));
    } catch (RuntimeException e) {
      throw PrismException.invalid("Request body is not valid JSON");
    }
    if (root == null || !root.isObject()) {
      throw PrismException.invalid("Request body must be a JSON object");
    }
    ObjectNode body = (ObjectNode) root;
    String model = Json.text(body, "model");
    if (model == null || model.isBlank()) {
      throw PrismException.invalid("'model' is required (an alias such as fast, smart or auto)");
    }
    JsonNode msgs = body.get("messages");
    if (msgs == null || !msgs.isArray() || msgs.isEmpty()) {
      throw PrismException.invalid("'messages' must be a non-empty array");
    }
    ArrayNode messages = (ArrayNode) msgs;
    int lastUser = -1;
    int words = 0;
    for (int i = 0; i < messages.size(); i++) {
      JsonNode m = messages.get(i);
      if (!m.isObject() || Json.text(m, "role") == null) {
        throw PrismException.invalid("messages[" + i + "] must be an object with a 'role'");
      }
      if ("user".equals(Json.text(m, "role"))) {
        lastUser = i;
      }
      words += countWords(contentText(m.get("content")));
    }
    JsonNode streamNode = body.get("stream");
    if (streamNode != null && !streamNode.isNull() && !streamNode.isBoolean()) {
      throw PrismException.invalid("'stream' must be a boolean");
    }
    boolean stream = streamNode != null && streamNode.isBoolean() && streamNode.asBoolean();

    String lastUserText = lastUser >= 0 ? contentText(messages.get(lastUser).get("content")) : null;
    StringBuilder ctx = new StringBuilder();
    for (int i = 0; i < messages.size(); i++) {
      if (i == lastUser) {
        continue;
      }
      JsonNode m = messages.get(i);
      ctx.append(Json.text(m, "role")).append('\u0001').append(contentText(m.get("content"))).append('\u0002');
    }
    Integer n = Json.integer(body, "n");
    boolean tools = (body.has("tools") && !body.get("tools").isNull())
        || (body.has("functions") && !body.get("functions").isNull());
    return new ChatRequest(body, model.trim(), stream, lastUserText, Hashing.sha256(ctx.toString()),
        n == null ? 1 : n, Json.number(body, "temperature"), tools, words);
  }

  /** Text of a message content: a string, or the concatenated text parts of a multimodal array. */
  static String contentText(JsonNode content) {
    if (content == null || content.isNull()) {
      return "";
    }
    if (content.isString()) {
      return content.stringValue();
    }
    if (content.isArray()) {
      StringBuilder sb = new StringBuilder();
      for (JsonNode part : content) {
        String t = Json.text(part, "text");
        if (t != null) {
          if (!sb.isEmpty()) {
            sb.append(' ');
          }
          sb.append(t);
        }
      }
      return sb.toString();
    }
    return content.toString();
  }

  /** Same approximation the mock providers use (whitespace words); only for estimates when usage is missing. */
  public static int countWords(String text) {
    if (text == null || text.isBlank()) {
      return 0;
    }
    return text.trim().split("\\s+").length;
  }
}
