package com.orderdesk.core.health;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.orderdesk.core.config.OrderDeskProperties;
import com.orderdesk.support.Ports;
import java.net.URI;
import java.time.Duration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Plan case 5 (U1-I5): the probe only reads, and fails fast. */
class F01PaymentsProbeTest {

  private WireMockServer payments;

  @BeforeEach
  void start() {
    payments = new WireMockServer(wireMockConfig().dynamicPort());
    payments.start();
  }

  @AfterEach
  void stop() {
    payments.stop();
  }

  private static PaymentsProbe probeFor(String baseUrl) {
    return new PaymentsProbe(
        new OrderDeskProperties(
            new OrderDeskProperties.Payments(URI.create(baseUrl)),
            new OrderDeskProperties.Health(Duration.ofSeconds(2)),
            new OrderDeskProperties.Admin("")));
  }

  @Test
  void reachableWhenRefundsListAnswers200AndOnlyAGetIsSent() {
    payments.stubFor(
        get(urlPathEqualTo("/refunds"))
            .willReturn(aResponse().withStatus(200).withBody("{\"refunds\":[]}")));

    boolean reachable = probeFor(payments.baseUrl()).reachable();

    assertThat(reachable).isTrue();
    payments.verify(
        1,
        getRequestedFor(urlPathEqualTo("/refunds"))
            .withQueryParam("tenant", equalTo("__healthcheck__")));
    payments.verify(0, postRequestedFor(anyUrl()));
    payments.verify(1, anyRequestedFor(anyUrl()));
  }

  @Test
  void unreachableOnServerError() {
    payments.stubFor(get(urlPathEqualTo("/refunds")).willReturn(aResponse().withStatus(500)));

    assertThat(probeFor(payments.baseUrl()).reachable()).isFalse();
    payments.verify(1, anyRequestedFor(anyUrl())); // no retry
  }

  @Test
  void unreachableWithin3SecondsWhenSlow() {
    payments.stubFor(
        get(urlPathEqualTo("/refunds"))
            .willReturn(aResponse().withStatus(200).withFixedDelay(5_000)));

    long start = System.nanoTime();
    boolean reachable = probeFor(payments.baseUrl()).reachable();
    long elapsedMs = (System.nanoTime() - start) / 1_000_000;

    assertThat(reachable).isFalse();
    assertThat(elapsedMs).isLessThan(3_000);
  }

  @Test
  void unreachableWhenNothingListens() {
    assertThat(probeFor(Ports.closedPortUrl()).reachable()).isFalse();
  }
}
