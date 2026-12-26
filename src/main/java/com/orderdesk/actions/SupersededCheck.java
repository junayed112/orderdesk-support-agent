package com.orderdesk.actions;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * F06 (U5 Q8): did a later event of the same conversation already act on this order? Any
 * state-changing action counts, whatever its result. Read from the stored decisions.
 */
@Component
public class SupersededCheck {

  private final JdbcClient jdbc;

  public SupersededCheck(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  public boolean laterEventActedOn(String tenant, String fromE164, int seq, String eventId, String orderId) {
    if (orderId == null) {
      return false;
    }
    return jdbc.sql(
            """
            select exists (
              select 1 from inbound_event e,
                   jsonb_array_elements(coalesce(e.decision -> 'result' -> 'actions', '[]'::jsonb)) a
              where e.tenant = :tenant and e.from_e164 = :from and e.seq > :seq and e.event_id <> :eventId
                and a ->> 'orderId' = :orderId
                and a ->> 'type' in ('CANCEL', 'ADDRESS_CHANGE', 'REFUND_REQUEST'))
            """)
        .param("tenant", tenant)
        .param("from", fromE164)
        .param("seq", seq)
        .param("eventId", eventId)
        .param("orderId", orderId)
        .query(Boolean.class)
        .single();
  }
}
