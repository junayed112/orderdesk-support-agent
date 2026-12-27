package com.orderdesk.handover;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.orderdesk.audit.AuditService;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * Code review U6 #1: a person closes the open handover between our conflicting insert and our
 * note. The turn must open a new handover, not fail (invariant 7).
 */
class F14HandoverCloseRaceTest {

  private static final Instant NOW = Instant.parse("2026-12-21T05:00:00Z");

  private final HandoverRepository repository = mock(HandoverRepository.class);
  private final HandoverService service =
      new HandoverService(repository, mock(AuditService.class), Clock.fixed(NOW, ZoneOffset.UTC));

  @Test
  void aHandoverClosedMeanwhileIsOpenedAgain() {
    when(repository.insertIfNoneOpen(any(), anyString(), anyString(), any(), any(), any()))
        .thenReturn(false) // the open one still existed
        .thenReturn(true); // closed meanwhile: our insert now succeeds
    when(repository.addNote(anyString(), anyString(), any())).thenReturn(Optional.empty());
    when(repository.find(eq("aurora"), any())).thenReturn(Optional.of(mock(Handover.class)));

    HandoverOutcome outcome = service.openOrNote("aurora", "+8801711000001", HandoverReason.PAYMENT_FAILED,
        "refund:1", "refund failed", NOW, "aurora@v2");

    assertThat(outcome.opened()).isTrue();
    verify(repository, times(2)).insertIfNoneOpen(any(), anyString(), anyString(), any(), any(), any());
  }

  @Test
  void itGivesUpOnlyAfterRepeatedRaces() {
    when(repository.insertIfNoneOpen(any(), anyString(), anyString(), any(), any(), any())).thenReturn(false);
    when(repository.addNote(anyString(), anyString(), any())).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.openOrNote("aurora", "+8801711000001", HandoverReason.CUSTOMER_ASKED,
            "e1", "human please", NOW, "aurora@v2"))
        .isInstanceOf(IllegalStateException.class);
    verify(repository, times(HandoverService.OPEN_OR_NOTE_ATTEMPTS))
        .insertIfNoneOpen(any(), anyString(), anyString(), any(), any(), any());
  }
}
