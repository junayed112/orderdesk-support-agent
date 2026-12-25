package com.orderdesk.orders;

import static org.assertj.core.api.Assertions.assertThat;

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
import org.springframework.http.HttpStatusCode;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;

/** Plan case 14 (U2-I6): two imports at the same moment on an empty database, exactly one runs. */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
      "orderdesk.admin.token=" + Containers.ADMIN_TOKEN,
      "orderdesk.orders.import-on-startup=false",
      "orderdesk.orders.report-path=target/test-reports/concurrency-report.md"
    })
@Import(FixedClockConfig.class)
class F02OrderImportConcurrencyIT {

  private static final PostgreSQLContainer<?> OWN_POSTGRES = Containers.newPostgres();

  static {
    OWN_POSTGRES.start();
  }

  @Autowired private TestRestTemplate http;
  @Autowired private JdbcClient jdbc;

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    registry.add("spring.datasource.url", OWN_POSTGRES::getJdbcUrl);
    registry.add("spring.datasource.username", OWN_POSTGRES::getUsername);
    registry.add("spring.datasource.password", OWN_POSTGRES::getPassword);
  }

  @Test
  void twoSimultaneousImportsGiveOne200AndOne409() throws Exception {
    assertThat(jdbc.sql("select count(*) from orders").query(Long.class).single()).isZero();

    HttpHeaders headers = new HttpHeaders();
    headers.setBearerAuth(Containers.ADMIN_TOKEN);
    CountDownLatch start = new CountDownLatch(1);
    List<Future<HttpStatusCode>> results = new ArrayList<>();
    try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
      for (int i = 0; i < 2; i++) {
        results.add(
            pool.submit(() -> {
              start.await();
              return http.exchange(
                      "/admin/orders/import",
                      HttpMethod.POST,
                      new HttpEntity<>(headers),
                      String.class)
                  .getStatusCode();
            }));
      }
      start.countDown();
      List<Integer> codes = new ArrayList<>();
      for (Future<HttpStatusCode> f : results) {
        codes.add(f.get().value());
      }
      assertThat(codes).containsExactlyInAnyOrder(200, 409);
    }

    assertThat(jdbc.sql("select count(*) from orders").query(Long.class).single()).isEqualTo(182);
    assertThat(
            jdbc.sql("select count(*) from import_run where status = 'SUCCEEDED'")
                .query(Long.class)
                .single())
        .isEqualTo(1);
    assertThat(
            jdbc.sql("select count(*) from audit_entry where action = 'orders.imported'")
                .query(Long.class)
                .single())
        .isEqualTo(3);
  }
}
