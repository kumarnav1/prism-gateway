package com.prism.gateway.config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * Fail-fast checks for a public deployment. Production = running on Render (Render sets RENDER=true) or
 * PRISM_PRODUCTION=true. In production the gateway refuses to start when:
 * <ul>
 *   <li>ADMIN_TOKEN is missing, the public development default, or shorter than 24 characters
 *       (the repository is public, so the default would hand out admin access);</li>
 *   <li>CORS_ORIGINS is missing or lists only localhost (the hosted console would be blocked);</li>
 *   <li>DATABASE_URL is missing.</li>
 * </ul>
 */
public final class ProductionGuard {
  public static final String DEV_ADMIN_TOKEN = "prism-admin-dev-token";
  static final int MIN_TOKEN_LENGTH = 24;

  private ProductionGuard() {}

  public static boolean isProduction(Map<String, String> env) {
    return env.get("RENDER") != null || "true".equalsIgnoreCase(env.get("PRISM_PRODUCTION"));
  }

  /** Returns human-readable problems; empty = safe to start. Non-production environments always pass. */
  public static List<String> problems(Map<String, String> env) {
    List<String> out = new ArrayList<>();
    if (!isProduction(env)) {
      return out;
    }
    String token = env.get("ADMIN_TOKEN");
    if (token == null || token.isBlank()) {
      out.add("ADMIN_TOKEN is not set. Set a long random value (Render: generateValue).");
    } else if (token.trim().equals(DEV_ADMIN_TOKEN)) {
      out.add("ADMIN_TOKEN is the public development default. Set a long random value.");
    } else if (token.trim().length() < MIN_TOKEN_LENGTH) {
      out.add("ADMIN_TOKEN is shorter than " + MIN_TOKEN_LENGTH + " characters.");
    }
    String cors = env.get("CORS_ORIGINS");
    if (cors == null || cors.isBlank()) {
      out.add("CORS_ORIGINS is not set. Set it to the console URL, e.g. https://<site>.netlify.app");
    } else if (Arrays.stream(cors.split(",")).map(String::trim).filter(o -> !o.isEmpty())
        .allMatch(o -> o.contains("localhost") || o.contains("127.0.0.1"))) {
      out.add("CORS_ORIGINS only lists localhost; the hosted console would be blocked.");
    }
    String db = env.get("DATABASE_URL");
    if (db == null || db.isBlank()) {
      out.add("DATABASE_URL is not set. Use the Neon connection string.");
    }
    return out;
  }
}
