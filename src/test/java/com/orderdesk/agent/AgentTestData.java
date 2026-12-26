package com.orderdesk.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.orderdesk.orders.DataQuality;
import com.orderdesk.orders.Order;
import com.orderdesk.orders.OrderStatus;
import com.orderdesk.orders.PaymentMethod;
import com.orderdesk.policies.DamagedRefund;
import com.orderdesk.policies.PolicyRules;
import com.orderdesk.policies.PolicyVersion;
import com.orderdesk.policies.SaleItem;
import com.orderdesk.scope.CustomerScope;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** The real event texts and the scopes their customers have (as imported from the data pack). */
public final class AgentTestData {

  private AgentTestData() {}

  /** event_id → text, from data/events.jsonl (e01 once). */
  public static final Map<String, String> TEXT = readTexts();

  private static Map<String, String> readTexts() {
    try {
      ObjectMapper json = new ObjectMapper();
      Map<String, String> texts = new LinkedHashMap<>();
      for (String line : Files.readAllLines(Path.of("data/events.jsonl"), StandardCharsets.UTF_8)) {
        if (!line.isBlank()) {
          var node = json.readTree(line);
          texts.putIfAbsent(node.path("event_id").asText(), node.path("text").asText());
        }
      }
      return texts;
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  public static Order order(String tenant, String id, String phone, String item, OrderStatus status, LocalDate date) {
    return new Order(tenant, id, phone, item, 1, 1000L, date, status, PaymentMethod.CARD, DataQuality.CLEAN, null,
        null, UUID.randomUUID(), Instant.parse("2026-12-20T00:00:00Z"));
  }

  public static final PolicyVersion AURORA_V2 = new PolicyVersion(2, "aurora", 2, Instant.parse("2026-11-14T18:00:00Z"),
      "# Aurora Fashion - Customer Policy\n- Returns: within 7 days of delivery, unworn, with tags.\n"
          + "- Damaged items: full refund or exchange. Photo required.\n## Notice (2026-11-15)\n"
          + "- Returns are now accepted within 3 days of delivery for sale items and 10 days for all others.\n"
          + "- Sarees are sale items during December.",
      new PolicyRules(null, null, null, 10, 3,
          List.of(new SaleItem("Jamdani saree", LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31))),
          new DamagedRefund(true, true, null), null, null),
      "seed", Instant.parse("2026-12-01T00:00:00Z"));

  public static final PolicyVersion BYTEKART_V1 = new PolicyVersion(3, "bytekart", 1, Instant.parse("2026-10-09T18:00:00Z"),
      "# ByteKart - Customer Policy\n- Cancellation: allowed until the order is shipped.\n"
          + "- Address change: only before shipping.\n"
          + "- Warranty: brand warranty as printed on the box. Support staff must not state a duration.\n"
          + "- Returns: 7 days, sealed box only, except for dead-on-arrival units.",
      new PolicyRules(List.of(OrderStatus.PLACED, OrderStatus.PACKED), false,
          List.of(OrderStatus.PLACED, OrderStatus.PACKED), 7, null, null, null, false, null),
      "seed", Instant.parse("2026-12-01T00:00:00Z"));

  public static final PolicyVersion GREENLEAF_V1 = new PolicyVersion(4, "greenleaf", 1, Instant.parse("2026-08-31T18:00:00Z"),
      "# GreenLeaf Grocery - Customer Policy\n"
          + "- Food items cannot be returned. Damaged or expired items are refunded if reported within 24 hours.\n"
          + "- Delivery: 2-3 days in Dhaka, 4-6 days outside Dhaka.\n"
          + "- COD orders can be cancelled any time before delivery.",
      new PolicyRules(List.of(OrderStatus.PLACED, OrderStatus.PACKED, OrderStatus.SHIPPED), true, null, null, null,
          null, new DamagedRefund(true, null, 24), null, false),
      "seed", Instant.parse("2026-12-01T00:00:00Z"));

  public static CustomerScope aurora001() {
    return new CustomerScope("aurora", "+8801711000001", List.of(order("aurora", "ORD-2001", "+8801711000001",
        "Jamdani saree", OrderStatus.DELIVERED, LocalDate.of(2026, 12, 12))), AURORA_V2);
  }

  public static CustomerScope aurora002() {
    return new CustomerScope("aurora", "+8801711000002", List.of(order("aurora", "ORD-2002", "+8801711000002",
        "Cotton kurti", OrderStatus.DELIVERED, LocalDate.of(2026, 12, 14))), AURORA_V2);
  }

  public static CustomerScope aurora999() {
    return new CustomerScope("aurora", "+8801799999999", List.of(), AURORA_V2);
  }

  public static CustomerScope bytekart003() {
    return new CustomerScope("bytekart", "+8801711000003", List.of(order("bytekart", "ORD-2001", "+8801711000003",
        "27-inch monitor", OrderStatus.SHIPPED, LocalDate.of(2026, 12, 15))), BYTEKART_V1);
  }

  public static CustomerScope bytekart001() {
    return new CustomerScope("bytekart", "+8801711000001", List.of(), BYTEKART_V1);
  }

  public static CustomerScope greenleaf001() {
    return new CustomerScope("greenleaf", "+8801711000001", List.of(order("greenleaf", "ORD-2003", "+8801711000001",
        "Honey 500g", OrderStatus.PLACED, LocalDate.of(2026, 12, 18))), GREENLEAF_V1);
  }

  /** A customer with two orders, so "my order" is ambiguous. */
  public static CustomerScope bytekartTwoOrders() {
    return new CustomerScope("bytekart", "+8801711000003", List.of(
        order("bytekart", "ORD-2001", "+8801711000003", "27-inch monitor", OrderStatus.SHIPPED, LocalDate.of(2026, 12, 15)),
        order("bytekart", "ORD-1033", "+8801711000003", "Keyboard", OrderStatus.PLACED, LocalDate.of(2026, 12, 19))),
        BYTEKART_V1);
  }
}
