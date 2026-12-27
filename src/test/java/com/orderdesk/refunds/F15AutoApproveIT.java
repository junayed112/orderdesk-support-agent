package com.orderdesk.refunds;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.orderdesk.support.RealPaymentsTest;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * F15 rule 7 end to end against the real mock: BDT 2,000 or less, nothing missing → approved by
 * rule, paid once, and the customer is told. A synthetic greenleaf order (an ORD- id, as the intent
 * schema requires) dated today (Dhaka), so
 * damage "within 24 h" is provable; amount BDT 650.
 */
class F15AutoApproveIT extends RealPaymentsTest {

  private static final String PHONE = "+8801799150001";

  @Test
  void aSmallProvableRefundIsApprovedByRulePaidOnceAndTheCustomerIsTold() {
    String today = LocalDate.now(ZoneId.of("Asia/Dhaka")).toString();
    insertOrder("greenleaf", "ORD-9150001", PHONE, "Honey 500g", 650, today, "DELIVERED", "COD");
    refundRequest("ORD-9150001", "EN", "ORD-9150001", "DAMAGED");

    JsonNode r = send("u6-auto-1", "greenleaf", PHONE, 1, "the honey jar ORD-9150001 arrived broken, refund please");

    assertThat(action(r).path("result").asText()).isEqualTo("APPROVED");
    assertThat(text(r)).containsIgnoringCase("approved");
    UUID id = refundId("greenleaf", "ORD-9150001");
    Map<String, Object> row = refund("greenleaf", "ORD-9150001");
    assertThat(row.get("decided_by")).isEqualTo("rule:refund-auto-limit");
    assertThat(row.get("forced_reason")).isNull();

    await(Duration.ofSeconds(90), () -> state(id).equals("SUCCEEDED"), "refund paid");

    assertThat(refund("greenleaf", "ORD-9150001").get("provider_refund_id")).isNotNull();
    assertThat(providerRefunds("greenleaf", "ORD-9150001")).isEqualTo(1);
    assertThat(outbound("greenleaf", id)).singleElement().satisfies(m -> {
      assertThat(m.get("to_e164")).isEqualTo(PHONE);
      assertThat(m.get("cause")).isEqualTo("REFUND_PAID");
    });
    assertThat(audits("greenleaf", "refund.approved", id.toString())).singleElement()
        .satisfies(a -> assertThat(a.get("actor_id")).isEqualTo("rule:refund-auto-limit"));
  }
}
