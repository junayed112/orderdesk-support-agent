package com.orderdesk.policies;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.orderdesk.orders.OrderStatus;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Plan case 17: structured rules bind strictly; anything invalid is refused. */
class F03PolicyRulesTest {

  @Test
  void fullRulesBind() {
    PolicyRules rules =
        PolicyRulesJson.parse(
            """
            {"cancelAllowedStatuses":["PLACED","PACKED"],"cancelRequiresCod":false,
             "addressChangeAllowedStatuses":["PLACED"],"returnWindowDays":10,
             "saleItemReturnWindowDays":3,
             "saleItems":[{"item":"Jamdani saree","from":"2026-12-01","to":"2026-12-31"}],
             "damagedRefund":{"allowed":true,"photoRequired":true,"reportWithinHours":24},
             "mayStateWarrantyDuration":false,"foodReturnsAllowed":false}
            """);

    assertThat(rules)
        .isEqualTo(
            new PolicyRules(
                List.of(OrderStatus.PLACED, OrderStatus.PACKED),
                false,
                List.of(OrderStatus.PLACED),
                10,
                3,
                List.of(
                    new SaleItem(
                        "Jamdani saree", LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31))),
                new DamagedRefund(true, true, 24),
                false,
                false));
  }

  @Test
  void emptyRulesMeanNothingIsCovered() {
    PolicyRules rules = PolicyRulesJson.parse("{}");

    assertThat(rules)
        .isEqualTo(new PolicyRules(null, null, null, null, null, null, null, null, null));
  }

  @Test
  void saleItemWithoutDatesIsAllowed() {
    PolicyRules rules = PolicyRulesJson.parse("{\"saleItems\":[{\"item\":\"Cotton kurti\"}]}");

    assertThat(rules.saleItems()).containsExactly(new SaleItem("Cotton kurti", null, null));
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "{\"returnWindowDay\":7}", // unknown field (typo)
        "{\"returnWindowDays\":-1}", // negative
        "{\"saleItemReturnWindowDays\":-3}",
        "{\"returnWindowDays\":\"seven\"}", // wrong type
        "{\"returnWindowDays\":7.5}", // a fraction must not become 7
        "{\"cancelRequiresCod\":1}", // a number is not a boolean
        "{\"saleItems\":[{\"item\":123}]}", // a number is not text
        "{\"cancelAllowedStatuses\":[\"SHIPPPED\"]}", // unknown status
        "{\"cancelAllowedStatuses\":[\"UNKNOWN\"]}", // UNKNOWN is not a real status
        "{\"saleItems\":[{\"item\":\"x\",\"from\":\"2026-12-31\",\"to\":\"2026-12-01\"}]}", // from
        // after
        // to
        "{\"saleItems\":[{\"from\":\"2026-12-01\"}]}", // item missing
        "{\"damagedRefund\":{\"allowed\":true,\"reportWithinHours\":-1}}",
        "{\"damagedRefund\":{\"photoRequired\":true}}", // allowed missing
        "[]", // not an object
        "not json"
      })
  void invalidRulesAreRefusedWithAReason(String json) {
    assertThatThrownBy(() -> PolicyRulesJson.parse(json))
        .isInstanceOfSatisfying(
            InvalidPolicyRulesException.class, e -> assertThat(e.errors()).isNotEmpty());
  }
}
