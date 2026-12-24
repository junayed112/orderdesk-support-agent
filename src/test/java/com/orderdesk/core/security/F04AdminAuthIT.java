package com.orderdesk.core.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.orderdesk.support.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

/** Plan case 7: /admin/** needs the admin token; everything not yet opened is denied. */
class F04AdminAuthIT extends IntegrationTest {

  private static final String AUDIT = "/admin/audit?tenant=aurora";

  private ResponseEntity<String> getWithAuthorization(String path, String authorization) {
    HttpHeaders headers = new HttpHeaders();
    if (authorization != null) {
      headers.set(HttpHeaders.AUTHORIZATION, authorization);
    }
    return http.exchange(path, HttpMethod.GET, new HttpEntity<>(headers), String.class);
  }

  @Test
  void noTokenIs401() {
    assertThat(getWithAuthorization(AUDIT, null).getStatusCode())
        .isEqualTo(HttpStatus.UNAUTHORIZED);
  }

  @Test
  void wrongTokenIs401() {
    assertThat(getWithAuthorization(AUDIT, "Bearer not-the-token").getStatusCode())
        .isEqualTo(HttpStatus.UNAUTHORIZED);
  }

  @Test
  void tokenWithoutBearerSchemeIs401() {
    assertThat(getWithAuthorization(AUDIT, "test-admin-token").getStatusCode())
        .isEqualTo(HttpStatus.UNAUTHORIZED);
  }

  @Test
  void unauthorizedResponseDoesNotLeakAuditData() {
    ResponseEntity<String> response = getWithAuthorization(AUDIT, null);
    assertThat(response.getBody()).doesNotContain("entries");
  }

  @Test
  void correctTokenIsAccepted() {
    assertThat(getAsAdmin(AUDIT).getStatusCode()).isEqualTo(HttpStatus.OK);
  }

  @Test
  void pathsNotOpenedYetAreDenied() {
    assertThat(getWithAuthorization("/webhook", null).getStatusCode())
        .isIn(HttpStatus.UNAUTHORIZED, HttpStatus.FORBIDDEN);
    assertThat(getWithAuthorization("/actuator/env", null).getStatusCode())
        .isIn(HttpStatus.UNAUTHORIZED, HttpStatus.FORBIDDEN, HttpStatus.NOT_FOUND);
  }
}
