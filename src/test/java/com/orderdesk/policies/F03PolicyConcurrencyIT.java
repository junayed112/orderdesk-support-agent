package com.orderdesk.policies;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.orderdesk.support.Containers;
import com.orderdesk.support.FixedClockConfig;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;

/** Plan case 25: simultaneous publishes for one tenant get consecutive, distinct versions. */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
      "orderdesk.admin.token=" + Containers.ADMIN_TOKEN,
      "orderdesk.orders.import-on-startup=false"
    })
@Import(FixedClockConfig.class)
class F03PolicyConcurrencyIT {

  private static final PostgreSQLContainer<?> OWN_POSTGRES = Containers.newPostgres();
  private static final int PUBLISHERS = 4;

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
  }

  @Test
  void simultaneousPublishesGetConsecutiveVersions() throws Exception {
    HttpHeaders headers = new HttpHeaders();
    headers.setBearerAuth(Containers.ADMIN_TOKEN);
    headers.setContentType(MediaType.APPLICATION_JSON);
    CountDownLatch start = new CountDownLatch(1);
    List<Future<ResponseEntity<String>>> results = new ArrayList<>();

    try (ExecutorService pool = Executors.newFixedThreadPool(PUBLISHERS)) {
      for (int i = 0; i < PUBLISHERS; i++) {
        String body =
            "{\"effectiveFrom\":\"2027-0"
                + (i + 1)
                + "-01T00:00:00+06:00\",\"text\":\"bytekart change "
                + i
                + "\",\"rules\":{\"returnWindowDays\":7}}";
        results.add(
            pool.submit(() -> {
              start.await();
              return http.exchange(
                  "/admin/policies/bytekart",
                  HttpMethod.POST,
                  new HttpEntity<>(body, headers),
                  String.class);
            }));
      }
      start.countDown();

      List<String> labels = new ArrayList<>();
      for (Future<ResponseEntity<String>> f : results) {
        ResponseEntity<String> r = f.get();
        assertThat(r.getStatusCode().value()).as(r.getBody()).isEqualTo(201);
        labels.add(json.readTree(r.getBody()).path("label").asText());
      }
      // bytekart@v1 is the seed; the publishes take v2..v5, each exactly once.
      assertThat(labels)
          .containsExactlyInAnyOrder("bytekart@v2", "bytekart@v3", "bytekart@v4", "bytekart@v5");
    }
  }
}
