package com.prism.gateway.logstore;

import com.prism.gateway.common.Json;
import com.prism.gateway.logstore.Views.CacheEntryView;
import com.prism.gateway.logstore.Views.CacheKeyStats;
import com.prism.gateway.logstore.Views.CacheOverall;
import com.prism.gateway.logstore.Views.CacheStats;
import com.prism.gateway.logstore.Views.LogEntry;
import com.prism.gateway.logstore.Views.LogPage;
import com.prism.gateway.logstore.Views.Overview;
import com.prism.gateway.logstore.Views.ProviderStats;
import com.prism.gateway.logstore.Views.SeriesPoint;
import com.prism.gateway.logstore.Views.UsageSummary;
import com.prism.gateway.keys.VirtualKey;
import com.prism.gateway.metering.UsageRepository;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Read-side queries for logs, usage, overview, cache stats and provider stats (all from request_logs). */
@Repository
public class LogQueryRepository {
  static final String SERVED = "status IN ('ok','cache_hit')";
  static final String REJECTED = "status LIKE 'rejected\\_%'";
  static final String ERRORS = "status IN ('upstream_error','stream_error','client_disconnected','internal_error')";

  private final JdbcTemplate jdbc;
  private final UsageRepository usage;

  public LogQueryRepository(JdbcTemplate jdbc, UsageRepository usage) {
    this.jdbc = jdbc;
    this.usage = usage;
  }

  // ------------------------------------------------------------------ logs

  public LogPage logs(UUID keyId, String status, Instant before, int limit) {
    int lim = Math.max(1, Math.min(limit, 200));
    StringBuilder sql = new StringBuilder(
        "SELECT l.*, k.team FROM request_logs l LEFT JOIN virtual_keys k ON k.id = l.key_id WHERE 1=1");
    List<Object> args = new ArrayList<>();
    if (keyId != null) {
      sql.append(" AND l.key_id = ?");
      args.add(keyId);
    }
    if (status != null && !status.isBlank()) {
      sql.append(" AND l.status = ?");
      args.add(status);
    }
    if (before != null) {
      sql.append(" AND l.created_at < ?");
      args.add(Timestamp.from(before));
    }
    sql.append(" ORDER BY l.created_at DESC LIMIT ?");
    args.add(lim);
    List<LogEntry> items = jdbc.query(sql.toString(), (rs, i) -> logEntry(rs), args.toArray());
    Instant next = items.size() == lim ? items.get(items.size() - 1).createdAt() : null;
    return new LogPage(items, next);
  }

  private static LogEntry logEntry(ResultSet rs) throws SQLException {
    String rr = rs.getString("route_reason");
    String at = rs.getString("attempts");
    float sim = rs.getFloat("cache_similarity");
    Double similarity = rs.wasNull() ? null : Math.round(sim * 10000) / 10000.0;
    int up = rs.getInt("upstream_latency_ms");
    Integer upstream = rs.wasNull() ? null : up;
    return new LogEntry((UUID) rs.getObject("request_id"), rs.getTimestamp("created_at").toInstant(),
        rs.getString("team"), rs.getString("key_hint"), rs.getString("requested_model"), rs.getString("route_tier"),
        rr == null ? null : Json.read(rr), rs.getString("resolved_provider"), rs.getString("resolved_model"),
        rs.getString("status"), rs.getInt("http_status"), rs.getString("error_type"), rs.getBoolean("stream"),
        rs.getInt("prompt_tokens"), rs.getInt("completion_tokens"), rs.getInt("tokens_saved"),
        rs.getBigDecimal("cost_usd").stripTrailingZeros(), rs.getString("cache"), similarity,
        rs.getString("cache_bypass_reason"), rs.getBoolean("fallback"), rs.getInt("retries"),
        rs.getBoolean("escalated"), rs.getBoolean("usage_estimated"), at == null ? null : Json.read(at),
        rs.getInt("latency_ms"), upstream, rs.getString("prompt_preview"));
  }

  // ------------------------------------------------------------------ usage

  public UsageSummary usage(VirtualKey k, Window w) {
    return jdbc.queryForObject(
        "SELECT count(*) FILTER (WHERE " + SERVED + ") AS requests,"
            + " count(*) FILTER (WHERE status = 'cache_hit') AS cache_hits,"
            + " count(*) FILTER (WHERE " + REJECTED + ") AS rejected,"
            + " count(*) FILTER (WHERE " + ERRORS + ") AS errors,"
            + " COALESCE(sum(prompt_tokens),0) AS pt, COALESCE(sum(completion_tokens),0) AS ct,"
            + " COALESCE(sum(tokens_saved),0) AS saved, COALESCE(sum(cost_usd),0) AS cost"
            + " FROM request_logs WHERE key_id = ? AND created_at >= ? AND created_at < ?",
        (rs, i) -> {
          long requests = rs.getLong("requests");
          long hits = rs.getLong("cache_hits");
          return new UsageSummary(k.id(), k.team(), k.keyHint(), w.from(), w.to(), requests, hits,
              rs.getLong("rejected"), rs.getLong("errors"), rs.getLong("pt"), rs.getLong("ct"), rs.getLong("saved"),
              rs.getBigDecimal("cost").stripTrailingZeros(), ratio(hits, requests),
              k.monthlyBudgetUsd().stripTrailingZeros(), usage.monthSpend(k.id()).stripTrailingZeros());
        },
        k.id(), Timestamp.from(w.from()), Timestamp.from(w.to()));
  }

  // ------------------------------------------------------------------ overview

  public Overview overview(Window w) {
    boolean hourly = Duration.between(w.from(), w.to()).toHours() <= 48;
    String bucket = hourly ? "hour" : "day";
    Object[] args = {Timestamp.from(w.from()), Timestamp.from(w.to())};
    Overview base = jdbc.queryForObject(
        "SELECT count(*) FILTER (WHERE " + SERVED + ") AS requests,"
            + " COALESCE(sum(cost_usd),0) AS cost,"
            + " count(*) FILTER (WHERE status = 'cache_hit') AS hits,"
            + " count(*) FILTER (WHERE fallback) AS fallbacks,"
            + " count(*) FILTER (WHERE " + REJECTED + ") AS rejected,"
            + " count(*) FILTER (WHERE " + ERRORS + ") AS errors,"
            + " COALESCE(avg(latency_ms) FILTER (WHERE " + SERVED + "),0) AS avg_lat,"
            + " COALESCE(percentile_cont(0.95) WITHIN GROUP (ORDER BY latency_ms) FILTER (WHERE " + SERVED + "),0) AS p95,"
            + " COALESCE(avg(GREATEST(latency_ms - upstream_latency_ms, 0)) FILTER (WHERE upstream_latency_ms IS NOT NULL AND status = 'ok' AND NOT stream),0) AS overhead"
            + " FROM request_logs WHERE created_at >= ? AND created_at < ?",
        (rs, i) -> {
          long requests = rs.getLong("requests");
          long hits = rs.getLong("hits");
          return new Overview(w.from(), w.to(), bucket, requests, rs.getBigDecimal("cost").stripTrailingZeros(), hits,
              ratio(hits, requests), rs.getLong("fallbacks"), rs.getLong("rejected"), rs.getLong("errors"),
              Math.round(rs.getDouble("avg_lat")), Math.round(rs.getDouble("p95")), Math.round(rs.getDouble("overhead")),
              List.of());
        }, args);
    List<SeriesPoint> series = jdbc.query(
        "SELECT date_trunc('" + bucket + "', created_at AT TIME ZONE 'UTC') AS b,"
            + " count(*) FILTER (WHERE " + SERVED + ") AS requests, COALESCE(sum(cost_usd),0) AS cost,"
            + " count(*) FILTER (WHERE status = 'cache_hit') AS hits, count(*) FILTER (WHERE " + REJECTED + ") AS rejected"
            + " FROM request_logs WHERE created_at >= ? AND created_at < ? GROUP BY b ORDER BY b",
        (rs, i) -> new SeriesPoint(rs.getTimestamp("b").toLocalDateTime().toInstant(java.time.ZoneOffset.UTC),
            rs.getLong("requests"), rs.getBigDecimal("cost").stripTrailingZeros(), rs.getLong("hits"),
            rs.getLong("rejected")),
        args);
    return new Overview(base.from(), base.to(), bucket, base.requests(), base.costUsd(), base.cacheHits(),
        base.cacheHitRate(), base.fallbacks(), base.rejected(), base.errors(), base.avgLatencyMs(),
        base.p95LatencyMs(), base.avgOverheadMs(), series);
  }

  // ------------------------------------------------------------------ cache stats

  public CacheStats cacheStats(List<VirtualKey> keys) {
    Map<UUID, long[]> lookups = new HashMap<>();
    jdbc.query("SELECT key_id, count(*) FILTER (WHERE status='cache_hit') AS hits,"
            + " count(*) FILTER (WHERE cache_lookup AND " + SERVED + ") AS lookups, COALESCE(sum(tokens_saved),0) AS saved"
            + " FROM request_logs WHERE key_id IS NOT NULL GROUP BY key_id",
        rs -> {
          lookups.put((UUID) rs.getObject("key_id"), new long[] {rs.getLong("hits"), rs.getLong("lookups"), rs.getLong("saved")});
        });
    Map<UUID, Long> entries = new HashMap<>();
    jdbc.query("SELECT key_id, count(*) AS n FROM cache_entries WHERE expires_at > now() GROUP BY key_id",
        rs -> {
          entries.put((UUID) rs.getObject("key_id"), rs.getLong("n"));
        });
    List<CacheKeyStats> perKey = new ArrayList<>();
    long th = 0, tl = 0, te = 0, ts = 0;
    for (VirtualKey k : keys) {
      long[] v = lookups.getOrDefault(k.id(), new long[3]);
      long e = entries.getOrDefault(k.id(), 0L);
      perKey.add(new CacheKeyStats(k.id(), k.team(), k.keyHint(), k.cacheEnabled(),
          k.cacheThreshold() == null ? null : k.cacheThreshold().stripTrailingZeros(), v[0], v[1], ratio(v[0], v[1]), e, v[2]));
      th += v[0];
      tl += v[1];
      te += e;
      ts += v[2];
    }
    List<UUID> ids = keys.stream().map(VirtualKey::id).toList();
    List<CacheEntryView> top = ids.isEmpty() ? List.of() : jdbc.query(
        "SELECT c.id, k.team, c.model, c.prompt_text, c.hit_count, c.created_at, c.last_hit_at, c.expires_at"
            + " FROM cache_entries c JOIN virtual_keys k ON k.id = c.key_id WHERE c.expires_at > now()"
            + (ids.size() == 1 ? " AND c.key_id = ?" : "")
            + " ORDER BY c.hit_count DESC, c.created_at DESC LIMIT 20",
        (rs, i) -> new CacheEntryView((UUID) rs.getObject("id"), rs.getString("team"), rs.getString("model"),
            rs.getString("prompt_text"), rs.getInt("hit_count"), rs.getTimestamp("created_at").toInstant(),
            rs.getTimestamp("last_hit_at") == null ? null : rs.getTimestamp("last_hit_at").toInstant(),
            rs.getTimestamp("expires_at").toInstant()),
        ids.size() == 1 ? new Object[] {ids.get(0)} : new Object[0]);
    return new CacheStats(new CacheOverall(th, tl, ratio(th, tl), te, ts), perKey, top);
  }

  // ------------------------------------------------------------------ provider stats

  public Map<String, ProviderStats> providerStats(int windowSeconds) {
    Map<String, ProviderStats> out = new HashMap<>();
    jdbc.query("SELECT a->>'provider' AS provider, count(*) AS attempts,"
            + " count(*) FILTER (WHERE (a->>'status')::int = 200) AS ok,"
            + " COALESCE(avg((a->>'latency_ms')::int),0) AS lat"
            + " FROM request_logs l, jsonb_array_elements(l.attempts) a"
            + " WHERE l.attempts IS NOT NULL AND l.created_at > now() - make_interval(secs => ?) GROUP BY 1",
        rs -> {
          long attempts = rs.getLong("attempts");
          long ok = rs.getLong("ok");
          out.put(rs.getString("provider"), new ProviderStats(windowSeconds, attempts, ok, attempts - ok,
              ratio(ok, attempts), Math.round(rs.getDouble("lat"))));
        }, windowSeconds);
    return out;
  }

  static double ratio(long a, long b) {
    return b == 0 ? 0.0 : Math.round((double) a / b * 10000) / 10000.0;
  }
}
