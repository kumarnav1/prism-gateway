package com.prism.gateway.registry;

import com.prism.gateway.error.PrismException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Component;

/**
 * In-memory snapshot of providers, models (with prices) and aliases. Populated at startup by
 * {@code SeedLoader} from data/gateway_config.json + data/model_pricing.json (also mirrored in the DB).
 */
@Component
public class GatewayRegistry {

  public record Snapshot(
      Map<String, ProviderInfo> providers,
      Map<String, ModelInfo> models,
      Map<String, AliasInfo> aliases,
      RetryPolicy retry,
      long requestDeadlineMs) {}

  /** A model resolved for execution. */
  public record Target(ModelInfo model, ProviderInfo provider) {
    public String label() {
      return provider.name() + "/" + model.name();
    }
  }

  private volatile Snapshot snapshot =
      new Snapshot(Map.of(), Map.of(), Map.of(), new RetryPolicy(3, 200, 2), 12000);

  public void install(Snapshot s) {
    this.snapshot = s;
  }

  public Snapshot snapshot() {
    return snapshot;
  }

  public Collection<ProviderInfo> providers() {
    return snapshot.providers().values();
  }

  public Optional<ProviderInfo> provider(String name) {
    return Optional.ofNullable(snapshot.providers().get(name));
  }

  public Optional<ModelInfo> model(String name) {
    return Optional.ofNullable(snapshot.models().get(name));
  }

  public Optional<AliasInfo> alias(String name) {
    return Optional.ofNullable(snapshot.aliases().get(name));
  }

  public Collection<AliasInfo> aliases() {
    return snapshot.aliases().values();
  }

  public boolean isKnownModelOrAlias(String name) {
    return snapshot.aliases().containsKey(name) || snapshot.models().containsKey(name);
  }

  public RetryPolicy retry() {
    return snapshot.retry();
  }

  public long requestDeadlineMs() {
    return snapshot.requestDeadlineMs();
  }

  /** Ordered execution chain for a chain alias or a raw model name. */
  public List<Target> chainFor(String aliasOrModel) {
    AliasInfo alias = snapshot.aliases().get(aliasOrModel);
    List<String> names;
    if (alias != null) {
      if (alias.isRouter()) {
        throw new IllegalArgumentException("router alias has no direct chain: " + aliasOrModel);
      }
      names = alias.targets();
    } else if (snapshot.models().containsKey(aliasOrModel)) {
      names = List.of(aliasOrModel);
    } else {
      throw PrismException.notFound("Unknown model or alias '" + aliasOrModel + "'");
    }
    List<Target> chain = new ArrayList<>();
    for (String n : names) {
      ModelInfo m = snapshot.models().get(n);
      ProviderInfo p = snapshot.providers().get(m.provider());
      chain.add(new Target(m, p));
    }
    return chain;
  }

  public static Map<String, String> orderedMap(Map<String, String> m) {
    return m == null ? null : new LinkedHashMap<>(m);
  }
}
