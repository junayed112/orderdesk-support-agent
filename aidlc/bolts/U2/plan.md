---
unit: U2
name: Client data
features: F02, F03
status: accepted
accepted: 2026-12-25
---

# U2 Client data: plan

**Done when:** orders are imported clean, with a cleaning report. Policies are versioned with effective dates.

Builds on U1 (`aidlc/bolts/U1/log.md`): `tenant`, `audit_entry` + `AuditService.record` (MANDATORY tx), `JdbcClient` + plain SQL, `text` + `CHECK` enums, `AdminTokenFilter` on `/admin/**`, RFC 7807 errors via `ApiExceptionHandler`, injected `Clock`, secrets only from the environment, ports on 127.0.0.1. U2 is the **first real audit writer** (U1 still-open item).

## Data profile (`data/orders.csv`, measured 2026-12-24)

| Fact | Value |
|---|---|
| Rows | 185 data rows, 9 fields each, CRLF line endings, no quoted fields |
| Tenants | aurora 63, bytekart 61, greenleaf 61; all known, already lower-case |
| Repeated ids across tenants | `ORD-1000`…`ORD-1059` exist in all three tenants; `ORD-2001` in aurora and bytekart |
| Exact duplicate | `aurora/ORD-1010`, lines 12 and 182 (identical, blank status) |
| Phones | 4 shapes: `+8801…` 51, `01…` 51, `01…-…` 48, `8801…` 35. All normalisable to `+8801[3-9]XXXXXXXX` |
| Dates | ISO `2026-12-DD` 77, `dd/MM/yyyy` 62, `d Mon yyyy` / `dd Mon yyyy` 46. Only 2026; all `Dec` (2026-12-01…2026-12-20) except line 72 `31/11/2026`, which is not a real date (November has 30 days) |
| Slash dates | 27 have first part > 12 (proves dd/MM; one of them is line 72 `31/11/2026`, rejected); 0 have second part > 12; **35 are ambiguous** |
| Status | delivered 54, placed 31, shipped 29, cancelled 25, packed 19, **blank 27** |
| Payment | `bKash` 62, `card` 63, `COD` 60 |
| qty / total | qty 1–3; **one** non-positive total: line 7 `aurora/ORD-1005` `-13600` |
| Unit price | one price per tenant+item (e.g. Jamdani saree 6800, monitor 24500); no other mismatch |
| Event orders | line 183 `aurora/ORD-2001`, 184 `aurora/ORD-2002`, 185 `bytekart/ORD-2001`, 186 `greenleaf/ORD-2003` |

**Expected import result** (with the rules below): **182 orders imported** = 39 CLEAN + 117 FIXED + 26 UNDECIDED; **2 REJECTED** (line 7 negative total, line 72 `31/11/2026`, by Q5); **1 FIXED duplicate dropped** (line 182). 132 imported orders have a normalised phone, 35 a date `assumed dd/MM`.

> Corrected 2026-12-25 during `/bolt-implement` (agreed by the user): the first profile missed line 72's impossible date and predicted 183 / 118 / 1.

---

## 1. Requirements

### F02 Order import and cleaning

**Done when:** `orders.csv` is loaded clean. A report lists every row fixed, rejected or undecided, with a reason.
**Who uses it:** the system at startup; the developer and reviewer reading the report; every later unit reads `orders`.

**Inputs and API contract**

| Call | Auth | Result |
|---|---|---|
| Startup | n/a | Imports `orderdesk.orders.csv-path` when the `orders` table is empty |
| `POST /admin/orders/import` | admin token | Imports the same configured file (no body). `200` with the import summary; `409` if orders already exist (Q1); `422` if the file is malformed |
| `GET /admin/orders/cleaning-report` | admin token | `200` the latest import's report (JSON); `404` if no import ran yet |
| File `reports/cleaning-report.md` | n/a | Written after every successful import |

Import summary / report JSON:
```json
{
  "importId": "8f0c…", "source": "data/orders.csv", "sha256": "c837…",
  "startedAt": "2026-12-21T04:00:00Z", "status": "SUCCEEDED",
  "counts": {"rows": 185, "imported": 182, "clean": 39, "fixed": 117, "undecided": 26, "rejected": 2, "duplicatesDropped": 1},
  "issues": [
    {"line": 7,   "orderId": "ORD-1005", "tenant": "aurora",    "outcome": "REJECTED",  "reason": "total_bdt -13600 is not positive"},
    {"line": 182, "orderId": "ORD-1010", "tenant": "aurora",    "outcome": "FIXED",     "reason": "exact duplicate of line 12, dropped"},
    {"line": 186, "orderId": "ORD-2003", "tenant": "greenleaf", "outcome": "FIXED",     "reason": "phone 01711-000001 -> +8801711000001"}
  ]
}
```
Report line format (markdown and log): `line 186 ORD-2003 greenleaf FIXED phone 01711-000001 -> +8801711000001`. Several notes on one row are joined with `; `.

**Cleaning rules** (in this order, per row):

| Rule | Outcome |
|---|---|
| Trim every field; lower-case `tenant` and `status` | (normalisation, no note) |
| Tenant not in `tenant` table | REJECTED `unknown tenant <x>` |
| `qty` not an integer ≥ 1, or `total_bdt` not an integer ≥ 1 | REJECTED `qty/total_bdt … is not positive` |
| Phone not normalisable to `+8801[3-9]XXXXXXXX` | REJECTED `phone <x> cannot be normalised` |
| Phone normalised from another form | FIXED `phone <in> -> <E.164>` |
| Date `yyyy-MM-dd`, `dd/MM/yyyy`, `d MMM yyyy` (English) | parsed; slash dates are always dd/MM |
| Slash date with day and month both ≤ 12 | FIXED `date <in> -> <iso> (assumed dd/MM)` |
| Date not parseable (or dd/MM impossible, e.g. month 13) | REJECTED `order_date <x> cannot be parsed` (Q5) |
| Status blank | UNDECIDED `status is blank`; stored as `UNKNOWN` |
| Status not one of placed/packed/shipped/delivered/cancelled | UNDECIDED `status <x> is unknown`; stored as `UNKNOWN` (Q5) |
| Payment not bkash/card/cod (any case) | UNDECIDED `payment <x> is unknown`; stored as `UNKNOWN` (Q5) |
| `total_bdt != qty × unit_price`, unit price = most common `total/qty` for that tenant+item among non-rejected rows | UNDECIDED `total_bdt <t> != qty <q> × unit price <p>` |
| Same `(tenant, order_id)` again, identical after cleaning | the repeat is FIXED `exact duplicate of line <n>, dropped`; the first row is kept |
| Same `(tenant, order_id)` again with different values | **every** row with that key REJECTED `conflicting rows for <tenant>/<id> (lines …)` (Q6) |

`data_quality` of an imported row: UNDECIDED if any UNDECIDED note, else FIXED if any FIXED note, else CLEAN.

**Failures that must be seen**

| Case | Result |
|---|---|
| A REJECTED row | never in `orders`; listed in the report and `import_issue` |
| An UNDECIDED row | in `orders` with `data_quality = UNDECIDED`; `Order.actionable()` is false, so later units hand over |
| Malformed file: missing or renamed header column, a row with the wrong number of fields, unreadable file | `422` problem+json naming the line; `orders` unchanged (one transaction); `import_run` recorded as `FAILED` |
| Import while orders exist | `409` (Q1) |
| Two imports at the same moment | exactly one runs; the other gets `409`; no row twice |
| No / wrong admin token | `401` (U1) |
| The four event orders | imported exactly: `aurora/ORD-2001` saree 6800 delivered `+8801711000001`; `aurora/ORD-2002` kurti 1450 delivered `+8801711000002` CLEAN (`14/12/2026` is unambiguous; corrected in /bolt-test); `bytekart/ORD-2001` monitor 24500 shipped `+8801711000003`; `greenleaf/ORD-2003` honey 1300 placed COD `+8801711000001` |
| `aurora/ORD-1005` (line 7) | not in `orders` (REJECTED) |

**Events proving it:** e01/e02/e11 (aurora `ORD-2001`, `+8801711000001`), e03 (`+8801711000002`), e04/e05/e10 (bytekart `ORD-2001`, `+8801711000003`), e09 (greenleaf `ORD-2003`). They need the normalised phones and per-tenant identity from this unit; they are sent to the webhook in U3.

**Outside this unit:** address data (the export has none; `delivery_address` stays null), live sync with the client's system, the delivery date (the export has none; see Still open).

### F03 Policy versions

**Done when:** each brand's policy has versions with an effective date. A new version needs no redeploy.
**Who uses it:** a brand admin publishing a change; every later decision that cites a policy (U4–U6).

**API contract** (all with the admin token)

| Call | Result |
|---|---|
| `POST /admin/policies/{tenant}` `{"effectiveFrom": "2027-01-01T00:00:00+06:00", "text": "markdown", "rules": {…}}` | `201` + `Location`, body = the new version (`label` `bytekart@v2`) |
| `GET /admin/policies/{tenant}` | `200` list of versions, oldest first |
| `GET /admin/policies/{tenant}/in-force?at=ISO-8601` | `200` the version in force at that instant; `at` defaults to now (Clock); `404` if none in force |
| `PUT` / `PATCH` / `DELETE` on `/admin/policies/{tenant}` or `/admin/policies/{tenant}/{version}` | `405` with `Allow: GET, POST` |

Version JSON:
```json
{"label": "aurora@v2", "tenant": "aurora", "version": 2, "effectiveFrom": "2026-11-14T18:00:00Z",
 "text": "# Aurora Fashion - Customer Policy …", "rules": {…}, "createdBy": "seed", "createdAt": "…"}
```

**Structured rules** (code decides with these; the model only reads `text`). Every field is optional; **absent means "not covered by policy" → hand over**:

| Field | Type |
|---|---|
| `cancelAllowedStatuses` | list of `PLACED|PACKED|SHIPPED|DELIVERED` |
| `cancelRequiresCod` | boolean |
| `addressChangeAllowedStatuses` | list of statuses |
| `returnWindowDays` | integer ≥ 0 |
| `saleItemReturnWindowDays` | integer ≥ 0 |
| `saleItems` | list of `{ "item": text, "from": date?, "to": date? }` (inclusive, Dhaka dates) |
| `damagedRefund` | `{ "allowed": boolean, "photoRequired": boolean?, "reportWithinHours": integer? }` |
| `mayStateWarrantyDuration` | boolean |
| `foodReturnsAllowed` | boolean |

Unknown fields, wrong types, negative numbers, unknown statuses, or `from` after `to` → `422`.

**In force at `at`:** the version with the greatest `effective_from ≤ at`; ties broken by the highest `version`.

**Seed versions** (startup seeder, only for a tenant that has no versions; text read from `data/policies/*.md`, rules from `src/main/resources/policies/seed-rules.json`; dates are midnight Asia/Dhaka). Interpretation to confirm in Q3:

| Version | effectiveFrom | Text | Rules |
|---|---|---|---|
| `aurora@v1` | 2026-03-01 | the file **without** the "Notice (2026-11-15)" section | `returnWindowDays 7`; `damagedRefund {allowed true, photoRequired true}` |
| `aurora@v2` | 2026-11-15 | the whole file | `returnWindowDays 10`; `saleItemReturnWindowDays 3`; `saleItems [{item "Jamdani saree", from 2026-12-01, to 2026-12-31}]`; `damagedRefund {allowed true, photoRequired true}` |
| `bytekart@v1` | 2026-10-10 | whole file | `cancelAllowedStatuses [PLACED, PACKED]`; `cancelRequiresCod false`; `addressChangeAllowedStatuses [PLACED, PACKED]`; `returnWindowDays 7`; `mayStateWarrantyDuration false` |
| `greenleaf@v1` | 2026-09-01 | whole file | `foodReturnsAllowed false`; `damagedRefund {allowed true, reportWithinHours 24}`; `cancelAllowedStatuses [PLACED, PACKED, SHIPPED]`; `cancelRequiresCod true` |

Not set on purpose (so those requests hand over): aurora cancel and address change (the policy is silent); bytekart damaged refunds (not in the policy); greenleaf return window (food cannot be returned) and address change.

**Failures that must be seen**

| Case | Result |
|---|---|
| Edit or delete a version (HTTP) | `405` |
| Edit or delete a version (SQL `UPDATE`/`DELETE`/`TRUNCATE`) | DB trigger raises `policy_version is append-only` |
| Unknown tenant | `404` |
| Invalid rules JSON, missing `text` or `effectiveFrom`, `effectiveFrom` without an offset | `422` |
| `effectiveFrom` in the past (Q2) | `422` |
| No version in force at `at` (e.g. aurora before 2026-03-01) | `404` from the endpoint; `PolicyService.inForce` returns empty, so decisions hand over |
| Two POSTs for one tenant at once | two different version numbers, no gap, no error |

**Output to verify:** `in-force?at=2026-12-21T10:00:00+06:00` for aurora returns `aurora@v2`. After a POST of a future-dated v3, the same query still returns v2, and a query after its date returns v3, without a restart.

**Events proving it (later):** e03 (aurora return window: v2's 10 days, kurti is not a sale item), e01/e02 (saree is a sale item in December: 3 days), e10 (bytekart must not state a warranty duration), e07/e09 (greenleaf: no food returns, damaged within 24 h).

**Outside this unit:** a policy editor UI, approval of policy changes, per-admin identity (one shared token: `createdBy = "admin"`).

### Safety invariants this unit touches

| Invariant (CLAUDE.md) | How U2 keeps it |
|---|---|
| 1. Tenant filter; identity `(tenant, order_id)` | `orders` PK `(tenant, order_id)`; every `OrderRepository` read takes `tenant` (and the phone where the customer is the subject); there is no find-by-order-id-alone method. Policy reads take `tenant`. |
| 2. The model only sees the customer's orders and the policy in force | Provides `OrderRepository.findByCustomer(tenant, phoneE164)` and `PolicyService.inForce(tenant, at)` for U3/U4 to use; nothing else is exposed. |
| 3. Code decides with structured rules | `PolicyRules` is typed and validated; absent rule = not covered = hand over. |
| 6. Audit | Each import writes one audit row per tenant (`SYSTEM`, `system:order-import`, `orders.imported`, subject `IMPORT/<importId>`); each seed or POST writes `policy.published` (`SYSTEM system:policy-seed` or `HUMAN admin`, subject `POLICY/<label>`, `policy_version` = label). Same transaction as the change. |
| 7. When unsure, hand over | UNDECIDED rows and "no policy in force" / "rule absent" are made visible as data, so later units can hand over. |
| `data/` read-only | Import and seeder only read `data/`; compose mounts `./data` read-only into the app. |
| Time from `Clock` | `startedAt`, `createdAt`, the "past effectiveFrom" check and `in-force` default use the Clock. |

### Open questions (answered 2026-12-25: the user accepted every proposal)

1. **Re-import.** `POST /admin/orders/import` when `orders` already has rows. **Proposal:** `409` (import only into an empty table). Upserting would overwrite statuses our own actions change later (cancel in U5), and live sync is out of scope. Reset for development = `docker compose down -v` (user). Alternative: upsert by `(tenant, order_id)` and keep rows missing from the file.
   **Answer:** accepted: 409; import only into an empty table.
2. **Past-dated policy versions.** **Proposal:** a POST with `effectiveFrom` earlier than now (Clock) is `422`, so history never changes retroactively (decisions already cite the label in force). Seeds are exempt. Alternative: allow it.
   **Answer:** accepted: a past `effectiveFrom` is `422`; seeds are exempt.
3. **Seed rules.** Is the seed table above the right reading of the three policy files? In particular: (a) aurora v2 keeps v1's damaged-item rule; (b) aurora has no cancel/address rules (hand over); (c) greenleaf damaged refunds need no photo; (d) bytekart's "sealed box" and aurora's "unworn, with tags" stay in `text` only (the code cannot check them; the return flow in U6 asks a person).
   **Answer:** accepted: the seed table is accepted as written, including (a)–(d).
4. **Phone normalisation as FIXED.** The spec counts every phone reformatted to E.164 as FIXED (133 rows), so most rows are FIXED. **Proposal:** follow the spec. Alternative: format-only phone changes count as CLEAN and only appear in a note.
   **Answer:** accepted: follow the spec: every reformatted phone is FIXED.
5. **Rows the spec does not cover.** **Proposal:** unparseable date → REJECTED (a date is needed for every policy window); unknown status → UNDECIDED (`UNKNOWN`); unknown payment → UNDECIDED (`UNKNOWN`). None occur in the current file.
   **Answer:** accepted: unparseable date → REJECTED; unknown status or payment → UNDECIDED (`UNKNOWN`).
6. **Conflicting duplicates.** The same `(tenant, order_id)` with different values. **Proposal:** reject **all** rows for that key (we cannot tell which is right). None occur in the current file.
   **Answer:** accepted: reject all rows for a conflicting key.
7. **Startup import fails** (file missing or malformed). **Proposal:** the app still starts (health stays honest), logs an ERROR, records a `FAILED` import run, and orders stay empty until a successful `POST /admin/orders/import`.
   **Answer:** accepted: the app starts, logs an ERROR, records a `FAILED` run; orders stay empty until a successful POST.

### Decisions taken (change them if you disagree)

- CSV parsing with Apache Commons CSV (already in `pom.xml`), strict header `order_id,tenant,phone,item,qty,total_bdt,order_date,status,payment`.
- Effective dates and sale-item dates are Asia/Dhaka (`orderdesk.time-zone`). `order_date` is a calendar date (no time).
- `subject_type` gains `IMPORT` (one `ALTER` in V3, as U1 designed for).
- `import_issue` keeps `raw` (it holds phones: invented data, admin-only endpoint) and adds `import_id`, `tenant`, `order_id` for filtering.
- Compose mounts `./data` read-only and `./reports` writable into the app, because `.dockerignore` keeps `data/` out of the image.

---

## 2. Design

### Components

| Package / class | Responsibility |
|---|---|
| `orders/PhoneNormalizer` | Bangladesh mobile → `+8801[3-9]XXXXXXXX` or empty. |
| `orders/OrderDateParser` | the 3 formats → `ParsedDate(LocalDate, boolean assumedDayMonth)` or empty. |
| `orders/OrderCsvCleaner` | Pure function: CSV text + known tenants → `CleaningResult` (clean rows + issues + counts). No database, so the rules are unit-tested. |
| `orders/CleaningReport` | Counts + issues; renders JSON and the markdown file. |
| `orders/OrderImportService` | One transaction: advisory lock, emptiness check, insert orders + issues + run, audit per tenant; writes the report file after commit. |
| `orders/OrderImportRunner` | `ApplicationRunner`: imports at startup when empty (`orderdesk.orders.import-on-startup`). |
| `orders/OrderRepository` | `insertAll`, `count`, `find(tenant, orderId)`, `findByCustomer(tenant, phoneE164)`. Always tenant-filtered. |
| `orders/ImportRunRepository` | `import_run` and `import_issue`. |
| `orders/OrderAdminController` | `POST /admin/orders/import`, `GET /admin/orders/cleaning-report`. |
| `orders/Order`, `OrderStatus`, `PaymentMethod`, `DataQuality` | Domain types. |
| `policies/PolicyRules` (+ `SaleItem`, `DamagedRefund`) | Typed rules; strict JSON (unknown fields fail); validation. |
| `policies/PolicyVersion` | A stored version; `label()`. |
| `policies/PolicyRepository` | Insert, list, in-force query. Tenant-filtered. |
| `policies/PolicyService` | `publish(tenant, request, actor)`, `list(tenant)`, `inForce(tenant, Instant) → Optional<PolicyVersion>`. |
| `policies/PolicySeeder` | `ApplicationRunner` (after the order import): seeds tenants with no versions. |
| `policies/PolicyAdminController` | The F03 endpoints, including explicit `405` handlers. |
| `core/time/TimeZoneConfig` | Exposes `ZoneId orderdesk.time-zone` (Asia/Dhaka). |

### Request flow: import

```mermaid
sequenceDiagram
  participant C as Startup runner / POST /admin/orders/import
  participant S as OrderImportService
  participant X as OrderCsvCleaner
  participant DB as PostgreSQL
  participant A as AuditService
  C->>S: importConfiguredFile(actor)
  S->>S: read file (UTF-8), sha256
  S->>X: clean(text, knownTenants)
  X-->>S: CleaningResult or MalformedCsvException(line)
  Note over S,DB: BEGIN
  S->>DB: pg_advisory_xact_lock('orders-import')
  S->>DB: select count(*) from orders
  alt not empty
    S-->>C: 409 (rollback)
  else empty
    S->>DB: insert import_run, orders (batch), import_issue (batch)
    S->>A: record(orders.imported) once per tenant
    Note over S,DB: COMMIT
    S->>S: write reports/cleaning-report.md (after commit)
    S-->>C: 200 summary
  end
```
On `MalformedCsvException` nothing is inserted; a `FAILED` `import_run` is written in its own transaction (`REQUIRES_NEW`), and the caller gets `422`. No external calls.

### Request flow: publish a policy version

1. Validate the body (`422`); tenant exists (`404`); `effectiveFrom ≥ clock.instant()` (Q2).
2. BEGIN; `pg_advisory_xact_lock(hashtext('policy:' || tenant))`; `next = coalesce(max(version), 0) + 1`.
3. Insert `policy_version`; `AuditService.record(policy.published, HUMAN admin, POLICY/<label>, policyVersion=<label>)`.
4. COMMIT; `201` with `Location: /admin/policies/{tenant}/in-force?at=<effectiveFrom>`.

`in-force`: `select … where tenant = :t and effective_from <= :at order by effective_from desc, version desc limit 1`. Read on every call, so a new version takes effect at its date with no cache and no restart.

### Failure design

| Failure | Detected | Code does | Caller sees | Audited |
|---|---|---|---|---|
| Malformed CSV | `OrderCsvCleaner` (header, field count, Commons CSV error) | throws `MalformedCsvException(line, reason)` before any insert | `422` problem+json `line N: …` | `import_run` FAILED (no audit row: no tenant yet) |
| File missing/unreadable | `OrderImportService` | same as malformed | `422`; at startup: ERROR log, app starts (Q7) | `import_run` FAILED |
| Orders already present | count under the advisory lock | rollback | `409` | no |
| Audit insert fails | `AuditService` | whole import rolls back | `500` | nothing written (by design) |
| Report file cannot be written | after commit | WARN log; data stays imported | `200` (summary still returned) | n/a |
| Policy body invalid | Jackson strict binding + `PolicyRules.validate()` | reject | `422` with field errors | no |
| Unknown tenant | `TenantDirectory.exists` | reject | `404` | no |
| No version in force | `inForce` empty | n/a | endpoint `404`; later units hand over | n/a |
| SQL edit of a policy | trigger | exception | SQL error | row unchanged |

No timeouts, retries or idempotency keys: U2 makes no external calls.

### Concurrency

- **Two imports at once** (two instances starting, or two POSTs): `pg_advisory_xact_lock` serialises them; the second sees a non-empty table and gets `409`. The PK `(tenant, order_id)` is the backstop.
- **Two policy POSTs for one tenant:** the per-tenant advisory lock serialises `max+1`; `unique (tenant, version)` is the backstop. Result: v3 and v4, never two v3s.
- **Seeder on two instances:** the same per-tenant lock + "no versions yet" check inside the transaction.

### Configuration

| Key | Env | Default |
|---|---|---|
| `orderdesk.orders.csv-path` | `ORDERS_CSV` | `data/orders.csv` |
| `orderdesk.orders.import-on-startup` | `ORDERS_IMPORT_ON_STARTUP` | `true` |
| `orderdesk.orders.report-path` | n/a | `reports/cleaning-report.md` |
| `orderdesk.policies.seed-dir` | `POLICIES_DIR` | `data/policies` |
| `orderdesk.time-zone` | n/a | `Asia/Dhaka` |

No new secrets. Compose `app` gets `./data:/app/data:ro` and `./reports:/app/reports`.

### How a reviewer sees it work

```sh
export DB_PASSWORD=… ADMIN_TOKEN=…        # or .env
docker compose up -d --build              # import + seed run at startup
H="Authorization: Bearer $ADMIN_TOKEN"
curl -s -H "$H" localhost:8080/admin/orders/cleaning-report      # counts 182/39/117/26/2/1 + issues
cat reports/cleaning-report.md                                   # same, as markdown
curl -si -X POST -H "$H" localhost:8080/admin/orders/import      # 409: already imported
curl -s -H "$H" "localhost:8080/admin/policies/aurora/in-force?at=2026-12-21T10:00:00%2B06:00"   # aurora@v2
curl -s -H "$H" -H 'Content-Type: application/json' -X POST localhost:8080/admin/policies/aurora \
  -d '{"effectiveFrom":"2027-01-01T00:00:00+06:00","text":"…","rules":{"returnWindowDays":7}}'   # 201 aurora@v3
curl -s -H "$H" "localhost:8080/admin/policies/aurora/in-force?at=2027-01-02T00:00:00%2B06:00"   # aurora@v3
curl -si -X DELETE -H "$H" localhost:8080/admin/policies/aurora/2                                # 405
docker compose exec db psql -U orderdesk -d orderdesk -c "select tenant, order_id, phone_e164, status, data_quality from orders where order_id in ('ORD-2001','ORD-2002','ORD-2003','ORD-1005') order by 1,2"
curl -s -H "$H" "localhost:8080/admin/audit?tenant=aurora"       # orders.imported + policy.published rows
```

### What this unit leaves unchanged

`data/` (read-only; checksums must pass), U1 tables and classes except the `subject_type` CHECK (adds `IMPORT`) and `SubjectType.IMPORT`, `/health`, security rules (all new endpoints are under `/admin/**`).

---

## 3. Domain model

### `V3__orders.sql`

**`orders`**

| Column | Type | Null | Notes |
|---|---|---|---|
| `tenant` | `text` | no | FK → `tenant(id)`; PK part |
| `order_id` | `text` | no | PK part |
| `phone_e164` | `text` | no | `CHECK (phone_e164 ~ '^\+8801[3-9][0-9]{8}$')` |
| `item` | `text` | no | |
| `qty` | `integer` | no | `CHECK (qty > 0)` |
| `total_bdt` | `bigint` | no | `CHECK (total_bdt > 0)` |
| `order_date` | `date` | no | |
| `status` | `text` | no | `CHECK IN ('PLACED','PACKED','SHIPPED','DELIVERED','CANCELLED','UNKNOWN')` |
| `payment` | `text` | no | `CHECK IN ('BKASH','CARD','COD','UNKNOWN')` |
| `data_quality` | `text` | no | `CHECK IN ('CLEAN','FIXED','UNDECIDED')` |
| `cleaning_notes` | `text` | yes | notes joined with `; ` |
| `delivery_address` | `text` | yes | always null in U2 |
| `import_id` | `uuid` | no | FK → `import_run(id)` |
| `updated_at` | `timestamptz` | no | |

PK `(tenant, order_id)`; index `(tenant, phone_e164)`.

**`import_run`**: `id uuid PK`, `started_at timestamptz not null`, `finished_at timestamptz`, `source text not null`, `sha256 text`, `status text not null CHECK IN ('SUCCEEDED','FAILED')`, `error text`, `counts jsonb not null default '{}'`, `actor text not null`.

**`import_issue`**: `id bigserial PK`, `import_id uuid not null FK → import_run(id)`, `source_line integer not null`, `tenant text` (nullable, no FK: unknown tenants are reported too), `order_id text`, `raw text not null`, `outcome text not null CHECK IN ('FIXED','REJECTED','UNDECIDED')`, `reason text not null`. Index `(import_id, source_line)`.

Also in V3: `alter table audit_entry` drops and re-adds the `subject_type` CHECK with `'IMPORT'` added.

### `V4__policies.sql`

**`policy_version`**

| Column | Type | Null | Notes |
|---|---|---|---|
| `id` | `bigserial` | no | PK |
| `tenant` | `text` | no | FK → `tenant(id)` |
| `version` | `integer` | no | `CHECK (version > 0)`; unique `(tenant, version)` |
| `effective_from` | `timestamptz` | no | |
| `text` | `text` | no | |
| `rules` | `jsonb` | no | |
| `created_by` | `text` | no | `seed` or `admin` |
| `created_at` | `timestamptz` | no | from the Clock |

Index `(tenant, effective_from desc, version desc)`. Append-only: `policy_version_reject_change()` + triggers for UPDATE/DELETE (row) and TRUNCATE (statement), as for `audit_entry`.

### Java types

```java
// com.orderdesk.orders
enum OrderStatus  { PLACED, PACKED, SHIPPED, DELIVERED, CANCELLED, UNKNOWN }
enum PaymentMethod { BKASH, CARD, COD, UNKNOWN }
enum DataQuality  { CLEAN, FIXED, UNDECIDED }
enum IssueOutcome { FIXED, REJECTED, UNDECIDED }

record Order(String tenant, String orderId, String phoneE164, String item, int qty, long totalBdt,
             LocalDate orderDate, OrderStatus status, PaymentMethod payment, DataQuality dataQuality,
             String cleaningNotes, String deliveryAddress, UUID importId, Instant updatedAt) {
  boolean actionable();   // dataQuality != UNDECIDED && status != UNKNOWN
}
record ImportIssue(int line, String tenant, String orderId, String raw, IssueOutcome outcome, String reason) {}
record CleaningCounts(int rows, int imported, int clean, int fixed, int undecided, int rejected, int duplicatesDropped) {}
record CleaningResult(List<Order> orders, List<ImportIssue> issues, CleaningCounts counts) {}   // orders without importId/updatedAt yet
record ImportSummary(UUID importId, String source, String sha256, Instant startedAt, String status,
                     CleaningCounts counts, List<ImportIssue> issues) {}
record ParsedDate(LocalDate date, boolean assumedDayMonth) {}
class MalformedCsvException extends RuntimeException { int line(); }

// com.orderdesk.policies
record SaleItem(String item, LocalDate from, LocalDate to) {}
record DamagedRefund(Boolean allowed, Boolean photoRequired, Integer reportWithinHours) {}
record PolicyRules(List<OrderStatus> cancelAllowedStatuses, Boolean cancelRequiresCod,
                   List<OrderStatus> addressChangeAllowedStatuses, Integer returnWindowDays,
                   Integer saleItemReturnWindowDays, List<SaleItem> saleItems,
                   DamagedRefund damagedRefund, Boolean mayStateWarrantyDuration,
                   Boolean foodReturnsAllowed) {}
record PolicyVersion(long id, String tenant, int version, Instant effectiveFrom, String text,
                     PolicyRules rules, String createdBy, Instant createdAt) {
  String label();         // tenant + "@v" + version
}
record PublishPolicyRequest(OffsetDateTime effectiveFrom, String text, PolicyRules rules) {}

// com.orderdesk.audit
enum SubjectType { EVENT, ORDER, REFUND, APPROVAL, POLICY, IMPORT }   // IMPORT added
```

### Diagrams

```mermaid
erDiagram
  tenant ||--o{ orders : has
  tenant ||--o{ policy_version : has
  tenant ||--o{ audit_entry : has
  import_run ||--o{ orders : loaded
  import_run ||--o{ import_issue : reports
  orders {
    text tenant PK
    text order_id PK
    text phone_e164
    text item
    int qty
    bigint total_bdt
    date order_date
    text status
    text payment
    text data_quality
    text cleaning_notes
    text delivery_address
    uuid import_id FK
    timestamptz updated_at
  }
  import_run {
    uuid id PK
    timestamptz started_at
    text status
    jsonb counts
  }
  import_issue {
    bigint id PK
    uuid import_id FK
    int source_line
    text outcome
    text reason
  }
  policy_version {
    bigint id PK
    text tenant FK
    int version
    timestamptz effective_from
    jsonb rules
  }
```

Order status (U2 only imports it; the transitions are used by U5):
```mermaid
stateDiagram-v2
  [*] --> PLACED
  PLACED --> PACKED
  PACKED --> SHIPPED
  SHIPPED --> DELIVERED
  PLACED --> CANCELLED : if policy allows
  PACKED --> CANCELLED : if policy allows
  SHIPPED --> CANCELLED : greenleaf COD only (cancelRequiresCod)
  [*] --> UNKNOWN : blank or unknown status at import
  note right of UNKNOWN : not actionable, hand over
```

Import run:
```mermaid
stateDiagram-v2
  [*] --> SUCCEEDED : cleaned, inserted, audited, committed
  [*] --> FAILED : malformed or unreadable file (nothing imported)
```

`data_quality` is decided once at import (CLEAN / FIXED / UNDECIDED) and never changes in U2. A policy version has no lifecycle: it is written once and is in force from `effective_from` until a later version's `effective_from`.

### Domain words (keep these names)

`orders`, `import_run`, `import_issue`, `policy_version`, `OrderStatus`, `PaymentMethod`, `DataQuality`, `IssueOutcome`, `Order.actionable()`, `CleaningReport`, `ImportSummary`, `OrderCsvCleaner`, `PhoneNormalizer`, `OrderDateParser`, `OrderImportService`, `OrderRepository.findByCustomer(tenant, phoneE164)`, `PolicyRules`, `PolicyVersion.label()` = `<tenant>@v<n>`, `PolicyService.inForce(tenant, Instant)`, `policy.published`, `orders.imported`, `system:order-import`, `system:policy-seed`, `assumed dd/MM`, `orderdesk.time-zone`.

### Invariants later code must keep

1. **U2-I1:** a REJECTED row is never in `orders`.
2. **U2-I2:** no action runs on an order where `actionable()` is false (UNDECIDED or `UNKNOWN` status); such a request is handed over.
3. **U2-I3:** orders are read only by `(tenant, order_id)` or `(tenant, phone_e164)`; never by `order_id` alone.
4. **U2-I4:** a policy version is never updated or deleted (HTTP `405`, DB trigger).
5. **U2-I5:** decisions use `PolicyService.inForce(tenant, at)` with `at` = the time of the customer's message, and record its `label()` in the audit row; a missing version or an absent rule means hand over.
6. **U2-I6:** the import is all or nothing (one transaction) and runs at most once per empty table.

---

## 4. Test plan

Unit tests use in-memory CSV text and a fixed Clock (`2026-12-21T04:00:00Z`). Integration tests use the U1 Testcontainers setup; tests that need an empty `orders` table get their own PostgreSQL container (append-only and import-once data cannot be cleaned up).

| # | Case | Test class | Kind | Proves |
|---|---|---|---|---|
| 1 | The 4 phone shapes → `+8801711000001` etc.; landline, short, `+1…`, letters → empty | `F02PhoneNormalizerTest` | unit | phone rule |
| 2 | ISO, `14/12/2026`, `4 Dec 2026`, `04 Dec 2026` parse; `07/12/2026` → assumed dd/MM; `13/13/2026`, `2026-02-30`, `Dec 4` → empty | `F02OrderDateParserTest` | unit | date rule |
| 3 | The real `data/orders.csv` → counts 185 / 182 / 39 / 117 / 26 / 2 / 1 | `F02OrderCsvCleanerTest` | unit | F02 output |
| 4 | Line 7 `aurora/ORD-1005` REJECTED (`-13600`); not in the result | `F02OrderCsvCleanerTest` | unit | U2-I1 |
| 5 | Line 182 FIXED `exact duplicate of line 12, dropped`; one `aurora/ORD-1010` kept, UNDECIDED (blank status) | `F02OrderCsvCleanerTest` | unit | dedup |
| 6 | The 4 event orders exactly as in section 1; line 186 report line text exact | `F02OrderCsvCleanerTest` | unit | F02 output |
| 7 | `ORD-1000` present in all 3 tenants as 3 different orders | `F02OrderCsvCleanerTest` | unit | invariant 1 |
| 8 | Synthetic rows: unknown tenant, qty 0, bad phone, bad date → REJECTED; unknown status/payment, price mismatch → UNDECIDED; conflicting duplicate → all REJECTED; whitespace/upper-case trimmed | `F02CleaningRulesTest` | unit | every rule incl. Q5/Q6 |
| 9 | Missing column, renamed header, row with 8 fields, empty file → `MalformedCsvException` with the line | `F02CleaningRulesTest` | unit | malformed |
| 10 | Startup import into an empty DB: 182 rows; `import_run` SUCCEEDED; 3 `orders.imported` audit rows (one per tenant) | `F02OrderImportIT` | integration | F02 + audit |
| 11 | `GET /admin/orders/cleaning-report` → counts and the line-186 issue; `reports/cleaning-report.md` written | `F02OrderImportIT` | integration | report |
| 12 | `POST /admin/orders/import` again → `409`; still 182 rows | `F02OrderImportIT` | integration | Q1, U2-I6 |
| 13 | Malformed file (temp file via `ORDERS_CSV`) → `422`, `orders` empty, `import_run` FAILED | `F02OrderImportMalformedIT` | integration | all or nothing |
| 14 | Two `POST /admin/orders/import` at once on an empty DB (`ExecutorService` + `CountDownLatch`) → one `200`, one `409`, 182 rows | `F02OrderImportConcurrencyIT` | integration | concurrency |
| 15 | `OrderRepository.findByCustomer("greenleaf", "+8801711000001")` → only `ORD-2003`; `("bytekart", "+8801711000001")` → empty | `F02OrderImportIT` | integration | invariant 1 / 2 |
| 16 | No token → `401` on both order endpoints | `F02OrderImportIT` | integration | auth |
| 17 | `PolicyRules` JSON: valid seed rules bind; unknown field, negative days, unknown status, `from > to`, wrong type → errors | `F03PolicyRulesTest` | unit | 422 rules |
| 18 | `inForce` picks the greatest `effective_from ≤ at`, ties by version; none before the first | `F03PolicyServiceTest` | unit | in-force rule |
| 19 | Seeds: aurora v1+v2, bytekart v1, greenleaf v1, rules exactly as the seed table; aurora v1 text has no "Notice" section | `F03PolicySeedIT` | integration | seeds (Q3) |
| 20 | `in-force?at=2026-12-21T10:00:00+06:00` aurora → `aurora@v2`; `2026-11-14T23:59:59+06:00` → `aurora@v1`; `2026-02-28T…` → `404` | `F03PolicyAdminIT` | integration | F03 output |
| 21 | POST future v3 → `201 aurora@v3`; `in-force` at the same instant still v2; after v3's date → v3 (same app, no restart) | `F03PolicyAdminIT` | integration | no redeploy |
| 22 | POST with past `effectiveFrom` → `422`; invalid rules → `422`; missing text → `422`; unknown tenant → `404` | `F03PolicyAdminIT` | integration | failures, Q2 |
| 23 | `PUT`, `PATCH`, `DELETE` → `405` with `Allow: GET, POST` | `F03PolicyAdminIT` | integration | U2-I4 |
| 24 | SQL `UPDATE`/`DELETE`/`TRUNCATE` on `policy_version` → `append-only` | `F03PolicyAppendOnlyIT` | integration | U2-I4 |
| 25 | Two POSTs for bytekart at once → two distinct consecutive versions | `F03PolicyConcurrencyIT` | integration | concurrency |
| 26 | Publish writes `policy.published` audit (`HUMAN admin`, `POLICY/aurora@v3`, `policyVersion aurora@v3`) | `F03PolicyAdminIT` | integration | audit |

## Still open (carried forward)

- **No delivery date in the export:** return windows ("N days of delivery", e01/e02/e03) cannot be computed from `orders`. U5/U6 must either hand over or use a documented proxy. Decide in U5.
- From U1: U8 separate DB role for `audit_entry` (and now `policy_version`); U3 opens `/webhook` and rejects unknown tenants without audit.
