package com.prism.gateway.logstore;

import com.prism.gateway.logstore.Views.AliasTargetView;
import com.prism.gateway.logstore.Views.AliasView;
import com.prism.gateway.registry.AliasInfo;
import com.prism.gateway.registry.GatewayRegistry;
import com.prism.gateway.registry.ModelInfo;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.function.Predicate;
import org.springframework.stereotype.Component;

@Component
public class AliasViews {
  private final GatewayRegistry registry;

  public AliasViews(GatewayRegistry registry) {
    this.registry = registry;
  }

  public List<AliasView> list(Predicate<String> include) {
    Collection<AliasInfo> aliases = registry.aliases();
    List<AliasView> out = new ArrayList<>();
    for (AliasInfo a : aliases) {
      if (!include.test(a.alias())) {
        continue;
      }
      List<AliasTargetView> targets = new ArrayList<>();
      for (int i = 0; i < a.targets().size(); i++) {
        ModelInfo m = registry.model(a.targets().get(i)).orElseThrow();
        targets.add(new AliasTargetView(i, m.name(), m.provider(), m.inputPer1m().stripTrailingZeros(),
            m.outputPer1m().stripTrailingZeros()));
      }
      out.add(new AliasView(a.alias(), a.kind(), targets, a.routerConfig()));
    }
    // raw model names explicitly allowlisted (not aliases)
    registry.snapshot().models().values().stream()
        .filter(m -> include.test(m.name()) && registry.alias(m.name()).isEmpty())
        .forEach(m -> out.add(new AliasView(m.name(), "model",
            List.of(new AliasTargetView(0, m.name(), m.provider(), m.inputPer1m().stripTrailingZeros(),
                m.outputPer1m().stripTrailingZeros())), null)));
    return out;
  }
}
