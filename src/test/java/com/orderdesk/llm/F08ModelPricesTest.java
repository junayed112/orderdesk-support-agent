package com.orderdesk.llm;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

/** F08: each call's cost from its tokens and the per-million prices in config. */
class F08ModelPricesTest {

  private final ModelPrices haiku = new ModelPrices(new BigDecimal("0.10"), new BigDecimal("0.50"));

  @Test
  void haikuCostOfATypicalIntentCall() {
    // 1,200 input tokens at USD 0.10/M + 150 output tokens at USD 0.50/M
    assertThat(haiku.cost(1200, 150)).isEqualByComparingTo("0.000195");
  }

  @Test
  void aTypicalMessageStaysFarUnderTheBudget() {
    BigDecimal message = haiku.cost(1200, 150).add(haiku.cost(1500, 200));
    assertThat(message).isEqualByComparingTo("0.000445");
    assertThat(message).isLessThan(new BigDecimal("0.005"));
  }

  @Test
  void roundsToTheSixDecimalsTheAuditColumnKeeps() {
    assertThat(haiku.cost(1, 1).scale()).isEqualTo(6);
    assertThat(haiku.cost(1, 1)).isEqualByComparingTo("0.000001"); // 0.0000006 rounds half up
  }

  @Test
  void freeTierPricesCostNothing() {
    assertThat(new ModelPrices(BigDecimal.ZERO, BigDecimal.ZERO).cost(900, 120)).isEqualByComparingTo("0");
  }

  @Test
  void noTokensNoCost() {
    assertThat(haiku.cost(0, 0)).isEqualByComparingTo("0");
  }
}
