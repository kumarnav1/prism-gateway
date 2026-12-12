package com.prism.gateway.limits;

public record RateDecision(boolean allowed, int limit, int remaining, long retryAfterSeconds) {}
