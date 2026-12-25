package com.orderdesk.support;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Base for integration tests: the real app on a random port, shared PostgreSQL 16, a fixed clock
 * and a known admin token. The payment URL is not set here: a test that needs payments registers
 * {@code orderdesk.payments.base-url} itself (one registration per key, so nothing is overridden).
 */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
      "orderdesk.admin.token=" + Containers.ADMIN_TOKEN,
      "orderdesk.webhook.secret=" + Containers.WEBHOOK_SECRET,
      // Keep the generated cleaning report out of the repository's reports/ folder.
      "orderdesk.orders.report-path=" + IntegrationTest.REPORT_PATH
    })
@Import(FixedClockConfig.class)
public abstract class IntegrationTest {

  public static final String REPORT_PATH = "target/test-reports/cleaning-report.md";

  @Autowired protected TestRestTemplate http;

  @DynamicPropertySource
  static void containerProperties(DynamicPropertyRegistry registry) {
    registry.add("spring.datasource.url", Containers.POSTGRES::getJdbcUrl);
    registry.add("spring.datasource.username", Containers.POSTGRES::getUsername);
    registry.add("spring.datasource.password", Containers.POSTGRES::getPassword);
  }

  /** POSTs a raw JSON body to /webhook with the test secret. */
  protected ResponseEntity<String> postWebhook(String body) {
    return Webhook.post(http, body);
  }

  protected ResponseEntity<String> getAsAdmin(String path) {
    HttpHeaders headers = new HttpHeaders();
    headers.setBearerAuth(Containers.ADMIN_TOKEN);
    return http.exchange(path, HttpMethod.GET, new HttpEntity<>(headers), String.class);
  }
}
