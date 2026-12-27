package com.orderdesk.core.health;

import com.orderdesk.core.resilience.FaultInjector;
import com.orderdesk.core.config.OrderDeskProperties;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** {@code GET /health}: database and payment provider, probed in parallel within a fixed budget. */
@RestController
public class HealthController {

  /** Head-room over the probe timeout before the controller stops waiting. */
  private static final Duration SLACK = Duration.ofMillis(500);

  private final DatabaseProbe database;
  private final PaymentsProbe payments;
  private final Duration budget;
  private final FaultInjector faults;
  private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

  public HealthController(
      DatabaseProbe database, PaymentsProbe payments, OrderDeskProperties properties, FaultInjector faults) {
    this.faults = faults;
    this.database = database;
    this.payments = payments;
    this.budget = properties.health().probeTimeout().plus(SLACK);
  }

  @GetMapping("/health")
  public ResponseEntity<HealthReport> health() {
    CompletableFuture<Integer> tenants =
        start(() -> database.tenantCount().orElse(null), null);
    CompletableFuture<Boolean> paymentsUp = start(payments::reachable, false);

    HealthReport report = HealthReport.of(tenants.join(), paymentsUp.join(), faults.activeNames());
    HttpStatus status =
        HealthReport.DOWN.equals(report.status()) ? HttpStatus.SERVICE_UNAVAILABLE : HttpStatus.OK;
    return ResponseEntity.status(status).body(report);
  }

  private <T> CompletableFuture<T> start(Supplier<T> probe, T whenTooSlow) {
    return CompletableFuture.supplyAsync(probe, executor)
        .completeOnTimeout(whenTooSlow, budget.toMillis(), TimeUnit.MILLISECONDS)
        .exceptionally(e -> whenTooSlow);
  }

  @PreDestroy
  void shutdown() {
    executor.shutdownNow();
  }
}
