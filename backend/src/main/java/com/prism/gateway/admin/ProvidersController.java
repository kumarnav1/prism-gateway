package com.prism.gateway.admin;

import com.prism.gateway.common.Json;
import com.prism.gateway.error.PrismException;
import com.prism.gateway.logstore.LogQueryRepository;
import com.prism.gateway.logstore.Views;
import com.prism.gateway.registry.GatewayRegistry;
import com.prism.gateway.registry.ProviderInfo;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Provider registry view (no secrets) + chaos proxy: forwards failure-injection settings to the mock
 * provider's /admin/config so the failover drill works on a deployed gateway (mock admin ports are not public).
 */
@RestController
@RequestMapping("/admin/providers")
public class ProvidersController {
  private static final MediaType JSON = MediaType.get("application/json");

  private final GatewayRegistry registry;
  private final LogQueryRepository queries;
  private final OkHttpClient http;

  public ProvidersController(GatewayRegistry registry, LogQueryRepository queries, OkHttpClient http) {
    this.registry = registry;
    this.queries = queries;
    this.http = http.newBuilder().callTimeout(Duration.ofSeconds(2)).build();
  }

  public record ChaosConfig(String mode, Double failRate, Integer latencyMs) {}

  public record ProviderView(String name, String baseUrl, int timeoutMs, boolean enabled, String disabledReason,
      Integer maxTokensCap, List<String> models, boolean chaosSupported, ChaosConfig chaos, Views.ProviderStats stats) {}

  @GetMapping
  public Views.Items<ProviderView> list() {
    Map<String, Views.ProviderStats> stats = queries.providerStats(60);
    List<ProviderView> out = new ArrayList<>();
    for (ProviderInfo p : registry.providers()) {
      ChaosConfig chaos = p.chaosUrl() == null ? null : fetchChaos(p);
      out.add(new ProviderView(p.name(), p.baseUrl(), p.timeoutMs(), p.enabled(), p.disabledReason(), p.maxTokensCap(),
          p.models(), p.chaosUrl() != null,
          chaos, stats.getOrDefault(p.name(), new Views.ProviderStats(60, 0, 0, 0, 0.0, 0))));
    }
    return new Views.Items<>(out);
  }

  @PostMapping("/{name}/chaos")
  public ChaosConfig chaos(@PathVariable String name, @org.springframework.web.bind.annotation.RequestBody Map<String, Object> body) {
    ProviderInfo p = registry.provider(name).orElseThrow(() -> PrismException.adminNotFound("Unknown provider " + name));
    if (p.chaosUrl() == null) {
      throw PrismException.badRequest("Provider " + name + " does not support failure injection");
    }
    ObjectNode cfg = Json.MAPPER.createObjectNode();
    Object mode = body.get("mode");
    if (mode != null) {
      if (!List.of("ok", "down", "rate_limited").contains(mode.toString())) {
        throw PrismException.badRequest("mode must be ok, down or rate_limited");
      }
      cfg.put("mode", mode.toString());
    }
    if (body.get("latency_ms") != null) {
      int latency = ((Number) body.get("latency_ms")).intValue();
      if (latency < 0 || latency > 60_000) {
        throw PrismException.badRequest("latency_ms must be 0..60000");
      }
      cfg.put("latency_ms", latency);
    }
    if (body.get("fail_rate") != null) {
      double rate = ((Number) body.get("fail_rate")).doubleValue();
      if (rate < 0 || rate > 1) {
        throw PrismException.badRequest("fail_rate must be 0..1");
      }
      cfg.put("fail_rate", rate);
    }
    Request req = new Request.Builder().url(p.chaosUrl()).post(RequestBody.create(cfg.toString(), JSON)).build();
    try (Response r = http.newCall(req).execute()) {
      return toChaos(Json.read(r.body().string()));
    } catch (Exception e) {
      throw new PrismException(502, "upstream_error", null, "Mock provider " + name + " admin endpoint unreachable");
    }
  }

  private ChaosConfig fetchChaos(ProviderInfo p) {
    try (Response r = http.newCall(new Request.Builder().url(p.chaosUrl()).get().build()).execute()) {
      return r.isSuccessful() ? toChaos(Json.read(r.body().string())) : null;
    } catch (Exception e) {
      return null;
    }
  }

  private static ChaosConfig toChaos(JsonNode n) {
    return new ChaosConfig(Json.text(n, "mode"), n.path("fail_rate").asDouble(0), n.path("latency_ms").asInt(0));
  }
}
