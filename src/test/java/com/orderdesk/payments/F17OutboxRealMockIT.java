package com.orderdesk.payments;

import static org.assertj.core.api.Assertions.assertThat;

import com.orderdesk.support.RealPaymentsTest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

/**
 * F17 against the real, unchanged {@code data/mock_payments.py}: 429s, 500s and 12-second late
 * answers are all survived, and every refund is paid exactly once at the provider. Synthetic orders
 * T17-* in this base's own database.
 */
class F17OutboxRealMockIT extends RealPaymentsTest {

  @Test
  void aHundredApprovedRefundsAreEachPaidExactlyOnce() {
    List<UUID> ids = new ArrayList<>();
    for (int i = 1; i <= 100; i++) {
      String order = String.format("T17-%03d", i);
      insertOrder("bytekart", order, String.format("+88017991%05d", i), "Power bank", 500 + i, "2026-12-18",
          "DELIVERED", "CARD");
      ids.add(insertApprovedRefund("bytekart", order, 500 + i));
    }

    await(Duration.ofMinutes(5), () -> count("select count(*) from refund where tenant = 'bytekart'"
        + " and order_id ~ '^T17-[0-9]{3}$' and state in ('APPROVED', 'SENDING')") == 0, "all refunds settled");

    assertThat(count("select count(*) from refund where order_id ~ '^T17-[0-9]{3}$' and state = 'SUCCEEDED'"))
        .isEqualTo(100);
    for (int i = 1; i <= 100; i++) {
      String order = String.format("T17-%03d", i);
      assertThat(providerRefunds("bytekart", order)).as(order).isEqualTo(1);
    }
    assertThat(count("select count(*) from outbound_message where tenant = 'bytekart' and cause = 'REFUND_PAID'"
        + " and refund_id in (select id from refund where order_id ~ '^T17-[0-9]{3}$')")).isEqualTo(100);

    // Plan: a summary of what the mock did, for build.md.
    String hundred = "(select id::text from refund where order_id ~ '^T17-[0-9]{3}$')";
    System.out.println("U6 100-refund summary: attempts by outcome = " + jdbc.sql(
            "select k || '=' || count(*) from (select coalesce(output ->> 'status', output ->> 'detail') as k"
                + " from audit_entry where action = 'payment.attempt' and subject_id in " + hundred + ") a"
                + " group by k order by k")
        .query(String.class).list()
        + ", reconciled = " + count("select count(*) from audit_entry where action = 'refund.reconciled'"
            + " and subject_id in " + hundred)
        + ", max attempts = " + count("select max(attempts) from refund where order_id ~ '^T17-[0-9]{3}$'"));
  }

  @Test
  void aHumanApprovalIsPaidByTheWorkerAndTheCustomerIsTold() {
    insertOrder("aurora", "T17-APR", "+8801799170001", "Denim jacket", 5800, "2026-12-18", "DELIVERED", "CARD");
    UUID id = insertRefund("aurora", "T17-APR", 5800, "PENDING_APPROVAL", "NONE", "OVER_LIMIT");

    assertThat(decide("alice", id, "APPROVE", "checked").getStatusCode()).isEqualTo(HttpStatus.OK);
    await(Duration.ofSeconds(90), () -> state(id).equals("SUCCEEDED"), "approved refund paid");

    assertThat(providerRefunds("aurora", "T17-APR")).isEqualTo(1);
    assertThat(outbound("aurora", id)).singleElement().satisfies(m -> {
      assertThat(m.get("cause")).isEqualTo("REFUND_PAID");
      assertThat(m.get("to_e164")).isEqualTo("+8801799170001");
    });
  }
}
