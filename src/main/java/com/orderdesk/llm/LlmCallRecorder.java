package com.orderdesk.llm;

import com.orderdesk.audit.ActorType;
import com.orderdesk.audit.AuditDraft;
import com.orderdesk.audit.AuditService;
import com.orderdesk.audit.SubjectType;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Writes one {@code llm.call} audit row per model attempt (U4-I5), in its own short transaction
 * straight after the call, so the cost stays recorded even if the event fails later. The prompt is
 * kept only as a SHA-256 hash, never the customer text again.
 */
@Component
public class LlmCallRecorder {

  private final AuditService audit;
  private final TransactionTemplate tx;

  public LlmCallRecorder(AuditService audit, PlatformTransactionManager transactions) {
    this.audit = audit;
    this.tx = new TransactionTemplate(transactions);
    this.tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
  }

  /** One attempt: {@code failure} null means it succeeded. */
  public record Attempt(
      LlmRequest request,
      int attempt,
      LlmTier tier,
      LlmProvider provider,
      LlmFailure failure,
      int inputTokens,
      int outputTokens,
      BigDecimal costUsd,
      long latencyMs) {}

  public void record(Attempt a) {
    Map<String, Object> inputs = new LinkedHashMap<>();
    inputs.put("eventIds", java.util.List.of(a.request().eventId()));
    inputs.put("purpose", a.request().purpose().name());
    inputs.put("tier", a.tier().name());
    inputs.put("attempt", a.attempt());
    inputs.put("promptHash", hash(a.request().system() + "\n" + a.request().user()));
    Map<String, Object> output = new LinkedHashMap<>();
    output.put("ok", a.failure() == null);
    output.put("failure", a.failure() == null ? null : a.failure().name());
    output.put("inputTokens", a.inputTokens());
    output.put("outputTokens", a.outputTokens());
    tx.executeWithoutResult(
        status ->
            audit.record(
                new AuditDraft(
                    a.request().tenant(),
                    ActorType.MODEL,
                    a.provider().name() + ":" + a.provider().model(),
                    "llm.call",
                    SubjectType.EVENT,
                    a.request().eventId(),
                    inputs,
                    output,
                    null,
                    a.provider().model(),
                    a.costUsd(),
                    (int) Math.min(Integer.MAX_VALUE, a.latencyMs()))));
  }

  static String hash(String text) {
    try {
      MessageDigest sha = MessageDigest.getInstance("SHA-256");
      return HexFormat.of().formatHex(sha.digest(text.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }
}
