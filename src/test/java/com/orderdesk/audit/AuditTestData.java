package com.orderdesk.audit;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Builders for audit drafts used by the F04 tests. */
final class AuditTestData {

  private AuditTestData() {}

  /** A unique action name, so each test finds its own rows in the shared, append-only table. */
  static String uniqueAction(String prefix) {
    return prefix + "." + UUID.randomUUID();
  }

  static AuditDraft orderDecision(String tenant, String orderId, String eventId, String action) {
    return new AuditDraft(
        tenant,
        ActorType.RULE,
        "rule:refund-auto-limit",
        action,
        SubjectType.ORDER,
        orderId,
        Map.of("eventIds", List.of(eventId), "orderIds", List.of(orderId)),
        Map.of("decision", "approved"),
        tenant + "@v2",
        null,
        null,
        null);
  }

  static AuditDraft modelReply(String tenant, String eventId, String action) {
    return new AuditDraft(
        tenant,
        ActorType.MODEL,
        "claude-haiku-5-5",
        action,
        SubjectType.EVENT,
        eventId,
        Map.of("promptHash", "sha256:abc"),
        Map.of("reply", "ok"),
        tenant + "@v1",
        "claude-haiku-5-5",
        new BigDecimal("0.000420"),
        850);
  }
}
