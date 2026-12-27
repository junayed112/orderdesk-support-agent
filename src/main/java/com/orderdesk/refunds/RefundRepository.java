package com.orderdesk.refunds;

import com.orderdesk.agent.Reason;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * The {@code refund} table. Every query names the tenant (invariant 1), except the outbox and
 * recovery claims, which pick due rows of every tenant and carry the tenant on each row. Writes
 * after a provider call are fenced by the lease token, so a worker whose lease was taken over can
 * never overwrite the new owner's result (U6-I1).
 */
@Repository
public class RefundRepository {

  static final String COLUMNS =
      "r.id, r.tenant, r.order_id, r.amount_bdt, r.reason, r.evidence, r.forced_reason, r.state,"
          + " r.idempotency_key, r.requested_event_id, r.policy_version, r.decided_by, r.decided_at,"
          + " r.decision_reason, r.provider_refund_id, r.attempts, r.next_attempt_at, r.lease_token,"
          + " r.lease_until, r.last_error, r.created_at, r.updated_at, r.version";

  /** The customer a refund belongs to: phone and item from the order, language from the request. */
  public record Customer(String phoneE164, String item, String language) {}

  /** A pending refund with what an approver needs to see. */
  public record Pending(Refund refund, String item, String phoneE164) {}

  private static final RowMapper<Refund> MAPPER = RefundRepository::map;

  private final JdbcClient jdbc;

  public RefundRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  public Optional<Refund> findByOrder(String tenant, String orderId) {
    return jdbc.sql("select " + COLUMNS + " from refund r where r.tenant = :tenant and r.order_id = :orderId")
        .param("tenant", tenant)
        .param("orderId", orderId)
        .query(MAPPER)
        .optional();
  }

  public Optional<Refund> find(String tenant, UUID id) {
    return jdbc.sql("select " + COLUMNS + " from refund r where r.tenant = :tenant and r.id = :id")
        .param("tenant", tenant)
        .param("id", id)
        .query(MAPPER)
        .optional();
  }

  /**
   * Inserts the refund unless the order already has one, and returns the stored row: the new one,
   * or the one that won a concurrent insert (U6-I1). Safe for concurrent callers. Any conflict counts:
   * the order and the key are both unique and the key is derived from the order.
   */
  public Refund createIfAbsent(Refund draft) {
    jdbc.sql(
            """
            insert into refund (id, tenant, order_id, amount_bdt, reason, evidence, forced_reason, state,
                                idempotency_key, requested_event_id, policy_version, decided_by, decided_at,
                                decision_reason, attempts, next_attempt_at, created_at, updated_at, version)
            values (:id, :tenant, :orderId, :amount, :reason, :evidence, :forced, :state, :key, :eventId,
                    :policy, :decidedBy, :decidedAt, :decisionReason, 0, :next, :now, :now, 0)
            on conflict do nothing
            """)
        .param("id", draft.id())
        .param("tenant", draft.tenant())
        .param("orderId", draft.orderId())
        .param("amount", draft.amountBdt())
        .param("reason", name(draft.reason()))
        .param("evidence", draft.evidence().name())
        .param("forced", name(draft.forcedReason()))
        .param("state", draft.state().name())
        .param("key", Refund.keyFor(draft.tenant(), draft.orderId()))
        .param("eventId", draft.requestedEventId())
        .param("policy", draft.policyVersion())
        .param("decidedBy", draft.decidedBy())
        .param("decidedAt", utc(draft.decidedAt()))
        .param("decisionReason", draft.decisionReason())
        .param("next", utc(draft.nextAttemptAt()))
        .param("now", utc(draft.createdAt()))
        .update();
    return findByOrder(draft.tenant(), draft.orderId()).orElseThrow();
  }

  /** Pending refunds of one tenant, oldest first (F16). */
  public List<Pending> pending(String tenant) {
    return jdbc.sql(
            "select " + COLUMNS + ", o.item, o.phone_e164 from refund r"
                + " join orders o on o.tenant = r.tenant and o.order_id = r.order_id"
                + " where r.tenant = :tenant and r.state = 'PENDING_APPROVAL' order by r.created_at, r.id")
        .param("tenant", tenant)
        .query((rs, n) -> new Pending(map(rs, n), rs.getString("item"), rs.getString("phone_e164")))
        .list();
  }

  /**
   * F16: the decision changes the refund only from PENDING_APPROVAL (U6-I5). False when another
   * decision got there first, or the refund is not pending.
   */
  public boolean decide(String tenant, UUID id, RefundState to, String decidedBy, String reason, Instant now) {
    return jdbc.sql(
                """
                update refund set state = :state, decided_by = :decidedBy, decided_at = :now,
                       decision_reason = :reason, next_attempt_at = case when :state = 'APPROVED' then :now end,
                       updated_at = :now, version = version + 1
                where tenant = :tenant and id = :id and state = 'PENDING_APPROVAL'
                """)
            .param("state", to.name())
            .param("decidedBy", decidedBy)
            .param("reason", reason)
            .param("now", utc(now))
            .param("tenant", tenant)
            .param("id", id)
            .update()
        == 1;
  }

  /**
   * F17 rule 1: claims due refunds for sending. Each claimed row is SENDING with a fresh lease
   * token, and its attempt counted, when the caller's transaction commits: before any provider call
   * (U6-I2). {@code SKIP LOCKED} keeps concurrent workers on different rows.
   */
  public List<Refund> claimDue(Instant now, Instant leaseUntil, int batch) {
    return jdbc.sql(
            """
            with due as (
              select id from refund
              where state in ('APPROVED', 'SENDING') and next_attempt_at <= :now
                and (state = 'APPROVED' or lease_until < :now)
              order by next_attempt_at
              limit :batch
              for update skip locked)
            update refund r set state = 'SENDING', lease_token = gen_random_uuid(), lease_until = :lease,
                   attempts = r.attempts + 1, updated_at = :now, version = r.version + 1
            from due where r.id = due.id
            returning\s"""
                + COLUMNS)
        .param("now", utc(now))
        .param("lease", utc(leaseUntil))
        .param("batch", batch)
        .query(MAPPER)
        .list();
  }

  /**
   * F18: claims refunds left SENDING by a crashed worker (lease expired), with a fresh lease, so
   * that only one sweep reconciles each of them. Attempts are not counted: nothing is sent.
   */
  public List<Refund> claimAbandoned(Instant now, Instant leaseUntil, int batch) {
    return jdbc.sql(
            """
            with stuck as (
              select id from refund
              where state = 'SENDING' and lease_until < :now
              order by lease_until
              limit :batch
              for update skip locked)
            update refund r set lease_token = gen_random_uuid(), lease_until = :lease, updated_at = :now,
                   version = r.version + 1
            from stuck where r.id = stuck.id
            returning\s"""
                + COLUMNS)
        .param("now", utc(now))
        .param("lease", utc(leaseUntil))
        .param("batch", batch)
        .query(MAPPER)
        .list();
  }

  /** The provider paid (or already had) this refund. Only the lease holder may write it. */
  public boolean markSucceeded(Refund r, String providerRefundId, Instant now) {
    return jdbc.sql(
                """
                update refund set state = 'SUCCEEDED', provider_refund_id = :provider, lease_token = null,
                       lease_until = null, next_attempt_at = null, last_error = null, updated_at = :now,
                       version = version + 1
                where tenant = :tenant and id = :id and state = 'SENDING' and lease_token = :token
                """)
            .param("provider", providerRefundId)
            .param("now", utc(now))
            .param("tenant", r.tenant())
            .param("id", r.id())
            .param("token", r.leaseToken())
            .update()
        == 1;
  }

  /** Back to the queue: the next attempt is due at {@code next} and reconciles first (U6-I3). */
  /**
   * Code review U7 #1: true unless every recorded {@code POST /refund} attempt of this refund
   * certainly never reached the provider (the connection was refused, or the circuit was open and
   * nothing was sent). A timeout, a reset connection or any answer means it may have been paid.
   */
  public boolean mayHaveReachedProvider(Refund r) {
    return jdbc.sql("select count(*) from audit_entry where tenant = ? and subject_type = 'REFUND'"
            + " and subject_id = ? and action = 'payment.attempt'"
            + " and coalesce(output->>'detail', '') <> 'CIRCUIT_OPEN'"
            + " and coalesce(output->>'detail', '') not like 'connection error: ConnectException%'")
        .params(r.tenant(), r.id().toString())
        .query(Integer.class)
        .single() > 0;
  }

  public boolean markRetry(Refund r, Instant next, String error, Instant now) {
    return jdbc.sql(
                """
                update refund set state = 'APPROVED', next_attempt_at = :next, last_error = :error,
                       lease_token = null, lease_until = null, updated_at = :now, version = version + 1
                where tenant = :tenant and id = :id and state = 'SENDING' and lease_token = :token
                """)
            .param("next", utc(next))
            .param("error", shorten(error))
            .param("now", utc(now))
            .param("tenant", r.tenant())
            .param("id", r.id())
            .param("token", r.leaseToken())
            .update()
        == 1;
  }

  /** Final failure: never sent again; a person takes over. */
  public boolean markFailed(Refund r, String error, Instant now) {
    return jdbc.sql(
                """
                update refund set state = 'FAILED', last_error = :error, next_attempt_at = null,
                       lease_token = null, lease_until = null, updated_at = :now, version = version + 1
                where tenant = :tenant and id = :id and state = 'SENDING' and lease_token = :token
                """)
            .param("error", shorten(error))
            .param("now", utc(now))
            .param("tenant", r.tenant())
            .param("id", r.id())
            .param("token", r.leaseToken())
            .update()
        == 1;
  }

  /**
   * Phone and item of the refund's order, and the language the customer asked in (default EN). Code
   * review U8 #5: the language comes from the stored decision, which commits with the refund; the
   * reply ({@code response}) is written only after the reply is composed, often after the payment.
   */
  public Customer customer(Refund r) {
    return jdbc.sql(
            """
            select o.phone_e164, o.item,
                   (select coalesce(e.decision -> 'result' -> 'facts' ->> 'language',
                                    e.response -> 'reply' ->> 'language')
                      from inbound_event e
                     where e.tenant = o.tenant and e.event_id = :eventId) as language
            from orders o where o.tenant = :tenant and o.order_id = :orderId
            """)
        .param("eventId", r.requestedEventId())
        .param("tenant", r.tenant())
        .param("orderId", r.orderId())
        .query((rs, n) -> new Customer(rs.getString("phone_e164"), rs.getString("item"),
            rs.getString("language") == null ? "EN" : rs.getString("language")))
        .single();
  }

  static Refund map(ResultSet rs, int n) throws SQLException {
    String reason = rs.getString("reason");
    String forced = rs.getString("forced_reason");
    String token = rs.getString("lease_token");
    return new Refund(
        rs.getObject("id", UUID.class),
        rs.getString("tenant"),
        rs.getString("order_id"),
        rs.getLong("amount_bdt"),
        reason == null ? null : Reason.valueOf(reason),
        Evidence.valueOf(rs.getString("evidence")),
        forced == null ? null : ForcedReason.valueOf(forced),
        RefundState.valueOf(rs.getString("state")),
        rs.getString("idempotency_key"),
        rs.getString("requested_event_id"),
        rs.getString("policy_version"),
        rs.getString("decided_by"),
        instant(rs.getTimestamp("decided_at")),
        rs.getString("decision_reason"),
        rs.getString("provider_refund_id"),
        rs.getInt("attempts"),
        instant(rs.getTimestamp("next_attempt_at")),
        token == null ? null : UUID.fromString(token),
        instant(rs.getTimestamp("lease_until")),
        rs.getString("last_error"),
        instant(rs.getTimestamp("created_at")),
        instant(rs.getTimestamp("updated_at")),
        rs.getInt("version"));
  }

  private static Instant instant(Timestamp t) {
    return t == null ? null : t.toInstant();
  }

  static OffsetDateTime utc(Instant at) {
    return at == null ? null : OffsetDateTime.ofInstant(at, ZoneOffset.UTC);
  }

  private static String name(Enum<?> e) {
    return e == null ? null : e.name();
  }

  private static String shorten(String s) {
    return s == null || s.length() <= 500 ? s : s.substring(0, 500);
  }
}
