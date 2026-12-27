package com.orderdesk.inbox;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * {@code inbound_event}: always read and written by {@code (tenant, event_id)}. The copy that
 * processes an event holds a lease ({@code lease_until}, {@code lease_token}); every write after
 * the insert is fenced by that token.
 */
@Repository
public class InboxRepository {

  /** What a redelivery or the owner needs to know about the stored event. */
  public record StoredEvent(
      String bodyHash,
      ProcessingState state,
      Instant leaseUntil,
      UUID leaseToken,
      String response,
      String decision) {}

  private static final String SELECT =
      "select body_hash, state, lease_until, lease_token, response::text as response, decision::text as decision"
          + " from inbound_event where tenant = :tenant and event_id = :eventId";

  private final JdbcClient jdbc;

  public InboxRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  /** True when this call stored the event (and so owns its processing under {@code token}). */
  public boolean insertIfAbsent(
      InboundEvent e, Instant receivedAt, Instant leaseUntil, UUID token) {
    return jdbc.sql(
                """
                insert into inbound_event (tenant, event_id, from_e164, seq, sent_at, text, body_hash,
                                           received_at, state, lease_until, lease_token)
                values (:tenant, :eventId, :from, :seq, :sentAt, :text, :hash, :receivedAt, 'PROCESSING',
                        :lease, :token)
                on conflict (tenant, event_id) do nothing
                """)
            .param("tenant", e.tenant())
            .param("eventId", e.eventId())
            .param("from", e.fromE164())
            .param("seq", e.seq())
            .param("sentAt", utc(e.sentAt()))
            .param("text", e.text())
            .param("hash", e.bodyHash())
            .param("receivedAt", utc(receivedAt))
            .param("lease", utc(leaseUntil))
            .param("token", token)
            .update()
        == 1;
  }

  public Optional<StoredEvent> find(String tenant, String eventId) {
    return query(SELECT, tenant, eventId);
  }

  /** The row, locked until the transaction ends (the owner's check before it processes). */
  public Optional<StoredEvent> findForUpdate(String tenant, String eventId) {
    return query(SELECT + " for update", tenant, eventId);
  }

  /**
   * Held by the owner in its transactions (deciding, storing the reply). A crashed owner's
   * connection is gone, so its lock is gone too. Between those transactions (model calls) a live
   * owner is protected by its fresh lease, renewed before each phase and longer than the budget.
   */
  public void lockEvent(String tenant, String eventId) {
    jdbc.sql("select pg_advisory_xact_lock(2, hashtext(:key))")
        .param("key", tenant + ":" + eventId)
        .query()
        .singleRow();
  }

  public boolean tryLockEvent(String tenant, String eventId) {
    return Boolean.TRUE.equals(
        jdbc.sql("select pg_try_advisory_xact_lock(2, hashtext(:key))")
            .param("key", tenant + ":" + eventId)
            .query(Boolean.class)
            .single());
  }

  /**
   * Takes over a crashed copy: true for exactly one caller once the lease has expired (Q5). Call
   * inside a transaction that holds {@link #tryLockEvent}, so a live owner is never displaced.
   */
  public boolean claimExpired(
      String tenant, String eventId, Instant now, Instant newLease, UUID newToken) {
    return jdbc.sql(
                "update inbound_event set lease_until = :lease, lease_token = :token"
                    + " where tenant = :tenant and event_id = :eventId and state = 'PROCESSING'"
                    + " and lease_until < :now")
            .param("lease", utc(newLease))
            .param("token", newToken)
            .param("tenant", tenant)
            .param("eventId", eventId)
            .param("now", utc(now))
            .update()
        == 1;
  }

  /** One customer message, as an approver sees it (F16). */
  public record Message(int seq, String text, Instant at) {}

  /** The last messages of one customer of one tenant, oldest first. */
  public java.util.List<Message> recentMessages(String tenant, String fromE164, int limit) {
    java.util.List<Message> newestFirst = jdbc.sql(
            "select seq, text, sent_at from inbound_event where tenant = :tenant and from_e164 = :from"
                + " order by seq desc, received_at desc limit :limit")
        .param("tenant", tenant)
        .param("from", fromE164)
        .param("limit", limit)
        .query((rs, n) -> new Message(rs.getInt("seq"), rs.getString("text"), rs.getTimestamp("sent_at").toInstant()))
        .list();
    java.util.List<Message> out = new java.util.ArrayList<>(newestFirst);
    java.util.Collections.reverse(out);
    return out;
  }

  /** F18: events still PROCESSING after their lease expired (a crashed owner), oldest first. */
  public java.util.List<InboundEvent> expiredProcessing(Instant now, int limit) {
    return jdbc.sql(
            "select event_id, tenant, from_e164, seq, sent_at, text from inbound_event"
                + " where state = 'PROCESSING' and lease_until < :now order by lease_until limit :limit")
        .param("now", utc(now))
        .param("limit", limit)
        .query((rs, n) -> new InboundEvent(rs.getString("event_id"), rs.getString("tenant"),
            rs.getString("from_e164"), rs.getInt("seq"), rs.getTimestamp("sent_at").toInstant(), rs.getString("text")))
        .list();
  }

  /** Extends the lease while the owner waits for its turn; false if it is no longer the owner. */
  public boolean renewLease(String tenant, String eventId, UUID token, Instant newLease) {
    return jdbc.sql(
                "update inbound_event set lease_until = :lease where tenant = :tenant and event_id = :eventId"
                    + " and state = 'PROCESSING' and lease_token = :token")
            .param("lease", utc(newLease))
            .param("tenant", tenant)
            .param("eventId", eventId)
            .param("token", token)
            .update()
        == 1;
  }

  /** Gives the event up at once (database trouble), so a retry can take it over without waiting. */
  public void releaseLease(String tenant, String eventId, UUID token) {
    jdbc.sql(
            "update inbound_event set lease_until = to_timestamp(0) where tenant = :tenant"
                + " and event_id = :eventId and state = 'PROCESSING' and lease_token = :token")
        .param("tenant", tenant)
        .param("eventId", eventId)
        .param("token", token)
        .update();
  }

  /**
   * Stores the decision taken in the turn and renews the lease for the reply phase; false (and
   * nothing written) if {@code token} no longer owns the event.
   */
  public boolean storeDecision(
      String tenant, String eventId, UUID token, String decisionJson, Instant now, Instant newLease) {
    return jdbc.sql(
                "update inbound_event set decision = cast(:decision as jsonb), decided_at = :now,"
                    + " lease_until = :lease where tenant = :tenant and event_id = :eventId"
                    + " and state = 'PROCESSING' and lease_token = :token and decision is null")
            .param("decision", decisionJson)
            .param("now", utc(now))
            .param("lease", utc(newLease))
            .param("tenant", tenant)
            .param("eventId", eventId)
            .param("token", token)
            .update()
        == 1;
  }

  /** Stores the result; false (and nothing written) if {@code token} no longer owns the event. */
  public boolean complete(
      String tenant,
      String eventId,
      UUID token,
      Arrival arrival,
      EventStatus outcome,
      String responseJson,
      Instant now) {
    return jdbc.sql(
                """
                update inbound_event set state = 'DONE', lease_until = null, arrival = :arrival,
                       outcome = :outcome, response = cast(:response as jsonb), processed_at = :now
                where tenant = :tenant and event_id = :eventId and state = 'PROCESSING'
                  and lease_token = :token
                """)
            .param("arrival", arrival == null ? null : arrival.name())
            .param("outcome", outcome.name())
            .param("response", responseJson)
            .param("now", utc(now))
            .param("tenant", tenant)
            .param("eventId", eventId)
            .param("token", token)
            .update()
        == 1;
  }

  private Optional<StoredEvent> query(String sql, String tenant, String eventId) {
    return jdbc.sql(sql)
        .param("tenant", tenant)
        .param("eventId", eventId)
        .query((rs, n) -> {
          OffsetDateTime lease = rs.getObject("lease_until", OffsetDateTime.class);
          return new StoredEvent(
              rs.getString("body_hash"),
              ProcessingState.valueOf(rs.getString("state")),
              lease == null ? null : lease.toInstant(),
              rs.getObject("lease_token", UUID.class),
              rs.getString("response"),
              rs.getString("decision"));
        })
        .optional();
  }

  private static OffsetDateTime utc(Instant at) {
    return OffsetDateTime.ofInstant(at, ZoneOffset.UTC);
  }
}
