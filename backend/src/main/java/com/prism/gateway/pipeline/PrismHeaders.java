package com.prism.gateway.pipeline;

import com.prism.gateway.metering.CostCalculator;
import jakarta.servlet.http.HttpServletResponse;
import java.util.List;
import java.util.Locale;

/** The x-prism-* response header contract. */
public final class PrismHeaders {
  public static final String PROVIDER = "x-prism-provider";
  public static final String CACHE = "x-prism-cache";
  public static final String FALLBACK = "x-prism-fallback";
  public static final String COST = "x-prism-cost-usd";
  public static final String REQUEST_ID = "x-prism-request-id";
  public static final String ROUTE = "x-prism-route";
  public static final String CACHE_SIMILARITY = "x-prism-cache-similarity";
  public static final String CACHE_ORIGIN = "x-prism-cache-origin";
  public static final String ESCALATED = "x-prism-escalated";

  public static final List<String> EXPOSED = List.of(PROVIDER, CACHE, FALLBACK, COST, REQUEST_ID, ROUTE,
      CACHE_SIMILARITY, CACHE_ORIGIN, ESCALATED, "x-ratelimit-limit", "x-ratelimit-remaining", "Retry-After");

  private PrismHeaders() {}

  /** @param includeCost false for streaming responses (cost unknown when headers are sent) */
  public static void apply(HttpServletResponse resp, RequestContext ctx, boolean includeCost, String cacheOrigin) {
    resp.setHeader(PROVIDER, ctx.providerLabel());
    resp.setHeader(CACHE, ctx.cacheHit ? "hit" : "miss");
    resp.setHeader(FALLBACK, Boolean.toString(ctx.fallback));
    resp.setHeader(REQUEST_ID, ctx.requestId.toString());
    if (includeCost) {
      resp.setHeader(COST, ctx.cacheHit || ctx.cost.signum() == 0 ? "0" : CostCalculator.format(ctx.cost));
    }
    if (ctx.route != null) {
      resp.setHeader(ROUTE, ctx.route.tier());
    }
    if (ctx.cacheHit && ctx.cacheSimilarity != null) {
      resp.setHeader(CACHE_SIMILARITY, String.format(Locale.ROOT, "%.4f", ctx.cacheSimilarity));
    }
    if (cacheOrigin != null) {
      resp.setHeader(CACHE_ORIGIN, cacheOrigin);
    }
    if (ctx.escalated) {
      resp.setHeader(ESCALATED, "true");
    }
    if (ctx.rateLimit != null) {
      resp.setHeader("x-ratelimit-limit", ctx.rateLimit.toString());
      resp.setHeader("x-ratelimit-remaining", ctx.rateRemaining.toString());
    }
  }
}
