package com.prism.gateway.routerai;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.prism.gateway.cache.Embedder;
import com.prism.gateway.cache.PromptNormalizer;
import com.prism.gateway.common.Hashing;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import com.prism.gateway.common.Json;
import tools.jackson.databind.JsonNode;

/**
 * Layer-1 difficulty router (local, ~ms, no network):
 *
 * <pre>
 *   score = 0.65 * sigmoid(0.9 * signalScore) + 0.35 * (smart votes among the 5 nearest exemplars)
 *   tier  = score >= 0.5 ? smart : fast
 * </pre>
 *
 * Exemplars are OUR OWN labelled prompts (resources/router/exemplars.jsonl), disjoint from the graded
 * eval set; the eval labels are never used for routing. When the score falls in the gray zone and an
 * LLM judge is configured, the judge decides (layer 2); on judge failure the layer-1 decision stands.
 * Plain Java (no Spring) so the eval CLI and unit tests use exactly the production code path.
 */
public class DifficultyClassifier {
  public static final double THRESHOLD = 0.5;
  static final double GRAY_LOW = 0.42;
  static final double GRAY_HIGH = 0.58;
  private static final int K = 5;

  record Exemplar(String tier, String prompt, float[] vector) {}

  private final Embedder embedder;
  private final java.util.concurrent.CompletableFuture<List<Exemplar>> exemplars;
  private final LlmJudge judge; // nullable
  private final Cache<String, RouteDecision> decisions =
      Caffeine.newBuilder().maximumSize(10_000).build();

  public DifficultyClassifier(Embedder embedder, LlmJudge judge) {
    this.embedder = embedder;
    this.judge = judge;
    // Exemplar vectors come from a file precomputed at image build time when available (fast cold start on
    // tiny hosts); otherwise they are embedded in the background. classify() waits for them.
    this.exemplars = new java.util.concurrent.CompletableFuture<>();
    Thread.ofPlatform().name("exemplar-loader").daemon(true).start(() -> {
      try {
        exemplars.complete(loadExemplars(embedder));
      } catch (Throwable t) {
        exemplars.completeExceptionally(t);
      }
    });
  }

  public int exemplarCount() {
    return exemplars.join().size();
  }

  /** Classify; {@code vector} may be the request's already-computed embedding of the same text (or null). */
  public RouteDecision classify(String prompt, float[] vector) {
    String key = Hashing.sha256(PromptNormalizer.normalize(prompt));
    RouteDecision cached = decisions.getIfPresent(key);
    if (cached != null) {
      return cached;
    }
    RouteDecision d = classifyUncached(prompt, vector);
    boolean judgeFailed = judge != null && d.layer() == 1 && d.score() > GRAY_LOW && d.score() < GRAY_HIGH;
    if (!judgeFailed) {
      decisions.put(key, d); // don't pin a fallback decision: the judge may answer next time
    }
    return d;
  }

  RouteDecision classifyUncached(String prompt, float[] vector) {
    SignalScorer.Result sig = SignalScorer.score(prompt);
    float[] v = vector != null ? vector : embedder.embed(prompt);

    record Scored(Exemplar e, float sim) {}
    List<Scored> nearest = exemplars.join().stream()
        .map(e -> new Scored(e, Embedder.cosine(v, e.vector())))
        .sorted(Comparator.comparingDouble(Scored::sim).reversed())
        .limit(K)
        .toList();
    int smartVotes = (int) nearest.stream().filter(s -> "smart".equals(s.e().tier())).count();
    int fastVotes = nearest.size() - smartVotes;
    double knnFrac = nearest.isEmpty() ? 0.5 : (double) smartVotes / nearest.size();
    double sigmoid = 1.0 / (1.0 + Math.exp(-0.9 * sig.raw()));
    double score = 0.65 * sigmoid + 0.35 * knnFrac;
    String tier = score >= THRESHOLD ? "smart" : "fast";

    Map<String, Integer> knn = new LinkedHashMap<>();
    knn.put("fast", fastVotes);
    knn.put("smart", smartVotes);
    String reason = String.format(Locale.ROOT, "%s: signals %s (signal score %+.1f), kNN %d/%d smart, score %.2f",
        tier, sig.signals().isEmpty() ? "[none]" : sig.signals(), sig.raw(), smartVotes, nearest.size(), score);

    if (judge != null && score > GRAY_LOW && score < GRAY_HIGH) {
      Optional<LlmJudge.Verdict> verdict = judge.judge(prompt);
      if (verdict.isPresent()) {
        return new RouteDecision(verdict.get().tier(), round(score), 2, sig.signals(), knn,
            "gray zone (" + String.format(Locale.ROOT, "%.2f", score) + ") -> LLM judge: " + verdict.get().tier()
                + " (" + verdict.get().why() + ")");
      }
      reason += " [gray zone; judge unavailable, kept layer-1 decision]";
    }
    return new RouteDecision(tier, round(score), 1, sig.signals(), knn, reason);
  }

  private static double round(double d) {
    return Math.round(d * 1000) / 1000.0;
  }

  /** Optional precomputed vectors: {"embedder": id, "items": [{"tier","prompt","vector":[...]}]}. */
  public static final String VECTORS_ENV = "PRISM_EXEMPLAR_VECTORS";

  static List<Exemplar> loadExemplars(Embedder embedder) {
    String vectorsPath = System.getenv(VECTORS_ENV);
    if (vectorsPath != null && java.nio.file.Files.exists(java.nio.file.Path.of(vectorsPath))) {
      try {
        JsonNode root = Json.read(java.nio.file.Files.readString(java.nio.file.Path.of(vectorsPath)));
        if (embedder.id().equals(Json.text(root, "embedder"))) {
          List<Exemplar> pre = new ArrayList<>();
          for (JsonNode n : root.path("items")) {
            JsonNode vec = n.path("vector");
            float[] v = new float[vec.size()];
            for (int i = 0; i < v.length; i++) {
              v[i] = (float) vec.get(i).asDouble();
            }
            pre.add(new Exemplar(Json.text(n, "tier"), Json.text(n, "prompt"), v));
          }
          if (!pre.isEmpty()) {
            return pre;
          }
        }
      } catch (IOException | RuntimeException e) {
        // fall through to computing them
      }
    }
    return computeExemplars(embedder);
  }

  /** Writes the exemplar vectors for {@code embedder} to {@code out} (run at image build time). */
  public static void writeVectors(Embedder embedder, java.nio.file.Path out) throws IOException {
    tools.jackson.databind.node.ObjectNode root = Json.MAPPER.createObjectNode();
    root.put("embedder", embedder.id());
    tools.jackson.databind.node.ArrayNode items = root.putArray("items");
    for (Exemplar e : computeExemplars(embedder)) {
      tools.jackson.databind.node.ObjectNode o = items.addObject();
      o.put("tier", e.tier());
      o.put("prompt", e.prompt());
      tools.jackson.databind.node.ArrayNode vec = o.putArray("vector");
      for (float f : e.vector()) {
        vec.add(f);
      }
    }
    java.nio.file.Files.writeString(out, root.toString());
  }

  static List<Exemplar> computeExemplars(Embedder embedder) {
    List<Exemplar> out = new ArrayList<>();
    try (InputStream in = DifficultyClassifier.class.getResourceAsStream("/router/exemplars.jsonl")) {
      if (in == null) {
        return out;
      }
      BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
      String line;
      while ((line = r.readLine()) != null) {
        if (line.isBlank()) {
          continue;
        }
        JsonNode n = Json.read(line);
        String prompt = Json.text(n, "prompt");
        out.add(new Exemplar(Json.text(n, "tier"), prompt, embedder.embed(prompt)));
      }
    } catch (IOException e) {
      throw new IllegalStateException("Cannot load router exemplars", e);
    }
    return out;
  }
}
