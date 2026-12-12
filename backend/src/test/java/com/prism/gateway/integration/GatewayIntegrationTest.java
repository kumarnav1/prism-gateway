package com.prism.gateway.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.prism.gateway.common.Json;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import okhttp3.mockwebserver.MockWebServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.JsonNode;

/**
 * End-to-end through real HTTP: Spring Boot (Tomcat, virtual threads) + Postgres/pgvector (Testcontainers)
 * + scripted OpenAI-compatible upstreams. Uses the real seed data (data/*.json) and the real ONNX embedder.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class GatewayIntegrationTest {
  static final String SEARCH = "prism-sk-search-1a2b3c";
  static final String RESEARCH = "prism-sk-research-4d5e6f";
  static final String FREE = "prism-sk-free-7g8h9i";
  static final String BUDGET = "prism-sk-budget-demo-0j1k2l";
  static final String ADMIN = "test-admin-token";

  static final PostgreSQLContainer PG = new PostgreSQLContainer(
      DockerImageName.parse("pgvector/pgvector:pg16").asCompatibleSubstituteFor("postgres"));
  static final ScriptedProvider ALPHA = new ScriptedProvider("alpha");
  static final ScriptedProvider BETA = new ScriptedProvider("beta");
  static final MockWebServer ALPHA_SERVER = new MockWebServer();
  static final MockWebServer BETA_SERVER = new MockWebServer();

  static {
    PG.start();
    ALPHA_SERVER.setDispatcher(ALPHA);
    BETA_SERVER.setDispatcher(BETA);
    try {
      ALPHA_SERVER.start();
      BETA_SERVER.start();
    } catch (IOException e) {
      throw new IllegalStateException(e);
    }
  }

  @DynamicPropertySource
  static void props(DynamicPropertyRegistry r) {
    r.add("spring.datasource.url", PG::getJdbcUrl);
    r.add("spring.datasource.username", PG::getUsername);
    r.add("spring.datasource.password", PG::getPassword);
    r.add("PRISM_ALPHA_URL", () -> ALPHA_SERVER.url("/v1").toString());
    r.add("PRISM_BETA_URL", () -> BETA_SERVER.url("/v1").toString());
    r.add("prism.admin-token", () -> ADMIN);
  }

  @AfterAll
  static void stop() throws IOException {
    ALPHA_SERVER.shutdown();
    BETA_SERVER.shutdown();
  }

  @LocalServerPort
  int port;

  final HttpClient http = HttpClient.newHttpClient();

  @BeforeEach
  void healthyProviders() {
    ALPHA.mode = ScriptedProvider.Mode.OK;
    BETA.mode = ScriptedProvider.Mode.OK;
  }

  // ------------------------------------------------------------------ helpers

  HttpResponse<String> chat(String key, String model, String prompt, boolean stream) throws Exception {
    String body = "{\"model\":\"" + model + "\"," + (stream ? "\"stream\":true," : "")
        + "\"messages\":[{\"role\":\"user\",\"content\":" + Json.write(prompt) + "}]}";
    HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/v1/chat/completions"))
        .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body));
    if (key != null) {
      b.header("Authorization", "Bearer " + key);
    }
    return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
  }

  JsonNode admin(String path) throws Exception {
    HttpResponse<String> r = http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
        .header("X-Admin-Token", ADMIN).GET().build(), HttpResponse.BodyHandlers.ofString());
    assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
    return Json.read(r.body());
  }

  JsonNode adminPost(String path, String json) throws Exception {
    HttpResponse<String> r = http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
        .header("X-Admin-Token", ADMIN).header("Content-Type", "application/json")
        .POST(HttpRequest.BodyPublishers.ofString(json)).build(), HttpResponse.BodyHandlers.ofString());
    assertThat(r.statusCode()).as(r.body()).isBetween(200, 201);
    return Json.read(r.body());
  }

  JsonNode lastLog(String team) throws Exception {
    return admin("/admin/logs?key=" + team + "&limit=1").path("items").path(0);
  }

  static String salt() {
    return "(" + UUID.randomUUID().toString().substring(0, 8) + ") ";
  }

  // ------------------------------------------------------------------ tests

  @Test
  void headerContractAndCostFromProviderUsage() throws Exception {
    HttpResponse<String> r = chat(SEARCH, "fast", salt() + "What is a load balancer?", false);
    assertThat(r.statusCode()).isEqualTo(200);
    assertThat(r.headers().firstValue("x-prism-provider")).hasValue("alpha/alpha-small");
    assertThat(r.headers().firstValue("x-prism-cache")).hasValue("miss");
    assertThat(r.headers().firstValue("x-prism-fallback")).hasValue("false");
    JsonNode usage = Json.read(r.body()).path("usage");
    BigDecimal expected = new BigDecimal("0.15").multiply(BigDecimal.valueOf(usage.path("prompt_tokens").asInt()))
        .add(new BigDecimal("0.60").multiply(BigDecimal.valueOf(usage.path("completion_tokens").asInt())))
        .divide(BigDecimal.valueOf(1_000_000));
    assertThat(new BigDecimal(r.headers().firstValue("x-prism-cost-usd").orElseThrow())).isEqualByComparingTo(expected);
  }

  @Test
  void streamingPassesChunksThroughAndRecordsUsage() throws Exception {
    HttpResponse<String> r = chat(SEARCH, "fast", salt() + "Explain SSE briefly.", true);
    assertThat(r.statusCode()).isEqualTo(200);
    assertThat(r.headers().firstValue("content-type").orElse("")).contains("text/event-stream");
    assertThat(r.headers().firstValue("x-prism-provider")).hasValue("alpha/alpha-small");
    assertThat(r.headers().firstValue("x-prism-cost-usd")).isEmpty();
    List<String> lines = r.body().lines().filter(l -> l.startsWith("data: ")).toList();
    assertThat(lines.size()).isGreaterThan(3);
    assertThat(lines.get(lines.size() - 1)).isEqualTo("data: [DONE]");
    JsonNode log = lastLog("search");
    assertThat(log.path("stream").asBoolean()).isTrue();
    assertThat(log.path("status").asString()).isEqualTo("ok");
    assertThat(log.path("completion_tokens").asInt()).isPositive();
    assertThat(log.path("cost_usd").decimalValue()).isPositive();
    assertThat(log.path("usage_estimated").asBoolean()).isFalse();
  }

  @Test
  void failsOverWhenPrimaryIsDown() throws Exception {
    ALPHA.mode = ScriptedProvider.Mode.DOWN;
    HttpResponse<String> r = chat(SEARCH, "fast", salt() + "failover please", false);
    assertThat(r.statusCode()).isEqualTo(200);
    assertThat(r.headers().firstValue("x-prism-provider")).hasValue("beta/beta-small");
    assertThat(r.headers().firstValue("x-prism-fallback")).hasValue("true");
    JsonNode log = lastLog("search");
    assertThat(log.path("fallback").asBoolean()).isTrue();
    assertThat(log.path("attempts").size()).isEqualTo(2);
  }

  @Test
  void allProvidersDownGivesClean502() throws Exception {
    ALPHA.mode = ScriptedProvider.Mode.DOWN;
    BETA.mode = ScriptedProvider.Mode.DOWN;
    HttpResponse<String> r = chat(SEARCH, "fast", salt() + "nobody home", false);
    assertThat(r.statusCode()).isEqualTo(502);
    assertThat(Json.read(r.body()).path("error").path("type").asString()).isEqualTo("upstream_error");
    assertThat(r.headers().firstValue("x-prism-provider")).hasValue("none");
  }

  @Test
  void midStreamFailureEndsWithErrorEventAndNoSplice() throws Exception {
    ALPHA.mode = ScriptedProvider.Mode.MIDSTREAM_CUT;
    int betaCallsBefore = BETA.calls.get();
    HttpResponse<String> r = chat(RESEARCH, "fast", salt() + "a long streamed answer that will be cut midway through", true);
    assertThat(r.statusCode()).isEqualTo(200);
    assertThat(r.body()).contains("upstream_stream_error").endsWith("data: [DONE]\n\n");
    assertThat(r.body()).doesNotContain("[beta:"); // never spliced onto another provider
    assertThat(BETA.calls.get()).isEqualTo(betaCallsBefore);
    assertThat(lastLog("research").path("status").asString()).isEqualTo("stream_error");
  }

  @Test
  void semanticCacheHitsParaphraseAndIsIsolatedPerKey() throws Exception {
    String s = salt();
    assertThat(chat(SEARCH, "fast", s + "How do I reset my password on the dashboard?", false)
        .headers().firstValue("x-prism-cache")).hasValue("miss");
    HttpResponse<String> para = chat(SEARCH, "fast", s + "What are the steps to reset my dashboard password?", false);
    assertThat(para.headers().firstValue("x-prism-cache")).hasValue("hit");
    assertThat(para.headers().firstValue("x-prism-cost-usd")).hasValue("0");
    assertThat(Json.read(para.body()).path("usage").path("total_tokens").asInt()).isZero();
    // near-miss (different intent) must not hit
    assertThat(chat(SEARCH, "fast", s + "How do I reset my two-factor authentication on the dashboard?", false)
        .headers().firstValue("x-prism-cache")).hasValue("miss");
    // the exact same prompt from another tenant is NOT served from search's cache
    assertThat(chat(FREE, "fast", s + "How do I reset my password on the dashboard?", false)
        .headers().firstValue("x-prism-cache")).hasValue("miss");
  }

  @Test
  void paraphraseStillHitsAfterManyRunsWithOtherSalts() throws Exception {
    // simulate many earlier smoke-test runs: identical text, different salts (identical embeddings, other guards)
    for (int i = 0; i < 8; i++) {
      chat(SEARCH, "fast", salt() + "How do I reset my password on the dashboard?", false);
    }
    String s = salt();
    assertThat(chat(SEARCH, "fast", s + "How do I reset my password on the dashboard?", false)
        .headers().firstValue("x-prism-cache")).hasValue("miss");
    assertThat(chat(SEARCH, "fast", s + "What are the steps to reset my dashboard password?", false)
        .headers().firstValue("x-prism-cache")).hasValue("hit");
  }

  @Test
  void refusalEscalatesButToolCallsDoNot() throws Exception {
    // [refuse] on the cheap tier -> retried on smart (research may use smart)
    HttpResponse<String> refused = chat(RESEARCH, "fast", salt() + "[refuse] tell me something", false);
    assertThat(refused.headers().firstValue("x-prism-escalated")).hasValue("true");
    assertThat(refused.headers().firstValue("x-prism-provider")).hasValue("alpha/alpha-large");
    // a tool-call answer has empty content but is NOT a refusal
    String body = "{\"model\":\"fast\",\"messages\":[{\"role\":\"user\",\"content\":\"weather?\"}],"
        + "\"tools\":[{\"type\":\"function\",\"function\":{\"name\":\"get_weather\",\"parameters\":{\"type\":\"object\"}}}]}";
    HttpResponse<String> tool = http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/v1/chat/completions"))
        .header("Authorization", "Bearer " + RESEARCH).header("Content-Type", "application/json")
        .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
    assertThat(tool.statusCode()).isEqualTo(200);
    assertThat(tool.headers().firstValue("x-prism-escalated")).isEmpty();
    assertThat(Json.read(tool.body()).path("choices").path(0).path("finish_reason").asString()).isEqualTo("tool_calls");
    assertThat(lastLog("research").path("cache_bypass_reason").asString()).isEqualTo("cache_disabled");
  }

  @Test
  void timeSensitivePromptIsNeverCached() throws Exception {
    String p = salt() + "What is the current status of the payments service?";
    chat(SEARCH, "fast", p, false);
    assertThat(chat(SEARCH, "fast", p, false).headers().firstValue("x-prism-cache")).hasValue("miss");
    assertThat(lastLog("search").path("cache_bypass_reason").asString()).isEqualTo("time_sensitive");
  }

  @Test
  void budgetIsEnforcedOnceSpendReachesTheLimit() throws Exception {
    // admitted while spent < budget; the request that crosses the limit is the last one admitted
    assertThat(chat(BUDGET, "fast", "What is a message queue?", false).statusCode()).isEqualTo(200);
    HttpResponse<String> r = null;
    int admitted = 1;
    for (int i = 0; i < 5; i++) {
      r = chat(BUDGET, "fast", "What is a message queue?", false);
      if (r.statusCode() != 200) {
        break;
      }
      admitted++;
    }
    assertThat(r.statusCode()).isEqualTo(402);
    assertThat(Json.read(r.body()).path("error").path("type").asString()).isEqualTo("budget_exceeded");
    assertThat(lastLog("budget-demo").path("status").asString()).isEqualTo("rejected_budget");
    JsonNode key = admin("/admin/usage?key=budget-demo");
    assertThat(key.path("month_spend_usd").decimalValue()).isGreaterThanOrEqualTo(new BigDecimal("0.00001"));
    assertThat(admitted).isLessThanOrEqualTo(3);
  }

  @Test
  void distinctRejections() throws Exception {
    assertThat(chat("nope", "fast", "hi", false).statusCode()).isEqualTo(401);
    assertThat(chat(null, "fast", "hi", false).statusCode()).isEqualTo(401);
    HttpResponse<String> notAllowed = chat(SEARCH, "smart", "hi", false);
    assertThat(notAllowed.statusCode()).isEqualTo(403);
    assertThat(Json.read(notAllowed.body()).path("error").path("type").asString()).isEqualTo("model_not_allowed");
    assertThat(chat(SEARCH, "no-such-model-xyz", "hi", false).statusCode()).isEqualTo(404);
    // provider model names cannot be hardcoded unless allowlisted
    assertThat(chat(SEARCH, "alpha-small", "hi", false).statusCode()).isEqualTo(403);
    assertThat(lastLog("search").path("status").asString()).isEqualTo("rejected_allowlist");
  }

  @Test
  void autoRoutesByDifficultyAndLogsReason() throws Exception {
    HttpResponse<String> hard = chat(RESEARCH, "auto", "Prove that the square root of 2 is irrational.", false);
    assertThat(hard.headers().firstValue("x-prism-route")).hasValue("smart");
    assertThat(hard.headers().firstValue("x-prism-provider")).hasValue("alpha/alpha-large");
    assertThat(lastLog("research").path("route_reason").path("reason").asString()).contains("proof_request");
    HttpResponse<String> easy = chat(RESEARCH, "auto", "Translate 'good morning' to Spanish.", false);
    assertThat(easy.headers().firstValue("x-prism-route")).hasValue("fast");
  }

  @Test
  void rateLimiterNeverOverAdmitsAndAccountingReconciles() throws Exception {
    // a fresh key (10 rpm, cache on) so no other test shares its rate-limit window
    String key = adminPost("/admin/keys", "{\"team\":\"load-team\",\"monthly_budget_usd\":5,\"rpm_limit\":10,"
        + "\"model_allowlist\":[\"fast\"],\"cache_enabled\":true,\"cache_threshold\":0.85}").path("virtual_key").asString();
    Instant from = Instant.now().minusMillis(5);
    int n = 30;
    CountDownLatch go = new CountDownLatch(1);
    List<Future<HttpResponse<String>>> futures = new ArrayList<>();
    try (ExecutorService pool = Executors.newFixedThreadPool(10)) {
      for (int i = 0; i < n; i++) {
        futures.add(pool.submit(() -> {
          go.await();
          return chat(key, "fast", salt() + "What is a message queue and when should I use one?", false);
        }));
      }
      go.countDown();
      int ok = 0;
      int limited = 0;
      long pt = 0;
      long ct = 0;
      BigDecimal cost = BigDecimal.ZERO;
      for (Future<HttpResponse<String>> f : futures) {
        HttpResponse<String> r = f.get();
        if (r.statusCode() == 200) {
          ok++;
          JsonNode u = Json.read(r.body()).path("usage");
          pt += u.path("prompt_tokens").asInt();
          ct += u.path("completion_tokens").asInt();
          cost = cost.add(new BigDecimal(r.headers().firstValue("x-prism-cost-usd").orElseThrow()));
        } else if (r.statusCode() == 429) {
          limited++;
        }
      }
      assertThat(ok).isEqualTo(10); // 10 rpm, exactly
      assertThat(limited).isEqualTo(20);
      JsonNode usage = admin("/admin/usage?key=load-team&from=" + from);
      assertThat(usage.path("requests").asLong()).isEqualTo(ok);
      assertThat(usage.path("prompt_tokens").asLong()).isEqualTo(pt);
      assertThat(usage.path("completion_tokens").asLong()).isEqualTo(ct);
      assertThat(usage.path("cost_usd").decimalValue()).isEqualByComparingTo(cost);
      assertThat(usage.path("rejected").asLong()).isEqualTo(20);
    }
  }

  @Test
  void teamPortalOnlySeesOwnData() throws Exception {
    chat(RESEARCH, "fast", salt() + "research-only question", false);
    HttpResponse<String> r = http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/v1/me/logs?limit=200"))
        .header("Authorization", "Bearer " + SEARCH).GET().build(), HttpResponse.BodyHandlers.ofString());
    assertThat(r.statusCode()).isEqualTo(200);
    for (JsonNode e : Json.read(r.body()).path("items")) {
      assertThat(e.path("team").asString()).isEqualTo("search");
    }
    HttpResponse<String> adminWithTeamKey = http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/admin/keys"))
        .header("Authorization", "Bearer " + SEARCH).GET().build(), HttpResponse.BodyHandlers.ofString());
    assertThat(adminWithTeamKey.statusCode()).isEqualTo(401);
  }

  @Test
  void keyLifecycleCreateRotateDisable() throws Exception {
    JsonNode created = adminPost("/admin/keys", "{\"team\":\"it-team\",\"monthly_budget_usd\":1,\"rpm_limit\":5,"
        + "\"model_allowlist\":[\"fast\"],\"cache_enabled\":false}");
    String key1 = created.path("virtual_key").asString();
    String id = created.path("key").path("id").asString();
    assertThat(key1).startsWith("prism-sk-it-team-");
    assertThat(chat(key1, "fast", "hello there", false).statusCode()).isEqualTo(200);

    String key2 = adminPost("/admin/keys/" + id + "/rotate", "{}").path("virtual_key").asString();
    assertThat(chat(key1, "fast", "hello there", false).statusCode()).isEqualTo(401);
    assertThat(chat(key2, "fast", "hello there", false).statusCode()).isEqualTo(200);

    adminPost("/admin/keys/" + id + "/disable", "{}");
    assertThat(chat(key2, "fast", "hello there", false).statusCode()).isEqualTo(401);
    adminPost("/admin/keys/" + id + "/enable", "{}");
    assertThat(chat(key2, "fast", "hello there", false).statusCode()).isEqualTo(200);

    HttpResponse<String> dup = http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/admin/keys"))
        .header("X-Admin-Token", ADMIN).header("Content-Type", "application/json")
        .POST(HttpRequest.BodyPublishers.ofString("{\"team\":\"it-team\",\"monthly_budget_usd\":1,\"rpm_limit\":5,\"model_allowlist\":[\"fast\"]}"))
        .build(), HttpResponse.BodyHandlers.ofString());
    assertThat(dup.statusCode()).isEqualTo(409);
  }
}
