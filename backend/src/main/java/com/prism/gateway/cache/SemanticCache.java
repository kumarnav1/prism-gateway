package com.prism.gateway.cache;

import com.prism.gateway.common.Hashing;
import com.prism.gateway.common.Json;
import com.prism.gateway.config.PrismProperties;
import java.sql.PreparedStatement;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * Per-tenant semantic response cache in Postgres + pgvector.
 *
 * <p>Bucket = (key_id, requested model, context_hash). A lookup hits when (1) the normalized prompt
 * matches exactly, or (2) the nearest neighbour's cosine similarity >= the key's threshold AND its guard
 * tokens are identical. Entries expire after the key's TTL; each key keeps at most N entries.
 */
@Component
public class SemanticCache {
  private static final Logger log = LoggerFactory.getLogger(SemanticCache.class);

  private final JdbcTemplate jdbc;
  private final int maxEntriesPerKey;

  public SemanticCache(JdbcTemplate jdbc, PrismProperties props) {
    this.jdbc = jdbc;
    this.maxEntriesPerKey = props.cache().maxEntriesPerKey();
  }

  /** Everything needed to look up or store one prompt. */
  public record CacheQuery(UUID keyId, String model, String contextHash, String promptText, String normHash,
      Set<String> guardTokens, float[] vector, String embedderId) {

    public static CacheQuery of(UUID keyId, String model, String contextHash, String promptText,
        float[] vector, String embedderId) {
      String norm = PromptNormalizer.normalize(promptText);
      return new CacheQuery(keyId, model, contextHash, promptText, Hashing.sha256(norm),
          GuardTokens.extract(promptText), vector, embedderId);
    }
  }

  public Optional<CacheHit> lookup(CacheQuery q, double threshold) {
    // 1) exact (normalized) match: no vector search needed
    List<CacheHit> exact = jdbc.query(
        "SELECT id, response, origin_provider, origin_model, prompt_tokens, completion_tokens FROM cache_entries"
            + " WHERE key_id=? AND model=? AND context_hash=? AND prompt_norm_hash=? AND embedder=? AND expires_at > now()",
        (rs, i) -> new CacheHit((UUID) rs.getObject(1), Json.read(rs.getString(2)), rs.getString(3), rs.getString(4),
            1.0, rs.getInt(5), rs.getInt(6)),
        q.keyId(), q.model(), q.contextHash(), q.normHash(), q.embedderId());
    if (!exact.isEmpty()) {
      return Optional.of(markHit(exact.get(0)));
    }
    // 2) semantic: nearest neighbour by cosine distance among entries in the tenant's bucket whose guard
    //    tokens are IDENTICAL (filtered in SQL, so near-duplicates with other ids/numbers can't crowd it out)
    String vec = toPgVector(q.vector());
    String[] guards = q.guardTokens().toArray(String[]::new); // TreeSet -> sorted, same order as stored
    List<CacheHit> nearest = jdbc.query(con -> {
      PreparedStatement ps = con.prepareStatement(
          "SELECT id, response, origin_provider, origin_model, prompt_tokens, completion_tokens,"
              + " 1 - (embedding <=> ?::vector) AS sim FROM cache_entries"
              + " WHERE key_id=? AND model=? AND context_hash=? AND embedder=? AND guard_tokens = ? AND expires_at > now()"
              + " ORDER BY embedding <=> ?::vector LIMIT 1");
      ps.setString(1, vec);
      ps.setObject(2, q.keyId());
      ps.setString(3, q.model());
      ps.setString(4, q.contextHash());
      ps.setString(5, q.embedderId());
      ps.setArray(6, con.createArrayOf("text", guards));
      ps.setString(7, vec);
      return ps;
    }, (rs, i) -> new CacheHit((UUID) rs.getObject(1), Json.read(rs.getString(2)), rs.getString(3), rs.getString(4),
        rs.getDouble(7), rs.getInt(5), rs.getInt(6)));
    if (!nearest.isEmpty() && nearest.get(0).similarity() + 1e-9 >= threshold) {
      return Optional.of(markHit(nearest.get(0)));
    }
    return Optional.empty();
  }

  private CacheHit markHit(CacheHit hit) {
    jdbc.update("UPDATE cache_entries SET hit_count = hit_count + 1, last_hit_at = now() WHERE id = ?", hit.entryId());
    return hit;
  }

  public void store(CacheQuery q, JsonNode response, String originProvider, String originModel,
      int promptTokens, int completionTokens, int ttlSeconds) {
    try {
      jdbc.update(con -> {
        PreparedStatement ps = con.prepareStatement(
            "INSERT INTO cache_entries (key_id, model, context_hash, prompt_text, prompt_norm_hash, guard_tokens, embedding,"
                + " embedder, response, origin_provider, origin_model, prompt_tokens, completion_tokens, expires_at)"
                + " VALUES (?,?,?,?,?,?,?::vector,?,?::jsonb,?,?,?,?,?)"
                + " ON CONFLICT (key_id, model, context_hash, prompt_norm_hash) DO UPDATE SET"
                + " prompt_text=EXCLUDED.prompt_text, guard_tokens=EXCLUDED.guard_tokens, embedding=EXCLUDED.embedding,"
                + " embedder=EXCLUDED.embedder, response=EXCLUDED.response, origin_provider=EXCLUDED.origin_provider,"
                + " origin_model=EXCLUDED.origin_model, prompt_tokens=EXCLUDED.prompt_tokens,"
                + " completion_tokens=EXCLUDED.completion_tokens, created_at=now(), expires_at=EXCLUDED.expires_at");
        ps.setObject(1, q.keyId());
        ps.setString(2, q.model());
        ps.setString(3, q.contextHash());
        ps.setString(4, q.promptText());
        ps.setString(5, q.normHash());
        ps.setArray(6, con.createArrayOf("text", q.guardTokens().toArray()));
        ps.setString(7, toPgVector(q.vector()));
        ps.setString(8, q.embedderId());
        ps.setString(9, Json.write(response));
        ps.setString(10, originProvider);
        ps.setString(11, originModel);
        ps.setInt(12, promptTokens);
        ps.setInt(13, completionTokens);
        ps.setTimestamp(14, Timestamp.from(Instant.now().plusSeconds(ttlSeconds)));
        return ps;
      });
      // eviction: keep the most recently used N entries per key
      jdbc.update("DELETE FROM cache_entries WHERE id IN (SELECT id FROM cache_entries WHERE key_id = ?"
          + " ORDER BY COALESCE(last_hit_at, created_at) DESC OFFSET ?)", q.keyId(), maxEntriesPerKey);
    } catch (RuntimeException e) {
      // A cache write failure must never fail the request.
      log.warn("Cache store failed: {}", e.toString());
    }
  }

  @Scheduled(fixedDelayString = "${prism.cache.cleanup-interval-ms:600000}", initialDelay = 60_000)
  public void purgeExpired() {
    int n = jdbc.update("DELETE FROM cache_entries WHERE expires_at <= now()");
    if (n > 0) {
      log.info("Purged {} expired cache entries", n);
    }
  }

  public int flush(UUID keyId) {
    return keyId == null ? jdbc.update("DELETE FROM cache_entries") : jdbc.update("DELETE FROM cache_entries WHERE key_id = ?", keyId);
  }

  static String toPgVector(float[] v) {
    StringBuilder sb = new StringBuilder(v.length * 10).append('[');
    for (int i = 0; i < v.length; i++) {
      if (i > 0) {
        sb.append(',');
      }
      sb.append(v[i]);
    }
    return sb.append(']').toString();
  }
}
