package com.prism.gateway.config;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Turns the connection strings hosted Postgres providers hand out into JDBC settings.
 *
 * <p>Neon gives {@code postgresql://user:pass@ep-x.ap-southeast-1.aws.neon.tech/neondb?sslmode=require&channel_binding=require}
 * (sometimes copied with a {@code psql '…'} wrapper). JDBC needs {@code jdbc:postgresql://host/db?…} with the
 * credentials passed separately, and the PostgreSQL JDBC driver spells some libpq parameters differently
 * ({@code channel_binding} → {@code channelBinding}). A {@code jdbc:postgresql://…} URL is used unchanged.
 */
public final class DatabaseUrl {
  /** libpq parameter name → PostgreSQL JDBC driver property name. */
  private static final Map<String, String> LIBPQ_TO_JDBC = Map.of(
      "channel_binding", "channelBinding",
      "application_name", "ApplicationName",
      "connect_timeout", "connectTimeout",
      "sslrootcert", "sslrootcert",
      "sslmode", "sslmode");

  public record JdbcSettings(String url, String username, String password) {}

  private DatabaseUrl() {}

  public static Optional<JdbcSettings> parse(String raw) {
    if (raw == null || raw.isBlank()) {
      return Optional.empty();
    }
    String s = raw.trim();
    if (s.startsWith("psql ")) {
      s = s.substring(5).trim();
    }
    if (s.length() > 1 && (s.startsWith("'") && s.endsWith("'") || s.startsWith("\"") && s.endsWith("\""))) {
      s = s.substring(1, s.length() - 1).trim();
    }
    if (s.startsWith("jdbc:")) {
      return Optional.of(new JdbcSettings(s, null, null));
    }
    if (!(s.startsWith("postgres://") || s.startsWith("postgresql://"))) {
      return Optional.empty();
    }
    URI uri = URI.create(s.replaceFirst("^postgres(ql)?://", "http://"));
    if (uri.getHost() == null) {
      throw new IllegalArgumentException("DATABASE_URL has no host");
    }
    String port = uri.getPort() > 0 ? ":" + uri.getPort() : "";
    String path = uri.getRawPath() == null || uri.getRawPath().isEmpty() ? "/postgres" : uri.getRawPath();
    StringBuilder url = new StringBuilder("jdbc:postgresql://").append(uri.getHost()).append(port).append(path);
    List<String> params = new ArrayList<>();
    if (uri.getRawQuery() != null) {
      for (String p : uri.getRawQuery().split("&")) {
        if (p.isBlank()) {
          continue;
        }
        int eq = p.indexOf('=');
        String key = eq < 0 ? p : p.substring(0, eq);
        String value = eq < 0 ? "" : p.substring(eq + 1);
        params.add(LIBPQ_TO_JDBC.getOrDefault(key, key) + "=" + value);
      }
    }
    if (!params.isEmpty()) {
      url.append('?').append(String.join("&", params));
    }
    String user = null;
    String pass = null;
    if (uri.getRawUserInfo() != null) {
      String[] parts = uri.getRawUserInfo().split(":", 2);
      user = URLDecoder.decode(parts[0], StandardCharsets.UTF_8);
      pass = parts.length > 1 ? URLDecoder.decode(parts[1], StandardCharsets.UTF_8) : null;
    }
    return Optional.of(new JdbcSettings(url.toString(), user, pass));
  }
}
