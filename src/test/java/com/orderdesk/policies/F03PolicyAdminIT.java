package com.orderdesk.policies;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.orderdesk.support.Containers;
import com.orderdesk.support.FixedClockConfig;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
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
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;

/**
 * Plan cases 20 to 23 and 26: the policy API on its own database (it publishes versions, which can
 * never be removed). Clock fixed at 2026-12-21T04:00:00Z (10:00 Dhaka).
 */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
      "orderdesk.admin.token=" + Containers.ADMIN_TOKEN,
      "orderdesk.orders.import-on-startup=false"
    })
@Import(FixedClockConfig.class)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class F03PolicyAdminIT {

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
  }

  private ResponseEntity<String> call(HttpMethod method, String path, String body) {
    HttpHeaders headers = new HttpHeaders();
    headers.setBearerAuth(Containers.ADMIN_TOKEN);
    headers.setContentType(MediaType.APPLICATION_JSON);
    return http.exchange(path, method, new HttpEntity<>(body, headers), String.class);
  }

  private String inForceLabel(String tenant, String atUtc) throws Exception {
    ResponseEntity<String> r =
        call(HttpMethod.GET, "/admin/policies/" + tenant + "/in-force?at=" + atUtc, null);
    assertThat(r.getStatusCode()).as(r.getBody()).isEqualTo(HttpStatus.OK);
    return json.readTree(r.getBody()).path("label").asText();
  }

  @Test
  @Order(1)
  void inForceFollowsTheSeedDates() throws Exception {
    assertThat(inForceLabel("aurora", "2026-12-21T04:00:00Z"))
        .isEqualTo("aurora@v2"); // 10:00 Dhaka
    assertThat(inForceLabel("aurora", "2026-11-14T17:59:59Z"))
        .isEqualTo("aurora@v1"); // 23:59:59 Dhaka, Nov 14
    assertThat(
            call(HttpMethod.GET, "/admin/policies/aurora/in-force?at=2026-02-28T00:00:00Z", null)
                .getStatusCode())
        .isEqualTo(HttpStatus.NOT_FOUND);
  }

  @Test
  @Order(2)
  void inForceDefaultsToNow() throws Exception {
    ResponseEntity<String> r = call(HttpMethod.GET, "/admin/policies/aurora/in-force", null);
    assertThat(json.readTree(r.getBody()).path("label").asText()).isEqualTo("aurora@v2");
  }

  @Test
  @Order(3)
  void futureVersionTakesEffectAtItsDateWithoutRestart() throws Exception {
    ResponseEntity<String> created =
        call(
            HttpMethod.POST,
            "/admin/policies/aurora",
            "{\"effectiveFrom\":\"2027-01-01T00:00:00+06:00\",\"text\":\"# Aurora v3\\nReturns 7 days.\","
                + "\"rules\":{\"returnWindowDays\":7}}");

    assertThat(created.getStatusCode()).as(created.getBody()).isEqualTo(HttpStatus.CREATED);
    assertThat(created.getHeaders().getLocation()).isNotNull();
    JsonNode body = json.readTree(created.getBody());
    assertThat(body.path("label").asText()).isEqualTo("aurora@v3");
    assertThat(body.path("version").asInt()).isEqualTo(3);
    assertThat(body.path("createdBy").asText()).isEqualTo("admin");
    assertThat(body.path("effectiveFrom").asText()).isEqualTo("2026-12-31T18:00:00Z");
    assertThat(body.path("rules").path("returnWindowDays").asInt()).isEqualTo(7);

    assertThat(inForceLabel("aurora", "2026-12-21T04:00:00Z")).isEqualTo("aurora@v2");
    assertThat(inForceLabel("aurora", "2026-12-31T17:59:59Z")).isEqualTo("aurora@v2");
    assertThat(inForceLabel("aurora", "2026-12-31T18:00:00Z")).isEqualTo("aurora@v3");

    ResponseEntity<String> list = call(HttpMethod.GET, "/admin/policies/aurora", null);
    JsonNode versions = json.readTree(list.getBody());
    assertThat(versions.isArray()).isTrue();
    assertThat(versions)
        .extracting(v -> v.path("label").asText())
        .containsExactly("aurora@v1", "aurora@v2", "aurora@v3");
  }

  @Test
  @Order(4)
  void publishingIsAudited() throws Exception {
    JsonNode audit =
        json.readTree(call(HttpMethod.GET, "/admin/audit?tenant=aurora&limit=500", null).getBody());
    boolean found = false;
    for (JsonNode e : audit.path("entries")) {
      if ("aurora@v3".equals(e.path("subjectId").asText())) {
        assertThat(e.path("action").asText()).isEqualTo("policy.published");
        assertThat(e.path("actorType").asText()).isEqualTo("HUMAN");
        assertThat(e.path("actorId").asText()).isEqualTo("admin");
        assertThat(e.path("subjectType").asText()).isEqualTo("POLICY");
        assertThat(e.path("policyVersion").asText()).isEqualTo("aurora@v3");
        found = true;
      }
    }
    assertThat(found).as("policy.published audit row for aurora@v3").isTrue();
  }

  @Test
  @Order(5)
  void invalidRequestsAreRefused() {
    String rules = "\"rules\":{\"returnWindowDays\":7}";
    // past effectiveFrom (Q2): the clock says 2026-12-21
    assertThat(
            call(
                    HttpMethod.POST,
                    "/admin/policies/aurora",
                    "{\"effectiveFrom\":\"2026-12-01T00:00:00+06:00\",\"text\":\"x\","
                        + rules
                        + "}")
                .getStatusCode())
        .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
    // invalid rules
    assertThat(
            call(
                    HttpMethod.POST,
                    "/admin/policies/aurora",
                    "{\"effectiveFrom\":\"2027-02-01T00:00:00+06:00\",\"text\":\"x\",\"rules\":{\"returnWindowDays\":-1}}")
                .getStatusCode())
        .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
    assertThat(
            call(
                    HttpMethod.POST,
                    "/admin/policies/aurora",
                    "{\"effectiveFrom\":\"2027-02-01T00:00:00+06:00\",\"text\":\"x\",\"rules\":{\"refundEverything\":true}}")
                .getStatusCode())
        .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
    // missing text, missing effectiveFrom, effectiveFrom without an offset, missing rules
    assertThat(
            call(
                    HttpMethod.POST,
                    "/admin/policies/aurora",
                    "{\"effectiveFrom\":\"2027-02-01T00:00:00+06:00\"," + rules + "}")
                .getStatusCode())
        .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
    assertThat(
            call(HttpMethod.POST, "/admin/policies/aurora", "{\"text\":\"x\"," + rules + "}")
                .getStatusCode())
        .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
    assertThat(
            call(
                    HttpMethod.POST,
                    "/admin/policies/aurora",
                    "{\"effectiveFrom\":\"2027-02-01T00:00:00\",\"text\":\"x\"," + rules + "}")
                .getStatusCode())
        .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
    assertThat(
            call(
                    HttpMethod.POST,
                    "/admin/policies/aurora",
                    "{\"effectiveFrom\":\"2027-02-01T00:00:00+06:00\",\"text\":\"x\"}")
                .getStatusCode())
        .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
    // text that is not a string (code review finding 4)
    assertThat(
            call(
                    HttpMethod.POST,
                    "/admin/policies/aurora",
                    "{\"effectiveFrom\":\"2027-02-01T00:00:00+06:00\",\"text\":123," + rules + "}")
                .getStatusCode())
        .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
    // unknown tenant
    assertThat(
            call(
                    HttpMethod.POST,
                    "/admin/policies/evil",
                    "{\"effectiveFrom\":\"2027-02-01T00:00:00+06:00\",\"text\":\"x\","
                        + rules
                        + "}")
                .getStatusCode())
        .isEqualTo(HttpStatus.NOT_FOUND);
    assertThat(call(HttpMethod.GET, "/admin/policies/evil", null).getStatusCode())
        .isEqualTo(HttpStatus.NOT_FOUND);
    assertThat(call(HttpMethod.GET, "/admin/policies/evil/in-force", null).getStatusCode())
        .isEqualTo(HttpStatus.NOT_FOUND);
  }

  @Test
  @Order(6)
  void refusedRequestsCreatedNoVersion() throws Exception {
    JsonNode versions =
        json.readTree(call(HttpMethod.GET, "/admin/policies/aurora", null).getBody());
    assertThat(versions).hasSize(3);
  }

  @Test
  @Order(7)
  void versionsCannotBeEditedOrDeleted() {
    for (String path : new String[] {"/admin/policies/aurora", "/admin/policies/aurora/2"}) {
      for (HttpMethod method :
          new HttpMethod[] {HttpMethod.PUT, HttpMethod.PATCH, HttpMethod.DELETE}) {
        ResponseEntity<String> r = call(method, path, "{\"text\":\"changed\"}");
        assertThat(r.getStatusCode())
            .as(method + " " + path)
            .isEqualTo(HttpStatus.METHOD_NOT_ALLOWED);
        assertThat(r.getHeaders().getAllow())
            .as("Allow header")
            .contains(HttpMethod.GET, HttpMethod.POST);
      }
    }
  }

  @Test
  @Order(8)
  void policyEndpointsNeedTheAdminToken() {
    assertThat(http.getForEntity("/admin/policies/aurora", String.class).getStatusCode())
        .isEqualTo(HttpStatus.UNAUTHORIZED);
  }
}
