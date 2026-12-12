package com.prism.gateway.routerai;

import com.prism.gateway.common.Json;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import tools.jackson.databind.JsonNode;

/**
 * Runs data/routing_eval.jsonl through the production classifier (classification only) and compares it with
 * a length-only baseline. expected_tier is read ONLY here, for scoring.
 */
public final class RoutingEvaluator {
  /** Length-only baseline: smart iff the prompt has more than this many words. */
  public static final int BASELINE_WORDS = 20;

  public record Case(String id, String prompt, String note, String expected, String actual, boolean correct,
      String baseline, double score, String reason) {}

  public record Report(int total, int correct, double accuracy, int baselineCorrect, double baselineAccuracy,
      String baselineMethod, List<Case> cases) {}

  private RoutingEvaluator() {}

  public static Report run(DifficultyClassifier classifier, Path file) {
    List<Case> cases = new ArrayList<>();
    int correct = 0;
    int baseCorrect = 0;
    try {
      for (String line : Files.readAllLines(file)) {
        if (line.isBlank()) {
          continue;
        }
        JsonNode n = Json.read(line);
        String prompt = Json.text(n, "prompt");
        String expected = Json.text(n, "expected_tier");
        RouteDecision d = classifier.classifyUncached(prompt, null);
        String baseline = prompt.trim().split("\\s+").length > BASELINE_WORDS ? "smart" : "fast";
        boolean ok = d.tier().equals(expected);
        correct += ok ? 1 : 0;
        baseCorrect += baseline.equals(expected) ? 1 : 0;
        cases.add(new Case(Json.text(n, "id"), prompt, Json.text(n, "note"), expected, d.tier(), ok, baseline,
            d.score(), d.reason()));
      }
    } catch (IOException e) {
      throw new IllegalStateException("Cannot read eval file " + file, e);
    }
    int total = cases.size();
    return new Report(total, correct, total == 0 ? 0 : round((double) correct / total), baseCorrect,
        total == 0 ? 0 : round((double) baseCorrect / total),
        "length-only: smart if prompt > " + BASELINE_WORDS + " words", cases);
  }

  private static double round(double d) {
    return Math.round(d * 1000) / 1000.0;
  }
}
