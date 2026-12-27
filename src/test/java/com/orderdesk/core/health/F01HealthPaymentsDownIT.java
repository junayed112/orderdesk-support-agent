package com.orderdesk.core.health;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.orderdesk.support.Ports;
import com.orderdesk.support.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** Plan case 2: the payment mock is not running. Health stays 200, marked degraded. */
class F01HealthPaymentsDownIT extends IntegrationTest {

  private final ObjectMapper json = new ObjectMapper();

  @DynamicPropertySource
  static void paymentsNotRunning(DynamicPropertyRegistry registry) {
    String closed = Ports.closedPortUrl();
    registry.add("orderdesk.payments.base-url", () -> closed);
  }

  @Test
  void paymentsDownIsDegradedNot503() throws Exception {
    ResponseEntity<String> response = http.getForEntity("/health", String.class);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    JsonNode body = json.readTree(response.getBody());
    assertThat(body).isEqualTo(
        json.readTree(
            "{\"status\":\"degraded\",\"db\":\"connected\",\"payments\":\"unreachable\",\"tenants\":3,\"faults\":[]}"));
  }
}
