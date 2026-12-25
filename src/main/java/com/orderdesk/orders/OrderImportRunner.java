package com.orderdesk.orders;

import com.orderdesk.core.errors.ConflictException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * Imports the export at startup when the table is empty. A failure never stops the app (plan Q7):
 * it is logged at ERROR, recorded as a FAILED run, and the import can be retried by POST.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class OrderImportRunner implements ApplicationRunner {

  private static final Logger log = LoggerFactory.getLogger(OrderImportRunner.class);

  private final OrdersProperties properties;
  private final OrderImportService service;

  public OrderImportRunner(OrdersProperties properties, OrderImportService service) {
    this.properties = properties;
    this.service = service;
  }

  @Override
  public void run(ApplicationArguments args) {
    if (!properties.importOnStartup()) {
      return;
    }
    try {
      if (service.alreadyImported()) {
        log.info("Orders already imported; startup import skipped");
        return;
      }
      service.importFile(OrderImportService.SYSTEM_ACTOR);
    } catch (ConflictException e) {
      log.info("Another instance imported the orders first; startup import skipped");
    } catch (RuntimeException e) {
      log.error(
          "Startup order import failed; the app runs without imported orders. {}", e.getMessage());
    }
  }
}
