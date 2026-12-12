package com.prism.gateway.portal;

import com.prism.gateway.keys.KeyService;
import com.prism.gateway.keys.KeyView;
import com.prism.gateway.keys.VirtualKey;
import com.prism.gateway.logstore.AliasViews;
import com.prism.gateway.logstore.LogQueryRepository;
import com.prism.gateway.logstore.Views;
import com.prism.gateway.logstore.Window;
import java.time.Instant;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Team portal. Every query is filtered by the key that authenticated the call, so a team can only ever
 * read its own data. Portal reads are not rate-limited and not written to the request log.
 */
@RestController
@RequestMapping("/v1/me")
public class MeController {
  private final KeyService keys;
  private final LogQueryRepository queries;
  private final AliasViews aliasViews;

  public MeController(KeyService keys, LogQueryRepository queries, AliasViews aliasViews) {
    this.keys = keys;
    this.queries = queries;
    this.aliasViews = aliasViews;
  }

  private VirtualKey me(String auth) {
    return keys.authenticate(KeyService.bearer(auth));
  }

  @GetMapping
  public KeyView profile(@RequestHeader(value = "Authorization", required = false) String auth) {
    return keys.view(me(auth));
  }

  @GetMapping("/usage")
  public Views.UsageSummary usage(@RequestHeader(value = "Authorization", required = false) String auth,
      @RequestParam(required = false) String from, @RequestParam(required = false) String to) {
    return queries.usage(me(auth), Window.parse(from, to, Window.monthStart()));
  }

  @GetMapping("/logs")
  public Views.LogPage logs(@RequestHeader(value = "Authorization", required = false) String auth,
      @RequestParam(defaultValue = "50") int limit, @RequestParam(required = false) String before) {
    VirtualKey k = me(auth);
    return queries.logs(k.id(), null, before == null || before.isBlank() ? null : Instant.parse(before), limit);
  }

  @GetMapping("/models")
  public Views.Items<Views.AliasView> models(@RequestHeader(value = "Authorization", required = false) String auth) {
    VirtualKey k = me(auth);
    return new Views.Items<>(aliasViews.list(k.modelAllowlist()::contains));
  }
}
