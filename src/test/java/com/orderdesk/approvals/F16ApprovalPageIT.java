package com.orderdesk.approvals;

import static org.assertj.core.api.Assertions.assertThat;

import com.orderdesk.support.StubbedPaymentsTest;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;

/**
 * F16 page: {@code GET /approvals} lists the approver's pending refunds with a form per refund
 * (CSRF-protected). Orders: greenleaf ORD-1048 (bob), bytekart ORD-1053 (bob), aurora ORD-1026.
 */
class F16ApprovalPageIT extends StubbedPaymentsTest {

  @Test
  void thePageListsOnlyTheApproversBrandsAndCarriesACsrfToken() {
    UUID mine = insertRefund("greenleaf", "ORD-1048", 1300, "PENDING_APPROVAL", "PHOTO_MISSING", "EVIDENCE");
    insertRefund("aurora", "ORD-1026", 8700, "PENDING_APPROVAL", "NONE", "OVER_LIMIT");

    ResponseEntity<String> page = http.withBasicAuth("bob", APPROVER_PASSWORD).getForEntity("/approvals", String.class);

    assertThat(page.getStatusCode()).isEqualTo(HttpStatus.OK);
    assertThat(page.getHeaders().getContentType()).isNotNull();
    assertThat(page.getHeaders().getContentType().isCompatibleWith(MediaType.TEXT_HTML)).isTrue();
    assertThat(page.getBody()).contains(mine.toString()).contains("ORD-1048").contains("1300")
        .contains("PHOTO_MISSING").doesNotContain("ORD-1026");
    assertThat(page.getBody()).contains("name=\"_csrf\"");
    assertThat(http.getForEntity("/approvals", String.class).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
  }

  @Test
  void theFormDecidesWithTheTokenAndIsRefusedWithoutIt() {
    UUID id = insertRefund("bytekart", "ORD-1053", 49000, "PENDING_APPROVAL", "NONE", "OVER_LIMIT");
    var bob = http.withBasicAuth("bob", APPROVER_PASSWORD);

    ResponseEntity<String> noToken = bob.exchange("/approvals/" + id + "/decision", HttpMethod.POST,
        form(null, "APPROVE", "checked", null), String.class);
    assertThat(noToken.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    assertThat(state(id)).isEqualTo("PENDING_APPROVAL");

    ResponseEntity<String> page = bob.getForEntity("/approvals", String.class);
    String token = csrf(page.getBody());
    String cookie = page.getHeaders().getFirst(HttpHeaders.SET_COOKIE);

    ResponseEntity<String> done = bob.exchange("/approvals/" + id + "/decision", HttpMethod.POST,
        form(token, "APPROVE", "checked the box photo", cookie), String.class);

    assertThat(done.getStatusCode()).isIn(HttpStatus.OK, HttpStatus.SEE_OTHER, HttpStatus.FOUND);
    assertThat(state(id)).isEqualTo("APPROVED");
    assertThat(audits("bytekart", "refund.approved", id.toString())).singleElement()
        .satisfies(a -> assertThat(a.get("actor_id")).isEqualTo("bob"));
  }

  private static HttpEntity<MultiValueMap<String, String>> form(String token, String decision, String reason,
      String cookie) {
    HttpHeaders h = new HttpHeaders();
    h.setContentType(MediaType.APPLICATION_FORM_URLENCODED);
    if (cookie != null) {
      h.add(HttpHeaders.COOKIE, cookie.split(";", 2)[0]);
    }
    MultiValueMap<String, String> body = new LinkedMultiValueMap<>();
    body.add("decision", decision);
    body.add("reason", reason);
    if (token != null) {
      body.add("_csrf", token);
    }
    return new HttpEntity<>(body, h);
  }

  private static String csrf(String html) {
    Matcher m = Pattern.compile("name=\"_csrf\"\\s+value=\"([^\"]+)\"").matcher(html);
    assertThat(m.find()).as("csrf hidden input").isTrue();
    return m.group(1);
  }
}
