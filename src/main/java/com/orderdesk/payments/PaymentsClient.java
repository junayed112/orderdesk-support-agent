package com.orderdesk.payments;

import com.orderdesk.core.resilience.Fault;
import com.orderdesk.core.resilience.FaultInjector;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import org.springframework.stereotype.Component;

/**
 * The payment provider ({@code data/mock_payments.py}): {@code POST /refund} with the order's
 * idempotency key and {@code GET /refunds}. Every call has a connect and a read timeout and goes
 * through the {@code payments} circuit breaker (U6 Q13). Never retries by itself: the worker
 * decides from the database, after reconciling (U6-I3).
 */
@Component
public class PaymentsClient {

  static final String BREAKER = "payments";

  private final String baseUrl;
  private final PaymentsProperties properties;
  private final HttpClient http;
  private final CircuitBreaker breaker;
  private final ObjectMapper json;
  private final FaultInjector faults;

  public PaymentsClient(PaymentsProperties properties, CircuitBreakerRegistry breakers, ObjectMapper json,
      FaultInjector faults) {
    this.faults = faults;
    this.baseUrl = properties.baseUrl().toString().replaceAll("/+$", "");
    this.properties = properties;
    // HTTP/1.1: the provider is a plain http.server; no h2c upgrade attempt on every call.
    this.http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
        .connectTimeout(properties.connectTimeout()).build();
    this.breaker = breakers.circuitBreaker(BREAKER);
    this.json = json;
  }

  /** One {@code POST /refund}; the same key and body for every attempt of an order's refund. */
  public SendResult send(String idempotencyKey, String tenant, String orderId, long amountBdt) {
    if (!breaker.tryAcquirePermission()) {
      return new SendResult.Retry(null, "CIRCUIT_OPEN");
    }
    long start = System.nanoTime();
    try {
      Map<String, Object> body = new LinkedHashMap<>();
      body.put("tenant", tenant);
      body.put("order_id", orderId);
      body.put("amount_bdt", amountBdt);
      HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + "/refund"))
          .timeout(properties.readTimeout())
          .header("Content-Type", "application/json")
          .header("Idempotency-Key", idempotencyKey)
          .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)))
          .build();
      injectedOutage();
      HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
      int status = response.statusCode();
      if (status == 200) {
        succeeded(start);
        return new SendResult.Paid(status, "200", refundId(response.body()));
      }
      if (status == 429 || status >= 500) {
        failed(start, status);
        return new SendResult.Retry(status, "HTTP " + status);
      }
      succeeded(start); // the provider answered; a 4xx is about this request, not the provider's health
      return new SendResult.Fatal(status, "HTTP " + status + ": " + shorten(response.body()));
    } catch (HttpTimeoutException e) {
      failed(start, e);
      return new SendResult.Retry(null, "timeout after " + properties.readTimeout().toSeconds() + "s");
    } catch (IOException e) {
      failed(start, e);
      return new SendResult.Retry(null, "connection error: " + e.getClass().getSimpleName());
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      breaker.releasePermission();
      return new SendResult.Retry(null, "interrupted");
    }
  }

  /**
   * {@code GET /refunds?tenant=&order_id=}: the provider's refund for this order, if any. Throws
   * {@link ReconcileException} when the answer is missing or unusable.
   */
  public Optional<ProviderRefund> find(String tenant, String orderId) {
    if (!breaker.tryAcquirePermission()) {
      throw new ReconcileException("CIRCUIT_OPEN");
    }
    long start = System.nanoTime();
    try {
      URI uri = URI.create(baseUrl + "/refunds?tenant=" + enc(tenant) + "&order_id=" + enc(orderId));
      injectedOutage();
      HttpResponse<String> response = http.send(
          HttpRequest.newBuilder(uri).timeout(properties.readTimeout()).GET().build(),
          HttpResponse.BodyHandlers.ofString());
      if (response.statusCode() != 200) {
        failed(start, response.statusCode());
        throw new ReconcileException("GET /refunds HTTP " + response.statusCode());
      }
      JsonNode refunds = json.readTree(response.body()).path("refunds");
      if (!refunds.isArray()) {
        // Code review U7 #4: an unusable answer is not "no refund"; a retry needs a real reconcile.
        failed(start, response.statusCode());
        throw new ReconcileException("GET /refunds answer has no refunds list");
      }
      succeeded(start);
      for (JsonNode r : refunds) {
        if (tenant.equals(r.path("tenant").asText()) && orderId.equals(r.path("order_id").asText())) {
          return Optional.of(new ProviderRefund(tenant, orderId, r.path("amount_bdt").asLong(),
              r.path("refund_id").asText()));
        }
      }
      return Optional.empty();
    } catch (HttpTimeoutException e) {
      failed(start, e);
      throw new ReconcileException("GET /refunds timeout");
    } catch (IOException e) {
      failed(start, e);
      throw new ReconcileException("GET /refunds connection error: " + e.getClass().getSimpleName());
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      breaker.releasePermission();
      throw new ReconcileException("interrupted");
    }
  }

  /** F19 {@code payments-down}: the provider cannot be reached, exactly like a refused connection. */
  private void injectedOutage() throws java.net.ConnectException {
    if (faults.active(Fault.PAYMENTS_DOWN)) {
      throw new java.net.ConnectException("injected fault: payments-down");
    }
  }

  /** The provider's refund id from a 200 body; null if unreadable (the next reconcile finds it). */
  private String refundId(String body) {
    try {
      return json.readTree(body).path("refund_id").asText(null);
    } catch (IOException e) {
      return null;
    }
  }

  private void succeeded(long start) {
    breaker.onSuccess(System.nanoTime() - start, TimeUnit.NANOSECONDS);
  }

  private void failed(long start, int status) {
    breaker.onError(System.nanoTime() - start, TimeUnit.NANOSECONDS, new IOException("HTTP " + status));
  }

  private void failed(long start, Throwable e) {
    breaker.onError(System.nanoTime() - start, TimeUnit.NANOSECONDS, e);
  }

  private static String enc(String s) {
    return URLEncoder.encode(s, StandardCharsets.UTF_8);
  }

  private static String shorten(String s) {
    return s == null ? "" : s.length() <= 200 ? s : s.substring(0, 200);
  }
}
