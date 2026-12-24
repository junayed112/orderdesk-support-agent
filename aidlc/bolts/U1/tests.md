---
unit: U1
features: F01, F04
status: done
---

# U1 Foundation: tests

The tests are written first, from the accepted `plan.md`. They fail because the production classes do not exist yet.

## Project skeleton created (no feature code)

| File | Purpose |
|---|---|
| `pom.xml` | Spring Boot **3.5.16** parent (latest 3.x on Maven Central, 2026-12-24), Java 21. Dependencies from Build & Architecture: web, validation, security, actuator, thymeleaf, jdbc, Flyway (+ PostgreSQL module), PostgreSQL driver, Resilience4j 2.4.0 + AOP, Commons CSV 1.14.1. Test: starter-test, spring-security-test, spring-boot-testcontainers, Testcontainers (managed 1.21.4) junit-jupiter + postgresql, WireMock 3.13.3, ArchUnit 1.5.1. Surefire runs `*Test` **and** `*IT`, so `./mvnw test` runs everything (as CLAUDE.md says). Spotless 3.12.0 (google-java-format), not bound to a phase. |
| `mvnw`, `mvnw.cmd`, `.mvn/wrapper/maven-wrapper.properties` | Maven wrapper 3.3.4, Maven 3.9.16. |
| `src/main/java/com/orderdesk/OrderDeskApplication.java` | `@SpringBootApplication @ConfigurationPropertiesScan` entry point. |

## Test files

| Path | Kind | Plan cases |
|---|---|---|
| `src/test/java/com/orderdesk/support/Containers.java` | support | shared `postgres:16`; the payment mock (`python:3.12-slim` running `data/mock_payments.py` unchanged), started lazily; `closedPortUrl()` |
| `src/test/java/com/orderdesk/support/IntegrationTest.java` | support | base: app on a random port, DB properties, admin token `test-admin-token`, fixed clock |
| `src/test/java/com/orderdesk/support/FixedClockConfig.java` | support | `@Primary Clock` fixed at `2026-12-21T04:00:00Z` |
| `src/test/java/com/orderdesk/core/health/F01HealthIT.java` | integration | 1 |
| `src/test/java/com/orderdesk/core/health/F01HealthPaymentsDownIT.java` | integration | 2 |
| `src/test/java/com/orderdesk/core/health/F01HealthPaymentsSlowIT.java` | integration | 3 |
| `src/test/java/com/orderdesk/core/health/F01HealthDbDownIT.java` | integration | 4 |
| `src/test/java/com/orderdesk/core/health/F01PaymentsProbeTest.java` | unit | 5 (and 2, 3 at unit level) |
| `src/test/java/com/orderdesk/core/health/F01BaselineMigrationIT.java` | integration | 6 |
| `src/test/java/com/orderdesk/core/security/F04AdminAuthIT.java` | integration | 7 |
| `src/test/java/com/orderdesk/core/security/F04AdminTokenFilterTest.java` | unit | 7 (empty token, Q2) |
| `src/test/java/com/orderdesk/audit/AuditTestData.java` | support | draft builders, unique action names |
| `src/test/java/com/orderdesk/audit/F04AuditIT.java` | integration | 8, 9, 10 |
| `src/test/java/com/orderdesk/audit/F04AuditAppendOnlyIT.java` | integration | 11 |
| `src/test/java/com/orderdesk/audit/F04AuditTransactionIT.java` | integration | 12, 13 |
| `src/test/java/com/orderdesk/audit/F04AuditControllerTest.java` | unit (`@WebMvcTest`) | 14 |
| `src/test/java/com/orderdesk/audit/F04AuditDraftTest.java` | unit | 15 |
| `src/test/java/com/orderdesk/audit/F04AuditServiceTest.java` | unit | 16 |

There are 14 test classes plus 4 support classes. The audit table is append-only, so tests cannot clean it up: each test uses unique action names or ids, and isolation checks assert that **every** returned row belongs to the queried tenant.

## Coverage: case → test method

| # | Case | Test method |
|---|---|---|
| 1 | DB and mock up → `200` exact JSON with `tenants: 3` | `F01HealthIT.healthIsOkWhenDatabaseAndPaymentsAreUp` |
| 1 | `/health` is public | `F01HealthIT.healthNeedsNoToken` |
| 2 | Mock not running → `200 degraded`, exact JSON | `F01HealthPaymentsDownIT.paymentsDownIsDegradedNot503` |
| 3 | Mock answers after 5 s → `degraded`, answer in under 3 s | `F01HealthPaymentsSlowIT.slowPaymentsAreUnreachableAndHealthAnswersWithin3Seconds` |
| 4 | DB stopped after startup → `503 down`, `db: unreachable`, no `tenants`, under 3 s | `F01HealthDbDownIT.databaseDownGives503Within3Seconds` |
| 5 | Probe sends exactly one `GET /refunds?tenant=__healthcheck__`, zero `POST` | `F01PaymentsProbeTest.reachableWhenRefundsListAnswers200AndOnlyAGetIsSent` |
| 5 | `500` → unreachable, no retry | `F01PaymentsProbeTest.unreachableOnServerError` |
| 5 | 5 s delay → unreachable within 3 s | `F01PaymentsProbeTest.unreachableWithin3SecondsWhenSlow` |
| 5 | Closed port → unreachable | `F01PaymentsProbeTest.unreachableWhenNothingListens` |
| 6 | Exactly `aurora/Aurora`, `bytekart/ByteKart`, `greenleaf/GreenLeaf` | `F01BaselineMigrationIT.seedsExactlyTheThreeTenants` |
| 6 | `TenantDirectory.count/exists` (exact, lower-case) | `F01BaselineMigrationIT.tenantDirectoryKnowsTheSeededTenants` |
| 6 | DB rejects a malformed tenant id | `F01BaselineMigrationIT.tenantIdFormatIsEnforcedByTheDatabase` |
| 7 | No token / wrong token / no `Bearer` scheme → `401` | `F04AdminAuthIT.noTokenIs401`, `wrongTokenIs401`, `tokenWithoutBearerSchemeIs401` |
| 7 | `401` body leaks no audit data | `F04AdminAuthIT.unauthorizedResponseDoesNotLeakAuditData` |
| 7 | Correct token → `200` | `F04AdminAuthIT.correctTokenIsAccepted` |
| 7 | Paths not opened yet (`/webhook`, `/actuator/env`) denied | `F04AdminAuthIT.pathsNotOpenedYetAreDenied` |
| 7 | Empty or null configured token rejects everything; token never echoed | `F04AdminTokenFilterTest.*` (4 methods) |
| 8 | Record in tx → query returns id, `at` = fixed clock, actor, inputs, output, policy version, traceId | `F04AuditIT.recordedDecisionIsReturnedWithActorInputsPolicyVersionTimeAndTrace` |
| 8 | Model, cost, latency stored | `F04AuditIT.modelCostAndLatencyAreStored` |
| 9 | aurora `ORD-2001` (e01) vs bytekart `ORD-2001` (e04): no cross-tenant rows or text | `F04AuditIT.sameOrderIdInAnotherTenantIsNeverReturned` |
| 10 | `eventId` matches subject **and** `inputs.eventIds` | `F04AuditIT.eventIdMatchesBySubjectAndByInputs` |
| 10 | `refundId` matches subject and `inputs.refundIds` | `F04AuditIT.refundIdFilterMatchesBySubjectAndByInputs` |
| 10 | `from` inclusive, `to` exclusive | `F04AuditIT.timeWindowIsFromInclusiveToExclusive` |
| 10 | `limit` caps results | `F04AuditIT.limitCapsTheNumberOfEntries` |
| 11 | `UPDATE` / `DELETE` / `TRUNCATE` raise `append-only`; row unchanged | `F04AuditAppendOnlyIT.updateIsRejected`, `deleteIsRejected`, `truncateIsRejected` |
| 12 | Business change + audit commit together | `F04AuditTransactionIT.businessChangeAndAuditCommitTogether` |
| 12 | Audit insert fails (FK, tenant `nosuch`) → business change rolled back | `F04AuditTransactionIT.failedAuditWriteRollsBackTheBusinessChange` |
| 13 | `record` with no tx → `IllegalTransactionStateException`, nothing written | `F04AuditTransactionIT.recordOutsideATransactionIsRefused` |
| 14 | Missing / blank tenant → `400` problem+json; unknown → `404` | `F04AuditControllerTest.missingTenantIs400ProblemJson`, `blankTenantIs400`, `unknownTenantIs404` |
| 14 | Bad `from`; `from ≥ to`; `limit` 0, 501, `abc` → `400`; 500 allowed | `F04AuditControllerTest.malformedFromIs400`, `fromNotBeforeToIs400`, `limitOutside1To500Is400`, `limit500IsAllowed` |
| 14 | All filters with `+06:00` offset parsed to UTC; default limit 100 | `F04AuditControllerTest.validQueryPassesAllFiltersWithOffsetTimesAndDefaultLimit` |
| 15 | Draft rejects blank tenant/actorId/action/subjectId, null enums, negative cost/latency; null maps → empty | `F04AuditDraftTest.*` (8 methods) |
| 16 | Service stamps id, `at` from Clock, traceId from MDC; inserts that entry | `F04AuditServiceTest.stampsIdTimeAndTraceIdFromMdc`, `traceIdIsNullWithoutMdc`, `eachRecordGetsANewId` |

## Deviations from the plan's test table

- Plan cases 2 and 3 were one class in the plan. They are **two classes** (`F01HealthPaymentsDownIT`, `F01HealthPaymentsSlowIT`) because each needs a different `orderdesk.payments.base-url` in its Spring context.
- Admin auth with an empty configured token (Q2) is tested at the filter level (`F04AdminTokenFilterTest`) rather than with a third Spring context.
- Offset parsing (`+06:00`) is tested in `F04AuditControllerTest` (MockMvc), not over HTTP, because `+` in a URL query string would be read as a space.

## Contract the implementation must meet

**Config and core**
- `com.orderdesk.core.config.OrderDeskProperties`: `@ConfigurationProperties("orderdesk")` record `(Payments payments, Health health, Admin admin)` with nested records `Payments(URI baseUrl)`, `Health(Duration probeTimeout)`, `Admin(String token)`. Keys: `orderdesk.payments.base-url` (default `http://localhost:9000`), `orderdesk.health.probe-timeout` (default `2s`), `orderdesk.admin.token` (default empty). Tests construct it directly.
- A `Clock` bean (tests add a `@Primary` fixed clock, so the production bean must not be `@Primary`).
- `com.orderdesk.core.web.TraceIdFilter` with `public static final String MDC_KEY` (the MDC key for the trace id).
- `com.orderdesk.core.tenant.TenantDirectory`: Spring bean, `boolean exists(String id)`, `int count()` (or `long`).
- Beans available for injection: `JdbcClient`, `TransactionTemplate` (Spring Boot auto-config).

**Health**
- `com.orderdesk.core.health.PaymentsProbe(OrderDeskProperties)`, `boolean reachable()`: one `GET {baseUrl}/refunds?tenant=__healthcheck__`, `200` means true, anything else (status, timeout after `probeTimeout`, connection error) means false; no retry, never a `POST`.
- `GET /health`, public: `200 {"status":"ok","db":"connected","payments":"reachable","tenants":3}`; `200 {"status":"degraded",...,"payments":"unreachable","tenants":3}`; `503 {"status":"down","db":"unreachable","payments":...}` with **no** `tenants` key. Answers within 3 s (probes in parallel; Hikari `connection-timeout` 2 s).

**Security**
- `com.orderdesk.core.security.AdminTokenFilter(OrderDeskProperties)`, a servlet filter (e.g. `OncePerRequestFilter`) for `/admin/**`: `Authorization: Bearer <token>` compared in constant time; an empty or null configured token rejects all; `401` without echoing tokens; on success it continues the chain.
- `/health` open; `/admin/**` via the token; every other path `401` or `403` (`/actuator/env` may also be `404`).

**Audit (`com.orderdesk.audit`)**
- `enum ActorType { MODEL, RULE, HUMAN, SYSTEM }`, `enum SubjectType { EVENT, ORDER, REFUND, APPROVAL, POLICY }`.
- `record AuditDraft(String tenant, ActorType actorType, String actorId, String action, SubjectType subjectType, String subjectId, Map<String,Object> inputs, Map<String,Object> output, String policyVersion, String model, BigDecimal costUsd, Integer latencyMs)`: the compact constructor throws `IllegalArgumentException` for blank tenant/actorId/action/subjectId, null enums, or negative cost/latency; null maps become empty.
- `record AuditEntry(UUID id, Instant at, String tenant, ActorType actorType, String actorId, String action, SubjectType subjectType, String subjectId, Map<String,Object> inputs, Map<String,Object> output, String policyVersion, String model, BigDecimal costUsd, Integer latencyMs, String traceId)`.
- `record AuditQuery(String tenant, String eventId, String orderId, String refundId, Instant from, Instant to, int limit)` (record equality is used by the test).
- `AuditRepository` (class, mockable): `void insert(AuditEntry)`, `List<AuditEntry> find(AuditQuery)`.
- `AuditService(AuditRepository, Clock)`: `AuditEntry record(AuditDraft)` with `@Transactional(propagation = MANDATORY)`: new random UUID, `at = clock.instant()`, `traceId = MDC.get(TraceIdFilter.MDC_KEY)`, calls `repository.insert(entry)` and returns the entry. `List<AuditEntry> find(AuditQuery)`.
- `AuditController(AuditService, TenantDirectory)`: `GET /admin/audit` → `{"tenant","count","entries":[AuditEntry as camelCase JSON, at as ISO UTC "2026-12-21T04:00:00Z"]}`. `400` problem+json for missing/blank tenant, bad ISO time, `from ≥ to`, limit outside 1..500 or non-numeric; `404` problem+json for an unknown tenant. Default limit 100.

**Database**
- `V1__baseline.sql`: `tenant(id text PK CHECK '^[a-z][a-z0-9-]*$', display_name, created_at)` seeded `aurora/Aurora`, `bytekart/ByteKart`, `greenleaf/GreenLeaf`.
- `V2__audit.sql`: `audit_entry` as in plan section 3; an FK to `tenant`; triggers raising a message containing `append-only` on `UPDATE`, `DELETE` and `TRUNCATE`.

## Command run

```sh
# JAVA_HOME must point to JDK 21 (the PATH java on this machine is 1.8)
JAVA_HOME="/c/Program Files/Java/jdk-21" ./mvnw -B test
```

## Failure output (expected: production classes missing)

```
[INFO] Compiling 18 source files with javac [debug parameters release 21] to target\test-classes
[ERROR] COMPILATION ERROR :
[ERROR] src/test/java/com/orderdesk/audit/AuditTestData.java:[18,10] cannot find symbol
  symbol:   class AuditDraft
[ERROR] src/test/java/com/orderdesk/audit/F04AuditAppendOnlyIT.java:[17,22] cannot find symbol
  symbol:   class AuditService
[ERROR] src/test/java/com/orderdesk/audit/F04AuditControllerTest.java:[13,33] package com.orderdesk.core.tenant does not exist
[ERROR] src/test/java/com/orderdesk/audit/F04AuditIT.java:[10,30] package com.orderdesk.core.web does not exist
[ERROR] src/test/java/com/orderdesk/core/health/F01PaymentsProbeTest.java:[15,33] package com.orderdesk.core.config does not exist
[ERROR] src/test/java/com/orderdesk/core/security/F04AdminTokenFilterTest.java:[5,33] package com.orderdesk.core.config does not exist
...
[INFO] BUILD FAILURE
[INFO] Total time:  47.284 s
```

Missing symbols, all from the contract above and nothing else: `ActorType`, `SubjectType`, `AuditDraft`, `AuditEntry`, `AuditQuery`, `AuditRepository`, `AuditService`, `AuditController`, `OrderDeskProperties`, `PaymentsProbe`, `AdminTokenFilter`, `TenantDirectory`, `TraceIdFilter`. No other compile error appeared.

## Notes for /bolt-implement

- **Docker Desktop is not running** on this machine. The integration tests (`*IT`) need it, and so does the runtime check. Start it before `/bolt-implement`.
- `JAVA_HOME` must point to `C:\Program Files\Java\jdk-21`. `java` on the PATH is 1.8, so `mvnw` fails without it.
- Testcontainers 1.21.4 (managed by Boot 3.5.16) is needed for recent Docker Engine API versions. If Docker reports an API version error, upgrade Testcontainers (a `pom.xml` change, so ask the user first).
- Because the code does not compile yet, the test code's own library calls (WireMock, Testcontainers, MockMvc) are type-checked only once the contract classes exist. A compile error in a test at that point is a test bug: fix it and record it in `build.md`.
