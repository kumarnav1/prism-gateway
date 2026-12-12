package com.prism.gateway.metering;

import com.prism.gateway.registry.GatewayRegistry;
import com.prism.gateway.registry.ModelInfo;
import java.math.BigDecimal;
import java.math.RoundingMode;
import org.springframework.stereotype.Component;

/**
 * cost = prompt_tokens * input_per_1m / 1e6 + completion_tokens * output_per_1m / 1e6, in BigDecimal
 * (never double), rounded to 10 decimal places. Token counts always come from the provider's usage object.
 */
@Component
public class CostCalculator {
  public static final int SCALE = 10;
  private static final BigDecimal MILLION = BigDecimal.valueOf(1_000_000);

  private final GatewayRegistry registry;

  public CostCalculator(GatewayRegistry registry) {
    this.registry = registry;
  }

  public BigDecimal cost(String model, long promptTokens, long completionTokens) {
    ModelInfo m = registry.model(model)
        .orElseThrow(() -> new IllegalStateException("No price configured for model " + model));
    return compute(m.inputPer1m(), m.outputPer1m(), promptTokens, completionTokens);
  }

  public static BigDecimal compute(BigDecimal inPer1m, BigDecimal outPer1m, long promptTokens, long completionTokens) {
    if (promptTokens < 0 || completionTokens < 0) {
      throw new IllegalArgumentException("token counts must be >= 0");
    }
    BigDecimal in = inPer1m.multiply(BigDecimal.valueOf(promptTokens));
    BigDecimal out = outPer1m.multiply(BigDecimal.valueOf(completionTokens));
    return in.add(out).divide(MILLION, SCALE, RoundingMode.HALF_UP);
  }

  /** Header / API format: fixed 10 decimals, never scientific notation. */
  public static String format(BigDecimal cost) {
    return cost.setScale(SCALE, RoundingMode.HALF_UP).toPlainString();
  }
}
