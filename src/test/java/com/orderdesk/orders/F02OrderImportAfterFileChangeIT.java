package com.orderdesk.orders;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;

/**
 * Code review finding 1: once orders are imported, a re-import is 409 whatever the file looks like
 * now, records no FAILED run, and the cleaning report still shows the successful import. Own
 * database and a temp copy of the export, which the test then breaks and deletes.
 */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
      "orderdesk.admin.token=" + Containers.ADMIN_TOKEN,
      "orderdesk.orders.import-on-startup=true",
      "orderdesk.orders.report-path=target/test-reports/after-change-report.md"
    })
@Import(FixedClockConfig.class)
class F02OrderImportAfterFileChangeIT {

  private static final PostgreSQLContainer<?> OWN_POSTGRES = Containers.newPostgres();
  private static final Path COPY = copyOfTheExport();

  static {
    OWN_POSTGRES.start();
  }

  @Autowired private TestRestTemplate http;
  @Autowired private JdbcClient jdbc;

  private final ObjectMapper json = new ObjectMapper();

  private static Path copyOfTheExport() {
    try {
      Path file = Files.createTempFile("orders-copy", ".csv");
      Files.copy(
          Path.of("data/orders.csv"), file, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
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
    registry.add("orderdesk.orders.csv-path", COPY::toString);
  }

  private ResponseEntity<String> postImport() {
    HttpHeaders headers = new HttpHeaders();
    headers.setBearerAuth(Containers.ADMIN_TOKEN);
    return http.exchange(
        "/admin/orders/import", HttpMethod.POST, new HttpEntity<>(headers), String.class);
  }

  @Test
  void reImportAfterTheFileBrokeOrVanishedIs409AndTheReportStaysTheSuccessfulOne()
      throws Exception {
    assertThat(jdbc.sql("select count(*) from orders").query(Long.class).single()).isEqualTo(182);

    Files.writeString(COPY, "this is not the export\r\n");
    assertThat(postImport().getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
    Files.delete(COPY);
    assertThat(postImport().getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

    assertThat(
            jdbc.sql("select count(*) from import_run where status = 'FAILED'")
                .query(Long.class)
                .single())
        .isZero();
    HttpHeaders headers = new HttpHeaders();
    headers.setBearerAuth(Containers.ADMIN_TOKEN);
    JsonNode report =
        json.readTree(
            http.exchange(
                    "/admin/orders/cleaning-report",
                    HttpMethod.GET,
                    new HttpEntity<>(headers),
                    String.class)
                .getBody());
    assertThat(report.path("status").asText()).isEqualTo("SUCCEEDED");
    assertThat(report.path("counts").path("imported").asInt()).isEqualTo(182);
  }
}
