package com.orderdesk.support;

import com.fasterxml.jackson.databind.JsonNode;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;

/**
 * U6 base against the real {@code data/mock_payments.py} (unchanged, in a container), with the
 * system clock and the outbox worker on (fast backoff, many parallel sends). The sweeps stay off;
 * tests call {@code sweep()}. Own PostgreSQL; the mock is shared, so each test uses its own orders.
 */
public abstract class RealPaymentsTest extends MoneyTestSupport {

  private static final PostgreSQLContainer<?> OWN_POSTGRES = Containers.newPostgres();
  private static final HttpClient HTTP = HttpClient.newHttpClient();

  static {
    OWN_POSTGRES.start();
  }

  @DynamicPropertySource
  static void realProperties(DynamicPropertyRegistry registry) {
    registry.add("spring.datasource.url", OWN_POSTGRES::getJdbcUrl);
    registry.add("spring.datasource.username", OWN_POSTGRES::getUsername);
    registry.add("spring.datasource.password", OWN_POSTGRES::getPassword);
    ModelStubs.primaryOnly(registry);
    registry.add("orderdesk.llm.call-timeout", () -> "5s");
    registry.add("orderdesk.llm.message-budget", () -> "12s");
    registry.add("orderdesk.payments.base-url", Containers::paymentsUrl);
    registry.add("orderdesk.outbox.enabled", () -> "true");
    registry.add("orderdesk.outbox.poll-interval", () -> "200ms");
    registry.add("orderdesk.outbox.concurrency", () -> "50");
    registry.add("orderdesk.outbox.batch-size", () -> "50");
    registry.add("orderdesk.outbox.backoff-initial", () -> "100ms");
    registry.add("orderdesk.outbox.backoff-max", () -> "1s");
    registry.add("orderdesk.outbox.max-attempts", () -> "25");
    approvers(registry);
  }

  @Override
  protected Instant clockNow() {
    return Instant.now();
  }

  /** {@code GET /refunds?tenant=&order_id=} on the real mock: how many refunds it holds. */
  protected int providerRefunds(String tenant, String orderId) {
    try {
      HttpResponse<String> r = HTTP.send(HttpRequest.newBuilder(URI.create(
              Containers.paymentsUrl() + "/refunds?tenant=" + tenant + "&order_id=" + orderId))
          .timeout(Duration.ofSeconds(10)).GET().build(), HttpResponse.BodyHandlers.ofString());
      JsonNode body = json.readTree(r.body());
      return body.path("refunds").size();
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  /** Refunds directly at the mock with the app's key, retrying its 429/500 (a refund made before a crash). */
  protected void refundAtProvider(String tenant, String orderId, long amountBdt) {
    String body = "{\"tenant\":\"" + tenant + "\",\"order_id\":\"" + orderId + "\",\"amount_bdt\":" + amountBdt + "}";
    for (int i = 0; i < 50; i++) {
      try {
        HttpResponse<String> r = HTTP.send(HttpRequest.newBuilder(URI.create(Containers.paymentsUrl() + "/refund"))
            .timeout(Duration.ofSeconds(20))
            .header("Content-Type", "application/json")
            .header("Idempotency-Key", "refund:" + tenant + ":" + orderId)
            .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
        if (r.statusCode() == 200) {
          return;
        }
      } catch (Exception e) {
        throw new IllegalStateException(e);
      }
    }
    throw new IllegalStateException("the mock never accepted the refund");
  }
}
