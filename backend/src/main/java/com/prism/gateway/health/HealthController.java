package com.prism.gateway.health;

import com.prism.gateway.cache.Embedder;
import com.prism.gateway.registry.GatewayRegistry;
import com.prism.gateway.registry.ProviderInfo;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class HealthController {
  private final JdbcTemplate jdbc;
  private final GatewayRegistry registry;
  private final Embedder embedder;
  private final OkHttpClient http;

  public HealthController(JdbcTemplate jdbc, GatewayRegistry registry, Embedder embedder, OkHttpClient http) {
    this.jdbc = jdbc;
    this.registry = registry;
    this.embedder = embedder;
    this.http = http.newBuilder().callTimeout(Duration.ofSeconds(1)).build();
  }

  /** Liveness only. Deliberately does NOT touch the database (keep-alive pings must not wake Neon). */
  @GetMapping("/health")
  public Map<String, String> health() {
    return Map.of("status", "ok");
  }

  @GetMapping("/health/ready")
  public Map<String, Object> ready() {
    Map<String, Object> out = new LinkedHashMap<>();
    String db;
    try {
      jdbc.queryForObject("SELECT 1", Integer.class);
      db = "up";
    } catch (RuntimeException e) {
      db = "down";
    }
    Map<String, String> providers = new LinkedHashMap<>();
    for (ProviderInfo p : registry.providers()) {
      if (!p.enabled()) {
        providers.put(p.name(), "disabled");
        continue;
      }
      if (p.chaosUrl() == null) {
        providers.put(p.name(), "configured"); // remote provider: not probed (would cost a request)
        continue;
      }
      String root = p.baseUrl().replaceAll("/v1/?$", "");
      try (Response r = http.newCall(new Request.Builder().url(root + "/health").get().build()).execute()) {
        providers.put(p.name(), r.isSuccessful() ? "up" : "down");
      } catch (Exception e) {
        providers.put(p.name(), "down");
      }
    }
    boolean ok = "up".equals(db) && providers.values().stream().anyMatch("up"::equals)
        && !(embedder instanceof com.prism.gateway.cache.AsyncEmbedder a2 && !a2.isReady());
    out.put("status", ok ? "ok" : "degraded");
    out.put("db", db);
    boolean embedderReady = !(embedder instanceof com.prism.gateway.cache.AsyncEmbedder a) || a.isReady();
    out.put("embedder", embedderReady ? embedder.id() : "loading");
    out.put("providers", providers);
    return out;
  }
}
