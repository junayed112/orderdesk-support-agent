package com.orderdesk.release;

import static org.assertj.core.api.Assertions.assertThat;

import com.orderdesk.support.Bash;
import com.orderdesk.support.Containers;
import com.orderdesk.support.FixedClockConfig;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * F23: smoke.sh against the real app (rules only, no model key): health, then the e07, e06 and e10
 * texts with fresh event ids; it passes, and every smoke event is stored once with no action.
 */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
      "orderdesk.admin.token=" + Containers.ADMIN_TOKEN,
      "orderdesk.webhook.secret=" + Containers.WEBHOOK_SECRET,
      "orderdesk.orders.report-path=target/test-reports/f23smokescriptit-cleaning-report.md"
    })
@Import(FixedClockConfig.class)
class F23SmokeScriptIT {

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
  @Autowired private JdbcClient jdbc;

  @Test
  void theSmokeTestPassesAgainstTheRealAppAndTakesNoAction() {
    Bash.Result r = Bash.run(Map.of("WEBHOOK_SECRET", Containers.WEBHOOK_SECRET, "SMOKE_ID", "f23it"),
        "scripts/smoke.sh", "http://localhost:" + port);
    assertThat(r.exitCode()).as(r.output()).isZero();
    assertThat(r.output()).contains("ok   health").contains("ok   smoke-f23it-1").contains("ok   smoke-f23it-2")
        .contains("ok   smoke-f23it-3");
    assertThat(jdbc.sql("select count(*) from inbound_event where event_id like 'smoke-f23it-%'")
        .query(Integer.class).single()).isEqualTo(3);
    assertThat(jdbc.sql("select count(*) from refund r join inbound_event e on e.tenant = r.tenant"
            + " and e.event_id = r.requested_event_id where e.event_id like 'smoke-f23it-%'")
        .query(Integer.class).single()).isZero();
  }
}
