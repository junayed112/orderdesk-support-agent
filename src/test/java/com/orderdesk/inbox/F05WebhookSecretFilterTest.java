package com.orderdesk.inbox;

import static org.assertj.core.api.Assertions.assertThat;

import com.orderdesk.core.security.WebhookSecretFilter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/** Plan case 3: the webhook secret, including unset and placeholder secrets (fail closed). */
class F05WebhookSecretFilterTest {

  private static MockHttpServletRequest webhook(String secret) {
    MockHttpServletRequest request = new MockHttpServletRequest("POST", "/webhook");
    request.setServletPath("/webhook");
    if (secret != null) {
      request.addHeader("X-Webhook-Secret", secret);
    }
    return request;
  }

  private static MockHttpServletResponse run(
      String configured, MockHttpServletRequest request, MockFilterChain chain) throws Exception {
    MockHttpServletResponse response = new MockHttpServletResponse();
    new WebhookSecretFilter(configured).doFilter(request, response, chain);
    return response;
  }

  @Test
  void rightSecretPassesThrough() throws Exception {
    MockFilterChain chain = new MockFilterChain();

    MockHttpServletResponse response = run("s3cret-value", webhook("s3cret-value"), chain);

    assertThat(chain.getRequest()).isNotNull();
    assertThat(response.getStatus()).isEqualTo(200);
  }

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(strings = {"wrong", "s3cret-valu", "s3cret-value ", "S3CRET-VALUE"})
  void missingOrWrongSecretIs401(String presented) throws Exception {
    MockFilterChain chain = new MockFilterChain();

    MockHttpServletResponse response = run("s3cret-value", webhook(presented), chain);

    assertThat(response.getStatus()).isEqualTo(401);
    assertThat(response.getContentType()).startsWith("application/problem+json");
    assertThat(response.getContentAsString()).doesNotContain("s3cret").doesNotContain("wrong");
    assertThat(chain.getRequest()).as("must not reach the controller").isNull();
  }

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(strings = {"REPLACE_ME", "changeme", "<webhook-secret>", "${WEBHOOK_SECRET}"})
  void unsetOrPlaceholderSecretRejectsEverything(String configured) throws Exception {
    MockFilterChain chain = new MockFilterChain();

    MockHttpServletResponse response = run(configured, webhook(configured), chain);

    assertThat(response.getStatus()).isEqualTo(401);
    assertThat(chain.getRequest()).isNull();
  }

  @Test
  void otherPathsAreNotFiltered() throws Exception {
    MockHttpServletRequest request = new MockHttpServletRequest("GET", "/health");
    request.setServletPath("/health");
    MockFilterChain chain = new MockFilterChain();

    run("s3cret-value", request, chain);

    assertThat(chain.getRequest()).isNotNull();
  }
}
