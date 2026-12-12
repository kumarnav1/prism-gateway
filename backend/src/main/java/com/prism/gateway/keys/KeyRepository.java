package com.prism.gateway.keys;

import java.math.BigDecimal;
import java.sql.Array;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

@Repository
public class KeyRepository {
  private static final String COLS =
      "id, team, key_hint, status, description, monthly_budget_usd, rpm_limit, tpm_limit, model_allowlist, "
          + "cache_enabled, cache_threshold, cache_ttl_seconds, created_at, rotated_at";

  private final JdbcTemplate jdbc;

  public KeyRepository(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  static final RowMapper<VirtualKey> MAPPER = (rs, i) -> map(rs);

  static VirtualKey map(ResultSet rs) throws SQLException {
    Array arr = rs.getArray("model_allowlist");
    List<String> allow = arr == null ? List.of() : Arrays.asList((String[]) arr.getArray());
    Timestamp rotated = rs.getTimestamp("rotated_at");
    int tpm = rs.getInt("tpm_limit");
    Integer tpmLimit = rs.wasNull() ? null : tpm;
    return new VirtualKey(
        (UUID) rs.getObject("id"),
        rs.getString("team"),
        rs.getString("key_hint"),
        rs.getString("status"),
        rs.getString("description"),
        rs.getBigDecimal("monthly_budget_usd"),
        rs.getInt("rpm_limit"),
        tpmLimit,
        List.copyOf(allow),
        rs.getBoolean("cache_enabled"),
        rs.getBigDecimal("cache_threshold"),
        rs.getInt("cache_ttl_seconds"),
        rs.getTimestamp("created_at").toInstant(),
        rotated == null ? null : rotated.toInstant());
  }

  public Optional<VirtualKey> findByHash(String hash) {
    return jdbc.query("SELECT " + COLS + " FROM virtual_keys WHERE key_hash = ?", MAPPER, hash).stream().findFirst();
  }

  public Optional<VirtualKey> findById(UUID id) {
    return jdbc.query("SELECT " + COLS + " FROM virtual_keys WHERE id = ?", MAPPER, id).stream().findFirst();
  }

  public Optional<VirtualKey> findByTeam(String team) {
    return jdbc.query("SELECT " + COLS + " FROM virtual_keys WHERE team = ?", MAPPER, team).stream().findFirst();
  }

  public List<VirtualKey> findAll() {
    return jdbc.query("SELECT " + COLS + " FROM virtual_keys ORDER BY created_at, team", MAPPER);
  }

  /** Insert; returns false if the team already exists (used for idempotent seeding). */
  public boolean insertIfAbsent(String team, String keyHash, String keyHint, String description,
      BigDecimal budget, int rpm, Integer tpm, List<String> allowlist, boolean cacheEnabled,
      BigDecimal threshold, int ttlSeconds) {
    int n = jdbc.update(con -> {
      PreparedStatement ps = con.prepareStatement(
          "INSERT INTO virtual_keys (team, key_hash, key_hint, description, monthly_budget_usd, rpm_limit, tpm_limit,"
              + " model_allowlist, cache_enabled, cache_threshold, cache_ttl_seconds)"
              + " VALUES (?,?,?,?,?,?,?,?,?,?,?) ON CONFLICT (team) DO NOTHING");
      ps.setString(1, team);
      ps.setString(2, keyHash);
      ps.setString(3, keyHint);
      ps.setString(4, description);
      ps.setBigDecimal(5, budget);
      ps.setInt(6, rpm);
      if (tpm == null) {
        ps.setNull(7, java.sql.Types.INTEGER);
      } else {
        ps.setInt(7, tpm);
      }
      ps.setArray(8, con.createArrayOf("text", allowlist.toArray()));
      ps.setBoolean(9, cacheEnabled);
      ps.setBigDecimal(10, threshold);
      ps.setInt(11, ttlSeconds);
      return ps;
    });
    return n == 1;
  }

  public void update(UUID id, String description, BigDecimal budget, int rpm, List<String> allowlist,
      boolean cacheEnabled, BigDecimal threshold, int ttlSeconds) {
    jdbc.update(con -> {
      PreparedStatement ps = con.prepareStatement(
          "UPDATE virtual_keys SET description=?, monthly_budget_usd=?, rpm_limit=?, model_allowlist=?,"
              + " cache_enabled=?, cache_threshold=?, cache_ttl_seconds=?, updated_at=now() WHERE id=?");
      ps.setString(1, description);
      ps.setBigDecimal(2, budget);
      ps.setInt(3, rpm);
      ps.setArray(4, con.createArrayOf("text", allowlist.toArray()));
      ps.setBoolean(5, cacheEnabled);
      ps.setBigDecimal(6, threshold);
      ps.setInt(7, ttlSeconds);
      ps.setObject(8, id);
      return ps;
    });
  }

  public void rotate(UUID id, String newHash, String newHint) {
    jdbc.update("UPDATE virtual_keys SET key_hash=?, key_hint=?, rotated_at=now(), updated_at=now() WHERE id=?",
        newHash, newHint, id);
  }

  public void setStatus(UUID id, String status) {
    jdbc.update("UPDATE virtual_keys SET status=?, updated_at=now() WHERE id=?", status, id);
  }
}
