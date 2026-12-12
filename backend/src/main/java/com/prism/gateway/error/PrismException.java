package com.prism.gateway.error;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Every client-visible failure. Carries the HTTP status, the OpenAI-style error type, and the
 * request-log status used when it happens on the data plane.
 */
public class PrismException extends RuntimeException {
  private final int httpStatus;
  private final String type;
  private final String logStatus;
  private final Map<String, String> headers = new LinkedHashMap<>();

  public PrismException(int httpStatus, String type, String logStatus, String message) {
    super(message);
    this.httpStatus = httpStatus;
    this.type = type;
    this.logStatus = logStatus;
  }

  public PrismException header(String name, String value) {
    headers.put(name, value);
    return this;
  }

  public int httpStatus() { return httpStatus; }
  public String type() { return type; }
  public String logStatus() { return logStatus; }
  public Map<String, String> headers() { return headers; }

  // ---- factories (one per documented error case) ----
  public static PrismException auth(String msg) {
    return new PrismException(401, "authentication_error", "rejected_auth", msg);
  }
  public static PrismException adminAuth() {
    return new PrismException(401, "admin_auth_error", null, "Missing or invalid X-Admin-Token");
  }
  public static PrismException invalid(String msg) {
    return new PrismException(400, "invalid_request_error", "rejected_validation", msg);
  }
  public static PrismException notFound(String msg) {
    return new PrismException(404, "not_found_error", "rejected_not_found", msg);
  }
  public static PrismException notAllowed(String msg) {
    return new PrismException(403, "model_not_allowed", "rejected_allowlist", msg);
  }
  public static PrismException rateLimited(String msg, long retryAfterSeconds) {
    return new PrismException(429, "rate_limit_exceeded", "rejected_rate_limit", msg)
        .header("Retry-After", Long.toString(retryAfterSeconds));
  }
  public static PrismException budget(String msg) {
    return new PrismException(402, "budget_exceeded", "rejected_budget", msg);
  }
  public static PrismException upstream(String msg) {
    return new PrismException(502, "upstream_error", "upstream_error", msg);
  }
  public static PrismException upstreamTimeout(String msg) {
    return new PrismException(504, "upstream_timeout", "upstream_error", msg);
  }
  public static PrismException conflict(String msg) {
    return new PrismException(409, "conflict", null, msg);
  }
  public static PrismException adminNotFound(String msg) {
    return new PrismException(404, "not_found_error", null, msg);
  }
  public static PrismException badRequest(String msg) {
    return new PrismException(400, "invalid_request_error", null, msg);
  }
}
