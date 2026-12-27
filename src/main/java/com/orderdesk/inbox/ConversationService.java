package com.orderdesk.inbox;

import com.orderdesk.agent.LanguageDetector;
import com.orderdesk.core.resilience.FaultInjector;
import com.orderdesk.core.resilience.TimeBudget;
import com.orderdesk.handover.HandoverReason;
import com.orderdesk.handover.HandoverService;
import java.util.Set;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.orderdesk.agent.ComposedReply;
import com.orderdesk.agent.IntentClassifier;
import com.orderdesk.agent.MessageUnderstanding;
import com.orderdesk.agent.ReplyComposer;
import com.orderdesk.agent.Understanding;
import com.orderdesk.audit.ActorType;
import com.orderdesk.audit.AuditDraft;
import com.orderdesk.audit.AuditService;
import com.orderdesk.audit.SubjectType;
import com.orderdesk.core.web.TraceIdFilter;
import com.orderdesk.llm.LlmBudget;
import com.orderdesk.llm.LlmProperties;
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
 * Processes an event the caller owns (F06, U4 plan Q3), in four phases:
 *
 * <ol>
 *   <li><b>Understand</b> (F09) from a scope snapshot, outside any transaction or turn.
 *   <li><b>Decide</b> in the conversation turn, in one transaction, code only: lock the event, check
 *       it is still ours, decide the arrival, raise {@code last_seq}, re-read the scope, run the
 *       {@link EventHandler}, audit {@code message.understood} and store the decision.
 *   <li><b>Compose</b> the reply (F10) outside any transaction or turn.
 *   <li><b>Finish</b> in one short, token-fenced transaction: store the response and audit {@code
 *       reply.composed} and {@code event.processed}.
 * </ol>
 *
 * <p>No model call runs inside a transaction or while the turn is held (U4-I6). While waiting for
 * the turn no connection is held and the lease is renewed, so a waiting copy never looks crashed.
 * A copy that takes over after a crash finds the stored decision and resumes at phase 3 (U4-I7).
 */
@Service
public class ConversationService {

  public static final String SYSTEM_ACTOR = "system:intake";
  private static final long POLL_MILLIS = 50;

  private final ConversationRepository conversations;
  private final InboxRepository inbox;
  private final ScopeService scopes;
  private final EventHandler handler;
  private final IntentClassifier classifier;
  private final ReplyComposer composer;
  private final AuditService audit;
  private final TransactionTemplate tx;
  private final Clock clock;
  private final ObjectMapper json;
  private final WebhookProperties properties;
  private final LlmProperties llm;
  private final FaultInjector faults;
  private final HandoverService handovers;

  /** Guard failures that may leak data or promise something: a person looks (U7 Q4). */
  static final Set<String> GUARD_HANDOVER_FAILURES =
      Set.of("FOREIGN_ORDER_ID", "OTHER_PHONE", "MONEY_AMOUNT", "ACTION_CLAIM");

  public ConversationService(
      ConversationRepository conversations,
      InboxRepository inbox,
      ScopeService scopes,
      EventHandler handler,
      IntentClassifier classifier,
      ReplyComposer composer,
      AuditService audit,
      TransactionTemplate tx,
      Clock clock,
      ObjectMapper json,
      WebhookProperties properties,
      LlmProperties llm,
      FaultInjector faults,
      HandoverService handovers) {
    this.faults = faults;
    this.handovers = handovers;
    this.conversations = conversations;
    this.inbox = inbox;
    this.scopes = scopes;
    this.handler = handler;
    this.classifier = classifier;
    this.composer = composer;
    this.audit = audit;
    this.tx = tx;
    this.clock = clock;
    this.json = json;
    this.properties = properties;
    this.llm = llm;
    requireBudgetBelowLease(llm.messageBudget(), properties.processingLease());
    requireBudgetsFit(properties.totalBudget(), properties.reserve(), llm.messageBudget(),
        properties.processingLease());
  }

  /**
   * U7 / F19: the model may use at most the total budget minus the reserve, and the whole turn must
   * end before the lease, so no redelivery takes over a live turn.
   */
  static void requireBudgetsFit(
      java.time.Duration total, java.time.Duration reserve, java.time.Duration message, java.time.Duration lease) {
    if (total.compareTo(lease) >= 0) {
      throw new IllegalStateException("orderdesk.webhook.total-budget (" + total
          + ") must be shorter than orderdesk.webhook.processing-lease (" + lease + ")");
    }
    if (reserve.isNegative() || reserve.compareTo(total) >= 0) {
      throw new IllegalStateException("orderdesk.webhook.reserve (" + reserve
          + ") must be between 0 and orderdesk.webhook.total-budget (" + total + ")");
    }
    if (message.compareTo(total.minus(reserve)) > 0) {
      throw new IllegalStateException("orderdesk.llm.message-budget (" + message
          + ") must be at most orderdesk.webhook.total-budget minus orderdesk.webhook.reserve ("
          + total.minus(reserve) + ")");
    }
  }

  /**
   * The model phases run without the event's lock, so only the lease keeps a redelivery from
   * taking over a live owner. Each phase starts with a fresh lease and is bounded by the message
   * budget, so the budget must be shorter than the lease.
   */
  static void requireBudgetBelowLease(java.time.Duration budget, java.time.Duration lease) {
    if (budget.compareTo(lease) >= 0) {
      throw new IllegalStateException(
          "orderdesk.llm.message-budget (" + budget + ") must be shorter than"
              + " orderdesk.webhook.processing-lease (" + lease + ")");
    }
  }

  /** A fresh lease before a phase without the event lock; false if we are no longer the owner. */
  private boolean renewLease(InboundEvent e, UUID token) {
    return inbox.renewLease(
        e.tenant(), e.eventId(), token, clock.instant().plus(properties.processingLease()));
  }

  /**
   * Processes the event as the owner of {@code token}. Empty when this copy no longer owns it
   * (another copy took it over or finished it); the caller then treats the call as a redelivery.
   */
  public Optional<WebhookResponse> process(InboundEvent e, Instant receivedAt, UUID token) {
    // The policy in force when the customer wrote, but never later than when we received it (U3 Q4).
    Instant policyTime = e.sentAt().isAfter(receivedAt) ? receivedAt : e.sentAt();
    // U7 / F19: the whole call has a total budget; the model gets what is left minus the reserve.
    TimeBudget total = TimeBudget.start(properties.totalBudget());
    LlmBudget budget = LlmBudget.of(total.llmBudget(llm.messageBudget(), properties.reserve()));

    StoredDecision decision =
        inbox.find(e.tenant(), e.eventId())
            .map(InboxRepository.StoredEvent::decision)
            .map(this::readDecision)
            .orElse(null);
    if (decision == null) {
      // Phase 1: understand, outside any lock.
      if (!renewLease(e, token)) {
        return Optional.empty();
      }
      CustomerScope snapshot = scopes.load(e.tenant(), e.fromE164(), policyTime);
      Understanding understanding = classifier.classify(e, snapshot, budget);
      faults.beforeTurnDecision();
      // Phase 2: decide in the turn. Nothing is decided once the total budget is gone (U7-I1).
      while (true) {
        requireTimeLeft(total, e);
        Decided decided = tx.execute(status -> decide(e, receivedAt, policyTime, token, understanding));
        if (decided == Decided.BUSY) {
          sleep();
          continue;
        }
        if (decided == Decided.LOST) {
          return Optional.empty();
        }
        decision = decided.decision();
        break;
      }
    }
    // Phase 3: compose, outside any lock.
    if (!renewLease(e, token)) {
      return Optional.empty();
    }
    CustomerScope scope = scopes.load(e.tenant(), e.fromE164(), policyTime);
    ComposedReply composed = composer.compose(e, scope, decision.result().facts(), budget);
    // Phase 4: store the response.
    StoredDecision chosen = decision;
    return tx.execute(status -> finish(e, token, chosen, composed, scope));
  }

  private static void requireTimeLeft(TimeBudget total, InboundEvent e) {
    if (total.expired()) {
      throw new BudgetExceededException("total budget of " + total.total() + " used up before deciding "
          + e.tenant() + "/" + e.eventId());
    }
  }

  /** {@code BUSY}: not our turn yet (lease renewed). {@code LOST}: we are not the owner. */
  private record Decided(StoredDecision decision) {
    static final Decided BUSY = new Decided(null);
    static final Decided LOST = new Decided(null);
  }

  private Decided decide(
      InboundEvent e, Instant receivedAt, Instant policyTime, UUID token, Understanding understanding) {
    Instant now = clock.instant();
    if (!conversations.tryLock(e.tenant(), e.fromE164())) {
      Instant lease = now.plus(properties.processingLease());
      return inbox.renewLease(e.tenant(), e.eventId(), token, lease) ? Decided.BUSY : Decided.LOST;
    }
    inbox.lockEvent(e.tenant(), e.eventId());
    InboxRepository.StoredEvent row = inbox.findForUpdate(e.tenant(), e.eventId()).orElseThrow();
    if (row.state() != ProcessingState.PROCESSING || !token.equals(row.leaseToken())) {
      return Decided.LOST;
    }
    if (row.decision() != null) {
      return new Decided(readDecision(row.decision())); // never decided twice (U4-I7)
    }
    int previous = conversations.lastSeqForUpdate(e.tenant(), e.fromE164());
    Arrival arrival = Arrival.of(e.seq(), previous);
    conversations.setLastSeq(e.tenant(), e.fromE164(), Arrival.nextLastSeq(e.seq(), previous), now);

    CustomerScope scope = scopes.load(e.tenant(), e.fromE164(), policyTime);
    HandlerResult result =
        handler.handle(new IntakeContext(e, arrival, previous, scope, receivedAt, understanding));
    StoredDecision decision = new StoredDecision(understanding, arrival, previous, result);

    auditUnderstood(e, arrival, previous, scope, understanding);
    if (!inbox.storeDecision(
        e.tenant(), e.eventId(), token, write(decision), now, now.plus(properties.processingLease()))) {
      // Cannot happen while we hold the row lock; never store a decision we do not own.
      throw new IllegalStateException("lease of " + e.tenant() + "/" + e.eventId() + " was lost");
    }
    return new Decided(decision);
  }

  private Optional<WebhookResponse> finish(
      InboundEvent e, UUID token, StoredDecision decision, ComposedReply composed, CustomerScope scope) {
    inbox.lockEvent(e.tenant(), e.eventId());
    InboxRepository.StoredEvent row = inbox.findForUpdate(e.tenant(), e.eventId()).orElseThrow();
    if (row.state() != ProcessingState.PROCESSING || !token.equals(row.leaseToken())) {
      return Optional.empty();
    }
    HandlerResult result = decision.result();
    String policyLabel = result.facts() == null ? null : result.facts().policyLabel();
    List<String> handoverFailures = composed.guard() == null || composed.guard().passed()
        ? List.of()
        : composed.guard().failures().stream()
            .filter(f -> GUARD_HANDOVER_FAILURES.contains(f.split(":", 2)[0].strip()))
            .toList();
    if (!handoverFailures.isEmpty()) {
      // U7 Q4: the template went out instead, but a person checks what the model tried to say.
      handovers.openOrNote(e.tenant(), e.fromE164(), HandoverReason.GUARD_FAILED, e.eventId(),
          "Reply check failed: " + String.join("; ", handoverFailures), clock.instant(), policyLabel);
    }
    WebhookResponse response =
        new WebhookResponse(
            e.eventId(),
            result.status(),
            composed.reply(),
            result.actions(),
            result.decidedBy(),
            policyLabel,
            MDC.get(TraceIdFilter.MDC_KEY));

    Map<String, Object> replyInputs = new LinkedHashMap<>();
    replyInputs.put("eventIds", List.of(e.eventId()));
    replyInputs.put("kind", result.facts().kind().name());
    replyInputs.put("language", result.facts().language().name());
    replyInputs.put("factKeys", result.facts().facts().stream().map(f -> f.key()).toList());
    Map<String, Object> replyOutput = new LinkedHashMap<>();
    replyOutput.put("composedBy", composed.composedBy());
    replyOutput.put("usedTemplate", composed.usedTemplate());
    replyOutput.put("guardPassed", composed.guard() == null ? null : composed.guard().passed());
    replyOutput.put("guardFailures", composed.guard() == null ? List.of() : composed.guard().failures());
    boolean byModel = composed.composedBy().startsWith("model:");
    audit.record(
        new AuditDraft(
            e.tenant(),
            byModel ? ActorType.MODEL : ActorType.RULE,
            byModel ? composed.composedBy() : "rules:" + composed.composedBy(),
            "reply.composed",
            SubjectType.EVENT,
            e.eventId(),
            replyInputs,
            replyOutput,
            policyLabel,
            null,
            null,
            null));

    Map<String, Object> inputs = new LinkedHashMap<>();
    inputs.put("eventIds", List.of(e.eventId()));
    inputs.put("seq", e.seq());
    inputs.put("arrival", decision.arrival().name());
    inputs.put("previousLastSeq", decision.previousLastSeq());
    inputs.put("scopeOrderIds", List.copyOf(scope.orderIds()));
    Map<String, Object> output = new LinkedHashMap<>();
    output.put("status", result.status().name());
    output.put("actions", result.actions().size());
    output.put("replyKind", result.facts().kind().name());
    output.put("totalCostUsd", audit.modelCost(e.tenant(), e.eventId()));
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
        e.tenant(), e.eventId(), token, decision.arrival(), result.status(), write(response), clock.instant())) {
      throw new IllegalStateException("lease of " + e.tenant() + "/" + e.eventId() + " was lost");
    }
    return Optional.of(response);
  }

  private void auditUnderstood(
      InboundEvent e, Arrival arrival, int previous, CustomerScope scope, Understanding u) {
    MessageUnderstanding m = u.value();
    Map<String, Object> inputs = new LinkedHashMap<>();
    inputs.put("eventIds", List.of(e.eventId()));
    inputs.put("seq", e.seq());
    inputs.put("arrival", arrival.name());
    inputs.put("previousLastSeq", previous);
    inputs.put("scopeOrderIds", List.copyOf(scope.orderIds()));
    Map<String, Object> output = new LinkedHashMap<>();
    output.put("language", m.language().name());
    output.put("intent", m.intent().name());
    output.put("orderId", m.orderId());
    output.put("reason", m.reason() == null ? null : m.reason().name());
    output.put("confidence", m.confidence());
    output.put("injectionSuspected", m.injectionSuspected());
    output.put("orderNotFound", u.orderNotFound());
    output.put("otherPersonRequested", u.otherPersonRequested());
    output.put("lowConfidence", u.lowConfidence());
    output.put("needsOrderChoice", u.needsOrderChoice());
    boolean byModel = u.decidedBy().startsWith("model:");
    audit.record(
        new AuditDraft(
            e.tenant(),
            byModel ? ActorType.MODEL : ActorType.RULE,
            u.decidedBy(),
            "message.understood",
            SubjectType.EVENT,
            e.eventId(),
            inputs,
            output,
            scope.policy() == null ? null : scope.policy().label(),
            null,
            null,
            null));
  }

  /**
   * After a failed processing (rolled back): store and audit a safe reply instead. Empty when this
   * copy no longer owns the event.
   */
  public Optional<WebhookResponse> failSafe(InboundEvent e, UUID token, RuntimeException cause) {
    return tx.execute(status -> {
      inbox.lockEvent(e.tenant(), e.eventId());
      Optional<InboxRepository.StoredEvent> row = inbox.findForUpdate(e.tenant(), e.eventId());
      StoredDecision decision =
          row.filter(r -> token.equals(r.leaseToken()))
              .map(InboxRepository.StoredEvent::decision)
              .map(this::readDecisionQuietly)
              .orElse(null);
      WebhookResponse response;
      Arrival arrival = null;
      EventStatus outcome = EventStatus.FAILED_SAFE;
      Map<String, Object> output = new LinkedHashMap<>();
      FailureCause fault = FailureCause.of(cause);
      if (decision != null) {
        // The decision (and any order change or handover) is already committed: tell the customer
        // what was done, never "nothing happened" (code review U5 #1).
        HandlerResult result = decision.result();
        Reply reply;
        try {
          reply = composer.templateReply(result.facts());
        } catch (RuntimeException templateError) {
          reply = ReplyComposer.decidedFallback(result.facts().language());
        }
        arrival = decision.arrival();
        outcome = result.status();
        response =
            new WebhookResponse(
                e.eventId(),
                result.status(),
                reply,
                result.actions(),
                result.decidedBy(),
                result.facts().policyLabel(),
                MDC.get(TraceIdFilter.MDC_KEY));
        output.put("status", result.status().name());
        output.put("fromDecision", true);
        output.put("actions", result.actions().size());
      } else {
        // Nothing was decided: say so in the customer's language and hand over (U7-I2).
        Reply reply = composer.safeFailure(LanguageDetector.detect(e.text()));
        if (row.isPresent() && token.equals(row.get().leaseToken())) {
          handovers.openOrNote(e.tenant(), e.fromE164(), HandoverReason.SYSTEM_FAULT, e.eventId(),
              "Could not handle the message (" + fault + "): " + e.text(), clock.instant(), null);
        }
        response =
            new WebhookResponse(
                e.eventId(),
                EventStatus.FAILED_SAFE,
                reply,
                List.of(),
                "system:safe-failure",
                null,
                MDC.get(TraceIdFilter.MDC_KEY));
        output.put("status", EventStatus.FAILED_SAFE.name());
        output.put("fromDecision", false);
      }
      output.put("fault", fault.name());
      output.put("error", cause.getClass().getSimpleName());
      audit.record(
          new AuditDraft(
              e.tenant(),
              ActorType.SYSTEM,
              SYSTEM_ACTOR,
              "event.failed_safe",
              SubjectType.EVENT,
              e.eventId(),
              Map.of("eventIds", List.of(e.eventId()), "seq", e.seq()),
              output,
              decision == null ? null : decision.result().facts().policyLabel(),
              null,
              null,
              null));
      if (!inbox.complete(
          e.tenant(), e.eventId(), token, arrival, outcome, write(response), clock.instant())) {
        status.setRollbackOnly();
        return Optional.<WebhookResponse>empty();
      }
      return Optional.of(response);
    });
  }

  private StoredDecision readDecisionQuietly(String stored) {
    try {
      return readDecision(stored);
    } catch (RuntimeException unreadable) {
      return null;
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

  private StoredDecision readDecision(String stored) {
    try {
      return json.readValue(stored, StoredDecision.class);
    } catch (JsonProcessingException ex) {
      throw new IllegalStateException("stored decision cannot be read", ex);
    }
  }

  private String write(Object value) {
    try {
      return json.writeValueAsString(value);
    } catch (JsonProcessingException ex) {
      throw new IllegalStateException(ex);
    }
  }
}
