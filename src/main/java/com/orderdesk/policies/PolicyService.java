package com.orderdesk.policies;

import com.orderdesk.audit.ActorType;
import com.orderdesk.audit.AuditDraft;
import com.orderdesk.audit.AuditService;
import com.orderdesk.audit.SubjectType;
import com.orderdesk.core.errors.NotFoundException;
import com.orderdesk.core.errors.UnprocessableException;
import com.orderdesk.core.tenant.TenantDirectory;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Policy versions per tenant. A version is never changed; publishing adds the next version, which
 * is in force from its {@code effectiveFrom}. The version in force is read from the database on
 * every call, so a future version takes over at its date without a restart.
 */
@Service
public class PolicyService {

  public static final String SEED_ACTOR = "system:policy-seed";

  private final PolicyRepository repository;
  private final TenantDirectory tenants;
  private final AuditService audit;
  private final TransactionTemplate tx;
  private final Clock clock;

  public PolicyService(
      PolicyRepository repository,
      TenantDirectory tenants,
      AuditService audit,
      TransactionTemplate tx,
      Clock clock) {
    this.repository = repository;
    this.tenants = tenants;
    this.audit = audit;
    this.tx = tx;
    this.clock = clock;
  }

  /** A new version to publish (seed or admin). */
  public record Draft(Instant effectiveFrom, String text, PolicyRules rules) {}

  /** All versions, oldest first. */
  public List<PolicyVersion> list(String tenant) {
    requireTenant(tenant);
    return repository.list(tenant);
  }

  public Optional<PolicyVersion> inForce(String tenant, Instant at) {
    requireTenant(tenant);
    return repository.inForce(tenant, at);
  }

  /** The version in force now (by the injected clock). */
  public Optional<PolicyVersion> inForceNow(String tenant) {
    return inForce(tenant, clock.instant());
  }

  /** Admin publish: the effective date must not be in the past (plan Q2). */
  public PolicyVersion publish(String tenant, Draft draft, String adminId) {
    requireTenant(tenant);
    if (draft.effectiveFrom().isBefore(clock.instant())) {
      throw new UnprocessableException(
          "effectiveFrom "
              + draft.effectiveFrom()
              + " is in the past; a policy version cannot apply retroactively.");
    }
    return tx.execute(status -> {
      repository.lockTenant(tenant);
      return insertAudited(
          tenant, repository.maxVersion(tenant) + 1, draft, "admin", ActorType.HUMAN, adminId);
    });
  }

  /**
   * Seeds a tenant that has no seed versions yet (exempt from the past-date check). Returns the
   * versions created, or an empty list when the tenant was already seeded.
   */
  public List<PolicyVersion> seed(String tenant, List<Draft> drafts) {
    requireTenant(tenant);
    return tx.execute(status -> {
      repository.lockTenant(tenant);
      // Seeds are missing only if no seed version exists. An admin version published while the
      // seed failed must not block them forever: they take the next numbers, and their earlier
      // effective dates still make the in-force lookup pick the right version.
      if (repository.hasSeedVersions(tenant)) {
        return List.<PolicyVersion>of();
      }
      int next = repository.maxVersion(tenant) + 1;
      List<PolicyVersion> created = new ArrayList<>();
      for (int i = 0; i < drafts.size(); i++) {
        created.add(
            insertAudited(tenant, next + i, drafts.get(i), "seed", ActorType.SYSTEM, SEED_ACTOR));
      }
      return created;
    });
  }

  /** The latest {@code effectiveFrom <= at}; on equal dates the higher version wins. */
  public static Optional<PolicyVersion> pickInForce(
      Collection<PolicyVersion> versions, Instant at) {
    return versions.stream()
        .filter(v -> !v.effectiveFrom().isAfter(at))
        .max(
            Comparator.comparing(PolicyVersion::effectiveFrom)
                .thenComparingInt(PolicyVersion::version));
  }

  private PolicyVersion insertAudited(
      String tenant,
      int version,
      Draft draft,
      String createdBy,
      ActorType actorType,
      String actorId) {
    PolicyVersion v =
        repository.insert(
            tenant,
            version,
            draft.effectiveFrom(),
            draft.text(),
            draft.rules(),
            createdBy,
            clock.instant());
    audit.record(
        new AuditDraft(
            tenant,
            actorType,
            actorId,
            "policy.published",
            SubjectType.POLICY,
            v.label(),
            Map.of("effectiveFrom", v.effectiveFrom().toString()),
            Map.of("version", v.version(), "label", v.label()),
            v.label(),
            null,
            null,
            null));
    return v;
  }

  private void requireTenant(String tenant) {
    if (tenant == null || !tenants.exists(tenant)) {
      throw new NotFoundException("Unknown tenant.");
    }
  }
}
