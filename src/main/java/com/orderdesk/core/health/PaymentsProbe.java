package com.orderdesk.core.health;

import com.orderdesk.core.config.OrderDeskProperties;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Checks the payment provider with one read-only {@code GET /refunds} for a tenant that never
 * exists. One attempt, explicit timeout, no retry, never a write (U1-I5). This is the documented
 * exception to "every external call goes through Resilience4j" (plan.md, decisions).
 */
@Component
public class PaymentsProbe {

  private static final Logger log = LoggerFactory.getLogger(PaymentsProbe.class);
  static final String PROBE_PATH = "/refunds?tenant=__healthcheck__";

  private final URI probeUri;
  private final Duration timeout;
  private final HttpClient http;

  public PaymentsProbe(OrderDeskProperties properties) {
    String base = properties.payments().baseUrl().toString().replaceAll("/+$", "");
    this.probeUri = URI.create(base + PROBE_PATH);
    this.timeout = properties.health().probeTimeout();
    this.http = HttpClient.newBuilder().connectTimeout(timeout).build();
  }

  public boolean reachable() {
    HttpRequest request = HttpRequest.newBuilder(probeUri).timeout(timeout).GET().build();
    try {
      int status = http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
      if (status != 200) {
        log.warn("health: payments answered {}", status);
      }
      return status == 200;
    } catch (IOException e) {
      log.warn("health: payments unreachable: {}", e.toString());
      return false;
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return false;
    }
  }
}
