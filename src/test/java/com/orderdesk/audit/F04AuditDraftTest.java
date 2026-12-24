package com.orderdesk.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

/** Plan case 15: an audit draft cannot be built with missing or impossible values. */
class F04AuditDraftTest {

  private static AuditDraft draft(
      String tenant, ActorType actorType, String actorId, String action,
      SubjectType subjectType, String subjectId, BigDecimal cost, Integer latency) {
    return new AuditDraft(
        tenant, actorType, actorId, action, subjectType, subjectId,
        Map.of(), Map.of(), null, null, cost, latency);
  }

  @Test
  void validDraftKeepsItsValues() {
    AuditDraft d =
        draft("aurora", ActorType.HUMAN, "approver:rina", "refund.approved",
            SubjectType.APPROVAL, "ap-1", new BigDecimal("0.001"), 12);

    assertThat(d.tenant()).isEqualTo("aurora");
    assertThat(d.actorId()).isEqualTo("approver:rina");
    assertThat(d.costUsd()).isEqualByComparingTo("0.001");
  }

  @Test
  void nullMapsBecomeEmpty() {
    AuditDraft d =
        new AuditDraft("aurora", ActorType.SYSTEM, "system:x", "a.b", SubjectType.EVENT, "e01",
            null, null, null, null, null, null);

    assertThat(d.inputs()).isEmpty();
    assertThat(d.output()).isEmpty();
  }

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(strings = {"  "})
  void blankTenantIsRejected(String tenant) {
    assertThatThrownBy(() -> draft(tenant, ActorType.RULE, "rule:x", "a.b", SubjectType.ORDER, "o", null, null))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(strings = {"  "})
  void blankActorIdIsRejected(String actorId) {
    assertThatThrownBy(() -> draft("aurora", ActorType.RULE, actorId, "a.b", SubjectType.ORDER, "o", null, null))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(strings = {"  "})
  void blankActionIsRejected(String action) {
    assertThatThrownBy(() -> draft("aurora", ActorType.RULE, "rule:x", action, SubjectType.ORDER, "o", null, null))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(strings = {"  "})
  void blankSubjectIdIsRejected(String subjectId) {
    assertThatThrownBy(() -> draft("aurora", ActorType.RULE, "rule:x", "a.b", SubjectType.ORDER, subjectId, null, null))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void nullEnumsAreRejected() {
    assertThatThrownBy(() -> draft("aurora", null, "rule:x", "a.b", SubjectType.ORDER, "o", null, null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> draft("aurora", ActorType.RULE, "rule:x", "a.b", null, "o", null, null))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void negativeCostOrLatencyIsRejected() {
    assertThatThrownBy(
            () -> draft("aurora", ActorType.MODEL, "m", "a.b", SubjectType.EVENT, "e", new BigDecimal("-0.01"), null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> draft("aurora", ActorType.MODEL, "m", "a.b", SubjectType.EVENT, "e", null, -1))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
