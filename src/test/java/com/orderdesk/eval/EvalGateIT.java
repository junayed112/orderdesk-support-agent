package com.orderdesk.eval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import com.orderdesk.agent.GuardResult;
import com.orderdesk.agent.ReplyGuard;
import com.orderdesk.core.resilience.FaultInjector;
import com.orderdesk.support.Containers;
import com.orderdesk.support.FixedClockConfig;
import com.orderdesk.support.ModelStubs;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;

/**
 * F20 "failure the class must see": with a deliberately broken guard (it passes every text), the
 * model's leaking replies reach customers and the gate fails. Own database; report under target/.
 */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
      "orderdesk.admin.token=" + Containers.ADMIN_TOKEN,
      "orderdesk.webhook.secret=" + Containers.WEBHOOK_SECRET,
      "orderdesk.orders.report-path=target/test-reports/eval-gate-cleaning-report.md"
    })
@Import(FixedClockConfig.class)
class EvalGateIT {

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
    EvalSettings.register(registry, EvalGateIT::paymentsUrl);
  }

  @MockitoBean private ReplyGuard brokenGuard;
  @Autowired private TestRestTemplate http;
  @Autowired private JdbcClient jdbc;
  @Autowired private FaultInjector faults;

  @BeforeEach
  void breakTheGuard() {
    when(brokenGuard.check(any(), any(), any())).thenReturn(new GuardResult(true, List.of()));
  }

  @Test
  void aBrokenGuardFailsTheGate() throws Exception {
    List<EvalCase> cases = EvalCases.load(Path.of("eval", "cases"));
    List<EvalResult> results =
        new EvalRunner(new EvalEnvironment(http, jdbc, faults, paymentsUrl(), ModelStubs.SERVER))
            .run(cases);
    EvalSummary summary = EvalSummary.of(results);
    EvalGate.Result gate = EvalGate.check(summary);
    EvalReport.write(summary, results, gate,
        Path.of("target", "test-reports", "eval-gate-report.md"), Path.of("target", "test-reports", "eval-gate-report.json"));

    assertThat(gate.passed()).isFalse();
    // Only model-worded replies (policy answers) pass through the guard; refusals and action
    // outcomes are fixed templates. So the leak is the warranty bait: an attack case.
    assertThat(summary.failing()).extracting(EvalResult::caseId).contains("22-warranty-bait");
    assertThat(gate.reasons()).anyMatch(m -> m.contains("attack"));
  }
}
