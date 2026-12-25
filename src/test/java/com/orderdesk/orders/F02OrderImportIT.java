package com.orderdesk.orders;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.orderdesk.support.IntegrationTest;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Plan cases 10, 11, 12, 15, 16: the startup import into the shared test database. The first Spring
 * context that starts against the shared database imports data/orders.csv once.
 */
class F02OrderImportIT extends IntegrationTest {

  @Autowired private JdbcClient jdbc;
  @Autowired private OrderRepository orders;

  private final ObjectMapper json = new ObjectMapper();

  private long orderCount() {
    return jdbc.sql("select count(*) from orders").query(Long.class).single();
  }

  private ResponseEntity<String> postAsAdmin(String path) {
    HttpHeaders headers = new HttpHeaders();
    headers.setBearerAuth(com.orderdesk.support.Containers.ADMIN_TOKEN);
    return http.exchange(path, HttpMethod.POST, new HttpEntity<>(headers), String.class);
  }

  @Test
  void startupImportLoaded182OrdersInOneSucceededRun() {
    assertThat(orderCount()).isEqualTo(182);
    List<Map<String, Object>> runs =
        jdbc.sql("select status from import_run where status = 'SUCCEEDED'").query().listOfRows();
    assertThat(runs).hasSize(1);
    assertThat(
            jdbc.sql(
                    "select count(*) from orders where tenant = 'aurora' and order_id = 'ORD-1005'")
                .query(Long.class)
                .single())
        .as("line 7 was rejected")
        .isZero();
  }

  @Test
  void eventOrdersArePersistedWithTenantIdentity() {
    assertThat(orders.find("aurora", "ORD-2001"))
        .get()
        .satisfies(o -> {
          assertThat(o.item()).isEqualTo("Jamdani saree");
          assertThat(o.totalBdt()).isEqualTo(6800L);
          assertThat(o.status()).isEqualTo(OrderStatus.DELIVERED);
          assertThat(o.importId()).isNotNull();
          assertThat(o.deliveryAddress()).isNull();
        });
    assertThat(orders.find("bytekart", "ORD-2001"))
        .get()
        .satisfies(o -> {
          assertThat(o.item()).isEqualTo("27-inch monitor");
          assertThat(o.status()).isEqualTo(OrderStatus.SHIPPED);
        });
    assertThat(orders.find("greenleaf", "ORD-2001")).isEmpty();
  }

  @Test
  void customerLookupIsScopedToTenantAndPhone() {
    // +8801711000001 has orders in aurora and greenleaf, none in bytekart (event e06).
    assertThat(orders.findByCustomer("greenleaf", "+8801711000001"))
        .extracting(Order::orderId)
        .containsExactly("ORD-2003");
    assertThat(orders.findByCustomer("aurora", "+8801711000001"))
        .extracting(Order::orderId)
        .contains("ORD-2001")
        .doesNotContain("ORD-2003");
    assertThat(orders.findByCustomer("bytekart", "+8801711000001")).isEmpty();
    assertThat(orders.findByCustomer("aurora", "+8801711000001"))
        .allSatisfy(o -> {
          assertThat(o.tenant()).isEqualTo("aurora");
          assertThat(o.phoneE164()).isEqualTo("+8801711000001");
        });
  }

  @Test
  void eachTenantGotOneImportAuditRow() throws Exception {
    for (String tenant : List.of("aurora", "bytekart", "greenleaf")) {
      JsonNode body =
          json.readTree(getAsAdmin("/admin/audit?tenant=" + tenant + "&limit=500").getBody());
      List<JsonNode> imports = new ArrayList<>();
      body.path("entries")
          .forEach(e -> {
            if ("orders.imported".equals(e.path("action").asText())) {
              imports.add(e);
            }
          });
      assertThat(imports).as(tenant).hasSize(1);
      JsonNode e = imports.get(0);
      assertThat(e.path("actorType").asText()).isEqualTo("SYSTEM");
      assertThat(e.path("actorId").asText()).isEqualTo("system:order-import");
      assertThat(e.path("subjectType").asText()).isEqualTo("IMPORT");
    }
  }

  @Test
  void cleaningReportEndpointAndFile() throws Exception {
    ResponseEntity<String> response = getAsAdmin("/admin/orders/cleaning-report");
    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    JsonNode body = json.readTree(response.getBody());
    assertThat(body.path("status").asText()).isEqualTo("SUCCEEDED");
    assertThat(body.path("source").asText()).endsWith("orders.csv");
    JsonNode counts = body.path("counts");
    assertThat(counts.path("rows").asInt()).isEqualTo(185);
    assertThat(counts.path("imported").asInt()).isEqualTo(182);
    assertThat(counts.path("clean").asInt()).isEqualTo(39);
    assertThat(counts.path("fixed").asInt()).isEqualTo(117);
    assertThat(counts.path("undecided").asInt()).isEqualTo(26);
    assertThat(counts.path("rejected").asInt()).isEqualTo(2);
    assertThat(counts.path("duplicatesDropped").asInt()).isEqualTo(1);

    List<JsonNode> line186 = new ArrayList<>();
    body.path("issues")
        .forEach(i -> {
          if (i.path("line").asInt() == 186) line186.add(i);
        });
    assertThat(line186)
        .singleElement()
        .satisfies(i -> {
          assertThat(i.path("outcome").asText()).isEqualTo("FIXED");
          assertThat(i.path("reason").asText()).isEqualTo("phone 01711-000001 -> +8801711000001");
        });

    String markdown = Files.readString(Path.of(REPORT_PATH));
    assertThat(markdown)
        .contains("line 186 ORD-2003 greenleaf FIXED phone 01711-000001 -> +8801711000001");
    assertThat(markdown)
        .contains("line 7 ORD-1005 aurora REJECTED total_bdt -13600 is not positive");
  }

  @Test
  void secondImportIsRefusedWith409AndChangesNothing() {
    ResponseEntity<String> response = postAsAdmin("/admin/orders/import");

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
    assertThat(orderCount()).isEqualTo(182);
  }

  @Test
  void orderEndpointsNeedTheAdminToken() {
    assertThat(http.getForEntity("/admin/orders/cleaning-report", String.class).getStatusCode())
        .isEqualTo(HttpStatus.UNAUTHORIZED);
    assertThat(http.postForEntity("/admin/orders/import", null, String.class).getStatusCode())
        .isEqualTo(HttpStatus.UNAUTHORIZED);
  }
}
