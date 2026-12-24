---
unit: U1
name: Foundation
features: F01, F04
status: accepted
accepted: 2026-12-24
---

# U1 Foundation: plan

**Done when:** the app, PostgreSQL and the payment mock start with one command. Every later decision has an append-only audit log to write to.

No code exists yet and no earlier bolt logs exist, so this plan fixes the first names everything later builds on.

---

## 1. Requirements

### F01 Skeleton and health

**Done when:** one command starts the app, PostgreSQL and the payment mock. `GET /health` reports the database and the payment mock.
**Who uses it:** the developer, the evaluator, and later the CI gate and the cloud health check (U8).

**Inputs and API contract**

| Call | Auth | Response |
|---|---|---|
| `GET /health` | none (public) | see the table below |

| Situation | HTTP | Body |
|---|---|---|
| DB up, mock up | `200` | `{"status":"ok","db":"connected","payments":"reachable","tenants":3}` |
| DB up, mock down or slow | `200` | `{"status":"degraded","db":"connected","payments":"unreachable","tenants":3}` |
| DB down (mock up or down) | `503` | `{"status":"down","db":"unreachable","payments":"reachable"}` (or `"unreachable"`); no `tenants` |

- `tenants` is the row count of the `tenant` table, read by the same query that proves the DB is up.
- The response comes back within **3 s** whatever is down (2 s budget per probe).

**Failures that must be seen**
- DB stops while the app runs → `503` with `db: unreachable`, quickly (not after Hikari's default 30 s wait).
- Payment mock stopped, or not answering within 2 s → `payments: unreachable`, still `200`.
- The health probe never sends `POST /refund`: health must never move money.
- No `data/events.jsonl` line applies to F01.

**Outside this unit:** any business table (orders, policies), the webhook, cloud deployment, Actuator dashboards.

### F04 Audit log

**Done when:** any decision can be traced to who or what made it, from which inputs, and when. Rows never change.
**Who uses it:** compliance, the approver, and the developer investigating an incident. Every later feature writes to it through `AuditService.record(...)`.

**Internal contract**
- `AuditService.record(AuditDraft draft) → AuditEntry`. Must run inside the caller's transaction (`Propagation.MANDATORY`). If the audit insert fails, the caller's whole transaction rolls back. Called outside a transaction, it throws and writes nothing.
- The service sets `id`, `at` (from the injected `Clock`) and `traceId` (from the request's MDC). The caller supplies everything else.
- Convention for `inputs` so filters work: the keys `eventIds`, `orderIds`, `refundIds` (arrays of strings) hold the ids a decision used, and any other keys hold the rest (for example `promptHash`).

**API contract**

`GET /admin/audit?tenant=&eventId=&orderId=&refundId=&from=&to=&limit=`

- Header `Authorization: Bearer <ADMIN_TOKEN>`.
- `tenant` is required. The other filters are optional and combine with AND.
- `eventId` matches rows whose subject is `EVENT/<id>` **or** whose `inputs.eventIds` contains `<id>`. `orderId` and `refundId` work the same way.
- `from` is inclusive and `to` exclusive, both ISO-8601 with an offset.
- `limit` defaults to 100, max 500. Rows are ordered by `at` newest first, then `id`.

`200` response:
```json
{
  "tenant": "aurora",
  "count": 1,
  "entries": [{
    "id": "6f1c…", "at": "2026-12-21T04:00:00Z", "tenant": "aurora",
    "actorType": "RULE", "actorId": "rule:refund-auto-limit",
    "action": "refund.approved", "subjectType": "ORDER", "subjectId": "ORD-2001",
    "inputs": {"eventIds": ["e01"], "orderIds": ["ORD-2001"]},
    "output": {"decision": "approved"},
    "policyVersion": "aurora@v2", "model": null, "costUsd": null, "latencyMs": null,
    "traceId": "b3c9…"
  }]
}
```

**Failures that must be seen**

| Case | Result |
|---|---|
| No or wrong bearer token | `401` (checked before anything else) |
| `tenant` missing | `400` |
| `tenant` not in the `tenant` table | `404` |
| `from`/`to` not ISO-8601, `from` ≥ `to`, `limit` outside 1–500 | `400` |
| `UPDATE`, `DELETE` or `TRUNCATE` on `audit_entry` (from the app or `psql`) | DB trigger raises `audit_entry is append-only` |

**Limit (review finding, 2026-12-24, agreed with the user):** in U1 the app connects as `orderdesk`, which owns the table and is a superuser in the compose database. That role could run `ALTER TABLE audit_entry DISABLE TRIGGER ...` and then change rows. The trigger stops accidental and application-level changes, not a deliberate owner. **Fix in U8:** the app connects as a separate role with only `INSERT, SELECT` on `audit_entry`, and Flyway migrates as the owner.
| Audit insert fails inside a business transaction | the business change rolls back too |
| `record` called with no transaction | `IllegalTransactionStateException`, nothing written |

Errors use RFC 7807 `application/problem+json`.

**Data pack proof:** `ORD-2001` exists in both `aurora` (saree, events e01/e02) and `bytekart` (monitor, events e04/e05). An audit query for `tenant=aurora&orderId=ORD-2001` must never return bytekart's rows.

**Outside this unit:** dashboards, log shipping, the code that writes real decisions (from U2 on), and an audit UI.

### Safety invariants this unit touches

| Invariant (CLAUDE.md) | How U1 keeps it |
|---|---|
| 1. Every query is filtered by `tenant` | The audit query cannot run without `tenant` (`400`). The repository's only read method takes `tenant` as a required argument, and the SQL always has `where tenant = :tenant`. |
| 6. Every reply and action writes an audit row | U1 creates the table, the append-only trigger and `record(...)` with `MANDATORY` propagation, so a later feature cannot commit an action without its audit row. |
| `data/` read-only; `mock_payments.py` unchanged | Compose mounts `./data/mock_payments.py` **read-only** into the stock `python:3.12-slim` image; the CI checksum guard already covers the file. |
| Time from an injected `Clock` | `at` comes from the `Clock` bean, never from `now()` in SQL. |
| Secrets only as placeholders | `.env.example` holds `ADMIN_TOKEN=REPLACE_ME`, `DB_PASSWORD=REPLACE_ME`; `.env` is git-ignored. |

### Open questions (answered 2026-12-24: the user accepted every proposal)

1. **"One command" vs. two.** The unit says one command starts all three. F01's inputs say `docker compose up -d`, then `./mvnw spring-boot:run`. **Proposal:** compose also gets an `app` service built from a multi-stage `Dockerfile`, so `docker compose up -d --build` starts all three. For development, `docker compose up -d db payments` plus `./mvnw spring-boot:run`. The Dockerfile is reused in U8. Yes, or keep compose for db + mock only?
   **Answer:** accepted. Compose gets an `app` service from a multi-stage `Dockerfile`; `docker compose up -d --build` starts all three.
2. **Admin auth.** **Proposal:** a single shared `ADMIN_TOKEN` for all `/admin/**` in U1. If the variable is empty, every admin call gets `401` (fail closed). Per-tenant admin tokens (an aurora admin cannot read bytekart's audit) could come later. Is one token enough for now?
   **Answer:** accepted. One shared `ADMIN_TOKEN` for `/admin/**`; empty means every admin call gets `401`.
3. **Unknown-tenant events and audit.** **Proposal:** `audit_entry.tenant` is `NOT NULL` with an FK to `tenant`. A webhook event with an unknown tenant (U3) is then rejected with `4xx` and written only to the app log, not the audit table. The alternative is a nullable `tenant`, so even rejected garbage is audited. Which do you prefer?
   **Answer:** accepted. `audit_entry.tenant` is `NOT NULL` with an FK to `tenant`; unknown-tenant events are rejected and only logged.
4. **Proving F04 at runtime in U1.** No feature records real decisions until U2 (the import and policy seed will). **Proposal:** in U1, prove it with the integration tests, plus a `psql` insert followed by `GET /admin/audit` and a failing `psql UPDATE`, all captured in `build.md`. Acceptable, or do you want a dev-only endpoint that writes a sample row?
   **Answer:** accepted. U1 proves F04 with the integration tests and the `psql` demo in `build.md`; no dev-only endpoint.
5. **DB down at startup.** **Proposal:** the app fails fast at startup if PostgreSQL is not there, because Flyway must run. Compose orders startup with a `pg_isready` healthcheck. The `503` covers the DB going down *after* startup. OK?
   **Answer:** accepted. The app fails fast at startup without PostgreSQL; `503` covers the DB going down after startup.

### Decisions taken (change them if you disagree)

- **`status: degraded`** for "DB up, mock down". The spec only says it is not `503`.
- **Persistence:** Spring's `JdbcClient` with plain SQL, not JPA. The tables are append-only or simple, SQL stays visible for review, and jsonb is easy. Later units can use the same style.
- **Enums in the DB** as `text` with a `CHECK` constraint, not PostgreSQL `ENUM` types, so later migrations can add values in a single `ALTER`.
- **The health probe** is one `GET` with a 2 s timeout and no retry, so a health check never hides an outage. The CLAUDE.md rule "every external call through Resilience4j" is meant for business calls; the probe is the documented exception. Resilience4j arrives with the first business call (U4/U6).
- **Actuator** stays on the classpath but exposes no web endpoints. `/health` is our own controller with the exact JSON above.
- **Spring Boot:** the latest 3.x release on Maven Central when `/bolt-test` creates `pom.xml`.

---

## 2. Design

### Components (`src/main/java/com/orderdesk/`)

| Class | Responsibility |
|---|---|
| `OrderDeskApplication` | Spring Boot entry point. |
| `core/config/OrderDeskProperties` | Record bound to `orderdesk.*` (payments base URL, probe timeout, admin token). |
| `core/config/ClockConfig` | `Clock` bean (`Clock.systemUTC()`); tests replace it with `Clock.fixed`. |
| `core/web/TraceIdFilter` | Reads `X-Trace-Id` or creates a UUID, puts it in MDC and the response header. |
| `core/security/SecurityConfig` | `/health` open, `/admin/**` needs the admin token, everything else denied until later units open it. Stateless, CSRF off for the API. |
| `core/security/AdminTokenFilter` | Constant-time comparison (`MessageDigest.isEqual`) of the bearer token; an empty configured token rejects all. |
| `core/errors/ApiExceptionHandler` | Maps validation errors and not-found cases to RFC 7807 `400`/`404`. |
| `core/tenant/TenantDirectory` | `exists(id)`, `count()` on the `tenant` table. |
| `core/health/HealthController` | `GET /health`; calls both probes and builds `HealthReport`. |
| `core/health/DatabaseProbe` | Runs `select count(*) from tenant` with a 2 s query timeout. Returns connected + tenant count, or unreachable. |
| `core/health/PaymentsProbe` | `java.net.http.HttpClient` `GET {PAYMENTS_URL}/refunds?tenant=__healthcheck__`, connect and request timeout 2 s. `200` means reachable; anything else means unreachable. |
| `core/health/HealthReport` | Response record; `tenants` omitted when null. |
| `audit/ActorType`, `audit/SubjectType` | Enums (section 3). |
| `audit/AuditDraft` | What a caller supplies; validates required fields in its constructor. |
| `audit/AuditEntry` | A stored row. |
| `audit/AuditService` | `record(draft)` (`@Transactional(propagation = MANDATORY)`) and `find(query)`. |
| `audit/AuditRepository` | `JdbcClient` insert and the tenant-filtered query. |
| `audit/AuditQuery` | Validated filter record (tenant required). |
| `audit/AuditController` | `GET /admin/audit`. |

Other files: `pom.xml`, Maven wrapper, `Dockerfile` (multi-stage: Maven build on a JDK 21 image, then a JRE 21 image as a non-root user), `docker-compose.yml`, `.env.example`, `src/main/resources/application.yml`, `db/migration/V1__baseline.sql`, `db/migration/V2__audit.sql`.

### docker-compose.yml

| Service | Image | Notes |
|---|---|---|
| `db` | `postgres:16` | db `orderdesk`, user and password from `.env` with local defaults, port 5432, healthcheck `pg_isready`, named volume `pgdata`. |
| `payments` | `python:3.12-slim` | `command: python /srv/mock_payments.py`, volume `./data/mock_payments.py:/srv/mock_payments.py:ro`, port 9000. |
| `app` (Q1) | build `.` | `depends_on: db (service_healthy), payments (service_started)`, `DB_URL=jdbc:postgresql://db:5432/orderdesk`, `PAYMENTS_URL=http://payments:9000`, port 8080. |

### Request flow: health

```mermaid
sequenceDiagram
  participant C as Client
  participant H as HealthController
  participant D as DatabaseProbe
  participant P as PaymentsProbe
  participant DB as PostgreSQL
  participant M as mock_payments
  C->>H: GET /health
  par in parallel (virtual threads)
    H->>D: check() (2 s)
    D->>DB: select count(*) from tenant
    DB-->>D: 3 / error or timeout
  and
    H->>P: check() (2 s)
    P->>M: GET /refunds?tenant=__healthcheck__
    M-->>P: 200 / error or timeout
  end
  H-->>C: 200 ok | 200 degraded | 503 down
```
No transaction: one read-only query. The two probes run in parallel on virtual threads, so the worst case is about 2 s and the 3 s promise holds.

### Request flow: audit write (used from U2 on)

```mermaid
sequenceDiagram
  participant F as Feature service (@Transactional)
  participant A as AuditService (MANDATORY)
  participant R as AuditRepository
  participant DB as PostgreSQL
  F->>DB: business change (same tx)
  F->>A: record(draft)
  A->>A: id, at = clock.instant(), traceId = MDC
  A->>R: insert
  R->>DB: insert into audit_entry
  DB-->>R: ok / error
  R-->>F: AuditEntry or exception
  F->>DB: COMMIT (business + audit) or ROLLBACK (both)
```
Rule for later units: the audit row is written in the **same** transaction as the state change, and that transaction commits **before** any external call (for example a payment).

### Failure design

| Failure | Detected where | What the code does | Caller sees | Audited |
|---|---|---|---|---|
| DB down | `DatabaseProbe` (JDBC exception or 2 s timeout; Hikari `connection-timeout: 2000`) | marks db unreachable | `503 down` | no (DB is down); WARN log with traceId |
| Mock down or slow | `PaymentsProbe` (connect refused or 2 s timeout) | marks payments unreachable | `200 degraded` | no; WARN log |
| Bad or missing admin token | `AdminTokenFilter` | stops the chain | `401` | no; INFO log without the token |
| Bad audit query | `AuditQuery` validation | rejects | `400` / `404` problem+json | no |
| Audit insert fails | `AuditRepository` throws `DataAccessException` | propagates; the caller's tx rolls back | the business call fails (500 in later units) | nothing (by design: nothing happens unaudited) |
| Someone edits an audit row | `audit_entry_append_only` trigger | raises an exception | SQL error | the row stays as it was |

No retries, idempotency keys or locks are needed in U1.

### Concurrency

- Audit inserts never conflict: each gets a fresh uuid, and there is no unique key apart from `id`.
- `/health` is read-only, so parallel calls are safe.
- Two app instances starting at once: Flyway takes its own lock on `flyway_schema_history`, so only one migrates.

### Configuration

`application.yml` (values from environment variables, with local defaults where safe):

| Key | Env | Default |
|---|---|---|
| `spring.datasource.url` | `DB_URL` | `jdbc:postgresql://localhost:5432/orderdesk` |
| `spring.datasource.username` / `password` | `DB_USER` / `DB_PASSWORD` | `orderdesk` / (none, from `.env`) |
| `spring.datasource.hikari.connection-timeout` | n/a | `2000` |
| `orderdesk.payments.base-url` | `PAYMENTS_URL` | `http://localhost:9000` |
| `orderdesk.health.probe-timeout` | n/a | `2s` |
| `orderdesk.admin.token` | `ADMIN_TOKEN` | empty, so admin calls get `401` |
| `management.endpoints.web.exposure.include` | n/a | empty |

`.env.example`: `DB_USER=orderdesk`, `DB_PASSWORD=REPLACE_ME`, `ADMIN_TOKEN=REPLACE_ME`, `PAYMENTS_URL=http://localhost:9000`.

### How a reviewer sees it work

```sh
docker compose up -d --build              # db, payments, app
curl -s localhost:8080/health             # 200 ok, tenants 3
docker compose stop payments
curl -s localhost:8080/health             # 200 degraded, payments unreachable
docker compose start payments
docker compose stop db
curl -si localhost:8080/health            # 503 down
docker compose start db
# audit (Q4): insert one row, read it back, try to change it
docker compose exec db psql -U orderdesk -d orderdesk -c "insert into audit_entry(at,tenant,actor_type,actor_id,action,subject_type,subject_id,inputs) values (now(),'aurora','SYSTEM','system:demo','demo.recorded','ORDER','ORD-2001','{\"orderIds\":[\"ORD-2001\"]}')"
curl -s -H "Authorization: Bearer $ADMIN_TOKEN" "localhost:8080/admin/audit?tenant=aurora&orderId=ORD-2001"
curl -s -H "Authorization: Bearer $ADMIN_TOKEN" "localhost:8080/admin/audit?tenant=bytekart&orderId=ORD-2001"   # empty
curl -si "localhost:8080/admin/audit?orderId=ORD-2001" -H "Authorization: Bearer $ADMIN_TOKEN"                  # 400
docker compose exec db psql -U orderdesk -d orderdesk -c "update audit_entry set action='x'"                     # ERROR append-only
```
PowerShell equivalents (`Invoke-RestMethod`) go in `build.md`.

### What this unit leaves unchanged

`data/` (read-only, checksums must still pass), `CLAUDE.md`, `.claude/`, `.githooks/`, `scripts/`, `.github/workflows/guard.yml`. No orders, policies, webhook, model or refund code.

---

## 3. Domain model

### `V1__baseline.sql`: `tenant`

| Column | Type | Null | Notes |
|---|---|---|---|
| `id` | `text` | no | PK; `CHECK (id ~ '^[a-z][a-z0-9-]*$')` |
| `display_name` | `text` | no | |
| `created_at` | `timestamptz` | no | default `now()` (seed metadata only, not a decision time) |

Seed: `('aurora','Aurora')`, `('bytekart','ByteKart')`, `('greenleaf','GreenLeaf')`.

### `V2__audit.sql`: `audit_entry`

| Column | Type | Null | Notes |
|---|---|---|---|
| `id` | `uuid` | no | PK, default `gen_random_uuid()` |
| `at` | `timestamptz` | no | set by the app from `Clock` |
| `tenant` | `text` | no | FK → `tenant(id)` (Q3) |
| `actor_type` | `text` | no | `CHECK IN ('MODEL','RULE','HUMAN','SYSTEM')` |
| `actor_id` | `text` | no | e.g. `claude-haiku-5-5`, `rule:refund-auto-limit`, `approver:rina` |
| `action` | `text` | no | dotted verb, e.g. `refund.approved` |
| `subject_type` | `text` | no | `CHECK IN ('EVENT','ORDER','REFUND','APPROVAL','POLICY')` |
| `subject_id` | `text` | no | |
| `inputs` | `jsonb` | no | default `'{}'`; keys `eventIds`, `orderIds`, `refundIds` by convention |
| `output` | `jsonb` | no | default `'{}'` |
| `policy_version` | `text` | yes | label like `aurora@v2` (no FK; the policy table arrives in U2) |
| `model` | `text` | yes | |
| `cost_usd` | `numeric(12,6)` | yes | `CHECK (cost_usd >= 0)` |
| `latency_ms` | `integer` | yes | `CHECK (latency_ms >= 0)` |
| `trace_id` | `text` | yes | |

Indexes: `(tenant, at desc)`, `(tenant, subject_type, subject_id)`, `GIN (inputs jsonb_path_ops)`.

Append-only: function `audit_entry_reject_change()` raises `audit_entry is append-only`. Triggers `audit_entry_no_update_delete` (`BEFORE UPDATE OR DELETE ... FOR EACH ROW`) and `audit_entry_no_truncate` (`BEFORE TRUNCATE ... FOR EACH STATEMENT`).

### Java types

```java
// com.orderdesk.audit
enum ActorType   { MODEL, RULE, HUMAN, SYSTEM }
enum SubjectType { EVENT, ORDER, REFUND, APPROVAL, POLICY }

record AuditDraft(String tenant, ActorType actorType, String actorId, String action,
                  SubjectType subjectType, String subjectId,
                  Map<String, Object> inputs, Map<String, Object> output,
                  String policyVersion, String model, BigDecimal costUsd, Integer latencyMs) {}
                  // constructor: tenant/actorId/action/subjectId not blank, enums not null,
                  // costUsd and latencyMs not negative, null maps become empty

record AuditEntry(UUID id, Instant at, String tenant, ActorType actorType, String actorId,
                  String action, SubjectType subjectType, String subjectId,
                  Map<String, Object> inputs, Map<String, Object> output,
                  String policyVersion, String model, BigDecimal costUsd, Integer latencyMs,
                  String traceId) {}

record AuditQuery(String tenant, String eventId, String orderId, String refundId,
                  Instant from, Instant to, int limit) {}

// com.orderdesk.core.health
record HealthReport(String status, String db, String payments, Integer tenants) {}
```

`cost_usd` is `BigDecimal`: it is a model cost in USD, not BDT money, but it is still never a `double`.

### Diagrams

```mermaid
erDiagram
  tenant ||--o{ audit_entry : "has"
  tenant {
    text id PK
    text display_name
    timestamptz created_at
  }
  audit_entry {
    uuid id PK
    timestamptz at
    text tenant FK
    text actor_type
    text actor_id
    text action
    text subject_type
    text subject_id
    jsonb inputs
    jsonb output
    text policy_version
    text model
    numeric cost_usd
    int latency_ms
    text trace_id
  }
```

An audit entry has no lifecycle: it is written once and never changes.

```mermaid
stateDiagram-v2
  [*] --> Recorded : AuditService.record (in caller tx)
  Recorded --> [*]
  note right of Recorded : UPDATE / DELETE / TRUNCATE rejected by trigger
```

### Domain words (keep these names)

`tenant`, `audit_entry`, `AuditService.record`, `AuditDraft`, `AuditEntry`, `ActorType`, `SubjectType`, `inputs.eventIds / orderIds / refundIds`, `policyVersion` label `<tenant>@v<n>`, `HealthReport` statuses `ok | degraded | down`, `X-Trace-Id`, `ADMIN_TOKEN`, `PAYMENTS_URL`.

### Invariants later code must keep

1. **U1-I1:** an `audit_entry` row is never updated or deleted. The DB trigger enforces it for every non-owner change; from U8 the app role cannot disable triggers (see the limit under F04 failures).
2. **U1-I2:** every state-changing decision calls `AuditService.record` inside the same transaction as the change.
3. **U1-I3:** every audit read is filtered by tenant; there is no method that reads across tenants.
4. **U1-I4:** `at` comes from the injected `Clock`.
5. **U1-I5:** `/health` never calls `POST /refund` or any other write on the payment provider.
6. **U1-I6:** `mock_payments.py` runs unchanged from `data/`, mounted read-only.

---

## 4. Test plan

Tests use Testcontainers `postgres:16`, the real mock as a `GenericContainer("python:3.12-slim")` with `data/mock_payments.py` copied in, and WireMock for the slow-payments case. Time is a fixed `Clock` (`2026-12-21T04:00:00Z`).

| # | Case | Test class | Kind | Proves |
|---|---|---|---|---|
| 1 | DB up, mock up → `200 {"status":"ok","db":"connected","payments":"reachable","tenants":3}` | `F01HealthIT` | integration | F01 output |
| 2 | Mock not running (closed port) → `200 degraded`, `payments: unreachable` | `F01HealthPaymentsDownIT` | integration | F01 failure |
| 3 | Mock answers after 5 s (WireMock delay) → `unreachable`, response in under 3 s | `F01HealthPaymentsDownIT` | integration | F01 failure, timeout |
| 4 | DB container stopped after startup → `503 {"status":"down","db":"unreachable",...}` in under 3 s | `F01HealthDbDownIT` | integration | F01 failure |
| 5 | Probe sends only `GET /refunds?tenant=__healthcheck__`, never `POST` | `F01PaymentsProbeTest` (WireMock verify) | unit | U1-I5 |
| 6 | `V1` seeds exactly `aurora`, `bytekart`, `greenleaf` | `F01BaselineMigrationIT` | integration | F01 entities |
| 7 | `/admin/audit` with no token, a wrong token, or an empty configured token → `401` | `F04AdminAuthIT` | integration | Q2 |
| 8 | Record in a tx, then query `tenant=aurora&orderId=ORD-2001` → returns actor, inputs, policy version, `at` = fixed clock, traceId | `F04AuditIT` | integration | F04 output, U1-I4 |
| 9 | aurora `ORD-2001` and bytekart `ORD-2001` entries; the aurora query returns only aurora's (e01 vs e04) | `F04AuditIT` | integration | invariant 1, U1-I3 |
| 10 | `eventId` filter matches by subject and by `inputs.eventIds`; `from`/`to` window | `F04AuditIT` | integration | F04 filters |
| 11 | Raw JDBC `UPDATE`, `DELETE`, `TRUNCATE` on `audit_entry` each raise `append-only` | `F04AuditAppendOnlyIT` | integration | U1-I1 |
| 12 | Business insert + `record` with an unknown tenant (FK fails) in one tx → neither row exists | `F04AuditTransactionIT` | integration | "nothing happens unaudited" |
| 13 | `record` with no active tx → `IllegalTransactionStateException`, table empty | `F04AuditTransactionIT` | integration | U1-I2 |
| 14 | Missing `tenant` → `400`; unknown tenant → `404`; bad `from`; `from ≥ to`; `limit=0` and `501` → `400` | `F04AuditControllerTest` (`@WebMvcTest`) | unit | F04 failures |
| 15 | `AuditDraft` rejects blank actor/action/subject, null enums, negative cost or latency | `F04AuditDraftTest` | unit | data quality |
| 16 | `traceId` taken from MDC when set | `F04AuditServiceTest` | unit | traceability |
