package com.prism.gateway.routing;

/** One upstream attempt, recorded in request_logs.attempts. status 0 = no HTTP status (timeout/connect). */
public record Attempt(String provider, String model, int status, String error, long latencyMs) {}
