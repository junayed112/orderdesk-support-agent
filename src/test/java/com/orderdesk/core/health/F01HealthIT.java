package com.orderdesk.core.health;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.orderdesk.support.Containers;
import com.orderdesk.support.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** Plan case 1: database and payment mock up. */
class F01HealthIT extends IntegrationTest {

  private final ObjectMapper json = new ObjectMapper();

  @DynamicPropertySource
  static void realPaymentsMock(DynamicPropertyRegistry registry) {
    registry.add("orderdesk.payments.base-url", Containers::paymentsUrl);
  }

  @Test
  void healthIsOkWhenDatabaseAndPaymentsAreUp() throws Exception {
    ResponseEntity<String> response = http.getForEntity("/health", String.class);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    JsonNode body = json.readTree(response.getBody());
    assertThat(body).isEqualTo(
        json.readTree(
            "{\"status\":\"ok\",\"db\":\"connected\",\"payments\":\"reachable\",\"tenants\":3,\"faults\":[]}"));
  }

  @Test
  void healthNeedsNoToken() {
    ResponseEntity<String> response = http.getForEntity("/health", String.class);

    assertThat(response.getStatusCode()).isNotIn(HttpStatus.UNAUTHORIZED, HttpStatus.FORBIDDEN);
  }
}
