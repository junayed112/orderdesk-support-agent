package com.orderdesk.core.resilience;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.orderdesk.support.IntegrationTest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.TestPropertySource;

/** F19 / U7-I4: with FAULTS set, /health says which faults are injected, so a demo is never mistaken for an outage. */
@TestPropertySource(properties = "orderdesk.faults.active=llm-timeout")
class F19HealthFaultsIT extends IntegrationTest {

  @Autowired private FaultInjector faults;
  private final ObjectMapper json = new ObjectMapper();

  @AfterEach
  void configured() {
    faults.reset();
  }

  private JsonNode health() throws Exception {
    ResponseEntity<String> r = http.getForEntity("/health", String.class);
    return json.readTree(r.getBody());
  }

  @Test
  void healthListsTheConfiguredFaults() throws Exception {
    assertThat(health().path("faults").toString()).isEqualTo("[\"llm-timeout\"]");
  }

  @Test
  void healthFollowsAnOverrideAndItsReset() throws Exception {
    faults.override(java.util.Set.of());
    assertThat(health().path("faults").toString()).isEqualTo("[]");

    faults.reset();
    assertThat(health().path("faults").toString()).isEqualTo("[\"llm-timeout\"]");
  }
}
