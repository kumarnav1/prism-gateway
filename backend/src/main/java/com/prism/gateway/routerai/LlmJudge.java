package com.prism.gateway.routerai;

import com.prism.gateway.common.Json;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Optional layer-2 router: a cheap hosted LLM (OpenAI-compatible, e.g. via OpenRouter) asked only for
 * gray-zone prompts, with a tight timeout and a daily call cap. Any failure returns empty, and the caller
 * keeps the layer-1 decision, so the gateway never depends on it.
 */
public class LlmJudge {
  private static final Logger log = LoggerFactory.getLogger(LlmJudge.class);
  private static final MediaType JSON = MediaType.get("application/json");
  private static final String SYSTEM = "You route prompts for an LLM gateway. Reply with ONLY compact JSON "
      + "{\"tier\":\"fast\"|\"smart\",\"why\":\"<8 words>\"}. 'fast' = simple lookup, conversion, extraction, "
      + "rewrite or short factual answer a small model handles. 'smart' = multi-step reasoning, proofs, design, "
      + "debugging, analysis or expert depth. Judge the task, not the length of the input.";

  public record Verdict(String tier, String why) {}

  private final OkHttpClient client;
  private final String baseUrl;
  private final String apiKey;
  private final String model;
  private final int dailyCap;
  private final AtomicInteger usedToday = new AtomicInteger();
  private volatile LocalDate day = LocalDate.now(ZoneOffset.UTC);

  public LlmJudge(OkHttpClient base, String baseUrl, String apiKey, String model, int timeoutMs, int dailyCap) {
    this.client = base.newBuilder().callTimeout(Duration.ofMillis(timeoutMs)).build();
    this.baseUrl = baseUrl.replaceAll("/+$", "");
    this.apiKey = apiKey;
    this.model = model;
    this.dailyCap = dailyCap;
  }

  public Optional<Verdict> judge(String prompt) {
    LocalDate today = LocalDate.now(ZoneOffset.UTC);
    if (!today.equals(day)) {
      day = today;
      usedToday.set(0);
    }
    if (usedToday.incrementAndGet() > dailyCap) {
      return Optional.empty();
    }
    ObjectNode body = Json.MAPPER.createObjectNode();
    body.put("model", model);
    body.put("max_tokens", 40);
    body.put("temperature", 0);
    var msgs = body.putArray("messages");
    msgs.addObject().put("role", "system").put("content", SYSTEM);
    String clipped = prompt.length() > 2000 ? prompt.substring(0, 1000) + " … " + prompt.substring(prompt.length() - 1000) : prompt;
    msgs.addObject().put("role", "user").put("content", clipped);
    Request req = new Request.Builder().url(baseUrl + "/chat/completions")
        .header("Authorization", "Bearer " + apiKey)
        .post(RequestBody.create(Json.write(body), JSON)).build();
    try (Response resp = client.newCall(req).execute()) {
      if (!resp.isSuccessful() || resp.body() == null) {
        return Optional.empty();
      }
      JsonNode root = Json.read(resp.body().string());
      String content = root.path("choices").path(0).path("message").path("content").asString("");
      int s = content.indexOf('{');
      int e = content.lastIndexOf('}');
      if (s < 0 || e <= s) {
        return Optional.empty();
      }
      JsonNode v = Json.read(content.substring(s, e + 1));
      String tier = Json.text(v, "tier");
      if (!"fast".equals(tier) && !"smart".equals(tier)) {
        return Optional.empty();
      }
      return Optional.of(new Verdict(tier, Optional.ofNullable(Json.text(v, "why")).orElse("")));
    } catch (Exception ex) {
      log.debug("LLM judge failed: {}", ex.toString());
      return Optional.empty();
    }
  }
}
