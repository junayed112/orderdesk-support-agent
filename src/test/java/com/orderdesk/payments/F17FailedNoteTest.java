package com.orderdesk.payments;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/**
 * Code review U8 #7: when a FAILED refund's request may have reached the provider, the person who
 * takes over is told to check the provider before paying by hand (a late payment would otherwise be
 * paid twice). When nothing can have reached it, the note stays plain.
 */
class F17FailedNoteTest {

  @Test
  void aRequestThatMayHaveReachedTheProviderGetsAWarning() {
    String note = RefundSettlement.failedNote("ORD-1026", "refund:bytekart:ORD-1026", "timeout after 10s", true);
    assertThat(note)
        .contains("Refund for ORD-1026 could not be paid: timeout after 10s")
        .contains("may have reached the provider")
        .contains("GET /refunds")
        .contains("refund:bytekart:ORD-1026")
        .contains("before paying by hand")
        .startsWith("WARNING"); // first, so the 500-character note limit never cuts it
  }

  @Test
  void nothingSentKeepsThePlainNote() {
    String note = RefundSettlement.failedNote("ORD-1026", "refund:bytekart:ORD-1026", "CIRCUIT_OPEN", false);
    assertThat(note).isEqualTo("Refund for ORD-1026 could not be paid: CIRCUIT_OPEN");
  }
}
