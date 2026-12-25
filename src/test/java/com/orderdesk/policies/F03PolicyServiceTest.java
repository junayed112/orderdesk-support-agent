package com.orderdesk.policies;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Plan case 18: the version in force is the latest effective_from at or before the instant. */
class F03PolicyServiceTest {

  private static final PolicyRules NONE =
      new PolicyRules(null, null, null, null, null, null, null, null, null);

  private static PolicyVersion v(int version, String effectiveFrom) {
    return new PolicyVersion(
        version,
        "aurora",
        version,
        Instant.parse(effectiveFrom),
        "text v" + version,
        NONE,
        "seed",
        Instant.parse("2026-01-01T00:00:00Z"));
  }

  private final List<PolicyVersion> versions =
      List.of(
          v(1, "2026-02-28T18:00:00Z"), // 2026-03-01 Dhaka
          v(2, "2026-11-14T18:00:00Z"), // 2026-11-15 Dhaka
          v(3, "2026-12-31T18:00:00Z")); // 2027-01-01 Dhaka (future at test time)

  @Test
  void picksTheLatestVersionInForce() {
    assertThat(PolicyService.pickInForce(versions, Instant.parse("2026-12-21T04:00:00Z")))
        .get()
        .extracting(PolicyVersion::label)
        .isEqualTo("aurora@v2");
  }

  @Test
  void effectiveFromIsInclusive() {
    assertThat(PolicyService.pickInForce(versions, Instant.parse("2026-11-14T18:00:00Z")))
        .get()
        .extracting(PolicyVersion::version)
        .isEqualTo(2);
    assertThat(PolicyService.pickInForce(versions, Instant.parse("2026-11-14T17:59:59Z")))
        .get()
        .extracting(PolicyVersion::version)
        .isEqualTo(1);
  }

  @Test
  void futureVersionTakesOverAtItsDate() {
    assertThat(PolicyService.pickInForce(versions, Instant.parse("2026-12-31T18:00:00Z")))
        .get()
        .extracting(PolicyVersion::label)
        .isEqualTo("aurora@v3");
  }

  @Test
  void nothingInForceBeforeTheFirstVersion() {
    assertThat(PolicyService.pickInForce(versions, Instant.parse("2026-02-28T17:59:59Z")))
        .isEmpty();
    assertThat(PolicyService.pickInForce(List.of(), Instant.parse("2026-12-21T04:00:00Z")))
        .isEmpty();
  }

  @Test
  void sameEffectiveFromIsDecidedByTheHigherVersion() {
    List<PolicyVersion> tie = List.of(v(4, "2027-02-01T00:00:00Z"), v(5, "2027-02-01T00:00:00Z"));

    assertThat(PolicyService.pickInForce(tie, Instant.parse("2027-03-01T00:00:00Z")))
        .get()
        .extracting(PolicyVersion::version)
        .isEqualTo(5);
  }
}
