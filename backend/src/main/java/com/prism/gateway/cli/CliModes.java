package com.prism.gateway.cli;

import com.prism.gateway.cache.CacheabilityPolicyProbe;
import com.prism.gateway.cache.Embedder;
import com.prism.gateway.cache.EmbedderConfig;
import com.prism.gateway.cache.GuardTokens;
import com.prism.gateway.common.Json;
import com.prism.gateway.routerai.DifficultyClassifier;
import com.prism.gateway.routerai.RoutingEvaluator;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * Offline commands (no database, no web server), using the exact production classes:
 *   --prism.mode=eval-routing      [--file=data/routing_eval.jsonl] [--out=docs/reports/routing_eval.json]
 *   --prism.mode=cache-calibration [--file=data/sample_requests.jsonl]
 */
public final class CliModes {
  private CliModes() {}

  public static boolean tryRun(String[] args) {
    Map<String, String> opts = new LinkedHashMap<>();
    for (String a : args) {
      if (a.startsWith("--") && a.contains("=")) {
        opts.put(a.substring(2, a.indexOf('=')), a.substring(a.indexOf('=') + 1));
      }
    }
    String mode = opts.get("prism.mode");
    if (mode == null) {
      return false;
    }
    switch (mode) {
      case "eval-routing" -> evalRouting(opts);
      case "cache-calibration" -> cacheCalibration(opts);
      case "precompute-exemplars" -> {
        try {
          Path out = Path.of(opts.getOrDefault("out", "exemplar-vectors.json"));
          DifficultyClassifier.writeVectors(EmbedderConfig.create(opts.getOrDefault("embedder", "onnx-minilm")), out);
          System.out.println("Exemplar vectors written to " + out.toAbsolutePath());
        } catch (java.io.IOException e) {
          throw new IllegalStateException(e);
        }
      }
      default -> throw new IllegalArgumentException("Unknown --prism.mode=" + mode);
    }
    return true;
  }

  private static void evalRouting(Map<String, String> opts) {
    Path file = Path.of(opts.getOrDefault("file", "../data/routing_eval.jsonl"));
    Embedder embedder = EmbedderConfig.create(opts.getOrDefault("embedder", "onnx-minilm"));
    DifficultyClassifier classifier = new DifficultyClassifier(embedder, null);
    RoutingEvaluator.Report r = RoutingEvaluator.run(classifier, file);
    System.out.println();
    System.out.printf("%-10s %-8s %-8s %-3s %-8s %-6s  %s%n", "id", "expected", "actual", "ok", "baseline", "score", "note");
    for (RoutingEvaluator.Case c : r.cases()) {
      System.out.printf(Locale.ROOT, "%-10s %-8s %-8s %-3s %-8s %-6.3f  %s%n", c.id(), c.expected(), c.actual(),
          c.correct() ? "✓" : "✗", c.baseline(), c.score(), c.note());
    }
    System.out.println();
    for (RoutingEvaluator.Case c : r.cases()) {
      System.out.printf("%s -> %s%n", c.id(), c.reason());
    }
    System.out.printf(Locale.ROOT, "%nRouter accuracy:   %d/%d = %.1f%%  (layer 1: signals + kNN, embedder %s)%n",
        r.correct(), r.total(), r.accuracy() * 100, embedder.id());
    System.out.printf(Locale.ROOT, "Length baseline:   %d/%d = %.1f%%  (%s)%n", r.baselineCorrect(), r.total(),
        r.baselineAccuracy() * 100, r.baselineMethod());
    String out = opts.get("out");
    if (out != null) {
      try {
        Path p = Path.of(out);
        if (p.getParent() != null) {
          Files.createDirectories(p.getParent());
        }
        JsonMapper pretty = JsonMapper.builder().enable(SerializationFeature.INDENT_OUTPUT)
            .propertyNamingStrategy(tools.jackson.databind.PropertyNamingStrategies.SNAKE_CASE).build();
        Files.writeString(p, pretty.writeValueAsString(r));
        System.out.println("Report written to " + p.toAbsolutePath().normalize());
      } catch (Exception e) {
        throw new IllegalStateException(e);
      }
    }
  }

  private static void cacheCalibration(Map<String, String> opts) {
    Path file = Path.of(opts.getOrDefault("file", "../data/sample_requests.jsonl"));
    Embedder e = EmbedderConfig.create(opts.getOrDefault("embedder", "onnx-minilm"));
    Map<String, String> prompts = new LinkedHashMap<>();
    try {
      for (String line : Files.readAllLines(file)) {
        if (line.isBlank()) {
          continue;
        }
        JsonNode n = Json.read(line);
        JsonNode msgs = n.path("body").path("messages");
        if (msgs.isArray() && !msgs.isEmpty()) {
          prompts.put(Json.text(n, "id"), Json.text(msgs.get(msgs.size() - 1), "content"));
        }
      }
    } catch (Exception ex) {
      throw new IllegalStateException(ex);
    }
    String[][] pairs = {
        {"req_cache_a1", "req_cache_a2", "should HIT (paraphrase)"},
        {"req_cache_a1", "req_cache_a3", "should MISS (different intent)"},
        {"req_cache_a2", "req_cache_a3", "should MISS (different intent)"},
        {"req_cache_b1", "req_cache_b2", "should HIT (paraphrase)"},
        {"req_cache_a1", "req_cache_b1", "should MISS (unrelated)"},
    };
    System.out.println("Embedder: " + e.id());
    System.out.printf("%-26s %-8s %-6s %-9s %-9s  %s%n", "pair", "cosine", "guard", "hit@0.92", "hit@0.85", "expectation");
    for (String[] p : pairs) {
      String a = prompts.get(p[0]);
      String b = prompts.get(p[1]);
      float sim = Embedder.cosine(e.embed(GuardTokens.stripForEmbedding(a)), e.embed(GuardTokens.stripForEmbedding(b)));
      boolean guard = GuardTokens.extract(a).equals(GuardTokens.extract(b));
      System.out.printf(Locale.ROOT, "%-26s %-8.4f %-6s %-9s %-9s  %s%n", p[0] + "/" + p[1], sim, guard ? "same" : "diff",
          guard && sim >= 0.92 ? "HIT" : "miss", guard && sim >= 0.85 ? "HIT" : "miss", p[2]);
    }
    System.out.println("req_no_cache bypass reason: " + CacheabilityPolicyProbe.timeSensitive(prompts.get("req_no_cache")));
  }
}
