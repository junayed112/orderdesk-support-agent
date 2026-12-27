package com.orderdesk.handover;

import com.orderdesk.audit.ActorType;
import com.orderdesk.audit.AuditDraft;
import com.orderdesk.audit.AuditEntry;
import com.orderdesk.audit.AuditQuery;
import com.orderdesk.audit.AuditService;
import com.orderdesk.audit.SubjectType;
import com.orderdesk.core.errors.ConflictException;
import com.orderdesk.core.errors.NotFoundException;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * F14: at most one open handover per conversation (U5-I4); every change is audited with the policy
 * version it was decided under (invariant 6).
 */
@Service
public class HandoverService {

  /** Customer words kept in a note, at most. */
  static final int NOTE_TEXT_MAX = 500;

  static final int OPEN_OR_NOTE_ATTEMPTS = 3;

  private final HandoverRepository repository;
  private final AuditService audit;
  private final Clock clock;

  public HandoverService(HandoverRepository repository, AuditService audit, Clock clock) {
    this.repository = repository;
    this.audit = audit;
    this.clock = clock;
  }

  /**
   * Opens the conversation's handover, or adds a note to the one already open. Joins the caller's
   * transaction (the conversation turn), so the handover commits with the decision.
   */
  @Transactional(propagation = Propagation.MANDATORY)
  public HandoverOutcome openOrNote(String tenant, String fromE164, HandoverReason reason, String eventId,
      String text, Instant now, String policyVersion) {
    HandoverNote note = new HandoverNote(now, eventId, reason, shorten(text));
    // The open handover can be closed by a person between our conflicting insert and our note
    // (code review U6 #1): then there is none to note on, so try the insert again.
    for (int attempt = 1; attempt <= OPEN_OR_NOTE_ATTEMPTS; attempt++) {
      UUID id = UUID.randomUUID();
      if (repository.insertIfNoneOpen(id, tenant, fromE164, reason, note, now)) {
        record(tenant, "handover.opened", id, eventId, reason, ActorType.RULE, "rule:handover", policyVersion);
        return new HandoverOutcome(repository.find(tenant, id).orElseThrow(), true);
      }
      Optional<UUID> open = repository.addNote(tenant, fromE164, note);
      if (open.isPresent()) {
        record(tenant, "handover.noted", open.get(), eventId, reason, ActorType.RULE, "rule:handover",
            policyVersion);
        return new HandoverOutcome(repository.find(tenant, open.get()).orElseThrow(), false);
      }
    }
    throw new IllegalStateException("the open handover kept changing; gave up after "
        + OPEN_OR_NOTE_ATTEMPTS + " attempts");
  }

  /**
   * A person closes a handover; the bot may act for that customer again (U5 Q6). Another tenant's
   * handover looks the same as a missing one (code review U5 #4).
   */
  @Transactional
  public Handover close(String tenant, UUID id, String closedBy, String note) {
    Handover h = repository.find(tenant, id).orElseThrow(() -> new NotFoundException("unknown handover"));
    Instant now = clock.instant();
    if (!repository.close(tenant, id, closedBy, new HandoverNote(now, null, h.reason(), shorten(note)), now)) {
      throw new ConflictException("The handover is already closed.");
    }
    record(h.tenant(), "handover.closed", id, null, h.reason(), ActorType.HUMAN, closedBy, openingPolicy(h));
    return repository.find(tenant, id).orElseThrow();
  }

  @Transactional(readOnly = true)
  public List<Handover> list(String tenant, HandoverStatus status, int limit) {
    return repository.list(tenant, status, limit);
  }

  /** The policy version the handover was opened under, from its {@code handover.opened} row. */
  private String openingPolicy(Handover h) {
    return audit.find(new AuditQuery(h.tenant(), h.openedEventId(), null, null, null, null, AuditQuery.MAX_LIMIT))
        .stream()
        .filter(a -> a.action().equals("handover.opened") && a.subjectId().equals(h.id().toString()))
        .map(AuditEntry::policyVersion)
        .findFirst()
        .orElse(null);
  }

  private void record(String tenant, String action, UUID id, String eventId, HandoverReason reason,
      ActorType actor, String actorId, String policyVersion) {
    Map<String, Object> inputs = new LinkedHashMap<>();
    if (eventId != null) {
      inputs.put("eventIds", List.of(eventId));
    }
    Map<String, Object> output = new LinkedHashMap<>();
    output.put("reason", reason.name());
    audit.record(new AuditDraft(tenant, actor, actorId, action, SubjectType.HANDOVER, id.toString(), inputs,
        output, policyVersion, null, null, null));
  }

  private static String shorten(String text) {
    if (text == null) {
      return null;
    }
    return text.length() <= NOTE_TEXT_MAX ? text : text.substring(0, NOTE_TEXT_MAX);
  }
}
