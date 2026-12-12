package com.prism.gateway.cache;

import java.text.Normalizer;
import java.util.Locale;

public final class PromptNormalizer {
  private PromptNormalizer() {}

  /** Lowercase, Unicode NFKC, punctuation -> space, collapsed whitespace. Digits are kept. */
  public static String normalize(String text) {
    if (text == null) {
      return "";
    }
    String s = Normalizer.normalize(text, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
    s = s.replaceAll("[^\\p{L}\\p{N}]+", " ");
    return s.trim().replaceAll("\\s+", " ");
  }
}
