package com.orderdesk.orders;

import com.orderdesk.audit.ActorType;
import com.orderdesk.audit.AuditDraft;
import com.orderdesk.audit.AuditService;
import com.orderdesk.audit.SubjectType;
import com.orderdesk.core.errors.ConflictException;
import com.orderdesk.core.errors.UnprocessableException;
import com.orderdesk.core.tenant.TenantDirectory;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Imports the client's export into an empty {@code orders} table (plan Q1). Everything for one run
 * (orders, issues, the run row, one audit row per tenant) commits together, under an advisory lock
 * so that two imports at once cannot both run. A malformed or unreadable file imports nothing and
 * leaves a FAILED run.
 */
@Service
public class OrderImportService {

  public static final String SYSTEM_ACTOR = "system:order-import";
  private static final String ALREADY_IMPORTED =
      "Orders are already imported; an import runs only into an empty table.";
  private static final Logger log = LoggerFactory.getLogger(OrderImportService.class);

  private final OrdersProperties properties;
  private final OrderRepository orders;
  private final ImportRunRepository runs;
  private final TenantDirectory tenants;
  private final AuditService audit;
  private final JdbcClient jdbc;
  private final TransactionTemplate tx;
  private final Clock clock;
  private final CleaningReport report;

  public OrderImportService(
      OrdersProperties properties,
      OrderRepository orders,
      ImportRunRepository runs,
      TenantDirectory tenants,
      AuditService audit,
      JdbcClient jdbc,
      TransactionTemplate tx,
      Clock clock,
      CleaningReport report) {
    this.properties = properties;
    this.orders = orders;
    this.runs = runs;
    this.tenants = tenants;
    this.audit = audit;
    this.jdbc = jdbc;
    this.tx = tx;
    this.clock = clock;
    this.report = report;
  }

  /** True when the table already has orders (the startup import then does nothing). */
  public boolean alreadyImported() {
    return orders.count() > 0;
  }

  /**
   * Imports the configured file.
   *
   * @throws ConflictException when orders already exist (409)
   * @throws UnprocessableException when the file is missing, unreadable or malformed (422)
   */
  public ImportSummary importFile(String actor) {
    // Checked first so that a re-import is always 409, whatever state the file is in now (the
    // check is repeated under the lock below, which is what makes it safe).
    if (alreadyImported()) {
      throw new ConflictException(ALREADY_IMPORTED);
    }
    Path path = properties.csvPath();
    String source = path.toString().replace('\\', '/');
    Instant startedAt = clock.instant();
    UUID importId = UUID.randomUUID();

    byte[] bytes;
    try {
      bytes = Files.readAllBytes(path);
    } catch (IOException e) {
      throw failed(
          importId,
          startedAt,
          source,
          null,
          actor,
          "cannot read " + source + ": " + e.getClass().getSimpleName());
    }
    String sha256 = sha256(bytes);

    CleaningResult result;
    try {
      result = new OrderCsvCleaner(tenants.ids()).clean(new String(bytes, StandardCharsets.UTF_8));
    } catch (MalformedCsvException e) {
      throw failed(importId, startedAt, source, sha256, actor, e.getMessage());
    }

    tx.executeWithoutResult(status -> {
      // Serialises imports across threads and instances; released at commit or rollback.
      jdbc.sql("select pg_advisory_xact_lock(hashtext('orders-import'))").query().singleRow();
      if (orders.count() > 0) {
        throw new ConflictException(ALREADY_IMPORTED);
      }
      Instant now = clock.instant();
      runs.insertRun(
          importId,
          startedAt,
          now,
          source,
          sha256,
          ImportStatus.SUCCEEDED,
          null,
          result.counts(),
          actor);
      orders.insertAll(result.orders().stream().map(o -> o.withImport(importId, now)).toList());
      runs.insertIssues(importId, result.issues());
      auditPerTenant(importId, source, sha256, result);
    });

    ImportSummary summary = runs.find(importId);
    report.write(properties.reportPath(), summary);
    log.info(
        "Imported {} orders from {} ({} clean, {} fixed, {} undecided, {} rejected, {} duplicates dropped)",
        result.counts().imported(),
        source,
        result.counts().clean(),
        result.counts().fixed(),
        result.counts().undecided(),
        result.counts().rejected(),
        result.counts().duplicatesDropped());
    return summary;
  }

  /** One {@code orders.imported} row per tenant that had rows in the file. */
  private void auditPerTenant(UUID importId, String source, String sha256, CleaningResult result) {
    Map<String, Map<String, Integer>> perTenant = new TreeMap<>();
    result
        .orders()
        .forEach(o ->
            perTenant
                .computeIfAbsent(o.tenant(), t -> new LinkedHashMap<>())
                .merge(o.dataQuality().name().toLowerCase(), 1, Integer::sum));
    result.issues().stream()
        .filter(i -> i.outcome() == IssueOutcome.REJECTED && tenants.ids().contains(i.tenant()))
        .forEach(i ->
            perTenant
                .computeIfAbsent(i.tenant(), t -> new LinkedHashMap<>())
                .merge("rejected", 1, Integer::sum));
    perTenant.forEach((tenant, counts) ->
        audit.record(
            new AuditDraft(
                tenant,
                ActorType.SYSTEM,
                SYSTEM_ACTOR,
                "orders.imported",
                SubjectType.IMPORT,
                importId.toString(),
                Map.of("importId", importId.toString(), "source", source, "sha256", sha256),
                Map.copyOf(counts),
                null,
                null,
                null,
                null)));
  }

  private UnprocessableException failed(
      UUID importId, Instant startedAt, String source, String sha256, String actor, String error) {
    tx.executeWithoutResult(status ->
        runs.insertRun(
            importId,
            startedAt,
            clock.instant(),
            source,
            sha256,
            ImportStatus.FAILED,
            error,
            null,
            actor));
    return new UnprocessableException("Import failed, nothing was imported: " + error);
  }

  private static String sha256(byte[] bytes) {
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }
}
