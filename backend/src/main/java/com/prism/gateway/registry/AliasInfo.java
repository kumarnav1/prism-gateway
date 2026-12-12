package com.prism.gateway.registry;

import java.util.List;
import java.util.Map;

/** kind = "chain" (targets = primary then fallbacks) or "router" (routerConfig maps simple/complex to aliases). */
public record AliasInfo(String alias, String kind, List<String> targets, Map<String, String> routerConfig,
    String escalateTo) {
  public boolean isRouter() {
    return "router".equals(kind);
  }
}
