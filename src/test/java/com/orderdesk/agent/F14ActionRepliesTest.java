package com.orderdesk.agent;

import static org.assertj.core.api.Assertions.assertThat;

import com.orderdesk.inbox.ReplyLanguage;
import com.orderdesk.scope.CustomerScope;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** U5 (Q1): every action outcome is told by a fixed template, in EN, BANGLISH and BN. */
class F14ActionRepliesTest {

  static final Set<ReplyKind> ACTION_KINDS = EnumSet.of(ReplyKind.ORDER_STATUS, ReplyKind.ORDER_UNCONFIRMED,
      ReplyKind.CANCEL_DONE, ReplyKind.CANCEL_REFUSED, ReplyKind.ADDRESS_CHANGED, ReplyKind.ADDRESS_REFUSED,
      ReplyKind.ADDRESS_NEEDED, ReplyKind.HANDOVER_OPENED, ReplyKind.HANDOVER_ALREADY_OPEN);

  private final ReplyTemplates templates = new ReplyTemplates(2);

  /** The facts each action kind is rendered with (the contract between actions and templates). */
  static List<Fact> sampleFacts(ReplyKind kind, CustomerScope scope) {
    return switch (kind) {
      case ORDER_STATUS -> List.of(new Fact("orderStatus", Map.of("item", "Honey 500g", "status", "PLACED"), List.of()));
      case CANCEL_REFUSED -> List.of(new Fact("cancelRefused", Map.of("status", "SHIPPED"), List.of()));
      case ADDRESS_CHANGED ->
          List.of(new Fact("addressChanged", Map.of("address", "House 7, Road 11, Banani"), List.of()));
      case ADDRESS_REFUSED -> List.of(new Fact("addressRefused", Map.of("status", "SHIPPED"), List.of()));
      case HANDOVER_OPENED, HANDOVER_ALREADY_OPEN ->
          List.of(new Fact("handover", Map.of("reason", "CUSTOMER_ASKED"), List.of()));
      // U6 refund replies
      case REFUND_PENDING -> List.of(new Fact("refund", Map.of("reason", "PHOTO_MISSING"), List.of()));
      case REFUND_REFUSED -> List.of(new Fact("refundRefused", Map.of("reason", "FOOD"), List.of()));
      case REFUND_NOT_DELIVERED -> List.of(new Fact("refundNotDelivered", Map.of("status", "SHIPPED"), List.of()));
      case REFUND_STATUS -> List.of(new Fact("refund", Map.of("status", "PENDING_APPROVAL"), List.of()));
      default -> List.of();
    };
  }

  private static ReplyFacts facts(ReplyKind kind, ReplyLanguage language, String orderId, List<Fact> facts) {
    return new ReplyFacts(kind, language, orderId, facts, false, "bytekart@v1");
  }

  private String render(ReplyKind kind, ReplyLanguage language, String orderId, List<Fact> facts) {
    return templates.render(facts(kind, language, orderId, facts));
  }

  @Test
  void everyActionKindIsTemplateOnlyAndTheModelKeepsOnlyItsKinds() {
    for (ReplyKind kind : ACTION_KINDS) {
      assertThat(kind.templateOnly()).as(kind.name()).isTrue();
    }
    for (ReplyKind kind : List.of(ReplyKind.INJECTION_REFUSED, ReplyKind.OTHER_PERSON_REFUSED,
        ReplyKind.ORDER_NOT_FOUND, ReplyKind.NO_ORDERS_ON_NUMBER, ReplyKind.SUPERSEDED_NOTED)) {
      assertThat(kind.templateOnly()).as(kind.name()).isTrue();
    }
    assertThat(ReplyKind.POLICY_ANSWER.templateOnly()).isFalse();
    assertThat(ReplyKind.GENERAL.templateOnly()).isFalse();
  }

  @Test
  void everyActionKindRendersInEveryLanguage() {
    CustomerScope scope = AgentTestData.bytekart003();
    for (ReplyKind kind : ACTION_KINDS) {
      for (ReplyLanguage language : ReplyLanguage.values()) {
        String text = render(kind, language, "ORD-2001", sampleFacts(kind, scope));
        assertThat(text).as(kind + "/" + language).isNotBlank().doesNotContain("{").doesNotContain("}");
        if (language == ReplyLanguage.BN) {
          assertThat(LanguageDetector.bengaliShare(text)).as(kind + " BN").isGreaterThanOrEqualTo(0.5);
        }
      }
    }
  }

  @Test
  void e09OrderStatusInBanglaWithTheDeliveryEstimate() {
    CustomerScope scope = AgentTestData.greenleaf001();
    List<Fact> facts = new java.util.ArrayList<>(sampleFacts(ReplyKind.ORDER_STATUS, scope));
    PolicyFacts.of(scope.policy(), scope.orders()).stream().filter(f -> f.key().equals("delivery")).forEach(facts::add);

    String bn = render(ReplyKind.ORDER_STATUS, ReplyLanguage.BN, "ORD-2003", facts);
    String en = render(ReplyKind.ORDER_STATUS, ReplyLanguage.EN, "ORD-2003", facts);

    assertThat(bn).contains("ORD-2003").containsAnyOf("২-৩", "2-3", "২–৩", "2–3");
    assertThat(LanguageDetector.bengaliShare(bn)).isGreaterThanOrEqualTo(0.5);
    assertThat(en).contains("ORD-2003").contains("Honey 500g").containsIgnoringCase("placed").contains("2-3");
  }

  @Test
  void anUnconfirmedOrderNamesNoStatus() {
    for (ReplyLanguage language : ReplyLanguage.values()) {
      String text = render(ReplyKind.ORDER_UNCONFIRMED, language, "ORD-1032", List.of());
      assertThat(text).as(language.name())
          .doesNotContainPattern("(?i)placed|packed|shipped|delivered|cancelled")
          .containsAnyOf("2", "২");
    }
  }

  @Test
  void aCancelRefusalUsesThePolicyWording() {
    assertThat(render(ReplyKind.CANCEL_REFUSED, ReplyLanguage.EN, "ORD-2001",
        sampleFacts(ReplyKind.CANCEL_REFUSED, null))).containsIgnoringCase("refuse the delivery")
        .containsIgnoringCase("return");
    assertThat(render(ReplyKind.CANCEL_REFUSED, ReplyLanguage.EN, "ORD-2001",
        List.of(new Fact("cancelRefused", Map.of("status", "DELIVERED"), List.of()))))
        .containsIgnoringCase("return").doesNotContainIgnoringCase("refuse the delivery");
  }

  @Test
  void e05AddressRefusalSaysOnlyBeforeShipping() {
    assertThat(render(ReplyKind.ADDRESS_REFUSED, ReplyLanguage.EN, "ORD-2001",
        sampleFacts(ReplyKind.ADDRESS_REFUSED, null))).containsIgnoringCase("before shipping");
  }

  @Test
  void anAddressChangeRepeatsTheNewAddress() {
    for (ReplyLanguage language : ReplyLanguage.values()) {
      assertThat(render(ReplyKind.ADDRESS_CHANGED, language, "ORD-1002", sampleFacts(ReplyKind.ADDRESS_CHANGED, null)))
          .as(language.name()).contains("House 7, Road 11, Banani").contains("ORD-1002");
    }
  }

  @Test
  void e11ACustomerWhoAskedGetsAnApologyAndTheReplyTime() {
    String en = render(ReplyKind.HANDOVER_OPENED, ReplyLanguage.EN, null, sampleFacts(ReplyKind.HANDOVER_OPENED, null));
    assertThat(en).containsIgnoringCase("sorry").contains("2");
    String again = render(ReplyKind.HANDOVER_ALREADY_OPEN, ReplyLanguage.EN, null,
        sampleFacts(ReplyKind.HANDOVER_ALREADY_OPEN, null));
    assertThat(again).containsIgnoringCase("sorry").containsIgnoringCase("already").contains("2");
  }

  @Test
  void aHandoverForAnotherReasonDoesNotBlameTheCustomer() {
    String en = render(ReplyKind.HANDOVER_OPENED, ReplyLanguage.EN, "ORD-1001",
        List.of(new Fact("handover", Map.of("reason", "POLICY_NOT_COVERED"), List.of())));
    assertThat(en).contains("2").containsIgnoringCase("person");
  }
}
