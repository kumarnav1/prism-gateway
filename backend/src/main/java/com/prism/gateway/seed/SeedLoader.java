package com.prism.gateway.seed;

import com.prism.gateway.common.Hashing;
import com.prism.gateway.common.Json;
import com.prism.gateway.config.PrismProperties;
import com.prism.gateway.keys.KeyRepository;
import com.prism.gateway.registry.AliasInfo;
import com.prism.gateway.registry.GatewayRegistry;
import com.prism.gateway.registry.ModelInfo;
import com.prism.gateway.registry.ProviderInfo;
import com.prism.gateway.registry.RetryPolicy;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

/**
 * Loads the provided data files at startup (before the web server accepts traffic):
 * gateway_config.json (providers, aliases, retry), model_pricing.json (prices) and seed_keys.json
 * (tenants). Providers/models/aliases are upserted every start (config is the source of truth);
 * tenants are inserted only if missing, so admin edits and rotations survive restarts.
 */
@Component
public class SeedLoader implements SmartInitializingSingleton {
  private static final Logger log = LoggerFactory.getLogger(SeedLoader.class);
  private static final Pattern PLACEHOLDER = Pattern.compile("\\$\\{([A-Za-z0-9_.]+):([^}]*)}");

  private final JdbcTemplate jdbc;
  private final TransactionTemplate tx;
  private final KeyRepository keys;
  private final GatewayRegistry registry;
  private final PrismProperties props;
  private final Environment env;

  public SeedLoader(JdbcTemplate jdbc, TransactionTemplate tx, KeyRepository keys, GatewayRegistry registry,
      PrismProperties props, Environment env) {
    this.jdbc = jdbc;
    this.tx = tx;
    this.keys = keys;
    this.registry = registry;
    this.props = props;
    this.env = env;
  }

  @Override
  public void afterSingletonsInstantiated() {
    Path dir = Path.of(props.dataDir()).toAbsolutePath().normalize();
    log.info("Loading seed data from {}", dir);
    JsonNode config = Json.read(resolvePlaceholders(read(dir.resolve("gateway_config.json"))));
    JsonNode pricing = Json.read(read(dir.resolve("model_pricing.json")));
    JsonNode seedKeys = Json.read(read(dir.resolve("seed_keys.json")));

    GatewayRegistry.Snapshot snapshot = buildSnapshot(config, pricing);
    tx.executeWithoutResult(s -> {
      persistConfig(snapshot);
      int created = seedTenants(seedKeys);
      log.info("Seed tenants: {} created, {} already present", created, seedKeys.path("tenants").size() - created);
    });
    registry.install(snapshot);
    log.info("Gateway registry: providers={}, models={}, aliases={}",
        snapshot.providers().keySet(), snapshot.models().keySet(), snapshot.aliases().keySet());
  }

  GatewayRegistry.Snapshot buildSnapshot(JsonNode config, JsonNode pricing) {
    Map<String, ProviderInfo> providers = new LinkedHashMap<>();
    Map<String, ModelInfo> models = new LinkedHashMap<>();
    for (JsonNode p : config.path("providers")) {
      String name = req(p, "name");
      String keyEnv = Json.text(p, "api_key_env");
      String apiKey = keyEnv != null ? env.getProperty(keyEnv) : null;
      if (apiKey == null || apiKey.isBlank()) {
        apiKey = Json.text(p, "default_api_key");
      }
      List<String> modelNames = new ArrayList<>();
      for (JsonNode m : p.path("models")) {
        String modelName = req(m, "name");
        JsonNode price = pricing.get(modelName);
        if (price == null || !price.has("input_per_1m") || !price.has("output_per_1m")) {
          throw new IllegalStateException("Model " + modelName + " has no entry in model_pricing.json");
        }
        models.put(modelName, new ModelInfo(modelName, name,
            Json.text(m, "upstream_model") != null ? Json.text(m, "upstream_model") : modelName,
            new BigDecimal(price.get("input_per_1m").asString()),
            new BigDecimal(price.get("output_per_1m").asString())));
        modelNames.add(modelName);
      }
      // a provider that needs a real key (no default_api_key) is disabled when the key is not configured
      String disabledReason = null;
      if (p.has("enabled") && !p.get("enabled").asBoolean(true)) {
        disabledReason = "disabled in config";
      } else if (apiKey == null || apiKey.isBlank()) {
        disabledReason = "no API key configured (set " + keyEnv + ")";
      }
      Map<String, String> headers = new LinkedHashMap<>();
      for (Map.Entry<String, JsonNode> h : p.path("headers").properties()) {
        headers.put(h.getKey(), h.getValue().asString());
      }
      Integer cap = p.has("max_tokens_cap") && p.get("max_tokens_cap").asInt(0) > 0 ? p.get("max_tokens_cap").asInt() : null;
      providers.put(name, new ProviderInfo(name, req(p, "base_url"), keyEnv, apiKey == null ? "" : apiKey,
          p.path("timeout_ms").asInt(2000), disabledReason == null, Json.text(p, "chaos_url"), List.copyOf(modelNames),
          cap, Map.copyOf(headers), disabledReason));
      if (disabledReason != null) {
        log.info("Provider {} disabled: {}", name, disabledReason);
      }
    }

    Map<String, AliasInfo> aliases = new LinkedHashMap<>();
    for (Map.Entry<String, JsonNode> e : config.path("model_aliases").properties()) {
      if (e.getKey().startsWith("_")) {
        continue;
      }
      JsonNode a = e.getValue();
      if (a.has("route_by_difficulty")) {
        Map<String, String> rc = new LinkedHashMap<>();
        for (Map.Entry<String, JsonNode> r : a.get("route_by_difficulty").properties()) {
          if (!r.getKey().startsWith("_")) {
            rc.put(r.getKey(), r.getValue().asString());
          }
        }
        aliases.put(e.getKey(), new AliasInfo(e.getKey(), "router", List.of(), rc, null));
      } else {
        List<String> targets = new ArrayList<>();
        targets.add(req(a, "primary"));
        for (JsonNode f : a.path("fallbacks")) {
          targets.add(f.asString());
        }
        for (String t : targets) {
          if (!models.containsKey(t)) {
            throw new IllegalStateException("Alias " + e.getKey() + " references unknown model " + t);
          }
        }
        aliases.put(e.getKey(), new AliasInfo(e.getKey(), "chain", List.copyOf(targets), null, Json.text(a, "escalate_to")));
      }
    }
    for (AliasInfo a : aliases.values()) {
      if (a.escalateTo() != null && (!aliases.containsKey(a.escalateTo()) || aliases.get(a.escalateTo()).isRouter())) {
        throw new IllegalStateException("Alias " + a.alias() + " escalates to invalid alias " + a.escalateTo());
      }
      if (a.isRouter()) {
        for (String tier : a.routerConfig().values()) {
          AliasInfo t = aliases.get(tier);
          if (t == null || t.isRouter()) {
            throw new IllegalStateException("Router alias " + a.alias() + " points to invalid tier " + tier);
          }
        }
      }
    }
    JsonNode retry = config.path("retry");
    RetryPolicy rp = new RetryPolicy(retry.path("max_attempts").asInt(3), retry.path("initial_backoff_ms").asLong(200),
        retry.path("backoff_multiplier").asDouble(2.0));
    return new GatewayRegistry.Snapshot(java.util.Collections.unmodifiableMap(providers), java.util.Collections.unmodifiableMap(models),
        java.util.Collections.unmodifiableMap(aliases), rp, config.path("request_deadline_ms").asLong(12000));
  }

  private void persistConfig(GatewayRegistry.Snapshot s) {
    for (ProviderInfo p : s.providers().values()) {
      jdbc.update("INSERT INTO providers (name, base_url, api_key_env, timeout_ms, enabled, chaos_url) VALUES (?,?,?,?,?,?)"
              + " ON CONFLICT (name) DO UPDATE SET base_url=EXCLUDED.base_url, api_key_env=EXCLUDED.api_key_env,"
              + " timeout_ms=EXCLUDED.timeout_ms, enabled=EXCLUDED.enabled, chaos_url=EXCLUDED.chaos_url",
          p.name(), p.baseUrl(), p.apiKeyEnv(), p.timeoutMs(), p.enabled(), p.chaosUrl());
    }
    for (ModelInfo m : s.models().values()) {
      jdbc.update("INSERT INTO models (name, provider_name, upstream_model, input_per_1m, output_per_1m) VALUES (?,?,?,?,?)"
              + " ON CONFLICT (name) DO UPDATE SET provider_name=EXCLUDED.provider_name, upstream_model=EXCLUDED.upstream_model,"
              + " input_per_1m=EXCLUDED.input_per_1m, output_per_1m=EXCLUDED.output_per_1m",
          m.name(), m.provider(), m.upstreamModel(), m.inputPer1m(), m.outputPer1m());
    }
    for (AliasInfo a : s.aliases().values()) {
      jdbc.update("INSERT INTO model_aliases (alias, kind, router_config) VALUES (?,?,?::jsonb)"
              + " ON CONFLICT (alias) DO UPDATE SET kind=EXCLUDED.kind, router_config=EXCLUDED.router_config",
          a.alias(), a.kind(), a.routerConfig() == null ? null : Json.write(a.routerConfig()));
      jdbc.update("DELETE FROM alias_targets WHERE alias = ?", a.alias());
      for (int i = 0; i < a.targets().size(); i++) {
        jdbc.update("INSERT INTO alias_targets (alias, position, model) VALUES (?,?,?)", a.alias(), i, a.targets().get(i));
      }
    }
  }

  private int seedTenants(JsonNode seed) {
    int created = 0;
    for (JsonNode t : seed.path("tenants")) {
      String rawKey = req(t, "virtual_key");
      List<String> allow = new ArrayList<>();
      t.path("model_allowlist").forEach(n -> allow.add(n.asString()));
      JsonNode cache = t.path("semantic_cache");
      boolean cacheOn = cache.path("enabled").asBoolean(false);
      BigDecimal threshold = cache.has("similarity_threshold")
          ? new BigDecimal(cache.get("similarity_threshold").asString()) : null;
      JsonNode rl = t.path("rate_limit");
      Integer tpm = rl.has("tokens_per_minute") ? rl.get("tokens_per_minute").asInt() : null;
      boolean inserted = keys.insertIfAbsent(req(t, "team"), Hashing.sha256(rawKey), Hashing.keyHint(rawKey),
          "Seeded from data/seed_keys.json", new BigDecimal(t.get("monthly_budget_usd").asString()),
          rl.path("requests_per_minute").asInt(60), tpm, allow, cacheOn, threshold, 86400);
      if (inserted) {
        created++;
      }
    }
    return created;
  }

  String resolvePlaceholders(String text) {
    Matcher m = PLACEHOLDER.matcher(text);
    StringBuilder sb = new StringBuilder();
    while (m.find()) {
      String value = env.getProperty(m.group(1), m.group(2));
      m.appendReplacement(sb, Matcher.quoteReplacement(value));
    }
    m.appendTail(sb);
    return sb.toString();
  }

  private static String req(JsonNode n, String field) {
    String v = Json.text(n, field);
    if (v == null || v.isBlank()) {
      throw new IllegalStateException("Missing required field '" + field + "' in " + n);
    }
    return v;
  }

  private static String read(Path p) {
    try {
      return Files.readString(p);
    } catch (IOException e) {
      throw new IllegalStateException("Cannot read seed file " + p + " (set PRISM_DATA_DIR)", e);
    }
  }
}
