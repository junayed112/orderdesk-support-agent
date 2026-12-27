package com.orderdesk.support;

import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;

import com.github.tomakehurst.wiremock.client.MappingBuilder;
import com.github.tomakehurst.wiremock.client.WireMock;
import java.time.Instant;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;

/**
 * U6 base with the payment provider stubbed by WireMock under {@code /pay}, a clock that moves only
 * when a test says so, the worker and the sweeps off (tests call {@code runOnce()} / {@code sweep()}),
 * and its own PostgreSQL. Each subclass uses its own customers and orders.
 */
@Import(MutableClockConfig.class)
public abstract class StubbedPaymentsTest extends MoneyTestSupport {

  private static final PostgreSQLContainer<?> OWN_POSTGRES = Containers.newPostgres();

  static {
    OWN_POSTGRES.start();
  }

  @DynamicPropertySource
  static void stubbedProperties(DynamicPropertyRegistry registry) {
    registry.add("spring.datasource.url", OWN_POSTGRES::getJdbcUrl);
    registry.add("spring.datasource.username", OWN_POSTGRES::getUsername);
    registry.add("spring.datasource.password", OWN_POSTGRES::getPassword);
    ModelStubs.primaryOnly(registry);
    registry.add("orderdesk.llm.call-timeout", () -> "5s");
    registry.add("orderdesk.llm.message-budget", () -> "12s");
    registry.add("orderdesk.payments.base-url", () -> ModelStubs.SERVER.baseUrl() + "/pay");
    registry.add("orderdesk.payments.read-timeout", () -> "1s");
    registry.add("orderdesk.outbox.max-attempts", () -> "3");
    // Tests drive the outbox (runOnce) and recovery (sweep) themselves; no background poller may
    // claim a refund before the test has set its stubs.
    registry.add("orderdesk.outbox.enabled", () -> "false");
    registry.add("orderdesk.recovery.enabled", () -> "false");
    approvers(registry);
  }

  @Override
  protected Instant clockNow() {
    return MutableClockConfig.CLOCK.instant();
  }

  public static MappingBuilder providerRefund() {
    return WireMock.post(urlPathEqualTo("/pay/refund"));
  }

  public static MappingBuilder providerList(String tenant, String orderId) {
    return WireMock.get(urlPathEqualTo("/pay/refunds"))
        .withQueryParam("tenant", equalTo(tenant))
        .withQueryParam("order_id", equalTo(orderId));
  }
}
