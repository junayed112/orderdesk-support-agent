package com.orderdesk.refunds;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/**
 * F15 rule 7, invariant 5 and plan Q1: BDT 2,000 or less with nothing missing is approved by rule;
 * strictly more, missing evidence, or an understanding from the fallback or with low confidence
 * waits for a person (U6-I4).
 */
class F15AutoApprovalTest {

  static final long LIMIT = 2000;
  static final String MODEL = "model:claude-haiku-5-5";

  static InitialDecision decide(long amount, Evidence evidence, String decidedBy, boolean lowConfidence) {
    return RefundApprovalRule.decide(amount, evidence, decidedBy, lowConfidence, LIMIT);
  }

  @Test
  void twoThousandIsApprovedByRuleAndOneTakaMoreIsNot() {
    assertThat(decide(2000, Evidence.NONE, MODEL, false))
        .isEqualTo(new InitialDecision(RefundState.APPROVED, null));
    assertThat(decide(1, Evidence.NONE, MODEL, false).state()).isEqualTo(RefundState.APPROVED);
    assertThat(decide(2001, Evidence.NONE, MODEL, false))
        .isEqualTo(new InitialDecision(RefundState.PENDING_APPROVAL, ForcedReason.OVER_LIMIT));
  }

  @Test
  void missingEvidenceForcesAPersonWhateverTheAmount() {
    assertThat(decide(500, Evidence.PHOTO_MISSING, MODEL, false))
        .isEqualTo(new InitialDecision(RefundState.PENDING_APPROVAL, ForcedReason.EVIDENCE));
    assertThat(decide(500, Evidence.CONDITION_UNVERIFIED, MODEL, false))
        .isEqualTo(new InitialDecision(RefundState.PENDING_APPROVAL, ForcedReason.EVIDENCE));
    // e01 via the model: evidence and amount both force a person; evidence is named.
    assertThat(decide(6800, Evidence.PHOTO_MISSING, MODEL, false))
        .isEqualTo(new InitialDecision(RefundState.PENDING_APPROVAL, ForcedReason.EVIDENCE));
  }

  @Test
  void aGuessNeverMovesMoney() {
    assertThat(decide(500, Evidence.NONE, "fallback:rules", false))
        .isEqualTo(new InitialDecision(RefundState.PENDING_APPROVAL, ForcedReason.MODEL_DOWN));
    assertThat(decide(500, Evidence.NONE, null, false))
        .isEqualTo(new InitialDecision(RefundState.PENDING_APPROVAL, ForcedReason.MODEL_DOWN));
    assertThat(decide(500, Evidence.NONE, MODEL, true))
        .isEqualTo(new InitialDecision(RefundState.PENDING_APPROVAL, ForcedReason.LOW_CONFIDENCE));
    // e01 via the rules: the fallback is named first.
    assertThat(decide(6800, Evidence.PHOTO_MISSING, "fallback:rules", false))
        .isEqualTo(new InitialDecision(RefundState.PENDING_APPROVAL, ForcedReason.MODEL_DOWN));
  }
}
