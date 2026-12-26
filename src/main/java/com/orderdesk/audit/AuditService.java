package com.orderdesk.audit;

import com.orderdesk.core.web.TraceIdFilter;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The one way to write the audit log. {@link #record} joins the caller's transaction and refuses to
 * run without one, so a decision and its audit row commit or roll back together (U1-I2).
 */
@Service
public class AuditService {

  private final AuditRepository repository;
  private final Clock clock;

  public AuditService(AuditRepository repository, Clock clock) {
    this.repository = repository;
    this.clock = clock;
  }

  @Transactional(propagation = Propagation.MANDATORY)
  public AuditEntry record(AuditDraft d) {
    AuditEntry entry =
        new AuditEntry(
            UUID.randomUUID(),
            clock.instant(),
            d.tenant(),
            d.actorType(),
            d.actorId(),
            d.action(),
            d.subjectType(),
            d.subjectId(),
            d.inputs(),
            d.output(),
            d.policyVersion(),
            d.model(),
            d.costUsd(),
            d.latencyMs(),
            MDC.get(TraceIdFilter.MDC_KEY));
    repository.insert(entry);
    return entry;
  }

  @Transactional(readOnly = true)
  /** What the model calls of one event cost in total (sum of its {@code llm.call} rows). */
  public java.math.BigDecimal modelCost(String tenant, String eventId) {
    return repository.modelCost(tenant, eventId);
  }

  public List<AuditEntry> find(AuditQuery query) {
    return repository.find(query);
  }
}
