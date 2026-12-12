package com.prism.gateway.common;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

public final class Hashing {
  private Hashing() {}

  public static String sha256(String value) {
    try {
      MessageDigest md = MessageDigest.getInstance("SHA-256");
      return HexFormat.of().formatHex(md.digest(value.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  /** Constant-time comparison for secrets. */
  public static boolean secureEquals(String a, String b) {
    if (a == null || b == null) {
      return false;
    }
    return MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
  }

  /**
   * Display-safe hint for a key: "prism-sk-search-1a2b3c" -> "prism-sk-search…2b3c". Never enough to
   * reconstruct the key.
   */
  public static String keyHint(String rawKey) {
    if (rawKey == null || rawKey.isBlank()) {
      return null;
    }
    String k = rawKey.trim();
    if (k.length() <= 8) {
      return "…" + k.substring(Math.max(0, k.length() - 2));
    }
    int dash = k.lastIndexOf('-');
    String prefix = dash > 0 ? k.substring(0, dash) : k.substring(0, Math.min(8, k.length() - 4));
    if (prefix.length() > 40) {
      prefix = prefix.substring(0, 40);
    }
    return prefix + "…" + k.substring(k.length() - 4);
  }
}
