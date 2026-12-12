package com.prism.gateway.cache;

/** Text -> L2-normalized vector. Shared by the semantic cache and the auto router. */
public interface Embedder {
  int DIMENSION = 384;

  float[] embed(String text);

  /** Stable identifier stored with cache entries; entries from a different embedder are ignored. */
  String id();

  static float cosine(float[] a, float[] b) {
    double dot = 0;
    for (int i = 0; i < a.length; i++) {
      dot += a[i] * b[i];
    }
    return (float) dot; // inputs are L2-normalized
  }

  static float[] normalize(float[] v) {
    double norm = 0;
    for (float x : v) {
      norm += x * x;
    }
    norm = Math.sqrt(norm);
    if (norm == 0) {
      return v;
    }
    float[] out = new float[v.length];
    for (int i = 0; i < v.length; i++) {
      out[i] = (float) (v[i] / norm);
    }
    return out;
  }
}
