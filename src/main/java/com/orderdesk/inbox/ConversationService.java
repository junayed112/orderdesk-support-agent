package com.orderdesk.inbox;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.orderdesk.audit.ActorType;
import com.orderdesk.audit.AuditDraft;
import com.orderdesk.audit.AuditService;
import com.orderdesk.audit.SubjectType;
import com.orderdesk.core.web.TraceIdFilter;
import com.orderdesk.scope.CustomerScope;
import com.orderdesk.scope.ScopeService;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Processes an event the caller owns (F06). It waits for the conversation's turn without holding a
 * connection, renewing its lease meanwhile, so a copy that is only waiting never looks crashed.
 * With the turn it locks the event, checks it still owns it (not taken over, not already done),
 * decides the arrival, raises {@code last_seq}, builds the customer's scope, runs the {@link
 * EventHandler}, audits the decision and stores the response, all in one transaction.
 */
@Service
public class ConversationService {

  public static final String SYSTEM_ACTOR = "system:intake";
  private static final long POLL_MILLIS = 50;

  private final ConversationRepository conversations;
  private final InboxRepository inbox;
  private final ScopeService scopes;
  private final EventHandler handler;
  private final AuditService audit;
  private final TransactionTemplate tx;
  private final Clock clock;
  private final ObjectMapper json;
  private final WebhookProperties properties;

  public ConversationService(
      ConversationRepository conversations,
      InboxRepository inbox,
      ScopeService scopes,
      EventHandler handler,
      AuditService audit,
      TransactionTemplate tx,
      Clock clock,
      ObjectMapper json,
      WebhookProperties properties) {
    this.conversations = conversations;
    this.inbox = inbox;
    this.scopes = scopes;
    this.handler = handler;
    this.audit = audit;
    this.tx = tx;
    this.clock = clock;
    this.json = json;
    this.properties = properties;
  }

  /**
   * Processes the event as the owner of {@code token}. Empty when this copy no longer owns it
   * (another copy took it over or finished it); the caller then treats the call as a redelivery.
   */
  public Optional<WebhookResponse> process(InboundEvent e, Instant receivedAt, UUID token) {
    while (true) {
      Attempt attempt = tx.execute(status -> attempt(e, receivedAt, token));
      if (attempt != Attempt.BUSY) {
        return Optional.ofNullable(attempt.response());
      }
      sleep();
    }
  }

  /** {@code BUSY}: not our turn yet (lease renewed). Response null: we are not the owner. */
  private record Attempt(WebhookResponse response) {
    static final Attempt BUSY = new Attempt(null);
    static final Attempt LOST = new Attempt(null);
  }

  private Attempt attempt(InboundEvent e, Instant receivedAt, UUID token) {
    if (!conversations.tryLock(e.tenant(), e.fromE164())) {
      Instant lease = clock.instant().plus(properties.processingLease());
      return inbox.renewLease(e.tenant(), e.eventId(), token, lease) ? Attempt.BUSY : Attempt.LOST;
    }
    inbox.lockEvent(e.tenant(), e.eventId());
    InboxRepository.StoredEvent row = inbox.findForUpdate(e.tenant(), e.eventId()).orElseThrow();
    if (row.state() != ProcessingState.PROCESSING || !token.equals(row.leaseToken())) {
      return Attempt.LOST;
    }
    int previous = conversations.lastSeqForUpdate(e.tenant(), e.fromE164());
    Arrival arrival = Arrival.of(e.seq(), previous);
    Instant now = clock.instant();
    conversations.setLastSeq(e.tenant(), e.fromE164(), Arrival.nextLastSeq(e.seq(), previous), now);

    // The policy in force when the customer wrote, but never later than when we received it (Q4).
    Instant policyTime = e.sentAt().isAfter(receivedAt) ? receivedAt : e.sentAt();
    CustomerScope scope = scopes.load(e.tenant(), e.fromE164(), policyTime);
    HandlerResult result =
        handler.handle(new IntakeContext(e, arrival, previous, scope, receivedAt));

    String policyLabel = scope.policy() == null ? null : scope.policy().label();
    WebhookResponse response =
        new WebhookResponse(
            e.eventId(),
            result.status(),
            result.reply(),
            result.actions(),
            result.decidedBy(),
            policyLabel,
            MDC.get(TraceIdFilter.MDC_KEY));

    Map<String, Object> inputs = new LinkedHashMap<>();
    inputs.put("eventIds", List.of(e.eventId()));
    inputs.put("seq", e.seq());
    inputs.put("arrival", arrival.name());
    inputs.put("previousLastSeq", previous);
    inputs.put("scopeOrderIds", List.copyOf(scope.orderIds()));
    Map<String, Object> output = new LinkedHashMap<>();
    output.put("status", result.status().name());
    output.put("actions", result.actions().size());
    ActorType actor = result.decidedBy().startsWith("model:") ? ActorType.MODEL : ActorType.RULE;
    audit.record(
        new AuditDraft(
            e.tenant(),
            actor,
            result.decidedBy(),
            "event.processed",
            SubjectType.EVENT,
            e.eventId(),
            inputs,
            output,
            policyLabel,
            null,
            null,
            null));

    if (!inbox.complete(
        e.tenant(), e.eventId(), token, arrival, result.status(), write(response), now)) {
      // Cannot happen while we hold the row lock; never store or return a result we do not own.
      throw new IllegalStateException("lease of " + e.tenant() + "/" + e.eventId() + " was lost");
    }
    return new Attempt(response);
  }

  /**
   * After a failed processing (rolled back): store and audit a safe reply instead. Empty when this
   * copy no longer owns the event.
   */
  public Optional<WebhookResponse> failSafe(InboundEvent e, UUID token, RuntimeException cause) {
    return tx.execute(status -> {
      WebhookResponse response =
          new WebhookResponse(
              e.eventId(),
              EventStatus.FAILED_SAFE,
              new Reply(ReplyLanguage.EN, properties.safeFailureText()),
              List.of(),
              "system:safe-failure",
              null,
              MDC.get(TraceIdFilter.MDC_KEY));
      audit.record(
          new AuditDraft(
              e.tenant(),
              ActorType.SYSTEM,
              SYSTEM_ACTOR,
              "event.failed_safe",
              SubjectType.EVENT,
              e.eventId(),
              Map.of("eventIds", List.of(e.eventId()), "seq", e.seq()),
              Map.of(
                  "status",
                  EventStatus.FAILED_SAFE.name(),
                  "error",
                  cause.getClass().getSimpleName()),
              null,
              null,
              null,
              null));
      if (!inbox.complete(
          e.tenant(),
          e.eventId(),
          token,
          null,
          EventStatus.FAILED_SAFE,
          write(response),
          clock.instant())) {
        status.setRollbackOnly();
        return Optional.<WebhookResponse>empty();
      }
      return Optional.of(response);
    });
  }

  private static void sleep() {
    try {
      Thread.sleep(POLL_MILLIS);
    } catch (InterruptedException ex) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(ex);
    }
  }

  private String write(WebhookResponse response) {
    try {
      return json.writeValueAsString(response);
    } catch (JsonProcessingException ex) {
      throw new IllegalStateException(ex);
    }
  }
}
