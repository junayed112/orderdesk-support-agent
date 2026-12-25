---
unit: U2
features: F02, F03
status: done
---

# U2 Client data: tests

The tests are written first, from the accepted `plan.md`. They fail because the U2 production classes do not exist yet.

## Correction to the plan found while writing tests

`aurora/ORD-2002` (line 184) was listed as "date FIXED". Its date `14/12/2026` is unambiguous (day > 12) and its phone is already E.164, so the row is **CLEAN**. `plan.md` is corrected. The counts in this file were later corrected during `/bolt-implement` (agreed by the user, 2026-12-25): line 72 `bytekart/ORD-1010` has the impossible date `31/11/2026` and is REJECTED by Q5, so the real file gives 182 imported (39 / 117 / 26), 2 rejected, 1 duplicate dropped. The tests were written with 183 / 118 / 1; see `build.md`.

## Test support change

`support/IntegrationTest` now also sets `orderdesk.orders.report-path=target/test-reports/cleaning-report.md` (`IntegrationTest.REPORT_PATH`), so tests never write into the repository's `reports/`.

## Test files

| Path (under `src/test/java/com/orderdesk/`) | Kind | Methods | Plan cases | Database |
|---|---|---|---|---|
| `orders/F02PhoneNormalizerTest.java` | unit (parameterised) | 2 | 1 | none |
| `orders/F02OrderDateParserTest.java` | unit (parameterised) | 2 | 2 | none |
| `orders/F02OrderCsvCleanerTest.java` | unit, the real `data/orders.csv` | 9 | 3–7 | none |
| `orders/F02CleaningRulesTest.java` | unit, synthetic rows | 6 | 8, 9 | none |
| `orders/F02OrderImportIT.java` | integration | 7 | 10, 11, 12, 15, 16 | shared (imported once at startup) |
| `orders/F02OrderImportMalformedIT.java` | integration | 2 | 13, Q7 | own container |
| `orders/F02OrderImportConcurrencyIT.java` | integration, real concurrency | 1 | 14 | own container |
| `policies/F03PolicyRulesTest.java` | unit (parameterised) | 4 | 17 | none |
| `policies/F03PolicyServiceTest.java` | unit | 5 | 18 | none |
| `policies/F03PolicySeedIT.java` | integration, read-only | 5 | 19 | shared |
| `policies/F03PolicyAdminIT.java` | integration, ordered | 8 | 20–23, 26 | own container |
| `policies/F03PolicyAppendOnlyIT.java` | integration | 3 | 24 | shared |
| `policies/F03PolicyConcurrencyIT.java` | integration, real concurrency | 1 | 25 | own container |

**Why some tests have their own database:** `orders` is import-once and `policy_version` is append-only, so a test that needs an empty `orders` table or publishes versions would change what other tests see. Those tests start their own `postgres:16`. Tests on the shared database only read, or assert things later versions cannot change.

## Coverage: case → test method

| # | Case | Test method |
|---|---|---|
| 1 | 4 phone shapes (+ spaces) → E.164; short, long, foreign, landline, `012…`, letters, blank → empty | `F02PhoneNormalizerTest.normalisesTheShapesFoundInTheExport`, `rejectsWhatIsNotABangladeshMobile` |
| 2 | ISO, `14/12/2026` (not assumed), `07/12/2026`, `12/12/2026` (assumed dd/MM), `4 Dec 2026`, `04 Dec 2026` parse; `13/13/2026`, `31/02/2026`, `2026-02-30`, `Dec 4`, `2026/12/04`, `yesterday`, blank → empty | `F02OrderDateParserTest.parsesTheFormatsFoundInTheExport`, `rejectsWhatCannotBeADate` |
| 3 | Real file → `CleaningCounts(185, 182, 39, 117, 26, 2, 1)`; line 72 `31/11/2026` REJECTED (`impossibleCalendarDateIsRejected`) | `F02OrderCsvCleanerTest.countsMatchTheDataProfile` |
| 4 | Line 7 `aurora/ORD-1005` REJECTED `total_bdt -13600 is not positive`; bytekart `ORD-1005` still imported | `…negativeTotalIsRejectedAndNotImported` |
| 5 | Line 182 FIXED `exact duplicate of line 12, dropped`; one `aurora/ORD-1010` kept, UNDECIDED, not actionable | `…exactDuplicateIsDroppedAndTheFirstRowKept` |
| 6 | The 4 event orders field by field; line 186 report line exact; line 3 notes in column order (`phone …; date … (assumed dd/MM)`); 26 UNDECIDED all blank status | `…theFourEventOrdersAreImportedExactly`, `line186ReportLineIsExact`, `ambiguousSlashDateIsFixedWithTheAssumption`, `blankStatusIsUndecided` |
| 7 | `ORD-1000` = 3 orders in 3 tenants; every issue has a line, reason and raw; no REJECTED key imported | `…sameOrderIdInThreeTenantsIsThreeOrders`, `everyIssueHasALineAndAReasonAndNoRejectedRowIsImported` |
| 8 | Trim/lower-case → CLEAN; unknown tenant, qty 0, bad phone, bad date → REJECTED (exact reasons); unknown status, unknown payment, price mismatch → UNDECIDED (exact notes); conflicting duplicate → both REJECTED; synthetic counts `(11, 5, 2, 0, 3, 6, 0)`; unknown-tenant row keeps tenant/id/line | `F02CleaningRulesTest.eachRuleGivesItsOutcome`, `unknownTenantRowStillReportsItsTenantAndId` |
| 9 | Missing column, renamed header → line 1; short row → its line (3); empty file | `F02CleaningRulesTest.missingColumnIsMalformed`, `renamedHeaderIsMalformed`, `rowWithTooFewFieldsIsMalformedAtItsLine`, `emptyFileIsMalformed` |
| 10 | Startup import: 182 rows, one SUCCEEDED run, `aurora/ORD-1005` absent; one `orders.imported` audit row per tenant (`SYSTEM`, `system:order-import`, subject `IMPORT`) | `F02OrderImportIT.startupImportLoaded183OrdersInOneSucceededRun`, `eachTenantGotOneImportAuditRow` |
| 11 | `GET /admin/orders/cleaning-report` counts + line-186 issue; markdown file has the line-186 and line-7 lines | `F02OrderImportIT.cleaningReportEndpointAndFile` |
| 12 | Second `POST /admin/orders/import` → `409`, still 182 | `F02OrderImportIT.secondImportIsRefusedWith409AndChangesNothing` |
| 13 | Malformed file at startup: app starts, 0 orders, FAILED run, no SUCCEEDED run (Q7); POST → `422` problem+json naming `line 3`, still 0 | `F02OrderImportMalformedIT.*` |
| 14 | Two simultaneous POSTs on an empty DB → `{200, 409}`, 182 rows, 1 SUCCEEDED run, 3 audit rows | `F02OrderImportConcurrencyIT.twoSimultaneousImportsGiveOne200AndOne409` |
| 15 | `findByCustomer`: greenleaf `+8801711000001` → only `ORD-2003`; bytekart → empty; every row has the asked tenant and phone; `find(tenant, id)` per tenant | `F02OrderImportIT.customerLookupIsScopedToTenantAndPhone`, `eventOrdersArePersistedWithTenantIdentity` |
| 16 | No token → `401` on both order endpoints | `F02OrderImportIT.orderEndpointsNeedTheAdminToken` |
| 17 | Full rules bind to the exact record; `{}` = all null; sale item without dates; 12 invalid inputs (typo field, negatives, wrong type, unknown/`UNKNOWN` status, `from > to`, missing item, missing `allowed`, not an object, not JSON) → `InvalidPolicyRulesException` with errors | `F03PolicyRulesTest.*` |
| 18 | Latest `effective_from ≤ at`; inclusive boundary; future version at its date; none before the first or with no versions; tie → higher version | `F03PolicyServiceTest.*` |
| 19 | Seeds: aurora v1 (no "Notice", 7 days, damaged+photo), aurora v2 (notice, 10/3 days, saree sale 2026-12-01..31), bytekart v1, greenleaf v1, exact rules and Dhaka-midnight dates; each seed audited by `system:policy-seed` with the label | `F03PolicySeedIT.*` |
| 20 | `in-force` at 10:00 Dhaka Dec 21 → v2; Nov 14 23:59:59 Dhaka → v1; Feb 28 → `404`; no `at` → now (Clock) → v2 | `F03PolicyAdminIT.inForceFollowsTheSeedDates`, `inForceDefaultsToNow` |
| 21 | POST v3 for 2027-01-01 Dhaka → `201`, `Location`, label `aurora@v3`, `createdBy admin`; in force: v2 until 2026-12-31T17:59:59Z, v3 from 18:00:00Z; list = v1, v2, v3 | `F03PolicyAdminIT.futureVersionTakesEffectAtItsDateWithoutRestart` |
| 22 | Past `effectiveFrom`, negative or unknown rule, missing text / effectiveFrom / rules, no offset → `422`; unknown tenant → `404` on POST, list and in-force; refused requests create nothing | `F03PolicyAdminIT.invalidRequestsAreRefused`, `refusedRequestsCreatedNoVersion` |
| 23 | `PUT`, `PATCH`, `DELETE` on `/admin/policies/aurora` and `/admin/policies/aurora/2` → `405` with `Allow` ⊇ {GET, POST}; no token → `401` | `F03PolicyAdminIT.versionsCannotBeEditedOrDeleted`, `policyEndpointsNeedTheAdminToken` |
| 24 | SQL `UPDATE` / `DELETE` / `TRUNCATE` on `policy_version` → `append-only`, row unchanged | `F03PolicyAppendOnlyIT.*` |
| 25 | 4 simultaneous POSTs for bytekart → `bytekart@v2..v5`, each once | `F03PolicyConcurrencyIT.simultaneousPublishesGetConsecutiveVersions` |
| 26 | Publish writes `policy.published` (`HUMAN`, `admin`, `POLICY/aurora@v3`, `policyVersion aurora@v3`) | `F03PolicyAdminIT.publishingIsAudited` |

## Contract the implementation must meet

**`com.orderdesk.orders`**
- `enum OrderStatus { PLACED, PACKED, SHIPPED, DELIVERED, CANCELLED, UNKNOWN }`, `enum PaymentMethod { BKASH, CARD, COD, UNKNOWN }`, `enum DataQuality { CLEAN, FIXED, UNDECIDED }`, `enum IssueOutcome { FIXED, REJECTED, UNDECIDED }`.
- `final class PhoneNormalizer { static Optional<String> normalize(String raw) }`: strips spaces and dashes; accepts `+8801…`, `8801…`, `01…`; result matches `^\+8801[3-9]\d{8}$`.
- `record ParsedDate(LocalDate date, boolean assumedDayMonth)`; `final class OrderDateParser { static Optional<ParsedDate> parse(String raw) }`: `yyyy-MM-dd`, `dd/MM/yyyy` (strict calendar; `assumedDayMonth` only when day ≤ 12), `d MMM yyyy` English, case-insensitive month.
- `record Order(String tenant, String orderId, String phoneE164, String item, int qty, long totalBdt, LocalDate orderDate, OrderStatus status, PaymentMethod payment, DataQuality dataQuality, String cleaningNotes, String deliveryAddress, UUID importId, Instant updatedAt)` with `boolean actionable()` (false for UNDECIDED, `UNKNOWN` status or `UNKNOWN` payment). The cleaner returns orders with `importId`/`updatedAt` null; `cleaningNotes` is null for CLEAN rows.
- `record ImportIssue(int line, String tenant, String orderId, String raw, IssueOutcome outcome, String reason)` with `String reportLine()` = `line <n> <orderId> <tenant> <OUTCOME> <reason>`.
- `record CleaningCounts(int rows, int imported, int clean, int fixed, int undecided, int rejected, int duplicatesDropped)`: `rejected` counts rows.
- `record CleaningResult(List<Order> orders, List<ImportIssue> issues, CleaningCounts counts)`.
- `class MalformedCsvException extends RuntimeException` with `int line()`; the message contains `line <n>`.
- `class OrderCsvCleaner(Set<String> knownTenants)` with `CleaningResult clean(String csvText)`. Rule order per row: tenant → qty/total → phone → date (the first REJECTED reason only) → status → payment → unit price; FIXED/UNDECIDED notes in column order, joined by `"; "`. Exact texts: `unknown tenant <x>`, `total_bdt <t> is not positive` (`qty <q> is not positive` for qty), `phone <x> cannot be normalised`, `order_date <x> cannot be parsed`, `phone <in> -> <e164>`, `date <in> -> <iso> (assumed dd/MM)`, `status is blank`, `status <x> is unknown`, `payment <x> is unknown`, `total_bdt <t> != qty <q> × unit price <p>`, `exact duplicate of line <n>, dropped`, `conflicting rows for <tenant>/<id> (lines …)`. Lines are file lines (header = 1).
- `OrderRepository` bean: `Optional<Order> find(String tenant, String orderId)`, `List<Order> findByCustomer(String tenant, String phoneE164)`; no lookup by order id alone.
- Endpoints: `POST /admin/orders/import` (200 summary / 409 / 422 problem+json), `GET /admin/orders/cleaning-report` (200 / 404). Summary JSON: `importId, source, sha256, startedAt, status, counts{rows, imported, clean, fixed, undecided, rejected, duplicatesDropped}, issues[{line, tenant, orderId, outcome, reason}]`.
- Config: `orderdesk.orders.csv-path`, `orderdesk.orders.import-on-startup`, `orderdesk.orders.report-path`. Startup import failure must not stop the app.
- Audit: per tenant `orders.imported`, `SYSTEM`, `system:order-import`, `SubjectType.IMPORT`.

**`com.orderdesk.policies`**
- `record SaleItem(String item, LocalDate from, LocalDate to)`, `record DamagedRefund(Boolean allowed, Boolean photoRequired, Integer reportWithinHours)`, `record PolicyRules(List<OrderStatus> cancelAllowedStatuses, Boolean cancelRequiresCod, List<OrderStatus> addressChangeAllowedStatuses, Integer returnWindowDays, Integer saleItemReturnWindowDays, List<SaleItem> saleItems, DamagedRefund damagedRefund, Boolean mayStateWarrantyDuration, Boolean foodReturnsAllowed)`.
- `final class PolicyRulesJson { static PolicyRules parse(String json) }` throwing `InvalidPolicyRulesException` (`List<String> errors()`): strict on unknown fields and types; rejects negatives, `UNKNOWN` status, `from > to`, a missing `item` or `damagedRefund.allowed`.
- `record PolicyVersion(long id, String tenant, int version, Instant effectiveFrom, String text, PolicyRules rules, String createdBy, Instant createdAt)` with `String label()`.
- `PolicyService` bean: `List<PolicyVersion> list(String tenant)` (oldest first), `Optional<PolicyVersion> inForce(String tenant, Instant at)`, publish; `static Optional<PolicyVersion> pickInForce(Collection<PolicyVersion>, Instant)`.
- Endpoints as in `plan.md` section 1; version JSON field names `label, tenant, version, effectiveFrom (ISO UTC), text, rules, createdBy, createdAt`; list = JSON array; `201` sets `Location`; `405` sets `Allow: GET, POST`; `422` problem+json for every body error.
- Seeds exactly as the accepted seed table (aurora v1 text = the file before `## Notice`).
- Audit: `policy.published`, subject `POLICY/<label>`, `policyVersion` = label; `SYSTEM system:policy-seed` for seeds, `HUMAN admin` for POSTs.

**Database:** `V3__orders.sql` (`orders`, `import_run`, `import_issue`, `audit_entry.subject_type` + `IMPORT`), `V4__policies.sql` (`policy_version` + append-only triggers whose message contains `append-only`). `SubjectType.IMPORT` added.

## Command run

```sh
JAVA_HOME="/c/Program Files/Java/jdk-21" ./mvnw -B test
```

## Failure output (expected: production classes missing)

```
[ERROR] COMPILATION ERROR :
[ERROR] src/test/java/com/orderdesk/orders/F02CleaningRulesTest.java:[17,17] cannot find symbol
[ERROR] src/test/java/com/orderdesk/orders/F02CleaningRulesTest.java:[19,11] cannot find symbol
...
[INFO] BUILD FAILURE
[INFO] Total time:  21.894 s
```

Missing symbols, all from the contract above and nothing else: `OrderStatus`, `IssueOutcome`, `DataQuality`, `PaymentMethod`, `Order`, `ImportIssue`, `CleaningCounts`, `CleaningResult`, `MalformedCsvException`, `OrderCsvCleaner`, `PhoneNormalizer`, `OrderDateParser`, `ParsedDate`, `OrderRepository`, `PolicyRules`, `PolicyVersion`, `PolicyRulesJson`, `InvalidPolicyRulesException`, `SaleItem`, `DamagedRefund`, `PolicyService`. There were no other compile errors (in particular, no error in U1 test code).

## Notes for /bolt-implement

- Docker Desktop must be running (`docker version` shows a Server section); `JAVA_HOME` must point to JDK 21.
- The shared test database gets `data/orders.csv` imported by whichever Spring context starts first. U1 tests are unaffected (they filter by their own unique values), but run the whole suite to confirm.
- Compose must mount `./data:/app/data:ro` and `./reports:/app/reports` for the app container (`.dockerignore` excludes `data/`).
- The local compose volume already has U1 data. The first U2 start will migrate V3/V4 and import into the empty `orders` table.
