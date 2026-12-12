package com.prism.gateway.cache;

/** Exposes the time-sensitivity rule for the calibration CLI. */
public final class CacheabilityPolicyProbe {
  private CacheabilityPolicyProbe() {}

  public static String timeSensitive(String prompt) {
    return prompt != null && CacheabilityPolicy.TIME_SENSITIVE.matcher(prompt).find() ? "time_sensitive (not cached)" : "cacheable";
  }
}
