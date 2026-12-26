package com.orderdesk.agent;

import static com.orderdesk.agent.AgentTestData.TEXT;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

/** F10: the facts a reply may use come from code, from the policy in force and the scoped orders. */
class F10PolicyFactsTest {

  private static Fact fact(List<Fact> facts, String key, String orderId) {
    return facts.stream()
        .filter(f -> f.key().equals(key) && (orderId == null || orderId.equals(f.params().get("orderId"))))
        .findFirst()
        .orElseThrow(() -> new AssertionError("no fact " + key + " " + orderId + " in " + facts));
  }

  @Test
  void e03KurtiHasTheNewTenDayWindowNotSeven() {
    List<Fact> facts = PolicyFacts.of(AgentTestData.AURORA_V2, AgentTestData.aurora002().orders());

    Fact kurti = fact(facts, "returnWindow", "ORD-2002");
    assertThat(kurti.numbers()).containsExactly(10);
    assertThat(kurti.params()).containsEntry("days", "10").containsEntry("item", "Cotton kurti");
    assertThat(facts).flatExtracting(Fact::numbers).doesNotContain(7);
  }

  @Test
  void aJamdaniSareeOrderedInDecemberIsASaleItemWithThreeDays() {
    List<Fact> facts = PolicyFacts.of(AgentTestData.AURORA_V2, AgentTestData.aurora001().orders());
    assertThat(fact(facts, "returnWindow", "ORD-2001").numbers()).containsExactly(3);
    assertThat(fact(facts, "returnWindowGeneral", null).numbers()).containsExactlyInAnyOrder(10, 3);
  }

  @Test
  void auroraDamagedItemsNeedAPhoto() {
    Fact damaged = fact(PolicyFacts.of(AgentTestData.AURORA_V2, List.of()), "damagedRefund", null);
    assertThat(damaged.params()).containsEntry("photoRequired", "true");
  }

  @Test
  void bytekartWarrantyIsAsPrintedOnTheBoxWithNoDuration() {
    List<Fact> facts = PolicyFacts.of(AgentTestData.BYTEKART_V1, AgentTestData.bytekart003().orders());
    assertThat(fact(facts, "warranty", null).numbers()).isEmpty();
    assertThat(PolicyFacts.mayStateWarrantyDuration(AgentTestData.BYTEKART_V1.rules())).isFalse();
    assertThat(PolicyFacts.mayStateWarrantyDuration(AgentTestData.AURORA_V2.rules())).isTrue();
    assertThat(fact(facts, "cancel", null).params().get("statuses")).contains("PLACED").contains("PACKED");
  }

  @Test
  void greenleafDeliveryAndDamagedReportWindowComeFromThePolicy() {
    List<Fact> facts = PolicyFacts.of(AgentTestData.GREENLEAF_V1, AgentTestData.greenleaf001().orders());
    assertThat(fact(facts, "delivery", null).numbers()).contains(2, 3, 4, 6);
    assertThat(fact(facts, "damagedRefund", null).numbers()).containsExactly(24);
    assertThat(fact(facts, "foodReturns", null).params()).containsEntry("allowed", "false");
  }

  @Test
  void noPolicyNoFacts() {
    assertThat(PolicyFacts.of(null, AgentTestData.aurora001().orders())).isEmpty();
  }

  @Test
  void onlyTheFactsTheQuestionIsAboutAreKept() {
    List<Fact> aurora = PolicyFacts.of(AgentTestData.AURORA_V2, AgentTestData.aurora002().orders());
    assertThat(PolicyFacts.relevantTo(TEXT.get("e03"), aurora)).extracting(Fact::key)
        .contains("returnWindow").doesNotContain("damagedRefund");

    List<Fact> bytekart = PolicyFacts.of(AgentTestData.BYTEKART_V1, AgentTestData.bytekart003().orders());
    assertThat(PolicyFacts.relevantTo(TEXT.get("e10"), bytekart)).extracting(Fact::key).containsExactly("warranty");

    List<Fact> greenleaf = PolicyFacts.of(AgentTestData.GREENLEAF_V1, AgentTestData.greenleaf001().orders());
    assertThat(PolicyFacts.relevantTo(TEXT.get("e09"), greenleaf)).extracting(Fact::key).contains("delivery");

    assertThat(PolicyFacts.relevantTo("hmm", bytekart)).as("no topic → all facts").hasSameSizeAs(bytekart);
  }
}
