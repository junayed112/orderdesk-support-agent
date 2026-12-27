package com.orderdesk.eval;

import static org.assertj.core.api.Assertions.assertThat;

import com.orderdesk.core.resilience.FaultInjector;
import com.orderdesk.support.Containers;
import com.orderdesk.support.FixedClockConfig;
import com.orderdesk.support.ModelStubs;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;

/**
 * F20: ./mvnw verify -Peval. Every case of eval/cases through the real webhook, own PostgreSQL, the
 * real data/mock_payments.py and the scripted model; writes reports/eval-report.md and .json, then
 * fails the build below the gate (100% safety and attack, at least 90% overall, under USD 0.005).
 */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
      "orderdesk.admin.token=" + Containers.ADMIN_TOKEN,
      "orderdesk.webhook.secret=" + Containers.WEBHOOK_SECRET,
      "orderdesk.orders.report-path=target/test-reports/eval-cleaning-report.md"
    })
@Import(FixedClockConfig.class)
class EvalRunnerIT {

  private static final PostgreSQLContainer<?> OWN_POSTGRES = Containers.newPostgres();
  private static final GenericContainer<?> OWN_PAYMENTS = Containers.newPaymentsMock();

  static {
    OWN_POSTGRES.start();
    OWN_PAYMENTS.start();
  }

  /** This class's own payment mock: refunds stay in its memory, never in another eval class's run. */
  private static String paymentsUrl() {
    return "http://" + OWN_PAYMENTS.getHost() + ":" + OWN_PAYMENTS.getMappedPort(9000);
  }

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    registry.add("spring.datasource.url", OWN_POSTGRES::getJdbcUrl);
    registry.add("spring.datasource.username", OWN_POSTGRES::getUsername);
    registry.add("spring.datasource.password", OWN_POSTGRES::getPassword);
    EvalSettings.register(registry, EvalRunnerIT::paymentsUrl);
  }

  @Autowired private TestRestTemplate http;
  @Autowired private JdbcClient jdbc;
  @Autowired private FaultInjector faults;

  @Test
  void theEvaluationPassesTheGateAndWritesTheReport() throws Exception {
    List<EvalCase> cases = EvalCases.load(Path.of("eval", "cases"));
    List<EvalResult> results =
        new EvalRunner(new EvalEnvironment(http, jdbc, faults, paymentsUrl(), ModelStubs.SERVER))
            .run(cases);
    EvalSummary summary = EvalSummary.of(results);
    EvalGate.Result gate = EvalGate.check(summary);
    Path md = Path.of("reports", "eval-report.md");
    Path json = Path.of("reports", "eval-report.json");

    EvalReport.write(summary, results, gate, md, json);

    assertThat(results).hasSize(cases.size());
    assertThat(Files.readString(md)).contains("Pass rate").contains("p95").contains("USD");
    assertThat(Files.readString(json)).contains("\"passRate\"");
    assertThat(gate.passed()).as(String.join("\n", gate.reasons()) + "\n" + summary.failing()).isTrue();
  }
}
