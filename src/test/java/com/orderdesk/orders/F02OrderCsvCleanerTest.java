package com.orderdesk.orders;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** Plan cases 3 to 7: the client's real data/orders.csv, cleaned without a database. */
class F02OrderCsvCleanerTest {

  private static CleaningResult result;

  @BeforeAll
  static void cleanTheRealFile() throws Exception {
    String csv = Files.readString(Path.of("data/orders.csv"));
    result = new OrderCsvCleaner(Set.of("aurora", "bytekart", "greenleaf")).clean(csv);
  }

  private static Optional<Order> order(String tenant, String orderId) {
    return result.orders().stream()
        .filter(o -> o.tenant().equals(tenant) && o.orderId().equals(orderId))
        .findFirst();
  }

  private static List<ImportIssue> issuesOnLine(int line) {
    return result.issues().stream().filter(i -> i.line() == line).toList();
  }

  @Test
  void countsMatchTheDataProfile() {
    assertThat(result.counts()).isEqualTo(new CleaningCounts(185, 182, 39, 117, 26, 2, 1));
    assertThat(result.orders()).hasSize(182);
  }

  @Test
  void negativeTotalIsRejectedAndNotImported() {
    assertThat(issuesOnLine(7))
        .singleElement()
        .satisfies(i -> {
          assertThat(i.outcome()).isEqualTo(IssueOutcome.REJECTED);
          assertThat(i.tenant()).isEqualTo("aurora");
          assertThat(i.orderId()).isEqualTo("ORD-1005");
          assertThat(i.reason()).isEqualTo("total_bdt -13600 is not positive");
        });
    assertThat(order("aurora", "ORD-1005")).isEmpty();
    assertThat(order("bytekart", "ORD-1005"))
        .as("same id in another tenant is a different order")
        .isPresent();
  }

  @Test
  void impossibleCalendarDateIsRejected() {
    // line 72: ORD-1010,bytekart,01753464097,Power bank,3,4800,31/11/2026,delivered,COD (plan Q5)
    assertThat(issuesOnLine(72))
        .singleElement()
        .satisfies(i -> {
          assertThat(i.outcome()).isEqualTo(IssueOutcome.REJECTED);
          assertThat(i.reason()).isEqualTo("order_date 31/11/2026 cannot be parsed");
        });
    assertThat(order("bytekart", "ORD-1010")).isEmpty();
  }

  @Test
  void exactDuplicateIsDroppedAndTheFirstRowKept() {
    assertThat(issuesOnLine(182))
        .singleElement()
        .satisfies(i -> {
          assertThat(i.outcome()).isEqualTo(IssueOutcome.FIXED);
          assertThat(i.reason()).isEqualTo("exact duplicate of line 12, dropped");
        });
    assertThat(
            result.orders().stream()
                .filter(o -> o.tenant().equals("aurora") && o.orderId().equals("ORD-1010")))
        .singleElement()
        .satisfies(o -> {
          assertThat(o.status()).isEqualTo(OrderStatus.UNKNOWN);
          assertThat(o.dataQuality()).isEqualTo(DataQuality.UNDECIDED);
          assertThat(o.actionable()).isFalse();
        });
  }

  @Test
  void theFourEventOrdersAreImportedExactly() {
    assertThat(order("aurora", "ORD-2001"))
        .get()
        .satisfies(o -> {
          assertThat(o.phoneE164()).isEqualTo("+8801711000001");
          assertThat(o.item()).isEqualTo("Jamdani saree");
          assertThat(o.qty()).isEqualTo(1);
          assertThat(o.totalBdt()).isEqualTo(6800L);
          assertThat(o.orderDate()).isEqualTo(LocalDate.of(2026, 12, 12));
          assertThat(o.status()).isEqualTo(OrderStatus.DELIVERED);
          assertThat(o.payment()).isEqualTo(PaymentMethod.BKASH);
          assertThat(o.dataQuality()).isEqualTo(DataQuality.FIXED); // phone 01711000001
          assertThat(o.actionable()).isTrue();
        });
    assertThat(order("aurora", "ORD-2002"))
        .get()
        .satisfies(o -> {
          assertThat(o.phoneE164()).isEqualTo("+8801711000002");
          assertThat(o.totalBdt()).isEqualTo(1450L);
          assertThat(o.orderDate()).isEqualTo(LocalDate.of(2026, 12, 14));
          assertThat(o.status()).isEqualTo(OrderStatus.DELIVERED);
          assertThat(o.payment()).isEqualTo(PaymentMethod.CARD);
          assertThat(o.dataQuality()).isEqualTo(DataQuality.CLEAN);
        });
    assertThat(order("bytekart", "ORD-2001"))
        .get()
        .satisfies(o -> {
          assertThat(o.phoneE164()).isEqualTo("+8801711000003");
          assertThat(o.item()).isEqualTo("27-inch monitor");
          assertThat(o.totalBdt()).isEqualTo(24500L);
          assertThat(o.orderDate()).isEqualTo(LocalDate.of(2026, 12, 15));
          assertThat(o.status()).isEqualTo(OrderStatus.SHIPPED);
          assertThat(o.dataQuality()).isEqualTo(DataQuality.FIXED); // phone 8801711000003
        });
    assertThat(order("greenleaf", "ORD-2003"))
        .get()
        .satisfies(o -> {
          assertThat(o.phoneE164()).isEqualTo("+8801711000001");
          assertThat(o.item()).isEqualTo("Honey 500g");
          assertThat(o.qty()).isEqualTo(2);
          assertThat(o.totalBdt()).isEqualTo(1300L);
          assertThat(o.status()).isEqualTo(OrderStatus.PLACED);
          assertThat(o.payment()).isEqualTo(PaymentMethod.COD);
          assertThat(o.cleaningNotes()).isEqualTo("phone 01711-000001 -> +8801711000001");
        });
  }

  @Test
  void line186ReportLineIsExact() {
    assertThat(issuesOnLine(186))
        .singleElement()
        .extracting(ImportIssue::reportLine)
        .isEqualTo("line 186 ORD-2003 greenleaf FIXED phone 01711-000001 -> +8801711000001");
  }

  @Test
  void ambiguousSlashDateIsFixedWithTheAssumption() {
    // line 3: ORD-1001,aurora,01716252221,Denim jacket,3,8700,07/12/2026,placed,card
    assertThat(issuesOnLine(3))
        .singleElement()
        .satisfies(i -> {
          assertThat(i.outcome()).isEqualTo(IssueOutcome.FIXED);
          assertThat(i.reason())
              .isEqualTo(
                  "phone 01716252221 -> +8801716252221; date 07/12/2026 -> 2026-12-07 (assumed dd/MM)");
        });
  }

  @Test
  void blankStatusIsUndecided() {
    assertThat(result.orders().stream().filter(o -> o.dataQuality() == DataQuality.UNDECIDED))
        .hasSize(26)
        .allSatisfy(o -> {
          assertThat(o.status()).isEqualTo(OrderStatus.UNKNOWN);
          assertThat(o.cleaningNotes()).contains("status is blank");
          assertThat(o.actionable()).isFalse();
        });
  }

  @Test
  void sameOrderIdInThreeTenantsIsThreeOrders() {
    assertThat(result.orders().stream().filter(o -> o.orderId().equals("ORD-1000")))
        .extracting(Order::tenant)
        .containsExactlyInAnyOrder("aurora", "bytekart", "greenleaf");
  }

  @Test
  void everyIssueHasALineAndAReasonAndNoRejectedRowIsImported() {
    assertThat(result.issues())
        .allSatisfy(i -> {
          assertThat(i.line()).isBetween(2, 186);
          assertThat(i.reason()).isNotBlank();
          assertThat(i.raw()).isNotBlank();
        });
    result.issues().stream()
        .filter(i -> i.outcome() == IssueOutcome.REJECTED)
        .forEach(i -> assertThat(order(i.tenant(), i.orderId())).isEmpty());
  }
}
