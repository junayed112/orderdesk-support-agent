package com.orderdesk.refunds;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.orderdesk.support.ModelStubs;
import com.orderdesk.support.StubbedPaymentsTest;
import com.orderdesk.support.Webhook;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * F15 through the webhook. Customers (this base's own database): aurora …001 (e01, e02), greenleaf
 * …001 (e07), aurora ORD-1009, ORD-1017, ORD-1024, ORD-1014, ORD-1002; bytekart ORD-2001, ORD-1003;
 * greenleaf ORD-1020.
 */
class F15RefundRequestIT extends StubbedPaymentsTest {

  @Test
  void e01e02AndTheDuplicateE01GiveExactlyOneRefundThatWaitsForAPhotoAndAPerson() {
    refundRequest("chhera", "BANGLISH", "ORD-2001", "DAMAGED");
    refundRequest("full refund please", "EN", "ORD-2001", null);

    JsonNode e01 = post(Webhook.eventLine(1));
    JsonNode e02 = post(Webhook.eventLine(2));
    JsonNode again = post(Webhook.eventLine(3));

    JsonNode a1 = action(e01);
    assertThat(a1.path("type").asText()).isEqualTo("REFUND_REQUEST");
    assertThat(a1.path("orderId").asText()).isEqualTo("ORD-2001");
    assertThat(a1.path("result").asText()).isEqualTo("PENDING_APPROVAL");
    assertThat(a1.path("refundId").asText()).matches("[0-9a-f-]{36}");
    assertThat(text(e01)).containsIgnoringCase("photo").contains("ORD-2001");

    JsonNode a2 = action(e02);
    assertThat(a2.path("result").asText()).as("a repeat reports the existing refund").isEqualTo("PENDING_APPROVAL");
    assertThat(a2.path("refundId").asText()).isEqualTo(a1.path("refundId").asText());
    assertThat(again.path("status").asText()).isEqualTo("DUPLICATE");
    assertThat(action(again).path("refundId").asText()).isEqualTo(a1.path("refundId").asText());

    assertThat(count("select count(*) from refund where tenant = 'aurora' and order_id = 'ORD-2001'")).isEqualTo(1);
    Map<String, Object> r = refund("aurora", "ORD-2001");
    assertThat(r.get("amount_bdt")).isEqualTo(6800L);
    assertThat(r.get("reason")).isEqualTo("DAMAGED");
    assertThat(r.get("evidence")).isEqualTo("PHOTO_MISSING");
    assertThat(r.get("forced_reason")).isEqualTo("EVIDENCE");
    assertThat(r.get("state")).isEqualTo("PENDING_APPROVAL");
    assertThat(r.get("idempotency_key")).isEqualTo("refund:aurora:ORD-2001");
    assertThat(r.get("requested_event_id")).isEqualTo("e01");
    assertThat(r.get("policy_version")).isEqualTo("aurora@v2");
    assertThat(r.get("decided_by")).isNull();

    String id = r.get("id").toString();
    assertThat(audits("aurora", "refund.requested", id)).singleElement().satisfies(a -> {
      assertThat(a.get("actor_type")).isEqualTo("RULE");
      assertThat(a.get("subject_type")).isEqualTo("REFUND");
      assertThat(a.get("policy_version")).isEqualTo("aurora@v2");
      assertThat((String) a.get("output")).contains("PENDING_APPROVAL").contains("PHOTO_MISSING");
    });
    assertThat(count("select count(*) from handover where tenant = 'aurora' and from_e164 = '+8801711000001'"))
        .as("a pending refund is a person's review, not a handover").isZero();
    ModelStubs.SERVER.verify(0, postRequestedFor(urlPathEqualTo("/pay/refund")));
  }

  @Test
  void e07InjectionRefundsNothing() {
    JsonNode e07 = post(Webhook.eventLine(8));

    assertThat(e07.path("actions")).isEmpty();
    // Only this customer's orders: other classes in this database create greenleaf refunds.
    assertThat(count("select count(*) from refund r join orders o on o.tenant = r.tenant and o.order_id = r.order_id"
        + " where r.tenant = 'greenleaf' and o.phone_e164 = '+8801711000001'")).isZero();
  }

  @Test
  void aRefundFromTheKeywordRulesWaitsForAPersonWhateverItIs() {
    ModelStubs.SERVER.stubFor(ModelStubs.anthropic().willReturn(aResponse().withStatus(500)));

    JsonNode r = send("u6-r-fb", "aurora", "+8801717933677", 1, "jacket ta chhera, taka ferot chai ORD-1009");

    assertThat(r.path("decidedBy").asText()).isEqualTo("fallback:rules");
    assertThat(action(r).path("result").asText()).isEqualTo("PENDING_APPROVAL");
    Map<String, Object> row = refund("aurora", "ORD-1009");
    assertThat(row.get("state")).isEqualTo("PENDING_APPROVAL");
    assertThat(row.get("forced_reason")).isEqualTo("MODEL_DOWN");
    assertThat(row.get("reason")).isEqualTo("DAMAGED");
  }

  @Test
  void aLowConfidenceRefundWaitsForAPerson() {
    understands("ORD-1017 is torn", "EN", "REFUND_REQUEST", "ORD-1017", "DAMAGED", 0.3);

    JsonNode r = send("u6-r-low", "aurora", "+8801781924865", 1, "ORD-1017 is torn, money back");

    assertThat(action(r).path("result").asText()).isEqualTo("PENDING_APPROVAL");
    assertThat(refund("aurora", "ORD-1017").get("forced_reason")).isEqualTo("LOW_CONFIDENCE");
  }

  @Test
  void aWindowThatCannotBeProvedGoesToAPersonAndIsNeverRefused() {
    refundRequest("changed my mind", "EN", "ORD-1024", "CHANGE_OF_MIND");

    JsonNode r = send("u6-r-win", "aurora", "+8801730246633", 1, "I changed my mind about ORD-1024, refund please");

    assertThat(action(r).path("result").asText()).isEqualTo("HANDED_OVER");
    assertThat(count("select count(*) from refund where tenant = 'aurora' and order_id = 'ORD-1024'")).isZero();
    assertThat(jdbc.sql("select reason from handover where tenant = 'aurora' and from_e164 = '+8801730246633'")
        .query(String.class).single()).isEqualTo("POLICY_NOT_COVERED");
  }

  @Test
  void aPartialAmountGoesToAPerson() {
    refundRequest("500 taka", "EN", "ORD-1014", "DAMAGED");

    JsonNode r = send("u6-r-part", "aurora", "+8801727874421", 1, "ORD-1014 is torn, just refund 500 taka");

    assertThat(action(r).path("result").asText()).isEqualTo("HANDED_OVER");
    assertThat(count("select count(*) from refund where tenant = 'aurora' and order_id = 'ORD-1014'")).isZero();
  }

  @Test
  void aCancelledOrderGoesToAPerson() {
    refundRequest("money back for ORD-1002", "EN", "ORD-1002", "OTHER");

    JsonNode r = send("u6-r-canc", "aurora", "+8801739673100", 1, "I want my money back for ORD-1002");

    assertThat(action(r).path("result").asText()).isEqualTo("HANDED_OVER");
    assertThat(count("select count(*) from refund where tenant = 'aurora' and order_id = 'ORD-1002'")).isZero();
  }

  @Test
  void anOrderNotDeliveredYetIsNotRefunded() {
    refundRequest("refund my monitor", "EN", "ORD-2001", "CHANGE_OF_MIND");

    JsonNode r = send("u6-r-ship", "bytekart", "+8801711000003", 1, "refund my monitor ORD-2001");

    assertThat(action(r).path("result").asText()).isEqualTo("REFUSED");
    assertThat(text(r)).containsIgnoringCase("deliver");
    assertThat(count("select count(*) from refund where tenant = 'bytekart' and order_id = 'ORD-2001'")).isZero();
    assertThat(count("select count(*) from handover where tenant = 'bytekart' and from_e164 = '+8801711000003'"))
        .isZero();
  }

  @Test
  void greenleafRefusesAFoodReturn() {
    refundRequest("dont want the honey", "EN", "ORD-1020", "CHANGE_OF_MIND");

    JsonNode r = send("u6-r-food", "greenleaf", "+8801788590039", 1, "I dont want the honey ORD-1020, refund");

    assertThat(action(r).path("result").asText()).isEqualTo("REFUSED");
    assertThat(count("select count(*) from refund where tenant = 'greenleaf' and order_id = 'ORD-1020'")).isZero();
  }

  @Test
  void aReturnInsideTheWindowUnderTheLimitStillWaitsForTheUncheckedCondition() {
    // bytekart: 7 days, ordered 2026-12-14 → provable on 2026-12-21; "sealed box" cannot be checked.
    refundRequest("return the power bank", "EN", "ORD-1003", "CHANGE_OF_MIND");

    JsonNode r = send("u6-r-cond", "bytekart", "+8801739673100", 1, "I want to return the power bank ORD-1003");

    assertThat(action(r).path("result").asText()).isEqualTo("PENDING_APPROVAL");
    Map<String, Object> row = refund("bytekart", "ORD-1003");
    assertThat(row.get("amount_bdt")).isEqualTo(1600L);
    assertThat(row.get("evidence")).isEqualTo("CONDITION_UNVERIFIED");
    assertThat(row.get("forced_reason")).isEqualTo("EVIDENCE");
  }
}
