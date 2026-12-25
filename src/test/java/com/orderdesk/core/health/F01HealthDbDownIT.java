package com.orderdesk.core.health;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.orderdesk.support.Containers;
import com.orderdesk.support.Ports;
import com.orderdesk.support.FixedClockConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;

/**
 * Plan case 4: the database stops while the app runs. Uses its own PostgreSQL container so
 * stopping it does not affect the other tests.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(FixedClockConfig.class)
@DirtiesContext
class F01HealthDbDownIT {

  private static final PostgreSQLContainer<?> OWN_POSTGRES = Containers.newPostgres();

  static {
    OWN_POSTGRES.start();
  }

  @Autowired private TestRestTemplate http;

  private final ObjectMapper json = new ObjectMapper();

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    registry.add("spring.datasource.url", OWN_POSTGRES::getJdbcUrl);
    registry.add("spring.datasource.username", OWN_POSTGRES::getUsername);
    registry.add("spring.datasource.password", OWN_POSTGRES::getPassword);
    String closed = Ports.closedPortUrl();
    registry.add("orderdesk.payments.base-url", () -> closed);
    // U2: no order import into this throwaway database (and no report file in the repo).
    registry.add("orderdesk.orders.import-on-startup", () -> "false");
  }

  @Test
  void databaseDownGives503Within3Seconds() throws Exception {
    // Up first: proves the app started against this database.
    assertThat(http.getForEntity("/health", String.class).getStatusCode())
        .isEqualTo(HttpStatus.OK);

    OWN_POSTGRES.stop();

    long start = System.nanoTime();
    ResponseEntity<String> response = http.getForEntity("/health", String.class);
    long elapsedMs = (System.nanoTime() - start) / 1_000_000;

    assertThat(elapsedMs).isLessThan(3_000);
    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
    JsonNode body = json.readTree(response.getBody());
    assertThat(body.path("status").asText()).isEqualTo("down");
    assertThat(body.path("db").asText()).isEqualTo("unreachable");
    assertThat(body.path("payments").asText()).isEqualTo("unreachable");
    assertThat(body.has("tenants")).as("no tenant count when the DB is down").isFalse();
  }
}
