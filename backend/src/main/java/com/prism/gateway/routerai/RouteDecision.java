package com.prism.gateway.routerai;

import java.util.List;
import java.util.Map;

/** tier = "fast" or "smart". layer 1 = local signals + kNN, layer 2 = LLM judge (gray zone only). */
public record RouteDecision(String tier, double score, int layer, List<String> signals, Map<String, Integer> knn,
    String reason) {}
