package com.orderdesk.policies;

import static org.assertj.core.api.Assertions.assertThat;

import com.orderdesk.support.Containers;
import com.orderdesk.support.FixedClockConfig;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;

/**
 * Code review finding 5: the seed failed at startup (no policy files) and an admin then published a
 * future version. Seeding later must still create the seed versions, which are then in force for
 * the dates before the admin version. Own database.
 */
@SpringBootTest(
    properties = {
      "orderdesk.orders.import-on-startup=false",
      "orderdesk.policies.seed-dir=target/no-policy-files-here"
    })
@Import(FixedClockConfig.class)
class F03PolicySeedRecoveryIT {

  private static final PostgreSQLContainer<?> OWN_POSTGRES = Containers.newPostgres();

  static {
    OWN_POSTGRES.start();
  }

  @Autowired private PolicyService policies;

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    registry.add("spring.datasource.url", OWN_POSTGRES::getJdbcUrl);
    registry.add("spring.datasource.username", OWN_POSTGRES::getUsername);
    registry.add("spring.datasource.password", OWN_POSTGRES::getPassword);
  }

  @Test
  void seedStillRunsAfterAnAdminPublishedWhileTheSeedWasMissing() {
    assertThat(policies.list("greenleaf")).as("startup seed failed: no files").isEmpty();
    PolicyRules rules = PolicyRulesJson.parse("{\"foodReturnsAllowed\":false}");

    PolicyVersion admin =
        policies.publish(
            "greenleaf",
            new PolicyService.Draft(
                Instant.parse("2026-12-31T18:00:00Z"), "# GreenLeaf 2027", rules),
            "admin");
    List<PolicyVersion> seeded =
        policies.seed(
            "greenleaf",
            List.of(
                new PolicyService.Draft(
                    Instant.parse("2026-08-31T18:00:00Z"), "# GreenLeaf seed", rules)));

    assertThat(admin.label()).isEqualTo("greenleaf@v1");
    assertThat(seeded).extracting(PolicyVersion::label).containsExactly("greenleaf@v2");
    assertThat(policies.inForce("greenleaf", Instant.parse("2026-12-21T04:00:00Z")))
        .get()
        .extracting(PolicyVersion::label)
        .isEqualTo("greenleaf@v2");
    assertThat(policies.inForce("greenleaf", Instant.parse("2027-01-02T00:00:00Z")))
        .get()
        .extracting(PolicyVersion::label)
        .isEqualTo("greenleaf@v1");
    assertThat(
            policies.seed(
                "greenleaf",
                List.of(
                    new PolicyService.Draft(
                        Instant.parse("2026-08-31T18:00:00Z"), "again", rules))))
        .as("seeding twice does nothing")
        .isEmpty();
  }
}
