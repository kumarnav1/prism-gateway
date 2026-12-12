package com.prism.gateway.cache;

import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * "Specific tokens" that must match exactly for a semantic cache hit: numbers, identifiers containing
 * digits (ids, hex salts, p99), long hex-like strings, quoted literals, emails, URLs and code
 * identifiers. Embeddings treat "2+2" and "2+3" (or "order 1234" and "order 5678") as near-identical;
 * this guard prevents serving one answer for the other. It also keeps differently-salted test prompts
 * from colliding.
 */
public final class GuardTokens {
  private static final Pattern QUOTED = Pattern.compile("[\"“”]([^\"“”]{1,200})[\"“”]|(?<![\\p{L}])'([^']{1,200})'(?![\\p{L}])");
  private static final Pattern EMAIL = Pattern.compile("[\\w.+-]+@[\\w-]+\\.[\\w.-]+");
  private static final Pattern URL = Pattern.compile("https?://\\S+");
  private static final Pattern WORD = Pattern.compile("[A-Za-z0-9_][A-Za-z0-9_.\\-]*[A-Za-z0-9_]|[A-Za-z0-9]");
  private static final Pattern HAS_DIGIT = Pattern.compile(".*\\d.*");
  private static final Pattern HEXLIKE = Pattern.compile("[0-9a-f]{6,}");
  private static final Pattern CAMEL = Pattern.compile("[a-z]+[A-Z][A-Za-z0-9]*");

  private GuardTokens() {}

  /**
   * Text used for the embedding: identifier/number tokens are removed because they are matched exactly
   * by the guard, and a shared random id would otherwise inflate the similarity of unrelated prompts.
   */
  public static String stripForEmbedding(String text) {
    if (text == null) {
      return "";
    }
    Matcher w = WORD.matcher(text);
    StringBuilder sb = new StringBuilder();
    while (w.find()) {
      String tok = w.group();
      String lower = tok.toLowerCase(Locale.ROOT);
      boolean id = HAS_DIGIT.matcher(tok).matches() || (HEXLIKE.matcher(lower).matches() && lower.equals(tok));
      w.appendReplacement(sb, id ? "" : Matcher.quoteReplacement(tok));
    }
    w.appendTail(sb);
    String out = sb.toString().replaceAll("\\(\\s*\\)|\\[\\s*]", " ").replaceAll("\\s+", " ").trim();
    return out.isEmpty() ? text : out;
  }

  public static Set<String> extract(String text) {
    Set<String> out = new TreeSet<>();
    if (text == null) {
      return out;
    }
    Matcher q = QUOTED.matcher(text);
    while (q.find()) {
      String lit = q.group(1) != null ? q.group(1) : q.group(2);
      out.add("q:" + PromptNormalizer.normalize(lit));
    }
    Matcher e = EMAIL.matcher(text);
    while (e.find()) {
      out.add("e:" + e.group().toLowerCase(Locale.ROOT));
    }
    Matcher u = URL.matcher(text);
    while (u.find()) {
      out.add("u:" + u.group().toLowerCase(Locale.ROOT));
    }
    Matcher w = WORD.matcher(text);
    while (w.find()) {
      String tok = w.group();
      String lower = tok.toLowerCase(Locale.ROOT);
      if (HAS_DIGIT.matcher(tok).matches()) {
        out.add("n:" + lower.replaceAll("[.\\-]+$", ""));
      } else if (HEXLIKE.matcher(lower).matches() && lower.equals(tok)) {
        out.add("h:" + lower);
      } else if (tok.contains("_") || CAMEL.matcher(tok).matches()) {
        out.add("c:" + tok);
      }
    }
    return out;
  }
}
