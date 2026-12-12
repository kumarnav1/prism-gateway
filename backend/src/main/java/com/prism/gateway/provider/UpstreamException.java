package com.prism.gateway.provider;

/** A failed upstream attempt, classified so the retry policy can decide: retry, fail over, or stop. */
public class UpstreamException extends Exception {
  public enum Kind { TIMEOUT, CONNECT, IO, HTTP, MALFORMED }

  private final Kind kind;
  private final int status;
  private final long latencyMs;

  public UpstreamException(Kind kind, int status, String message, long latencyMs) {
    super(message);
    this.kind = kind;
    this.status = status;
    this.latencyMs = latencyMs;
  }

  public Kind kind() { return kind; }
  public int status() { return status; }
  public long latencyMs() { return latencyMs; }
}
