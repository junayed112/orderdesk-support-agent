package com.orderdesk.orders;

import java.io.IOException;
import java.io.StringReader;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;

/**
 * Cleans the client's order export. Pure: no database, no clock. A structural problem (header,
 * field count, empty file) throws {@link MalformedCsvException} and nothing is imported.
 *
 * <p>Per row, in this order: duplicates by {@code (tenant, order_id)}; then the first REJECTED
 * reason of tenant, qty, total, phone, date; then FIXED / UNDECIDED notes in column order (phone,
 * date, status, payment, unit price), joined by {@code "; "}. File lines count the header as 1.
 */
public class OrderCsvCleaner {

  static final List<String> HEADER =
      List.of(
          "order_id",
          "tenant",
          "phone",
          "item",
          "qty",
          "total_bdt",
          "order_date",
          "status",
          "payment");

  private static final Map<String, OrderStatus> STATUSES =
      Map.of(
          "placed", OrderStatus.PLACED,
          "packed", OrderStatus.PACKED,
          "shipped", OrderStatus.SHIPPED,
          "delivered", OrderStatus.DELIVERED,
          "cancelled", OrderStatus.CANCELLED);

  private static final Map<String, PaymentMethod> PAYMENTS =
      Map.of("bkash", PaymentMethod.BKASH, "card", PaymentMethod.CARD, "cod", PaymentMethod.COD);

  private final Set<String> knownTenants;

  public OrderCsvCleaner(Set<String> knownTenants) {
    this.knownTenants = Set.copyOf(knownTenants);
  }

  /** One data row, fields trimmed; {@code tenant} lower-cased. */
  private record Row(int line, String raw, List<String> fields) {
    String orderId() {
      return fields.get(0);
    }

    String tenant() {
      return fields.get(1).toLowerCase(Locale.ROOT);
    }

    String key() {
      return tenant() + "/" + orderId();
    }

    /** The values compared for an exact duplicate: case-insensitive where matching is too. */
    List<String> normalised() {
      List<String> n = new ArrayList<>(fields);
      for (int i : new int[] {1, 7, 8}) { // tenant, status, payment
        n.set(i, n.get(i).toLowerCase(Locale.ROOT));
      }
      return n;
    }
  }

  /** A row that passed every REJECTED check, before the unit-price check. */
  private record Candidate(
      Row row, String phone, String item, int qty, long total, ParsedDate date) {}

  public CleaningResult clean(String csvText) {
    List<Row> rows = parse(csvText);
    List<ImportIssue> issues = new ArrayList<>();

    // 1. Duplicates by (tenant, order_id): identical rows keep the first; different rows are all
    //    rejected, because we cannot know which one is true (plan Q6).
    Map<String, List<Row>> byKey = new LinkedHashMap<>();
    rows.forEach(r -> byKey.computeIfAbsent(r.key(), k -> new ArrayList<>()).add(r));
    List<Row> kept = new ArrayList<>();
    int duplicatesDropped = 0;
    for (List<Row> group : byKey.values()) {
      Row first = group.get(0);
      if (group.size() == 1) {
        kept.add(first);
      } else if (group.stream().allMatch(r -> r.normalised().equals(first.normalised()))) {
        kept.add(first);
        for (Row dup : group.subList(1, group.size())) {
          issues.add(
              issue(
                  dup,
                  IssueOutcome.FIXED,
                  "exact duplicate of line " + first.line() + ", dropped"));
          duplicatesDropped++;
        }
      } else {
        String lines =
            group.stream().map(r -> String.valueOf(r.line())).collect(Collectors.joining(", "));
        for (Row r : group) {
          issues.add(
              issue(
                  r,
                  IssueOutcome.REJECTED,
                  "conflicting rows for " + r.key() + " (lines " + lines + ")"));
        }
      }
    }

    // 2. Rejections.
    List<Candidate> candidates = new ArrayList<>();
    for (Row r : kept) {
      String reason = rejection(r);
      if (reason != null) {
        issues.add(issue(r, IssueOutcome.REJECTED, reason));
      } else {
        candidates.add(candidate(r));
      }
    }

    // 3. Unit price per (tenant, item): the most common total/qty among the remaining rows.
    Map<String, Long> unitPrices = unitPrices(candidates);

    // 4. Notes and data quality.
    List<Order> orders = new ArrayList<>();
    int clean = 0;
    int fixed = 0;
    int undecided = 0;
    for (Candidate c : candidates) {
      List<String> fixes = new ArrayList<>();
      boolean doubtful = false;
      List<String> f = c.row().fields();

      if (!c.phone().equals(f.get(2))) {
        fixes.add("phone " + f.get(2) + " -> " + c.phone());
      }
      if (c.date().assumedDayMonth()) {
        fixes.add("date " + f.get(6) + " -> " + c.date().date() + " (assumed dd/MM)");
      }
      String rawStatus = f.get(7);
      OrderStatus status =
          STATUSES.getOrDefault(rawStatus.toLowerCase(Locale.ROOT), OrderStatus.UNKNOWN);
      if (rawStatus.isEmpty()) {
        fixes.add("status is blank");
        doubtful = true;
      } else if (status == OrderStatus.UNKNOWN) {
        fixes.add("status " + rawStatus + " is unknown");
        doubtful = true;
      }
      String rawPayment = f.get(8);
      PaymentMethod payment =
          PAYMENTS.getOrDefault(rawPayment.toLowerCase(Locale.ROOT), PaymentMethod.UNKNOWN);
      if (payment == PaymentMethod.UNKNOWN) {
        fixes.add("payment " + rawPayment + " is unknown");
        doubtful = true;
      }
      Long unitPrice = unitPrices.get(priceKey(c));
      if (unitPrice == null || c.total() != c.qty() * unitPrice) {
        fixes.add(
            "total_bdt "
                + c.total()
                + " != qty "
                + c.qty()
                + " × unit price "
                + (unitPrice == null ? "unknown" : unitPrice));
        doubtful = true;
      }

      DataQuality quality =
          doubtful
              ? DataQuality.UNDECIDED
              : fixes.isEmpty() ? DataQuality.CLEAN : DataQuality.FIXED;
      String notes = fixes.isEmpty() ? null : String.join("; ", fixes);
      switch (quality) {
        case CLEAN -> clean++;
        case FIXED -> fixed++;
        case UNDECIDED -> undecided++;
      }
      if (notes != null) {
        issues.add(
            issue(
                c.row(),
                quality == DataQuality.UNDECIDED ? IssueOutcome.UNDECIDED : IssueOutcome.FIXED,
                notes));
      }
      orders.add(
          new Order(
              c.row().tenant(),
              c.row().orderId(),
              c.phone(),
              c.item(),
              c.qty(),
              c.total(),
              c.date().date(),
              status,
              payment,
              quality,
              notes,
              null,
              null,
              null));
    }

    issues.sort(Comparator.comparingInt(ImportIssue::line));
    int rejected = (int) issues.stream().filter(i -> i.outcome() == IssueOutcome.REJECTED).count();
    CleaningCounts counts =
        new CleaningCounts(
            rows.size(), orders.size(), clean, fixed, undecided, rejected, duplicatesDropped);
    return new CleaningResult(orders, issues, counts);
  }

  private String rejection(Row r) {
    List<String> f = r.fields();
    if (!knownTenants.contains(r.tenant())) {
      return "unknown tenant " + f.get(1);
    }
    if (r.orderId().isEmpty()) {
      return "order_id is blank";
    }
    if (f.get(3).isEmpty()) {
      return "item is blank";
    }
    Optional<Long> qty = parseLong(f.get(4));
    if (qty.isEmpty() || qty.get() > Integer.MAX_VALUE) {
      return "qty " + f.get(4) + " is not a whole number";
    }
    if (qty.get() <= 0) {
      return "qty " + f.get(4) + " is not positive";
    }
    Optional<Long> total = parseLong(f.get(5));
    if (total.isEmpty()) {
      return "total_bdt " + f.get(5) + " is not a whole number";
    }
    if (total.get() <= 0) {
      return "total_bdt " + f.get(5) + " is not positive";
    }
    if (PhoneNormalizer.normalize(f.get(2)).isEmpty()) {
      return "phone " + f.get(2) + " cannot be normalised";
    }
    if (OrderDateParser.parse(f.get(6)).isEmpty()) {
      return "order_date " + f.get(6) + " cannot be parsed";
    }
    return null;
  }

  private static Candidate candidate(Row r) {
    List<String> f = r.fields();
    return new Candidate(
        r,
        PhoneNormalizer.normalize(f.get(2)).orElseThrow(),
        f.get(3),
        Integer.parseInt(f.get(4)),
        Long.parseLong(f.get(5)),
        OrderDateParser.parse(f.get(6)).orElseThrow());
  }

  private static String priceKey(Candidate c) {
    return c.row().tenant() + "\u0000" + c.item();
  }

  private static Map<String, Long> unitPrices(List<Candidate> candidates) {
    Map<String, Map<Long, Integer>> votes = new HashMap<>();
    for (Candidate c : candidates) {
      if (c.total() % c.qty() == 0) {
        votes
            .computeIfAbsent(priceKey(c), k -> new TreeMap<>())
            .merge(c.total() / c.qty(), 1, Integer::sum);
      }
    }
    Map<String, Long> prices = new HashMap<>();
    // Most votes wins; on a tie the lower price (TreeMap order) wins, so the result is stable.
    votes.forEach((key, counts) ->
        prices.put(
            key,
            counts.entrySet().stream()
                .max(
                    Map.Entry.<Long, Integer>comparingByValue()
                        .thenComparing(Map.Entry.comparingByKey(Comparator.reverseOrder())))
                .orElseThrow()
                .getKey()));
    return prices;
  }

  private static Optional<Long> parseLong(String s) {
    if (!s.matches("-?\\d{1,18}")) {
      return Optional.empty();
    }
    return Optional.of(Long.parseLong(s));
  }

  private static ImportIssue issue(Row r, IssueOutcome outcome, String reason) {
    return new ImportIssue(r.line(), r.tenant(), r.orderId(), r.raw(), outcome, reason);
  }

  private static List<Row> parse(String csvText) {
    if (csvText == null || csvText.isBlank()) {
      throw new MalformedCsvException(1, "the file is empty");
    }
    // Empty lines are kept as records so that record numbers stay equal to file lines.
    CSVFormat format = CSVFormat.DEFAULT.builder().setIgnoreEmptyLines(false).get();
    List<Row> rows = new ArrayList<>();
    int lastLine = 0;
    try (CSVParser parser = CSVParser.parse(new StringReader(stripBom(csvText)), format)) {
      boolean header = true;
      for (CSVRecord record : parser) {
        int line = (int) record.getRecordNumber();
        lastLine = line;
        List<String> values = record.toList();
        if (header) {
          List<String> names =
              values.stream().map(v -> v.strip().toLowerCase(Locale.ROOT)).toList();
          if (!names.equals(HEADER)) {
            throw new MalformedCsvException(line, "header must be " + String.join(",", HEADER));
          }
          header = false;
          continue;
        }
        if (values.size() == 1 && values.get(0).isBlank()) {
          continue; // a blank line
        }
        if (values.size() != HEADER.size()) {
          throw new MalformedCsvException(
              line, "expected " + HEADER.size() + " fields, found " + values.size());
        }
        rows.add(
            new Row(line, String.join(",", values), values.stream().map(String::strip).toList()));
      }
    } catch (IOException | UncheckedIOException | IllegalStateException e) {
      // commons-csv reports a broken quote this way; the record after the last good one is at
      // fault.
      throw new MalformedCsvException(lastLine + 1, "unreadable CSV: " + e.getMessage());
    }
    if (rows.isEmpty()) {
      throw new MalformedCsvException(2, "the file has no order rows");
    }
    return rows;
  }

  private static String stripBom(String s) {
    return s.startsWith("﻿") ? s.substring(1) : s;
  }
}
