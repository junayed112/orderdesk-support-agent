package com.orderdesk.release;

import static org.assertj.core.api.Assertions.assertThat;

import com.orderdesk.support.Bash;
import com.orderdesk.support.Containers;
import com.orderdesk.support.FixedClockConfig;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.springframework.boot.test.web.server.LocalServerPort;

/**
 * F24: replay-events.sh against the real app. Every one of the 12 lines answers HTTP 200 (the third
 * line, e01 again, as a duplicate) and the script prints one result line per event.
 */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
      "orderdesk.admin.token=" + Containers.ADMIN_TOKEN,
      "orderdesk.webhook.secret=" + Containers.WEBHOOK_SECRET,
      "orderdesk.orders.report-path=target/test-reports/f24replayeventsit-cleaning-report.md"
    })
@Import(FixedClockConfig.class)
class F24ReplayEventsIT {

  // Own database: the script sends real events.jsonl lines and high seq values, which must not
  // leave duplicates or stale conversations behind in the shared test database (as U4 learned).
  private static final PostgreSQLContainer<?> OWN_POSTGRES = Containers.newPostgres();

  static {
    OWN_POSTGRES.start();
  }

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    registry.add("spring.datasource.url", OWN_POSTGRES::getJdbcUrl);
    registry.add("spring.datasource.username", OWN_POSTGRES::getUsername);
    registry.add("spring.datasource.password", OWN_POSTGRES::getPassword);
  }

  @LocalServerPort private int port;

  @Test
  void replayingTheTwelveEventsGetsTwelveAnswers() {
    Bash.Result r = Bash.run(Map.of("WEBHOOK_SECRET", Containers.WEBHOOK_SECRET),
        "scripts/replay-events.sh", "http://localhost:" + port);
    assertThat(r.exitCode()).as(r.output()).isZero();
    List<String> results = r.output().lines().filter(l -> l.matches("^e\\d\\d .*")).toList();
    assertThat(results).as(r.output()).hasSize(12).allSatisfy(l -> assertThat(l).contains(" 200 "));
    assertThat(results.get(2)).startsWith("e01 ").contains("DUPLICATE");
  }

  @Test
  void itRefusesWithoutTheSecret() {
    assertThat(Bash.run(Map.of("WEBHOOK_SECRET", ""), "scripts/replay-events.sh", "http://localhost:" + port)
        .exitCode()).isNotZero();
  }
}
