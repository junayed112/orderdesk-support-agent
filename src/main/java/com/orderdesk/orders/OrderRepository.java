package com.orderdesk.orders;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * The {@code orders} table. Every lookup takes the tenant: an order is identified by {@code
 * (tenant, order_id)} and there is deliberately no lookup by order id alone.
 */
@Repository
public class OrderRepository {

  private static final String COLUMNS =
      "tenant, order_id, phone_e164, item, qty, total_bdt, order_date, status, payment, data_quality,"
          + " cleaning_notes, delivery_address, import_id, updated_at";

  private final JdbcClient jdbc;
  private final NamedParameterJdbcTemplate named;

  public OrderRepository(JdbcClient jdbc, NamedParameterJdbcTemplate named) {
    this.jdbc = jdbc;
    this.named = named;
  }

  /** Inserts in one batch; joins the caller's transaction. */
  public void insertAll(List<Order> orders) {
    MapSqlParameterSource[] batch =
        orders.stream()
            .map(o ->
                new MapSqlParameterSource()
                    .addValue("tenant", o.tenant())
                    .addValue("orderId", o.orderId())
                    .addValue("phone", o.phoneE164())
                    .addValue("item", o.item())
                    .addValue("qty", o.qty())
                    .addValue("total", o.totalBdt())
                    .addValue("orderDate", o.orderDate())
                    .addValue("status", o.status().name())
                    .addValue("payment", o.payment().name())
                    .addValue("quality", o.dataQuality().name())
                    .addValue("notes", o.cleaningNotes())
                    .addValue("address", o.deliveryAddress())
                    .addValue("importId", o.importId())
                    .addValue("updatedAt", OffsetDateTime.ofInstant(o.updatedAt(), ZoneOffset.UTC)))
            .toArray(MapSqlParameterSource[]::new);
    named.batchUpdate(
        "insert into orders ("
            + COLUMNS
            + ") values (:tenant, :orderId, :phone, :item, :qty, :total,"
            + " :orderDate, :status, :payment, :quality, :notes, :address, :importId, :updatedAt)",
        batch);
  }

  /** All tenants together: used only to decide whether an import may run. */
  public long count() {
    return jdbc.sql("select count(*) from orders").query(Long.class).single();
  }

  public Optional<Order> find(String tenant, String orderId) {
    return jdbc.sql(
            "select " + COLUMNS + " from orders where tenant = :tenant and order_id = :orderId")
        .param("tenant", tenant)
        .param("orderId", orderId)
        .query(OrderRepository::map)
        .optional();
  }

  /** One customer's orders in one tenant, newest first. */
  public List<Order> findByCustomer(String tenant, String phoneE164) {
    return jdbc.sql(
            "select "
                + COLUMNS
                + " from orders where tenant = :tenant and phone_e164 = :phone"
                + " order by order_date desc, order_id")
        .param("tenant", tenant)
        .param("phone", phoneE164)
        .query(OrderRepository::map)
        .list();
  }

  private static Order map(ResultSet rs, int row) throws SQLException {
    return new Order(
        rs.getString("tenant"),
        rs.getString("order_id"),
        rs.getString("phone_e164"),
        rs.getString("item"),
        rs.getInt("qty"),
        rs.getLong("total_bdt"),
        rs.getObject("order_date", java.time.LocalDate.class),
        OrderStatus.valueOf(rs.getString("status")),
        PaymentMethod.valueOf(rs.getString("payment")),
        DataQuality.valueOf(rs.getString("data_quality")),
        rs.getString("cleaning_notes"),
        rs.getString("delivery_address"),
        rs.getObject("import_id", java.util.UUID.class),
        rs.getObject("updated_at", OffsetDateTime.class).toInstant());
  }
}
