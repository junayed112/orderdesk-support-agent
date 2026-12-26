package com.orderdesk.llm;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** USD prices per million tokens; {@link #cost} rounds to the 6 decimals {@code cost_usd} keeps. */
public record ModelPrices(BigDecimal inputUsdPerMtok, BigDecimal outputUsdPerMtok) {

  private static final BigDecimal MILLION = BigDecimal.valueOf(1_000_000);

  public ModelPrices {
    inputUsdPerMtok = inputUsdPerMtok == null ? BigDecimal.ZERO : inputUsdPerMtok;
    outputUsdPerMtok = outputUsdPerMtok == null ? BigDecimal.ZERO : outputUsdPerMtok;
  }

  public BigDecimal cost(int inputTokens, int outputTokens) {
    BigDecimal total =
        inputUsdPerMtok
            .multiply(BigDecimal.valueOf(inputTokens))
            .add(outputUsdPerMtok.multiply(BigDecimal.valueOf(outputTokens)));
    return total.divide(MILLION, 6, RoundingMode.HALF_UP);
  }
}
