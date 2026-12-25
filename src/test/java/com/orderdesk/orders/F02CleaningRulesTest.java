package com.orderdesk.orders;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/** Plan cases 8 and 9: every cleaning rule on synthetic rows, and malformed files. */
class F02CleaningRulesTest {

  private static final String HEADER =
      "order_id,tenant,phone,item,qty,total_bdt,order_date,status,payment\r\n";
  private final OrderCsvCleaner cleaner =
      new OrderCsvCleaner(Set.of("aurora", "bytekart", "greenleaf"));

  private CleaningResult clean(String... rows) {
    return cleaner.clean(HEADER + String.join("\r\n", rows) + "\r\n");
  }

  private static Map<String, Order> byId(CleaningResult r) {
    return r.orders().stream().collect(Collectors.toMap(Order::orderId, Function.identity()));
  }

  private static List<ImportIssue> issues(CleaningResult r, String orderId) {
    return r.issues().stream().filter(i -> orderId.equals(i.orderId())).toList();
  }

  @Test
  void eachRuleGivesItsOutcome() {
    CleaningResult r =
        clean(
            " A1 , Aurora ,+8801711111111, Cotton kurti ,1,1450,2026-12-01, Placed ,BKASH", // trimmed: CLEAN
            "A2,evil,+8801711111111,Cotton kurti,1,1450,2026-12-01,placed,card", // unknown tenant
            "A3,aurora,+8801711111111,Cotton kurti,0,0,2026-12-01,placed,card", // qty 0
            "A4,aurora,12345,Cotton kurti,1,1450,2026-12-01,placed,card", // bad phone
            "A5,aurora,+8801711111111,Cotton kurti,1,1450,31/02/2026,placed,card", // bad date (Q5)
            "A6,aurora,+8801711111111,Cotton kurti,1,1450,2026-12-01,returned,card", // unknown
            // status (Q5)
            "A7,aurora,+8801711111111,Cotton kurti,1,1450,2026-12-01,placed,nagad", // unknown
            // payment (Q5)
            "A8,aurora,+8801711111111,Cotton kurti,2,3000,2026-12-01,placed,card", // price mismatch
            "A9,aurora,+8801711111111,Cotton kurti,1,1450,2026-12-01,placed,cod", // CLEAN
            "A10,aurora,+8801711111111,Denim jacket,1,2900,2026-12-01,placed,card", // conflicting...
            "A10,aurora,+8801711111111,Denim jacket,1,2800,2026-12-01,placed,card"); // ...duplicate
    // (Q6)

    Map<String, Order> orders = byId(r);

    assertThat(orders).containsOnlyKeys("A1", "A6", "A7", "A8", "A9");
    assertThat(orders.get("A1"))
        .satisfies(o -> {
          assertThat(o.tenant()).isEqualTo("aurora");
          assertThat(o.item()).isEqualTo("Cotton kurti");
          assertThat(o.status()).isEqualTo(OrderStatus.PLACED);
          assertThat(o.dataQuality()).isEqualTo(DataQuality.CLEAN);
        });
    assertThat(issues(r, "A2"))
        .singleElement()
        .satisfies(i -> {
          assertThat(i.outcome()).isEqualTo(IssueOutcome.REJECTED);
          assertThat(i.reason()).isEqualTo("unknown tenant evil");
        });
    assertThat(issues(r, "A3"))
        .singleElement()
        .extracting(ImportIssue::outcome)
        .isEqualTo(IssueOutcome.REJECTED);
    assertThat(issues(r, "A4"))
        .singleElement()
        .satisfies(i -> {
          assertThat(i.outcome()).isEqualTo(IssueOutcome.REJECTED);
          assertThat(i.reason()).isEqualTo("phone 12345 cannot be normalised");
        });
    assertThat(issues(r, "A5"))
        .singleElement()
        .satisfies(i -> {
          assertThat(i.outcome()).isEqualTo(IssueOutcome.REJECTED);
          assertThat(i.reason()).isEqualTo("order_date 31/02/2026 cannot be parsed");
        });
    assertThat(orders.get("A6"))
        .satisfies(o -> {
          assertThat(o.status()).isEqualTo(OrderStatus.UNKNOWN);
          assertThat(o.dataQuality()).isEqualTo(DataQuality.UNDECIDED);
          assertThat(o.cleaningNotes()).isEqualTo("status returned is unknown");
        });
    assertThat(orders.get("A7"))
        .satisfies(o -> {
          assertThat(o.payment()).isEqualTo(PaymentMethod.UNKNOWN);
          assertThat(o.dataQuality()).isEqualTo(DataQuality.UNDECIDED);
          assertThat(o.actionable()).isFalse();
        });
    assertThat(orders.get("A8"))
        .satisfies(o -> {
          assertThat(o.dataQuality()).isEqualTo(DataQuality.UNDECIDED);
          assertThat(o.cleaningNotes()).isEqualTo("total_bdt 3000 != qty 2 × unit price 1450");
        });
    assertThat(orders.get("A9").payment()).isEqualTo(PaymentMethod.COD);
    assertThat(issues(r, "A10"))
        .hasSize(2)
        .allSatisfy(i -> {
          assertThat(i.outcome()).isEqualTo(IssueOutcome.REJECTED);
          assertThat(i.reason()).startsWith("conflicting rows for aurora/A10");
        });

    assertThat(r.counts()).isEqualTo(new CleaningCounts(11, 5, 2, 0, 3, 6, 0));
  }

  @Test
  void duplicateDifferingOnlyInCaseIsExactAndOneRowIsKept() {
    // Code review finding 2: tenant, status and payment match case-insensitively, so must
    // duplicates.
    CleaningResult r =
        clean(
            "D1,aurora,+8801711111111,Cotton kurti,1,1450,2026-12-01,placed,bKash",
            "D1,Aurora,+8801711111111,Cotton kurti,1,1450,2026-12-01,PLACED,bkash");

    assertThat(r.orders()).singleElement().extracting(Order::orderId).isEqualTo("D1");
    assertThat(r.issues())
        .singleElement()
        .satisfies(i -> {
          assertThat(i.line()).isEqualTo(3);
          assertThat(i.outcome()).isEqualTo(IssueOutcome.FIXED);
          assertThat(i.reason()).isEqualTo("exact duplicate of line 2, dropped");
        });
    assertThat(r.counts().duplicatesDropped()).isEqualTo(1);
    assertThat(r.counts().rejected()).isZero();
  }

  @Test
  void unknownTenantRowStillReportsItsTenantAndId() {
    CleaningResult r = clean("X1,evil,+8801711111111,Cotton kurti,1,1450,2026-12-01,placed,card");
    assertThat(r.issues())
        .singleElement()
        .satisfies(i -> {
          assertThat(i.tenant()).isEqualTo("evil");
          assertThat(i.orderId()).isEqualTo("X1");
          assertThat(i.line()).isEqualTo(2);
        });
  }

  @Test
  void missingColumnIsMalformed() {
    assertThatThrownBy(() ->
            cleaner.clean(
                "order_id,tenant,phone,item,qty,total_bdt,order_date,status\r\nA,aurora,1,x,1,1,2026-12-01,placed\r\n"))
        .isInstanceOfSatisfying(
            MalformedCsvException.class, e -> assertThat(e.line()).isEqualTo(1));
  }

  @Test
  void renamedHeaderIsMalformed() {
    assertThatThrownBy(() ->
            cleaner.clean(
                HEADER.replace("total_bdt", "total")
                    + "A,aurora,+8801711111111,x,1,1,2026-12-01,placed,card\r\n"))
        .isInstanceOfSatisfying(
            MalformedCsvException.class, e -> assertThat(e.line()).isEqualTo(1));
  }

  @Test
  void rowWithTooFewFieldsIsMalformedAtItsLine() {
    assertThatThrownBy(() ->
            clean(
                "A1,aurora,+8801711111111,Cotton kurti,1,1450,2026-12-01,placed,card",
                "A2,aurora,+8801711111111,Cotton kurti,1,1450,2026-12-01,placed"))
        .isInstanceOfSatisfying(
            MalformedCsvException.class, e -> assertThat(e.line()).isEqualTo(3));
  }

  @Test
  void emptyFileIsMalformed() {
    assertThatThrownBy(() -> cleaner.clean("")).isInstanceOf(MalformedCsvException.class);
  }
}
