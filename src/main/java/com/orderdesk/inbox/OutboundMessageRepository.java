package com.orderdesk.inbox;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** {@code outbound_message}: at most one per (refund, cause), however often it is attempted. */
@Repository
public class OutboundMessageRepository {

  private final JdbcClient jdbc;

  public OutboundMessageRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  /** True when this call stored the message; false when it was already written. */
  public boolean insertOnce(String tenant, String toE164, String text, ReplyLanguage language, String cause,
      UUID refundId, Instant now) {
    return jdbc.sql(
                """
                insert into outbound_message (id, tenant, to_e164, text, language, cause, refund_id, created_at)
                values (:id, :tenant, :to, :text, :language, :cause, :refundId, :now)
                on conflict (refund_id, cause) do nothing
                """)
            .param("id", UUID.randomUUID())
            .param("tenant", tenant)
            .param("to", toE164)
            .param("text", text)
            .param("language", language.name())
            .param("cause", cause)
            .param("refundId", refundId)
            .param("now", OffsetDateTime.ofInstant(now, ZoneOffset.UTC))
            .update()
        == 1;
  }

  public List<OutboundMessage> list(String tenant, int limit) {
    return jdbc.sql(
            "select id, tenant, to_e164, text, language, cause, refund_id, created_at from outbound_message"
                + " where tenant = :tenant order by created_at desc, id limit :limit")
        .param("tenant", tenant)
        .param("limit", limit)
        .query((rs, n) -> new OutboundMessage(rs.getObject("id", UUID.class), rs.getString("tenant"),
            rs.getString("to_e164"), rs.getString("text"), rs.getString("language"), rs.getString("cause"),
            rs.getObject("refund_id", UUID.class), rs.getTimestamp("created_at").toInstant()))
        .list();
  }
}
