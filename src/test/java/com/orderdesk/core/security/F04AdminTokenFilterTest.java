package com.orderdesk.core.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.orderdesk.core.config.OrderDeskProperties;
import java.net.URI;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/** Plan case 7 (empty token, Q2): an unset ADMIN_TOKEN rejects every admin call. */
class F04AdminTokenFilterTest {

  private static AdminTokenFilter filterWithToken(String token) {
    return new AdminTokenFilter(
        new OrderDeskProperties(
            new OrderDeskProperties.Payments(URI.create("http://localhost:9000")),
            new OrderDeskProperties.Health(Duration.ofSeconds(2)),
            new OrderDeskProperties.Admin(token)));
  }

  private static MockHttpServletRequest adminRequest(String authorization) {
    MockHttpServletRequest request = new MockHttpServletRequest("GET", "/admin/audit");
    request.setServletPath("/admin/audit");
    if (authorization != null) {
      request.addHeader("Authorization", authorization);
    }
    return request;
  }

  @Test
  void emptyConfiguredTokenRejectsEvenAnEmptyBearer() throws Exception {
    MockHttpServletResponse response = new MockHttpServletResponse();
    MockFilterChain chain = new MockFilterChain();

    filterWithToken("").doFilter(adminRequest("Bearer "), response, chain);

    assertThat(response.getStatus()).isEqualTo(401);
    assertThat(chain.getRequest()).as("request must not reach the controller").isNull();
  }

  @Test
  void nullConfiguredTokenRejects() throws Exception {
    MockHttpServletResponse response = new MockHttpServletResponse();
    MockFilterChain chain = new MockFilterChain();

    filterWithToken(null).doFilter(adminRequest("Bearer anything"), response, chain);

    assertThat(response.getStatus()).isEqualTo(401);
    assertThat(chain.getRequest()).isNull();
  }

  /** Review finding: .env.example copied unchanged must not give a working, public token. */
  @ParameterizedTest
  @ValueSource(strings = {"REPLACE_ME", "replace_me", "changeme", "<your-token>", "${ADMIN_TOKEN}"})
  void placeholderConfiguredTokenRejectsEvenWhenPresented(String placeholder) throws Exception {
    MockHttpServletResponse response = new MockHttpServletResponse();
    MockFilterChain chain = new MockFilterChain();

    filterWithToken(placeholder).doFilter(adminRequest("Bearer " + placeholder), response, chain);

    assertThat(response.getStatus()).isEqualTo(401);
    assertThat(chain.getRequest()).isNull();
  }

  @Test
  void matchingTokenPassesThrough() throws Exception {
    MockHttpServletResponse response = new MockHttpServletResponse();
    MockFilterChain chain = new MockFilterChain();

    filterWithToken("s3cret").doFilter(adminRequest("Bearer s3cret"), response, chain);

    assertThat(chain.getRequest()).isNotNull();
    assertThat(response.getStatus()).isEqualTo(200);
  }

  @Test
  void tokenIsNotEchoedInTheResponse() throws Exception {
    MockHttpServletResponse response = new MockHttpServletResponse();

    filterWithToken("s3cret")
        .doFilter(adminRequest("Bearer wrong-guess"), response, new MockFilterChain());

    assertThat(response.getContentAsString()).doesNotContain("s3cret").doesNotContain("wrong-guess");
  }
}
