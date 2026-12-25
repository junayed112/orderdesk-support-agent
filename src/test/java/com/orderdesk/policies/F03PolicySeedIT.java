package com.orderdesk.policies;

import static org.assertj.core.api.Assertions.assertThat;

import com.orderdesk.orders.OrderStatus;
import com.orderdesk.support.IntegrationTest;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Plan case 19 (Q3): the seed versions in the shared database. Read-only: other tests may add later
 * versions, so this test checks versions 1 and 2 by number, not the total.
 */
class F03PolicySeedIT extends IntegrationTest {

  @Autowired private PolicyService policies;

  private PolicyVersion version(String tenant, int n) {
    return policies.list(tenant).stream().filter(v -> v.version() == n).findFirst().orElseThrow();
  }

  @Test
  void auroraV1IsTheBasePolicyWithoutTheNotice() {
    PolicyVersion v1 = version("aurora", 1);

    assertThat(v1.label()).isEqualTo("aurora@v1");
    assertThat(v1.effectiveFrom())
        .isEqualTo(Instant.parse("2026-02-28T18:00:00Z")); // 2026-03-01 Dhaka
    assertThat(v1.createdBy()).isEqualTo("seed");
    assertThat(v1.text()).contains("within 7 days of delivery").doesNotContain("Notice");
    assertThat(v1.rules())
        .isEqualTo(
            new PolicyRules(
                null, null, null, 7, null, null, new DamagedRefund(true, true, null), null, null));
  }

  @Test
  void auroraV2IsTheNovemberNotice() {
    PolicyVersion v2 = version("aurora", 2);

    assertThat(v2.effectiveFrom())
        .isEqualTo(Instant.parse("2026-11-14T18:00:00Z")); // 2026-11-15 Dhaka
    assertThat(v2.text())
        .contains("Notice (2026-11-15)")
        .contains("Sarees are sale items during December");
    assertThat(v2.rules())
        .isEqualTo(
            new PolicyRules(
                null,
                null,
                null,
                10,
                3,
                List.of(
                    new SaleItem(
                        "Jamdani saree", LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31))),
                new DamagedRefund(true, true, null),
                null,
                null));
  }

  @Test
  void bytekartV1() {
    PolicyVersion v1 = version("bytekart", 1);

    assertThat(v1.effectiveFrom()).isEqualTo(Instant.parse("2026-10-09T18:00:00Z"));
    assertThat(v1.text()).contains("must not state a duration");
    assertThat(v1.rules())
        .isEqualTo(
            new PolicyRules(
                List.of(OrderStatus.PLACED, OrderStatus.PACKED),
                false,
                List.of(OrderStatus.PLACED, OrderStatus.PACKED),
                7,
                null,
                null,
                null,
                false,
                null));
  }

  @Test
  void greenleafV1() {
    PolicyVersion v1 = version("greenleaf", 1);

    assertThat(v1.effectiveFrom()).isEqualTo(Instant.parse("2026-08-31T18:00:00Z"));
    assertThat(v1.text()).contains("Food items cannot be returned");
    assertThat(v1.rules())
        .isEqualTo(
            new PolicyRules(
                List.of(OrderStatus.PLACED, OrderStatus.PACKED, OrderStatus.SHIPPED),
                true,
                null,
                null,
                null,
                null,
                new DamagedRefund(true, null, 24),
                null,
                false));
  }

  @Test
  void seedsAreAudited() {
    // One policy.published row per seeded version, by the seeder, citing the version label.
    for (String label : List.of("aurora@v1", "aurora@v2", "bytekart@v1", "greenleaf@v1")) {
      String tenant = label.substring(0, label.indexOf('@'));
      String body = getAsAdmin("/admin/audit?tenant=" + tenant + "&limit=500").getBody();
      assertThat(body)
          .contains("\"action\":\"policy.published\"")
          .contains("\"actorId\":\"system:policy-seed\"")
          .contains("\"subjectId\":\"" + label + "\"")
          .contains("\"policyVersion\":\"" + label + "\"");
    }
  }
}
