package com.orderdesk.orders;

import com.orderdesk.core.errors.NotFoundException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** F02 admin endpoints (admin token required by {@code SecurityConfig}). */
@RestController
@RequestMapping("/admin/orders")
public class OrderAdminController {

  private final OrderImportService imports;
  private final ImportRunRepository runs;

  public OrderAdminController(OrderImportService imports, ImportRunRepository runs) {
    this.imports = imports;
    this.runs = runs;
  }

  /** 200 summary; 409 if orders exist; 422 if the file is malformed. */
  @PostMapping("/import")
  public ImportSummary importOrders() {
    return imports.importFile("admin");
  }

  @GetMapping("/cleaning-report")
  public ImportSummary cleaningReport() {
    return runs.latest().orElseThrow(() -> new NotFoundException("No import has run yet."));
  }
}
