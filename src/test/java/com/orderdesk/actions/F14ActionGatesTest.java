package com.orderdesk.actions;

import static com.orderdesk.actions.ActionTestData.understanding;
import static org.assertj.core.api.Assertions.assertThat;

import com.orderdesk.agent.Intent;
import com.orderdesk.handover.HandoverReason;
import org.junit.jupiter.api.Test;

/** U5-I3: no order changes while a handover is open, from a fallback guess, or at low confidence. */
class F14ActionGatesTest {

  private static final String MODEL = "model:claude-haiku-5-5";

  @Test
  void aConfidentModelDecisionWithNoHandoverPasses() {
    assertThat(ActionGates.check(understanding(Intent.CANCEL, "ORD-1005", MODEL, false), false)).isEmpty();
  }

  @Test
  void anOpenHandoverBlocksFirst() {
    assertThat(ActionGates.check(understanding(Intent.CANCEL, "ORD-1005", "fallback:rules", true), true))
        .contains(ActionGate.HANDOVER_OPEN);
    assertThat(ActionGate.HANDOVER_OPEN.reason()).isNull();
  }

  @Test
  void aFallbackGuessNeverChangesState() {
    // Q2: the keyword rules read "don't cancel my order" as CANCEL.
    assertThat(ActionGates.check(understanding(Intent.CANCEL, "ORD-1005", "fallback:rules", false), false))
        .contains(ActionGate.MODEL_DOWN);
    assertThat(ActionGate.MODEL_DOWN.reason()).isEqualTo(HandoverReason.MODEL_DOWN);
  }

  @Test
  void lowConfidenceIsHandedOver() {
    assertThat(ActionGates.check(understanding(Intent.ADDRESS_CHANGE, "ORD-1005", MODEL, true), false))
        .contains(ActionGate.LOW_CONFIDENCE);
    assertThat(ActionGate.LOW_CONFIDENCE.reason()).isEqualTo(HandoverReason.LOW_CONFIDENCE);
  }
}
