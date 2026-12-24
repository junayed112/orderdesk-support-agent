package com.orderdesk.core.health;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.orderdesk.support.IntegrationTest;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** Plan case 3: the payment provider answers after 5 s. Health must not wait for it. */
class F01HealthPaymentsSlowIT extends IntegrationTest {

  private static final WireMockServer SLOW_PAYMENTS = startSlowPayments();

  private final ObjectMapper json = new ObjectMapper();

  private static WireMockServer startSlowPayments() {
    WireMockServer server = new WireMockServer(wireMockConfig().dynamicPort());
    server.start();
    server.stubFor(
        get(urlPathEqualTo("/refunds"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "application/json")
                    .withBody("{\"refunds\":[]}")
                    .withFixedDelay(5_000)));
    return server;
  }

  @DynamicPropertySource
  static void slowPayments(DynamicPropertyRegistry registry) {
    registry.add("orderdesk.payments.base-url", SLOW_PAYMENTS::baseUrl);
  }

  @AfterAll
  static void stop() {
    SLOW_PAYMENTS.stop();
  }

  @Test
  void slowPaymentsAreUnreachableAndHealthAnswersWithin3Seconds() throws Exception {
    long start = System.nanoTime();
    ResponseEntity<String> response = http.getForEntity("/health", String.class);
    long elapsedMs = (System.nanoTime() - start) / 1_000_000;

    assertThat(elapsedMs).isLessThan(3_000);
    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    JsonNode body = json.readTree(response.getBody());
    assertThat(body.path("status").asText()).isEqualTo("degraded");
    assertThat(body.path("payments").asText()).isEqualTo("unreachable");
    assertThat(body.path("db").asText()).isEqualTo("connected");
  }
}
