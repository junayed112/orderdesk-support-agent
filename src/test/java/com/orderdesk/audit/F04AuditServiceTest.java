package com.orderdesk.audit;

import static com.orderdesk.audit.AuditTestData.orderDecision;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import com.orderdesk.core.web.TraceIdFilter;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.MDC;

/** Plan case 16: the service stamps id, time (from the Clock) and trace id. */
class F04AuditServiceTest {

  private static final Instant NOW = Instant.parse("2026-12-21T04:00:00Z");

  private final AuditRepository repository = mock(AuditRepository.class);
  private final AuditService service =
      new AuditService(repository, Clock.fixed(NOW, ZoneOffset.UTC));

  @AfterEach
  void clearMdc() {
    MDC.clear();
  }

  @Test
  void stampsIdTimeAndTraceIdFromMdc() {
    MDC.put(TraceIdFilter.MDC_KEY, "trace-abc");

    AuditEntry entry = service.record(orderDecision("aurora", "ORD-2001", "e01", "refund.approved"));

    assertThat(entry.id()).isNotNull();
    assertThat(entry.at()).isEqualTo(NOW);
    assertThat(entry.traceId()).isEqualTo("trace-abc");
    assertThat(entry.tenant()).isEqualTo("aurora");
    assertThat(entry.actorType()).isEqualTo(ActorType.RULE);
    assertThat(entry.subjectType()).isEqualTo(SubjectType.ORDER);
    assertThat(entry.subjectId()).isEqualTo("ORD-2001");
    assertThat(entry.policyVersion()).isEqualTo("aurora@v2");

    ArgumentCaptor<AuditEntry> inserted = ArgumentCaptor.forClass(AuditEntry.class);
    verify(repository).insert(inserted.capture());
    assertThat(inserted.getValue()).isEqualTo(entry);
  }

  @Test
  void traceIdIsNullWithoutMdc() {
    AuditEntry entry = service.record(orderDecision("aurora", "ORD-2001", "e01", "refund.approved"));

    assertThat(entry.traceId()).isNull();
  }

  @Test
  void eachRecordGetsANewId() {
    AuditEntry a = service.record(orderDecision("aurora", "ORD-2001", "e01", "x.a"));
    AuditEntry b = service.record(orderDecision("aurora", "ORD-2001", "e01", "x.b"));

    assertThat(a.id()).isNotEqualTo(b.id());
  }
}
