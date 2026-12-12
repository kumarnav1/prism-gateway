package com.prism.gateway.unit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.prism.gateway.metering.CostCalculator;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class CostCalculatorTest {
  private static final BigDecimal ALPHA_SMALL_IN = new BigDecimal("0.15");
  private static final BigDecimal ALPHA_SMALL_OUT = new BigDecimal("0.60");

  @Test
  void computesFromPerMillionPrices() {
    // 11 prompt + 24 completion tokens on alpha-small = 11*0.15/1e6 + 24*0.60/1e6
    BigDecimal cost = CostCalculator.compute(ALPHA_SMALL_IN, ALPHA_SMALL_OUT, 11, 24);
    assertThat(cost).isEqualByComparingTo("0.00001605");
    assertThat(CostCalculator.format(cost)).isEqualTo("0.0000160500");
  }

  @Test
  void zeroTokensCostNothing() {
    assertThat(CostCalculator.compute(ALPHA_SMALL_IN, ALPHA_SMALL_OUT, 0, 0)).isEqualByComparingTo("0");
  }

  @Test
  void largeModelPricing() {
    // alpha-large: 3.00 in / 15.00 out per 1M
    assertThat(CostCalculator.compute(new BigDecimal("3"), new BigDecimal("15"), 9, 36))
        .isEqualByComparingTo("0.000567");
  }

  @Test
  void neverScientificNotation() {
    BigDecimal tiny = CostCalculator.compute(new BigDecimal("0.10"), new BigDecimal("0.40"), 1, 0);
    assertThat(CostCalculator.format(tiny)).isEqualTo("0.0000001000").doesNotContain("E");
  }

  @Test
  void exactUnderSummation() {
    // the load test sums headers; BigDecimal keeps the per-request values exact
    BigDecimal sum = BigDecimal.ZERO;
    for (int i = 0; i < 1000; i++) {
      sum = sum.add(CostCalculator.compute(ALPHA_SMALL_IN, ALPHA_SMALL_OUT, 12, 27));
    }
    assertThat(sum).isEqualByComparingTo(CostCalculator.compute(ALPHA_SMALL_IN, ALPHA_SMALL_OUT, 12_000, 27_000));
  }

  @Test
  void budgetDemoKeyIsExhaustedByOneRequest() {
    // seed budget-demo key: $0.00001; one tiny alpha-small request already costs more
    BigDecimal one = CostCalculator.compute(ALPHA_SMALL_IN, ALPHA_SMALL_OUT, 5, 20);
    assertThat(one).isGreaterThan(new BigDecimal("0.00001"));
  }

  @Test
  void rejectsNegativeTokens() {
    assertThatThrownBy(() -> CostCalculator.compute(ALPHA_SMALL_IN, ALPHA_SMALL_OUT, -1, 0))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
