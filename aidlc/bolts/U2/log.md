---
unit: U2
name: Client data
features: F02, F03
status: done
finished: 2026-12-25
---

# U2 Client data: log

## Feature status (final test run, 2026-12-25)

| Feature | Test classes | Tests passing | Runtime verified |
|---|---|---|---|
| F02 Order import and cleaning | `F02PhoneNormalizerTest`, `F02OrderDateParserTest`, `F02OrderCsvCleanerTest`, `F02CleaningRulesTest`, `F02OrderImportIT`, `F02OrderImportMalformedIT`, `F02OrderImportConcurrencyIT`, `F02OrderImportAfterFileChangeIT` | 62/62 | yes |
| F03 Policy versions | `F03PolicyRulesTest`, `F03PolicyServiceTest`, `F03PolicySeedIT`, `F03PolicyAdminIT`, `F03PolicyAppendOnlyIT`, `F03PolicyConcurrencyIT`, `F03PolicySeedRecoveryIT` | 41/41 | yes |

Whole suite (U1 + U2): **173/173** (`./mvnw -B test`, 2:06). `scripts/verify-data.sh`: OK.

## Unit

- **U2 Client data:** F02 Order import and cleaning, F03 Policy versions.
- **Done when:** the client's `orders.csv` is imported into PostgreSQL with every row cleaned, fixed, marked undecided or rejected with a reason and a file line, and a cleaning report. Each brand has versioned policies (text + structured rules), and the version in force at any instant can be read without a restart.

## Accepted decisions

Answers to the plan's open questions (the user accepted every proposal, 2026-12-25):
1. **Re-import:** `409`; an import runs only into an empty `orders` table. The check runs before the file is read (code review), so a re-import is `409` whatever the file looks like.
2. **Past-dated policy versions:** a POST with `effectiveFrom` before now (Clock) is `422`. Seeds are exempt.
3. **Seed rules:** the seed table as written (aurora v1 + v2, bytekart v1, greenleaf v1), including: aurora v2 keeps the damaged-item rule; aurora has no cancel/address rules; greenleaf damaged refunds need no photo; "sealed box" and "unworn, with tags" stay text only.
4. **Phone reformat** counts as FIXED.
5. **Unparseable date** → REJECTED. **Unknown status or payment** → imported as `UNKNOWN`, UNDECIDED.
6. **Conflicting duplicate** `(tenant, order_id)` → every row of that key REJECTED. Exact duplicates (case-insensitive tenant/status/payment) keep the first row.
7. **Startup import failure:** the app starts, logs ERROR, records a FAILED `import_run`. A POST retries.

Other decisions:
- **Real-file result (corrected with the user's agreement):** 185 rows → **182 imported = 39 CLEAN + 117 FIXED + 26 UNDECIDED; 2 REJECTED** (line 7 `aurora/ORD-1005` total `-13600`; line 72 `bytekart/ORD-1010` date `31/11/2026`); **1 duplicate dropped** (line 182 = line 12).
- Order identity `(tenant, order_id)`. `OrderRepository` has no lookup by order id alone; customer lookup is `(tenant, phone_e164)`.
- `Order.actionable()` is false for UNDECIDED, `UNKNOWN` status or `UNKNOWN` payment: later units take no automatic action on such orders.
- Unit price per `(tenant, item)` = the most common `total/qty` (ties → lower). A mismatch → UNDECIDED.
- Import concurrency: `pg_advisory_xact_lock(hashtext('orders-import'))` + emptiness check inside one transaction; PK is the backstop.
- Policy numbering: per-tenant `pg_advisory_xact_lock(hashtext('policy:' || tenant))` + `max + 1`; `unique (tenant, version)` is the backstop.
- In-force = latest `effective_from <= at`, ties → higher version, read from the DB on every call (no cache).
- Policy dates are midnight **Asia/Dhaka** (`orderdesk.time-zone`); instants stored in UTC.
- Seeding runs for a tenant without `created_by = 'seed'` versions, even if an admin version exists (code review).
- Policy body binding is strict (no unknown fields, no number→text, no fraction→int); every body error is `422`.
- Compose: app mounts `./data:/app/data:ro` and `./reports:/app/reports`; runs as `${APP_UID:-10001}:${APP_GID:-10001}`.

## Domain words to keep

- **Tables:** `orders` (PK `tenant, order_id`), `import_run` (with `ordinal` identity), `import_issue`, `policy_version` (append-only triggers, function `policy_version_reject_change`). `audit_entry.subject_type` includes `IMPORT`.
- **Enums:** `OrderStatus {PLACED, PACKED, SHIPPED, DELIVERED, CANCELLED, UNKNOWN}`, `PaymentMethod {BKASH, CARD, COD, UNKNOWN}`, `DataQuality {CLEAN, FIXED, UNDECIDED}`, `IssueOutcome {FIXED, REJECTED, UNDECIDED}`, `ImportStatus {SUCCEEDED, FAILED}`, `SubjectType.IMPORT`.
- **Classes (orders):** `Order`, `ImportIssue` (`reportLine()`), `CleaningCounts`, `CleaningResult`, `ImportSummary`, `ParsedDate`, `MalformedCsvException`, `PhoneNormalizer`, `OrderDateParser`, `OrderCsvCleaner`, `OrderRepository` (`find`, `findByCustomer`), `ImportRunRepository`, `OrderImportService`, `OrderImportRunner`, `CleaningReport`, `OrderAdminController`, `OrdersProperties`.
- **Classes (policies):** `PolicyRules`, `SaleItem`, `DamagedRefund`, `PolicyRulesJson` (`STRICT`, `parse`), `InvalidPolicyRulesException`, `PolicyVersion` (`label()` = `aurora@v2`), `PolicyService` (`list`, `inForce`, `inForceNow`, `publish`, `seed`, `pickInForce`), `PolicyRepository`, `PolicySeeder`, `PolicyAdminController`, `PoliciesProperties`.
- **Core:** `ConflictException` (409), `UnprocessableException` (422), `TimeZoneConfig` (`ZoneId` bean), `TenantDirectory.ids()`.
- **Audit actions:** `orders.imported` (`SYSTEM system:order-import`, `IMPORT/<importId>`, one per tenant); `policy.published` (`SYSTEM system:policy-seed` or `HUMAN admin`, `POLICY/<label>`, `policy_version` = label).
- **Endpoints:** `POST /admin/orders/import` (200 / 409 / 422), `GET /admin/orders/cleaning-report` (200 / 404), `GET|POST /admin/policies/{tenant}`, `GET /admin/policies/{tenant}/in-force?at=` (404 if none), PUT/PATCH/DELETE → `405 Allow: GET, POST`.
- **Config keys:** `orderdesk.orders.csv-path` (`ORDERS_CSV`), `orderdesk.orders.import-on-startup` (`ORDERS_IMPORT_ON_STARTUP`), `orderdesk.orders.report-path`, `orderdesk.policies.seed-dir` (`POLICIES_DIR`), `orderdesk.time-zone`, compose `APP_UID` / `APP_GID`.
- **Files:** `reports/cleaning-report.md` (generated, committed on purpose), `src/main/resources/policies/seed-rules.json`.

## Tests

- Paths: `src/test/java/com/orderdesk/orders/F02*`, `src/test/java/com/orderdesk/policies/F03*`.
- Counts: 15 classes, 103 cases (62 F02, 41 F03). Classes that change data that cannot be removed use their own PostgreSQL container.
- Command: `JAVA_HOME="/c/Program Files/Java/jdk-21" ./mvnw -B test` (Docker Desktop running). One feature: `./mvnw test -Dtest='F02*'`.

## Files changed

- **Migrations added:** `V3__orders.sql`, `V4__policies.sql`.
- **Main:** `orders/*` (22 files), `policies/*` (11 files), `core/errors/{ConflictException,UnprocessableException,ApiExceptionHandler}.java`, `core/time/TimeZoneConfig.java`, `core/tenant/TenantDirectory.java`, `audit/SubjectType.java`, `application.yml`, `policies/seed-rules.json`.
- **Ops:** `docker-compose.yml`, `Dockerfile`, `.env.example`.
- **Tests:** the 15 classes above; `support/IntegrationTest.java` (report path); `core/health/F01HealthDbDownIT.java` (no startup import).
- **Generated:** `reports/cleaning-report.md`.
- **AI-DLC:** `aidlc/bolts/U2/{plan,tests,build,log}.md`, `aidlc/state.md`.

## Code review (`/code-review`, 2026-12-25): 5 findings, all fixed

| # | Finding | What was done |
|---|---|---|
| 1 | Re-import with a broken/missing file → `422` + FAILED run; report then showed the empty run | Emptiness checked before reading the file; report = latest SUCCEEDED run. `F02OrderImportAfterFileChangeIT` |
| 2 | Duplicates differing only in case rejected as conflicting | Compare lower-cased tenant/status/payment. New case in `F02CleaningRulesTest` |
| 3 | Non-root container may not write `./reports` on Linux | Compose `user: ${APP_UID:-10001}:${APP_GID:-10001}`, `.env.example` note, Dockerfile group 10001. Runtime-checked on Windows only |
| 4 | `7.5` bound as 7; numbers accepted as text | `ACCEPT_FLOAT_AS_INT` off, number/boolean→text coercion fails. 3 rule cases + 1 admin case |
| 5 | Admin publish during a failed seed blocked seeding forever | Seed when no `created_by = 'seed'` version exists. `F03PolicySeedRecoveryIT` |

## Where an AI tool was wrong (for `docs/ai-usage.md` and the README)

1. **The data profile in the plan missed an impossible date.** The plan claimed every date parses and predicted 183 / 118 / 1. Line 72 has `31/11/2026`. The tests (written from the plan) failed against the real file, which exposed it. Expected numbers were corrected with the user's agreement; the accepted rule Q5 stayed unchanged.
2. **ORD-2002 was described as "date FIXED"** in the plan; it is CLEAN (`14/12/2026` is unambiguous). Found while writing tests.
3. **Four logic bugs and one deployment gap in AI-written code** (code review findings 1–5 above). All passed the tests written from the plan; a separate review agent found them. Lesson: tests from the plan cover the planned cases; a review looks for unplanned paths (state changes over time, case variants, library defaults, ordering of failures).
4. **Jackson defaults:** disabling `ALLOW_COERCION_OF_SCALARS` was assumed to make binding strict. It does not stop float→int or number→string (finding 4).

## Still open

- No delivery date in the export: return windows "from delivery" need a decision (U5/U6).
- U8: a separate DB role so the app owner cannot disable the append-only triggers on `audit_entry` and `policy_version`.
- `spotless:check` fails on committed U1 files (e.g. `AuditController`); U2 files are formatted. A small formatting fix, outside a bolt.
- Linux check of the compose `user:` setting (finding 3) was not run on this Windows machine.
- The local dev volume holds a test `aurora@v3` (2027-01-01) from the runtime check; `docker compose down -v` (user) resets it.
