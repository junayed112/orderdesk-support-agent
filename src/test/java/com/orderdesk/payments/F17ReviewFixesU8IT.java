package com.orderdesk.payments;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.stubbing.Scenario.STARTED;
import static com.orderdesk.payments.F17RefundOutboxWorkerIT.list;
import static com.orderdesk.payments.F17RefundOutboxWorkerIT.paid;
import static com.orderdesk.payments.F17RefundOutboxWorkerIT.posts;
import static com.orderdesk.payments.F17RefundOutboxWorkerIT.refundCall;
import static org.assertj.core.api.Assertions.assertThat;

import com.orderdesk.support.ModelStubs;
import com.orderdesk.support.StubbedPaymentsTest;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Code review U8 #4 and #5 (F17 outbox). #4: after a last POST that may have reached the provider
 * (timeout, or 200 without a refund id), one immediate "not listed" is not proof that nothing was
 * paid: the refund waits for a delayed reconcile and is FAILED only if that one finds nothing too.
 * #5: the REFUND_PAID message uses the language of the decision, which is committed with the refund,
 * not the reply, which is written later. max-attempts is 3 in this base. Orders: greenleaf
 * ORD-9181001..9181003.
 */
class F17ReviewFixesU8IT extends StubbedPaymentsTest {

  @Autowired RefundOutboxWorker worker;

  private UUID approved(String orderId, String phone) {
    insertOrder("greenleaf", orderId, phone, "Honey 500g", 650,
        LocalDate.ofInstant(clockNow(), ZoneId.of("Asia/Dhaka")).toString(), "DELIVERED", "COD");
    return insertApprovedRefund("greenleaf", orderId, 650);
  }

  private String openHandover(String phone) {
    return jdbc.sql("select reason from handover where tenant = 'greenleaf' and from_e164 = ? and status = 'OPEN'")
        .params(phone).query(String.class).optional().orElse(null);
  }

  private void rounds(UUID id, int n) {
    for (int i = 0; i < n; i++) {
      worker.runOnce();
      makeDue(id);
    }
  }

  private static String emptyList() {
    return "{\"refunds\":[]}";
  }

  @Test
  void theLastPostTimesOutAndTheRefundIsNotListedYet_itWaitsAndSucceedsOnTheDelayedReconcile() {
    UUID id = approved("ORD-9181001", "+8801799181001");
    ModelStubs.SERVER.stubFor(refundCall("ORD-9181001").willReturn(aResponse().withStatus(200).withFixedDelay(2500)));
    // Looks 1-3 (attempt 2, attempt 3, right after the last POST) see nothing; the 4th sees the refund.
    String[] states = {STARTED, "look2", "look3", "look4"};
    for (int i = 0; i < 3; i++) {
      ModelStubs.SERVER.stubFor(list("greenleaf", "ORD-9181001").inScenario("u8-4a").whenScenarioStateIs(states[i])
          .willSetStateTo(states[i + 1]).willReturn(okJson(emptyList())));
    }
    ModelStubs.SERVER.stubFor(list("greenleaf", "ORD-9181001").inScenario("u8-4a").whenScenarioStateIs("look4")
        .willReturn(okJson("{\"refunds\":[" + paid("greenleaf", "ORD-9181001", 650, "prov-9181001") + "]}")));

    rounds(id, 3);

    assertThat(state(id)).isEqualTo("APPROVED");
    assertThat(audits("greenleaf", "refund.failed", id.toString())).isEmpty();
    assertThat(audits("greenleaf", "refund.outcome_unknown", id.toString())).hasSize(1);
    assertThat(openHandover("+8801799181001")).isNull();
    assertThat(outbound("greenleaf", id)).noneMatch(m -> "REFUND_DELAYED".equals(m.get("cause")));

    rounds(id, 1);

    assertThat(state(id)).isEqualTo("SUCCEEDED");
    assertThat(refund("greenleaf", "ORD-9181001").get("provider_refund_id")).isEqualTo("prov-9181001");
    assertThat(audits("greenleaf", "refund.failed", id.toString())).isEmpty();
    assertThat(openHandover("+8801799181001")).isNull();
    ModelStubs.SERVER.verify(3, posts("ORD-9181001")); // never a fourth POST
  }

  @Test
  void theLastPostAnswers200WithoutAnId_itIsFailedOnlyAfterTheDelayedReconcileFindsNothing() {
    UUID id = approved("ORD-9181002", "+8801799181002");
    ModelStubs.SERVER.stubFor(refundCall("ORD-9181002").willReturn(okJson("{\"status\":\"ok\"}")));
    ModelStubs.SERVER.stubFor(list("greenleaf", "ORD-9181002").willReturn(okJson(emptyList())));

    rounds(id, 3);

    assertThat(state(id)).isEqualTo("APPROVED");
    assertThat(audits("greenleaf", "refund.failed", id.toString())).isEmpty();
    assertThat(openHandover("+8801799181002")).isNull();

    rounds(id, 1);

    assertThat(state(id)).isEqualTo("FAILED");
    assertThat(openHandover("+8801799181002")).isEqualTo("PAYMENT_FAILED");
    ModelStubs.SERVER.verify(3, posts("ORD-9181002"));
    // Code review U8 #7: the provider answered 200, so the person must check before paying by hand.
    String notes = jdbc.sql("select notes::text from handover where tenant = 'greenleaf' and from_e164 = ?"
        + " and status = 'OPEN'").params("+8801799181002").query(String.class).single();
    assertThat(notes).contains("may have reached the provider").contains("refund:greenleaf:ORD-9181002");
    assertThat(audits("greenleaf", "refund.failed", id.toString())).singleElement()
        .satisfies(a -> assertThat((String) a.get("output")).contains("\"mayHavePaid\": true"));
  }

  @Test
  void aBanglaCustomerIsToldInBanglaEvenWhenTheRefundIsPaidBeforeTheReplyIsStored() {
    String phone = "+8801799181003";
    UUID id = approved("ORD-9181003", phone);
    Timestamp now = Timestamp.from(clockNow());
    jdbc.sql("insert into conversation (tenant, from_e164, last_seq, created_at, updated_at)"
        + " values ('greenleaf', ?, 1, ?, ?) on conflict do nothing").params(phone, now, now).update();
    // Phase 2 committed: the decision is stored, the reply (response) is not written yet.
    jdbc.sql("insert into inbound_event (tenant, event_id, from_e164, seq, sent_at, text, body_hash, received_at,"
            + " state, decision, decided_at) values ('greenleaf', 'u8r5-e1', ?, 1, ?, 'মধু নষ্ট, টাকা ফেরত চাই',"
            + " 'x', ?, 'PROCESSING', cast(? as jsonb), ?)")
        .params(phone, now, now, "{\"result\":{\"facts\":{\"kind\":\"REFUND_APPROVED\",\"language\":\"BN\"}}}", now)
        .update();
    jdbc.sql("update refund set requested_event_id = 'u8r5-e1' where id = ?").params(id).update();
    ModelStubs.SERVER.stubFor(refundCall("ORD-9181003")
        .willReturn(okJson(paid("greenleaf", "ORD-9181003", 650, "prov-9181003"))));

    worker.runOnce();

    assertThat(state(id)).isEqualTo("SUCCEEDED");
    assertThat(outbound("greenleaf", id))
        .filteredOn(m -> "REFUND_PAID".equals(m.get("cause")))
        .singleElement()
        .satisfies(m -> assertThat(m.get("language")).isEqualTo("BN"));
  }
}
