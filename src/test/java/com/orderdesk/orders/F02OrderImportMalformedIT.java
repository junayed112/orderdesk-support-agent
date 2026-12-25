package com.orderdesk.orders;

import static org.assertj.core.api.Assertions.assertThat;

import com.orderdesk.support.Containers;
import com.orderdesk.support.FixedClockConfig;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;

/**
 * Plan case 13 and Q7: a malformed file at startup does not stop the app, imports nothing, records
 * a FAILED run, and a POST returns 422 with the table unchanged. Own database.
 */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
      "orderdesk.admin.token=" + Containers.ADMIN_TOKEN,
      "orderdesk.orders.report-path=target/test-reports/malformed-report.md"
    })
@Import(FixedClockConfig.class)
class F02OrderImportMalformedIT {

  private static final PostgreSQLContainer<?> OWN_POSTGRES = Containers.newPostgres();
  private static final Path MALFORMED = writeMalformedCsv();

  static {
    OWN_POSTGRES.start();
  }

  @Autowired private TestRestTemplate http;
  @Autowired private JdbcClient jdbc;

  private static Path writeMalformedCsv() {
    try {
      Path file = Files.createTempFile("orders-malformed", ".csv");
      Files.writeString(
          file,
          "order_id,tenant,phone,item,qty,total_bdt,order_date,status,payment\r\n"
              + "ORD-1,aurora,+8801711111111,Cotton kurti,1,1450,2026-12-01,placed,card\r\n"
              + "ORD-2,aurora,+8801711111111,Cotton kurti,1,1450\r\n");
      return file;
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    registry.add("spring.datasource.url", OWN_POSTGRES::getJdbcUrl);
    registry.add("spring.datasource.username", OWN_POSTGRES::getUsername);
    registry.add("spring.datasource.password", OWN_POSTGRES::getPassword);
    registry.add("orderdesk.orders.csv-path", MALFORMED::toString);
    registry.add("orderdesk.orders.import-on-startup", () -> "true");
  }

  private long orderCount() {
    return jdbc.sql("select count(*) from orders").query(Long.class).single();
  }

  @Test
  void appStartedButImportedNothingAndRecordedAFailedRun() {
    assertThat(orderCount()).isZero();
    assertThat(
            jdbc.sql("select count(*) from import_run where status = 'FAILED'")
                .query(Long.class)
                .single())
        .isGreaterThanOrEqualTo(1);
    assertThat(
            jdbc.sql("select count(*) from import_run where status = 'SUCCEEDED'")
                .query(Long.class)
                .single())
        .isZero();
  }

  @Test
  void postImportOfAMalformedFileIs422AndLeavesTheTableUnchanged() {
    HttpHeaders headers = new HttpHeaders();
    headers.setBearerAuth(Containers.ADMIN_TOKEN);

    ResponseEntity<String> response =
        http.exchange(
            "/admin/orders/import", HttpMethod.POST, new HttpEntity<>(headers), String.class);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
    assertThat(response.getHeaders().getContentType()).isNotNull();
    assertThat(
            response
                .getHeaders()
                .getContentType()
                .isCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .isTrue();
    assertThat(response.getBody()).contains("line 3");
    assertThat(orderCount()).isZero();
  }
}
