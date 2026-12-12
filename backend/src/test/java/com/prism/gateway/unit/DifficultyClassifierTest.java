package com.prism.gateway.unit;

import static org.assertj.core.api.Assertions.assertThat;

import com.prism.gateway.cache.Embedder;
import com.prism.gateway.cache.EmbedderConfig;
import com.prism.gateway.routerai.DifficultyClassifier;
import com.prism.gateway.routerai.RouteDecision;
import com.prism.gateway.routerai.RoutingEvaluator;
import java.nio.file.Path;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class DifficultyClassifierTest {
  static DifficultyClassifier classifier;

  @BeforeAll
  static void setUp() {
    Embedder e = EmbedderConfig.create("onnx-minilm");
    classifier = new DifficultyClassifier(e, null);
  }

  @Test
  void shortButHardGoesSmart() {
    RouteDecision d = classifier.classify("Prove that the square root of 2 is irrational.", null);
    assertThat(d.tier()).isEqualTo("smart");
    assertThat(d.signals()).anyMatch(s -> s.startsWith("proof_request"));
  }

  @Test
  void longButTrivialGoesFast() {
    String roster = "Here is our on-call roster for the next two weeks: Monday - Priya, Tuesday - Chen, Wednesday - Amara, "
        + "Thursday - Diego, Friday - Fatima, Saturday - Lukas, Sunday - Mei. Who is on call this Thursday?";
    assertThat(classifier.classify(roster, null).tier()).isEqualTo("fast");
  }

  @Test
  void decisionsCarryAReason() {
    RouteDecision d = classifier.classify("Translate 'good morning' to Spanish.", null);
    assertThat(d.tier()).isEqualTo("fast");
    assertThat(d.reason()).contains("simple_transform").contains("score");
    assertThat(d.layer()).isEqualTo(1);
  }

  @Test
  void providedEvalSetBeatsLengthBaseline() {
    RoutingEvaluator.Report r = RoutingEvaluator.run(classifier, Path.of("../data/routing_eval.jsonl"));
    assertThat(r.total()).isEqualTo(20);
    assertThat(r.accuracy()).isGreaterThanOrEqualTo(0.85);
    assertThat(r.accuracy()).isGreaterThan(r.baselineAccuracy());
  }

  @Test
  void heldOutSetGeneralises() {
    RoutingEvaluator.Report r = RoutingEvaluator.run(classifier, Path.of("../data/routing_holdout.jsonl"));
    assertThat(r.accuracy()).isGreaterThanOrEqualTo(0.85);
  }
}
