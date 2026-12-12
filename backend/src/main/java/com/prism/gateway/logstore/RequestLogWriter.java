package com.prism.gateway.logstore;

import com.prism.gateway.common.Json;
import com.prism.gateway.metering.UsageRepository;
import com.prism.gateway.pipeline.RequestContext;
import com.prism.gateway.routing.Attempt;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Writes one request_logs row and atomically increments usage_monthly, in ONE transaction. The increment
 * is a single INSERT ... ON CONFLICT DO UPDATE SET x = x + EXCLUDED.x statement: concurrent requests can't
 * lose updates (no read-then-write).
 */
@Component
public class RequestLogWriter {
  private static final Logger log = LoggerFactory.getLogger(RequestLogWriter.class);

  private final JdbcTemplate jdbc;
  private final TransactionTemplate tx;

  public RequestLogWriter(JdbcTemplate jdbc, TransactionTemplate tx) {
    this.jdbc = jdbc;
    this.tx = tx;
  }

  public void write(RequestContext c) {
    try {
      tx.executeWithoutResult(s -> {
        jdbc.update("INSERT INTO request_logs (request_id, key_id, key_hint, requested_model, route_tier, route_reason,"
                + " resolved_provider, resolved_model, status, http_status, error_type, stream, prompt_tokens, completion_tokens,"
                + " tokens_saved, usage_estimated, cost_usd, cache, cache_lookup, cache_similarity, cache_bypass_reason, fallback,"
                + " retries, escalated, attempts, latency_ms, upstream_latency_ms, prompt_preview)"
                + " VALUES (?,?,?,?,?,?::jsonb,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?::jsonb,?,?,?)",
            c.requestId, c.key == null ? null : c.key.id(), c.keyHint, c.requestedModel,
            c.route == null ? null : c.route.tier(), c.route == null ? null : Json.write(c.route),
            c.cacheHit ? null : c.resolvedProvider, c.cacheHit ? null : c.resolvedModel,
            c.status, c.httpStatus, c.errorType, c.stream, c.promptTokens, c.completionTokens, c.tokensSaved,
            c.usageEstimated, c.cost, c.cacheHit ? "hit" : "miss", c.cacheLookup,
            c.cacheSimilarity == null ? null : c.cacheSimilarity.floatValue(), c.cacheBypassReason, c.fallback,
            c.retries, c.escalated, c.attempts.isEmpty() ? null : attemptsJson(c), (int) c.latencyMs(),
            c.upstreamLatencyMs(), c.promptPreview);
        if (c.key != null) {
          boolean served = "ok".equals(c.status) || "cache_hit".equals(c.status);
          boolean rejected = c.status != null && c.status.startsWith("rejected_");
          jdbc.update("INSERT INTO usage_monthly (key_id, period, requests, cache_hits, rejected, prompt_tokens,"
                  + " completion_tokens, cost_usd) VALUES (?,?,?,?,?,?,?,?)"
                  + " ON CONFLICT (key_id, period) DO UPDATE SET"
                  + " requests = usage_monthly.requests + EXCLUDED.requests,"
                  + " cache_hits = usage_monthly.cache_hits + EXCLUDED.cache_hits,"
                  + " rejected = usage_monthly.rejected + EXCLUDED.rejected,"
                  + " prompt_tokens = usage_monthly.prompt_tokens + EXCLUDED.prompt_tokens,"
                  + " completion_tokens = usage_monthly.completion_tokens + EXCLUDED.completion_tokens,"
                  + " cost_usd = usage_monthly.cost_usd + EXCLUDED.cost_usd",
              c.key.id(), UsageRepository.currentPeriod(), served ? 1 : 0, c.cacheHit ? 1 : 0, rejected ? 1 : 0,
              c.promptTokens, c.completionTokens, c.cost);
        }
      });
    } catch (RuntimeException e) {
      log.error("Failed to write request log {}: {}", c.requestId, e.toString());
    }
  }

  private static String attemptsJson(RequestContext c) {
    ArrayNode arr = Json.MAPPER.createArrayNode();
    for (Attempt a : c.attempts) {
      ObjectNode o = arr.addObject();
      o.put("provider", a.provider());
      o.put("model", a.model());
      o.put("status", a.status());
      if (a.error() == null) {
        o.putNull("error");
      } else {
        o.put("error", a.error());
      }
      o.put("latency_ms", a.latencyMs());
    }
    return arr.toString();
  }
}
