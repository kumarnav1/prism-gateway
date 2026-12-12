package com.prism.gateway.admin;

import com.prism.gateway.cache.SemanticCache;
import com.prism.gateway.error.PrismException;
import com.prism.gateway.keys.KeyService;
import com.prism.gateway.keys.VirtualKey;
import com.prism.gateway.logstore.AliasViews;
import com.prism.gateway.logstore.LogQueryRepository;
import com.prism.gateway.logstore.Views;
import com.prism.gateway.logstore.Window;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Admin read APIs: overview, usage, logs, cache stats, aliases. Protected by AdminAuthInterceptor. */
@RestController
@RequestMapping("/admin")
public class AdminController {
  private final LogQueryRepository queries;
  private final KeyService keys;
  private final SemanticCache cache;
  private final AliasViews aliasViews;

  public AdminController(LogQueryRepository queries, KeyService keys, SemanticCache cache, AliasViews aliasViews) {
    this.queries = queries;
    this.keys = keys;
    this.cache = cache;
    this.aliasViews = aliasViews;
  }

  @GetMapping("/whoami")
  public Map<String, String> whoami() {
    return Map.of("role", "admin");
  }

  @GetMapping("/overview")
  public Views.Overview overview(@RequestParam(required = false) String from, @RequestParam(required = false) String to) {
    return queries.overview(Window.parse(from, to, Window.hoursAgo(24)));
  }

  /** With key (raw key, team or id): one UsageSummary. Without: all teams. Default window = current month. */
  @GetMapping("/usage")
  public Object usage(@RequestParam(required = false) String key, @RequestParam(required = false) String from,
      @RequestParam(required = false) String to) {
    Window w = Window.parse(from, to, Window.monthStart());
    if (key != null && !key.isBlank()) {
      return queries.usage(resolve(key), w);
    }
    return new Views.Items<>(keys.listKeys().stream().map(k -> queries.usage(k, w)).toList());
  }

  @GetMapping("/logs")
  public Views.LogPage logs(@RequestParam(required = false) String key, @RequestParam(required = false) String status,
      @RequestParam(defaultValue = "50") int limit, @RequestParam(required = false) String before) {
    UUID keyId = key == null || key.isBlank() ? null : resolve(key).id();
    Instant b = before == null || before.isBlank() ? null : Instant.parse(before);
    return queries.logs(keyId, status, b, limit);
  }

  @GetMapping("/cache/stats")
  public Views.CacheStats cacheStats(@RequestParam(required = false) String key) {
    List<VirtualKey> scope = key == null || key.isBlank() ? keys.listKeys() : List.of(resolve(key));
    return queries.cacheStats(scope);
  }

  @DeleteMapping("/cache")
  public Map<String, Integer> flushCache(@RequestParam(required = false) String key) {
    UUID keyId = key == null || key.isBlank() ? null : resolve(key).id();
    return Map.of("deleted", cache.flush(keyId));
  }

  @GetMapping("/aliases")
  public Views.Items<Views.AliasView> aliases() {
    return new Views.Items<>(aliasViews.list(a -> true));
  }

  private VirtualKey resolve(String ref) {
    return keys.resolveRef(ref).orElseThrow(() -> PrismException.adminNotFound("No key/team matching '" + ref + "'"));
  }
}
