package com.orderdesk.orders;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * The only writes to an imported order (U5). Each is a conditional update that names the expected
 * status, so a status changes at most once however many writers race (U5-I1). Identity is {@code
 * (tenant, order_id)}. Both join the caller's transaction and return the number of rows changed.
 */
@Repository
public class OrderActionRepository {

  private final JdbcClient jdbc;

  public OrderActionRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  public int cancelIfStatus(String tenant, String orderId, OrderStatus expected, Instant now) {
    return jdbc.sql(
            """
            update orders set status = 'CANCELLED', updated_at = :now
            where tenant = :tenant and order_id = :orderId and status = :expected
            """)
        .param("tenant", tenant)
        .param("orderId", orderId)
        .param("expected", expected.name())
        .param("now", OffsetDateTime.ofInstant(now, ZoneOffset.UTC))
        .update();
  }

  public int changeAddressIfStatus(
      String tenant, String orderId, OrderStatus expected, String address, Instant now) {
    return jdbc.sql(
            """
            update orders set delivery_address = :address, updated_at = :now
            where tenant = :tenant and order_id = :orderId and status = :expected
            """)
        .param("tenant", tenant)
        .param("orderId", orderId)
        .param("expected", expected.name())
        .param("address", address)
        .param("now", OffsetDateTime.ofInstant(now, ZoneOffset.UTC))
        .update();
  }
}
