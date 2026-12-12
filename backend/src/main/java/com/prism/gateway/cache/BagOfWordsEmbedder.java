package com.prism.gateway.cache;

import java.util.Set;

/**
 * Documented fallback (no ML model): hashed bag-of-words + bigrams with light stemming and stopword
 * removal, projected into 384 dims and L2-normalized. Weaker than a real embedding model.
 */
public class BagOfWordsEmbedder implements Embedder {
  private static final Set<String> STOP = Set.of("a", "an", "the", "is", "are", "was", "were", "be", "to", "of",
      "and", "or", "in", "on", "for", "with", "my", "i", "me", "do", "does", "how", "what", "can", "you", "it",
      "this", "that", "please", "if", "at", "by", "from", "as", "your", "we", "our");

  @Override
  public float[] embed(String text) {
    float[] v = new float[DIMENSION];
    String[] words = PromptNormalizer.normalize(text).split(" ");
    String prev = null;
    for (String w : words) {
      if (w.isBlank() || STOP.contains(w)) {
        continue;
      }
      String s = stem(w);
      add(v, s, 1.0f);
      if (prev != null) {
        add(v, prev + "_" + s, 0.5f);
      }
      prev = s;
    }
    return Embedder.normalize(v);
  }

  private static void add(float[] v, String token, float weight) {
    int h = token.hashCode();
    int idx = Math.floorMod(h, DIMENSION);
    v[idx] += ((h >>> 16) & 1) == 0 ? weight : -weight;
  }

  static String stem(String w) {
    for (String suf : new String[] {"ing", "ed", "es", "s"}) {
      if (w.length() > suf.length() + 2 && w.endsWith(suf)) {
        return w.substring(0, w.length() - suf.length());
      }
    }
    return w;
  }

  @Override
  public String id() {
    return "bow-hash-384";
  }
}
