package com.prism.gateway.registry;

import java.math.BigDecimal;

public record ModelInfo(String name, String provider, String upstreamModel, BigDecimal inputPer1m, BigDecimal outputPer1m) {}
