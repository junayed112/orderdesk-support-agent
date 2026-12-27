package com.orderdesk.refunds;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

/**
 * Code review U8 #6: invariant 5 (strictly more than BDT 2,000 needs a person) cannot be configured
 * away. A limit above 2,000 stops the application at startup.
 */
class F15RefundsPropertiesTest {

  @Test
  void aLimitAboveTwoThousandIsRefused() {
    assertThatThrownBy(() -> new RefundsProperties(2001))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("2000");
    assertThatThrownBy(() -> new RefundsProperties(5000)).isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void aNegativeLimitIsRefused() {
    assertThatThrownBy(() -> new RefundsProperties(-1)).isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void twoThousandOrLessIsAllowed() {
    assertThat(new RefundsProperties(2000).autoApproveMaxBdt()).isEqualTo(2000);
    assertThat(new RefundsProperties(500).autoApproveMaxBdt()).isEqualTo(500);
    assertThat(new RefundsProperties(0).autoApproveMaxBdt()).isZero();
  }
}
