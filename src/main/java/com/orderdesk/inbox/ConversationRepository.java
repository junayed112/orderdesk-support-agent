package com.orderdesk.inbox;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** {@code conversation}: one row per {@code (tenant, from_e164)}. */
@Repository
public class ConversationRepository {

  private final JdbcClient jdbc;

  public ConversationRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  /**
   * Creates the conversation if it does not exist. The {@code where not exists} matters: a plain
   * {@code insert … on conflict do nothing} waits for any open transaction that has updated the
   * existing row (the processing of another event of this conversation), which would block every
   * redelivery and every new message until that processing commits. The MVCC read sees the
   * committed row and skips the insert; {@code on conflict} still covers two first messages at
   * once.
   */
  public void ensure(String tenant, String fromE164, Instant now) {
    jdbc.sql(
            """
            insert into conversation (tenant, from_e164, last_seq, handover_open, created_at, updated_at)
            select :tenant, :from, 0, false, :now, :now
            where not exists (select 1 from conversation where tenant = :tenant and from_e164 = :from)
            on conflict (tenant, from_e164) do nothing
            """)
        .param("tenant", tenant)
        .param("from", fromE164)
        .param("now", utc(now))
        .update();
  }

  /**
   * Takes the conversation's turn until the transaction ends (F06), or returns false at once if
   * another event of the conversation holds it. Not a blocking wait: a copy waiting for its turn
   * must commit lease renewals in between (see {@link ConversationService}).
   */
  public boolean tryLock(String tenant, String fromE164) {
    return Boolean.TRUE.equals(
        jdbc.sql("select pg_try_advisory_xact_lock(hashtext(:key))")
            .param("key", "conv:" + tenant + ":" + fromE164)
            .query(Boolean.class)
            .single());
  }

  /**
   * Read under the conversation's advisory lock. {@code for no key update} (not {@code for update})
   * so that new events of this conversation can still be stored meanwhile: their foreign-key check
   * takes a key-share lock, which {@code for update} would block.
   */
  public int lastSeqForUpdate(String tenant, String fromE164) {
    return jdbc.sql(
            "select last_seq from conversation where tenant = :tenant and from_e164 = :from for no key update")
        .param("tenant", tenant)
        .param("from", fromE164)
        .query(Integer.class)
        .single();
  }

  public void setLastSeq(String tenant, String fromE164, int lastSeq, Instant now) {
    jdbc.sql(
            "update conversation set last_seq = :seq, updated_at = :now where tenant = :tenant and from_e164 = :from")
        .param("seq", lastSeq)
        .param("now", utc(now))
        .param("tenant", tenant)
        .param("from", fromE164)
        .update();
  }

  private static OffsetDateTime utc(Instant at) {
    return OffsetDateTime.ofInstant(at, ZoneOffset.UTC);
  }
}
