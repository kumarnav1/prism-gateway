package com.prism.gateway.routerai;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Engineered difficulty signals. They look at WHAT the prompt asks for (task verbs, reasoning demands,
 * domain depth), not how long it is, so long-but-trivial lookups stay cheap and short-but-hard proofs go
 * to the strong tier. Positive weight = harder, negative = simpler.
 */
public final class SignalScorer {

  record Cue(String name, double weight, Pattern pattern) {}

  record Result(double raw, List<String> signals) {}

  private static Cue cue(String name, double weight, String regex) {
    return new Cue(name, weight, Pattern.compile(regex, Pattern.CASE_INSENSITIVE));
  }

  private static final List<Cue> CUES = List.of(
      // ---- harder: reasoning / design / analysis demands ----
      cue("proof_request", 3.0, "\\b(prove|disprove|proof|derive|derivation|formally show)\\b"),
      cue("design_task", 2.5, "\\b(design|architect)\\b[^.?!]{0,60}\\b(schema|system|architecture|api|database|service|protocol|pipeline|platform)\\b"),
      cue("planning", 2.0, "\\b(migration plan|rollout plan|roll ?back|zero[- ]downtime|step[- ]by[- ]step plan|strategy for|incident response plan)\\b"),
      cue("algorithmic", 2.0, "\\b(algorithm|time complexity|space complexity|big[- ]o|dynamic programming|better than o\\(|o\\(n[^)]*\\))"),
      cue("tradeoff_analysis", 1.5, "\\btrade[- ]?offs?\\b|\\bpros and cons\\b"),
      cue("causal_why", 1.5, "(^|[.?!]\\s*)why\\b|\\bwhy (can|does|do|is|are|would|might|did)\\b"),
      cue("diagnosis", 1.5, "\\b(mechanisms?|root cause|likely causes?|most likely|in order of likelihood|failure modes?|debug|diagnose|troubleshoot)\\b"),
      cue("estimation", 1.5, "\\b(estimate|fermi|back[- ]of[- ]the[- ]envelope)\\b"),
      cue("explicit_reasoning", 1.5, "\\b(show (your )?(reasoning|work)|step[- ]by[- ]step|reason through|explain your reasoning|justify|justification)\\b"),
      cue("comparison", 1.2, "\\b(compare|contrast|versus|vs\\.?)\\b"),
      cue("recommendation", 1.2, "\\b(recommend|which (one|approach|option) should|what would you choose)\\b"),
      cue("code_generation", 1.0, "\\b(write|implement|build|refactor)\\b[^.?!]{0,40}\\b(function|class|program|code|algorithm|parser|service)\\b"),
      cue("explanation", 0.8, "\\bexplain\\b"),
      cue("multi_part", 0.6, "\\b(including|as well as|and (how|why|what))\\b"),
      // ---- simpler: lookup / transform demands ----
      cue("simple_lookup", -1.5, "(^|[.?!:]\\s*)(what|who|when|where|which) (is|are|was|were)\\b"),
      cue("definition", -2.0, "\\bwhat does\\b[^.?!]{0,60}\\bmean\\b|\\b(define|definition of|meaning of)\\b"),
      cue("simple_transform", -2.0, "\\b(capital of|convert|translate|extract|spell|synonym|antonym|timestamp of|what time)\\b"),
      cue("rewrite", -1.8, "\\b(rewrite|rephrase|paraphrase|reword|proofread|polite|politely|fix (the )?(grammar|spelling))\\b"),
      cue("brevity", -1.5, "\\b(one[- ]line|one word|single word|in one sentence|briefly|yes or no|true or false)\\b"),
      cue("arithmetic", -1.5, "\\bis \\d+ (divisible|prime|even|odd)\\b|\\b(what is|calculate) \\d+\\s*[-+*/x]\\s*\\d+"),
      cue("context_lookup", -1.0, "\\b(here is|here are|below is|below are|given the following|from the (text|list|log) above)\\b"),
      cue("short_artifact", -1.0, "\\b(commit message|subject line|title for|tagline|hashtag)\\b"));

  /** Domain-depth terms add up (capped): they indicate expert-level content. */
  private static final Pattern DEPTH = Pattern.compile(
      "\\b(consistency|linearizab\\w*|quorum|partition\\w*|consensus|raft|paxos|cap theorem|isolation level|race condition"
          + "|deadlock|distributed|concurren\\w*|p9[59]|tail latency|throughput|idempoten\\w*|event sourcing|crdt|sharding"
          + "|replication|multi[- ]tenant|proration|irrational|asymptotic|cryptograph\\w*|kernel|garbage collect\\w*)\\b",
      Pattern.CASE_INSENSITIVE);

  private SignalScorer() {}

  /** Quoted passages (emails/texts to rewrite) are context, not instructions; drop long ones. */
  static String stripQuotedContext(String text) {
    return text.replaceAll("'[^']{16,}'", "''").replaceAll("\"[^\"]{16,}\"", "\"\"");
  }

  public static Result score(String prompt) {
    String text = stripQuotedContext(prompt == null ? "" : prompt.trim());
    double raw = 0;
    List<String> signals = new ArrayList<>();
    for (Cue c : CUES) {
      if (c.pattern().matcher(text).find()) {
        raw += c.weight();
        signals.add(c.name() + (c.weight() > 0 ? "(+" : "(") + c.weight() + ")");
      }
    }
    Matcher d = DEPTH.matcher(text.toLowerCase(Locale.ROOT));
    int depth = 0;
    while (d.find() && depth < 3) {
      depth++;
    }
    if (depth > 0) {
      raw += 0.8 * depth;
      signals.add("domain_depth(+" + String.format(Locale.ROOT, "%.1f", 0.8 * depth) + ")");
    }
    return new Result(raw, signals);
  }
}
