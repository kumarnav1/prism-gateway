package com.prism.gateway.provider;

import tools.jackson.databind.JsonNode;

public record UpstreamResponse(JsonNode body, long latencyMs) {}
