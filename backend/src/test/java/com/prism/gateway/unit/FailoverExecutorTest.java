package com.prism.gateway.unit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.prism.gateway.common.Json;
import com.prism.gateway.provider.OpenAiCompatAdapter;
import com.prism.gateway.registry.GatewayRegistry;
import com.prism.gateway.registry.GatewayRegistry.Target;
import com.prism.gateway.registry.ModelInfo;
import com.prism.gateway.registry.ProviderInfo;
import com.prism.gateway.registry.RetryPolicy;
import com.prism.gateway.routing.AllProvidersFailedException;
import com.prism.gateway.routing.ExecutionResult;
import com.prism.gateway.routing.FailoverExecutor;
import java.io.IOException;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import okhttp3.OkHttpClient;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.node.ObjectNode;

/** Retry / failover policy against scripted upstreams (OkHttp MockWebServer). */
class FailoverExecutorTest {
  static final String OK_BODY = "{\"id\":\"x\",\"object\":\"chat.completion\",\"model\":\"m\",\"choices\":[{\"index\":0,"
      + "\"message\":{\"role\":\"assistant\",\"content\":\"hi\"},\"finish_reason\":\"stop\"}],"
      + "\"usage\":{\"prompt_tokens\":1,\"completion_tokens\":1,\"total_tokens\":2}}";

  MockWebServer alpha;
  MockWebServer beta;
  FailoverExecutor executor;
  List<Target> chain;
  ObjectNode body;

  @BeforeEach
  void setUp() throws IOException {
    alpha = new MockWebServer();
    beta = new MockWebServer();
    alpha.start();
    beta.start();
    ProviderInfo pa = new ProviderInfo("alpha", alpha.url("/v1").toString(), null, "k", 500, true, null, List.of("alpha-small"), null, java.util.Map.of(), null);
    ProviderInfo pb = new ProviderInfo("beta", beta.url("/v1").toString(), null, "k", 500, true, null, List.of("beta-small"), null, java.util.Map.of(), null);
    ModelInfo ma = new ModelInfo("alpha-small", "alpha", "alpha-small", BigDecimal.ONE, BigDecimal.ONE);
    ModelInfo mb = new ModelInfo("beta-small", "beta", "beta-small", BigDecimal.ONE, BigDecimal.ONE);
    GatewayRegistry registry = new GatewayRegistry();
    registry.install(new GatewayRegistry.Snapshot(Map.of("alpha", pa, "beta", pb), Map.of("alpha-small", ma, "beta-small", mb),
        Map.of(), new RetryPolicy(3, 10, 2), 5000));
    executor = new FailoverExecutor(new OpenAiCompatAdapter(new OkHttpClient.Builder().retryOnConnectionFailure(true).build()), registry);
    chain = List.of(new Target(ma, pa), new Target(mb, pb));
    body = (ObjectNode) Json.read("{\"model\":\"fast\",\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}]}");
  }

  @AfterEach
  void tearDown() throws IOException {
    alpha.shutdown();
    beta.shutdown();
  }

  long deadline() {
    return System.nanoTime() + 5_000_000_000L;
  }

  @Test
  void primaryServesWhenHealthy() throws Exception {
    alpha.enqueue(new MockResponse().setBody(OK_BODY));
    ExecutionResult r = executor.execute(chain, body, false, deadline());
    assertThat(r.servedBy().provider().name()).isEqualTo("alpha");
    assertThat(r.fallback()).isFalse();
    // the alias is never sent upstream: the adapter rewrites model to the provider model name
    assertThat(alpha.takeRequest().getBody().readUtf8()).contains("\"model\":\"alpha-small\"");
  }

  @Test
  void downProviderFailsOverImmediately() throws Exception {
    alpha.enqueue(new MockResponse().setResponseCode(503).setBody("{\"error\":{\"message\":\"down\"}}"));
    beta.enqueue(new MockResponse().setBody(OK_BODY));
    ExecutionResult r = executor.execute(chain, body, false, deadline());
    assertThat(r.servedBy().provider().name()).isEqualTo("beta");
    assertThat(r.fallback()).isTrue();
    assertThat(r.retries()).isZero();
    assertThat(alpha.getRequestCount()).isEqualTo(1); // no pointless retries against a dead provider
  }

  @Test
  void rateLimitedProviderFailsOver() throws Exception {
    alpha.enqueue(new MockResponse().setResponseCode(429));
    beta.enqueue(new MockResponse().setBody(OK_BODY));
    assertThat(executor.execute(chain, body, false, deadline()).fallback()).isTrue();
  }

  @Test
  void transientErrorsAreRetriedOnSameProvider() throws Exception {
    alpha.enqueue(new MockResponse().setResponseCode(500));
    alpha.enqueue(new MockResponse().setResponseCode(502));
    alpha.enqueue(new MockResponse().setBody(OK_BODY));
    ExecutionResult r = executor.execute(chain, body, false, deadline());
    assertThat(r.servedBy().provider().name()).isEqualTo("alpha");
    assertThat(r.retries()).isEqualTo(2);
    assertThat(r.fallback()).isFalse();
    assertThat(r.attempts()).hasSize(3);
  }

  @Test
  void slowProviderTimesOutAndFailsOver() throws Exception {
    alpha.enqueue(new MockResponse().setBody(OK_BODY).setHeadersDelay(2, TimeUnit.SECONDS));
    beta.enqueue(new MockResponse().setBody(OK_BODY));
    long t0 = System.nanoTime();
    ExecutionResult r = executor.execute(chain, body, false, deadline());
    assertThat(r.servedBy().provider().name()).isEqualTo("beta");
    assertThat(r.attempts().get(0).error()).contains("timeout");
    assertThat((System.nanoTime() - t0) / 1_000_000).isLessThan(1500); // 500 ms provider timeout
  }

  @Test
  void malformedBodyIsRetried() throws Exception {
    alpha.enqueue(new MockResponse().setBody("{not json"));
    alpha.enqueue(new MockResponse().setBody(OK_BODY));
    ExecutionResult r = executor.execute(chain, body, false, deadline());
    assertThat(r.retries()).isEqualTo(1);
  }

  @Test
  void invalidRequestStopsWithoutFailover() {
    alpha.enqueue(new MockResponse().setResponseCode(400).setBody("{\"error\":{\"message\":\"bad\"}}"));
    assertThatThrownBy(() -> executor.execute(chain, body, false, deadline()))
        .isInstanceOf(AllProvidersFailedException.class)
        .satisfies(e -> assertThat(((AllProvidersFailedException) e).clientError()).isTrue());
    assertThat(beta.getRequestCount()).isZero();
  }

  @Test
  void allProvidersDownIsReported() {
    alpha.enqueue(new MockResponse().setResponseCode(503));
    beta.enqueue(new MockResponse().setResponseCode(503));
    assertThatThrownBy(() -> executor.execute(chain, body, false, deadline()))
        .isInstanceOf(AllProvidersFailedException.class)
        .satisfies(e -> assertThat(((AllProvidersFailedException) e).attempts()).hasSize(2));
  }

  @Test
  void maxTokensIsCappedForBilledProviders() throws Exception {
    ProviderInfo capped = new ProviderInfo("real", alpha.url("/v1").toString(), "X", "k", 500, true, null,
        List.of("alpha-small"), 64, Map.of("X-Title", "Prism Gateway"), null);
    ModelInfo m = new ModelInfo("alpha-small", "real", "openai/gpt-4.1-nano", BigDecimal.ONE, BigDecimal.ONE);
    alpha.enqueue(new MockResponse().setBody(OK_BODY));
    alpha.enqueue(new MockResponse().setBody(OK_BODY));
    executor.execute(List.of(new Target(m, capped)), body, false, deadline());
    var first = alpha.takeRequest();
    assertThat(first.getBody().readUtf8()).contains("\"max_tokens\":64").contains("\"model\":\"openai/gpt-4.1-nano\"");
    assertThat(first.getHeader("X-Title")).isEqualTo("Prism Gateway");
    ObjectNode small = body.deepCopy().put("max_tokens", 10);
    executor.execute(List.of(new Target(m, capped)), small, false, deadline());
    assertThat(alpha.takeRequest().getBody().readUtf8()).contains("\"max_tokens\":10"); // smaller requests untouched
  }
}
