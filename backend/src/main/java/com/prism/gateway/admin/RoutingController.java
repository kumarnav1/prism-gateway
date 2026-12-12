package com.prism.gateway.admin;

import com.prism.gateway.config.PrismProperties;
import com.prism.gateway.error.PrismException;
import com.prism.gateway.routerai.DifficultyClassifier;
import com.prism.gateway.routerai.RouteDecision;
import com.prism.gateway.routerai.RoutingEvaluator;
import java.nio.file.Path;
import java.util.Map;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/admin/route")
public class RoutingController {
  private final DifficultyClassifier classifier;
  private final PrismProperties props;

  public RoutingController(DifficultyClassifier classifier, PrismProperties props) {
    this.classifier = classifier;
    this.props = props;
  }

  @PostMapping("/classify")
  public RouteDecision classify(@RequestBody Map<String, String> body) {
    String prompt = body.get("prompt");
    if (prompt == null || prompt.isBlank()) {
      throw PrismException.badRequest("'prompt' is required");
    }
    return classifier.classify(prompt, null);
  }

  @PostMapping("/eval")
  public RoutingEvaluator.Report eval() {
    return RoutingEvaluator.run(classifier, Path.of(props.dataDir(), "routing_eval.jsonl"));
  }
}
