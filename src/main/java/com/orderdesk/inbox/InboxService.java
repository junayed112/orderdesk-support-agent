package com.orderdesk.inbox;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.orderdesk.audit.ActorType;
import com.orderdesk.audit.AuditDraft;
import com.orderdesk.audit.AuditService;
import com.orderdesk.audit.SubjectType;
import com.orderdesk.core.errors.ConflictException;
import com.orderdesk.core.errors.DatabaseFailures;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Dedup (F05). The first delivery of a {@code (tenant, event_id)} stores the event and processes
 * it; a redelivery gets the stored response as {@code DUPLICATE}, waits for a running copy (up to
 * {@code duplicate-wait}, then 202), takes over a crashed copy whose lease expired, or gets 409
 * when its body differs. Lease times use the injected {@link Clock}. A live owner holds the event's
 * advisory lock in its transactions (deciding, storing the reply); during the model calls between
 * them it holds a fresh lease instead, and those calls are bounded by the message budget, which
 * must be shorter than the lease ({@code ConversationService}). So only a crashed copy can be taken
 * over. On database trouble
 * the owner gives its lease up, so the channel's retry processes the event at once.
 */
@Service
public class InboxService {

  /** HTTP status and body for the controller. */
  public record Outcome(HttpStatus status, JsonNode body) {}

  private static final Logger log = LoggerFactory.getLogger(InboxService.class);
  private static final long POLL_MILLIS = 100;

  private final InboxRepository inbox;
  private final ConversationRepository conversations;
  private final ConversationService processing;
  private final AuditService audit;
  private final TransactionTemplate tx;
  private final Clock clock;
  private final ObjectMapper json;
  private final WebhookProperties properties;

  public InboxService(
      InboxRepository inbox,
      ConversationRepository conversations,
      ConversationService processing,
      AuditService audit,
      TransactionTemplate tx,
      Clock clock,
      ObjectMapper json,
      WebhookProperties properties) {
    this.inbox = inbox;
    this.conversations = conversations;
    this.processing = processing;
    this.audit = audit;
    this.tx = tx;
    this.clock = clock;
    this.json = json;
    this.properties = properties;
  }

  public Outcome receive(InboundEvent e) {
    Instant receivedAt = clock.instant();
    UUID token = UUID.randomUUID();
    Boolean stored =
        tx.execute(status -> {
          conversations.ensure(e.tenant(), e.fromE164(), receivedAt);
          return inbox.insertIfAbsent(
              e, receivedAt, receivedAt.plus(properties.processingLease()), token);
        });
    if (Boolean.TRUE.equals(stored)) {
      Outcome owned = processOwned(e, receivedAt, token);
      if (owned != null) {
        return owned;
      }
    }

    long deadline = System.nanoTime() + properties.duplicateWait().toNanos();
    while (true) {
      InboxRepository.StoredEvent existing = inbox.find(e.tenant(), e.eventId()).orElseThrow();
      if (!existing.bodyHash().equals(e.bodyHash())) {
        auditInTx(e, "event.conflict", "CONFLICT");
        throw new ConflictException(
            "Event " + e.eventId() + " was already received with a different body.");
      }
      if (existing.state() == ProcessingState.DONE) {
        auditInTx(e, "event.duplicate", EventStatus.DUPLICATE.name());
        // Read back into the record (jsonb re-sorts keys) so the body has the contract's field
        // order.
        WebhookResponse original = read(existing.response());
        WebhookResponse duplicate =
            new WebhookResponse(
                original.eventId(),
                EventStatus.DUPLICATE,
                original.reply(),
                original.actions(),
                original.decidedBy(),
                original.policyVersion(),
                original.traceId());
        return new Outcome(HttpStatus.OK, json.valueToTree(duplicate));
      }
      Instant now = clock.instant();
      if (existing.leaseUntil() != null && existing.leaseUntil().isBefore(now)) {
        UUID newToken = UUID.randomUUID();
        Boolean claimed =
            tx.execute(status ->
                inbox.tryLockEvent(e.tenant(), e.eventId())
                    && inbox.claimExpired(
                        e.tenant(),
                        e.eventId(),
                        now,
                        now.plus(properties.processingLease()),
                        newToken));
        if (Boolean.TRUE.equals(claimed)) {
          log.warn(
              "Event {}/{} was left processing (lease expired); taking it over",
              e.tenant(),
              e.eventId());
          Outcome owned = processOwned(e, now, newToken);
          if (owned != null) {
            return owned;
          }
          deadline = System.nanoTime() + properties.duplicateWait().toNanos();
          continue;
        }
      }
      if (System.nanoTime() >= deadline) {
        ObjectNode body = json.createObjectNode();
        body.put("eventId", e.eventId());
        body.put("status", EventStatus.PROCESSING.name());
        return new Outcome(HttpStatus.ACCEPTED, body);
      }
      sleep();
    }
  }

  /**
   * F18 (U6 Q9): finishes an event a crashed copy left PROCESSING, without waiting for the channel
   * to retry. Same takeover as a redelivery (advisory lock + expired lease), so exactly one caller
   * wins; a stored decision is resumed, never decided again (U4-I7). False if not taken over.
   */
  public boolean recover(InboundEvent e) {
    Instant now = clock.instant();
    UUID token = UUID.randomUUID();
    Boolean claimed =
        tx.execute(status ->
            inbox.tryLockEvent(e.tenant(), e.eventId())
                && inbox.claimExpired(
                    e.tenant(), e.eventId(), now, now.plus(properties.processingLease()), token));
    if (!Boolean.TRUE.equals(claimed)) {
      return false;
    }
    log.warn("Event {}/{} was left processing (lease expired); recovering it", e.tenant(), e.eventId());
    auditInTx(e, "event.recovered", "RECOVERED");
    processOwned(e, now, token);
    return true;
  }

  /**
   * Null when this copy lost the event to another copy; the caller then waits like a redelivery.
   */
  private Outcome processOwned(InboundEvent e, Instant receivedAt, UUID token) {
    Optional<WebhookResponse> response;
    try {
      response = processing.process(e, receivedAt, token);
    } catch (RuntimeException ex) {
      if (DatabaseFailures.isTransient(ex)) {
        // Not the customer's or the handler's fault: do not store FAILED_SAFE for good. Give the
        // lease up so the channel's retry processes the event, and answer 503.
        releaseQuietly(e, token);
        throw ex;
      }
      log.error(
          "Processing event {}/{} failed; returning a safe reply", e.tenant(), e.eventId(), ex);
      try {
        response = processing.failSafe(e, token, ex);
      } catch (RuntimeException failSafeError) {
        releaseQuietly(e, token);
        throw failSafeError;
      }
    }
    return response.map(r -> new Outcome(HttpStatus.OK, json.valueToTree(r))).orElse(null);
  }

  private void releaseQuietly(InboundEvent e, UUID token) {
    try {
      tx.executeWithoutResult(s -> inbox.releaseLease(e.tenant(), e.eventId(), token));
    } catch (RuntimeException ex) {
      log.warn(
          "Could not release the lease of {}/{}; it expires by itself", e.tenant(), e.eventId());
    }
  }

  private void auditInTx(InboundEvent e, String action, String status) {
    tx.executeWithoutResult(s ->
        audit.record(
            new AuditDraft(
                e.tenant(),
                ActorType.SYSTEM,
                ConversationService.SYSTEM_ACTOR,
                action,
                SubjectType.EVENT,
                e.eventId(),
                Map.of("eventIds", List.of(e.eventId())),
                Map.of("status", status),
                null,
                null,
                null,
                null)));
  }

  private WebhookResponse read(String text) {
    try {
      return json.readValue(text, WebhookResponse.class);
    } catch (JsonProcessingException ex) {
      throw new IllegalStateException(ex);
    }
  }

  private static void sleep() {
    try {
      Thread.sleep(POLL_MILLIS);
    } catch (InterruptedException ex) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(ex);
    }
  }
}
