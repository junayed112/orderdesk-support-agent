---
unit: U1
features: F01, F04
status: done
---

# U1 Foundation: build

## Feature status

| Feature | Test classes | Tests passing | Runtime verified | Notes |
|---|---|---|---|---|
| F01 Skeleton and health | `F01HealthIT`, `F01HealthPaymentsDownIT`, `F01HealthPaymentsSlowIT`, `F01HealthDbDownIT`, `F01PaymentsProbeTest`, `F01BaselineMigrationIT` | 12/12 | yes: `GET /health` → 200 ok, 200 degraded (payments stopped), 503 down (db stopped), back to 200 | One command: `docker compose up -d --build` |
| F04 Audit log | `F04AuditIT`, `F04AuditAppendOnlyIT`, `F04AuditTransactionIT`, `F04AuditControllerTest`, `F04AuditDraftTest`, `F04AuditServiceTest`, `F04AdminAuthIT`, `F04AdminTokenFilterTest`, `F04TraceIdFilterTest` | 58/58 | yes: `GET /admin/audit` 200 / 400 / 404 / 401; `psql` UPDATE, DELETE, TRUNCATE rejected | First real writers arrive in U2 (Q4) |

Both features are done: every test passes (70/70 after the code-review fixes), and each was checked against the running app (re-checked after the fixes, see the end of this file).

## Files changed

| File | Change |
|---|---|
| `pom.xml`, `mvnw`, `mvnw.cmd`, `.mvn/wrapper/maven-wrapper.properties` | added in `/bolt-test` (no change here) |
| `src/main/resources/application.yml` | datasource from env (Hikari 2 s connect, 1 s validation, pgjdbc `connectTimeout=2`), virtual threads, `orderdesk.*` keys, Actuator web exposure off, generated in-memory user disabled |
| `src/main/resources/db/migration/V1__baseline.sql` | `tenant` + seed |
| `src/main/resources/db/migration/V2__audit.sql` | `audit_entry`, 3 indexes, `audit_entry_reject_change()` + UPDATE/DELETE and TRUNCATE triggers |
| `src/main/java/com/orderdesk/core/config/OrderDeskProperties.java` | `orderdesk.*` record with defaults; admin token masked in `toString` |
| `src/main/java/com/orderdesk/core/config/ClockConfig.java` | `Clock.systemUTC()` bean |
| `src/main/java/com/orderdesk/core/web/TraceIdFilter.java` | `X-Trace-Id` (validated `[A-Za-z0-9-]{1,64}` or a new UUID) into MDC and the response |
| `src/main/java/com/orderdesk/core/security/SecurityConfig.java` | `/health` public, `/admin/**` → `ROLE_ADMIN`, everything else `denyAll`, 401 entry point, stateless, no CSRF/basic/form |
| `src/main/java/com/orderdesk/core/security/AdminTokenFilter.java` | bearer check on `/admin/**`, SHA-256 + `MessageDigest.isEqual`, fail closed on empty token, problem+json 401 without echoing tokens |
| `src/main/java/com/orderdesk/core/errors/{ApiExceptionHandler,BadRequestException,NotFoundException}.java` | RFC 7807 400/404 |
| `src/main/java/com/orderdesk/core/tenant/TenantDirectory.java` | `exists`, `count` |
| `src/main/java/com/orderdesk/core/health/{HealthController,HealthReport,DatabaseProbe,PaymentsProbe}.java` | parallel probes on virtual threads, 2 s probe timeout + 0.5 s slack, `tenants` omitted when down |
| `src/main/java/com/orderdesk/audit/{ActorType,SubjectType,AuditDraft,AuditEntry,AuditQuery,AuditRepository,AuditService,AuditController}.java` | audit log per the contract in `tests.md` |
| `docker-compose.yml` | `db` (postgres:16, healthcheck), `payments` (python:3.12-slim, `data/mock_payments.py` mounted read-only), `app` (built from the Dockerfile) |
| `Dockerfile`, `.dockerignore` | multi-stage JDK 21 build, JRE 21 run as non-root uid 10001; strips CR from `mvnw` in case of a Windows checkout |
| `.env.example` | `DB_USER`, `DB_PASSWORD=REPLACE_ME`, `ADMIN_TOKEN=REPLACE_ME`, `PAYMENTS_URL` |
| `src/test/java/com/orderdesk/support/Ports.java` | **test fix**: see "Where AI was wrong" |
| `src/test/java/com/orderdesk/support/Containers.java`, `core/health/F01PaymentsProbeTest.java`, `F01HealthPaymentsDownIT.java`, `F01HealthDbDownIT.java` | use `Ports.closedPortUrl()` |

## Migrations added

- `V1__baseline.sql`: `tenant(id text PK CHECK ^[a-z][a-z0-9-]*$, display_name, created_at)`, seeded aurora / bytekart / greenleaf.
- `V2__audit.sql`: `audit_entry` (columns as in plan section 3), FK to `tenant`, indexes `(tenant, at desc)`, `(tenant, subject_type, subject_id)`, GIN `inputs jsonb_path_ops`, append-only triggers.

## Tests

```sh
JAVA_HOME="/c/Program Files/Java/jdk-21" ./mvnw -B test     # needs Docker running
```
```
Tests run: 3,  Failures: 0, Errors: 0 -- F04AuditAppendOnlyIT
Tests run: 8,  Failures: 0, Errors: 0 -- F04AuditControllerTest
Tests run: 16, Failures: 0, Errors: 0 -- F04AuditDraftTest
Tests run: 7,  Failures: 0, Errors: 0 -- F04AuditIT
Tests run: 3,  Failures: 0, Errors: 0 -- F04AuditServiceTest
Tests run: 3,  Failures: 0, Errors: 0 -- F04AuditTransactionIT
Tests run: 3,  Failures: 0, Errors: 0 -- F01BaselineMigrationIT
Tests run: 1,  Failures: 0, Errors: 0 -- F01HealthDbDownIT
Tests run: 2,  Failures: 0, Errors: 0 -- F01HealthIT
Tests run: 1,  Failures: 0, Errors: 0 -- F01HealthPaymentsDownIT
Tests run: 1,  Failures: 0, Errors: 0 -- F01HealthPaymentsSlowIT
Tests run: 4,  Failures: 0, Errors: 0 -- F01PaymentsProbeTest
Tests run: 6,  Failures: 0, Errors: 0 -- F04AdminAuthIT
Tests run: 4,  Failures: 0, Errors: 0 -- F04AdminTokenFilterTest
Tests run: 62, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS  (Total time: 01:51 min)
```
That is 35 unit tests (no Docker needed) and 27 integration tests. `tests.md` said "66 test methods": that count was a grep that also matched helper methods. The real number of test runs is 62.

## Verified runtime output

Environment: Docker Engine 29.8.2 (API 1.56, min 1.40), `ADMIN_TOKEN` set to a throwaway random value for the session (not stored anywhere).

```sh
docker compose up -d --build
```
```
SERVICE    STATUS                   PORTS
app        Up                       0.0.0.0:8080->8080/tcp
db         Up 5 seconds (healthy)   0.0.0.0:5432->5432/tcp
payments   Up 5 seconds             0.0.0.0:9000->9000/tcp
app log: Started OrderDeskApplication in 10.253 seconds   (no generated password logged)
```

**Health (F01)**
```
## 1. all up                 GET /health
{"status":"ok","db":"connected","payments":"reachable","tenants":3}            HTTP 200
## 2. docker compose stop payments
{"status":"degraded","db":"connected","payments":"unreachable","tenants":3}    HTTP 200  time 2.02s
## 3. docker compose stop db
{"status":"down","db":"unreachable","payments":"reachable"}                    HTTP 503  time 2.01s
## 4. docker compose start db
{"status":"ok","db":"connected","payments":"reachable","tenants":3}            HTTP 200
## X-Trace-Id: demo-trace-1 sent → response header X-Trace-Id: demo-trace-1
```

**Database rows**
```
select id, display_name from tenant          select version, description, success from flyway_schema_history
 aurora    | Aurora                            1 | baseline | t
 bytekart  | ByteKart                          2 | audit    | t
 greenleaf | GreenLeaf
```

**Audit (F04).** Two rows were inserted with `psql`: aurora `ORD-2001` (event e01) and bytekart `ORD-2001` (event e04), the two orders `data/events.jsonl` shares an id for.
```
GET /admin/audit?tenant=aurora&orderId=ORD-2001          HTTP 200
{"tenant":"aurora","count":1,"entries":[{"id":"d5fe0bba-…","at":"2026-12-24T11:04:47.565422Z","tenant":"aurora",
 "actorType":"SYSTEM","actorId":"system:demo","action":"demo.recorded","subjectType":"ORDER","subjectId":"ORD-2001",
 "inputs":{"eventIds":["e01"],"orderIds":["ORD-2001"]},"output":{},"policyVersion":"aurora@v2",
 "model":null,"costUsd":null,"latencyMs":null,"traceId":null}]}          ← bytekart's ORD-2001 not returned

GET /admin/audit?tenant=bytekart&eventId=e04             HTTP 200   count 1, tenant bytekart, inputs.eventIds ["e04"]
GET /admin/audit?orderId=ORD-2001                        HTTP 400   {"title":"Bad Request","detail":"tenant is required",…}
GET /admin/audit?tenant=evil                             HTTP 404   {"title":"Not Found","detail":"unknown tenant",…}
GET /admin/audit?tenant=aurora   (no token)              HTTP 401   {"title":"Unauthorized","detail":"A valid admin token is required."}
POST /webhook   (not opened until U3)                    HTTP 401

psql> update audit_entry set action='tampered'   ERROR:  audit_entry is append-only (UPDATE rejected)
psql> delete from audit_entry                    ERROR:  audit_entry is append-only (DELETE rejected)
psql> truncate audit_entry                       ERROR:  audit_entry is append-only (TRUNCATE rejected)
psql> select tenant, action, subject_id, inputs from audit_entry
 aurora   | demo.recorded | ORD-2001 | {"eventIds": ["e01"], "orderIds": ["ORD-2001"]}
 bytekart | demo.recorded | ORD-2001 | {"eventIds": ["e04"], "orderIds": ["ORD-2001"]}      ← unchanged
```

After the run: `sh scripts/verify-data.sh` → `verify-data: OK (10 files unchanged)`. The stack was stopped with `docker compose stop`.

Note: the two `system:demo` rows stay in the local `pgdata` volume, because the table is append-only by design. To reset the local database, a person runs `docker compose down -v` (agents may not).

## Decisions made during the build (not in the plan)

- ~~Local DB password default~~ **Reverted (user decision, 2026-12-24):** the DB password comes only from the `DB_PASSWORD` environment variable (or `.env`). `application.yml` has `${DB_PASSWORD}` with no default; compose uses `${DB_PASSWORD:?...}` and refuses to start without it.
- The health budget is the probe timeout (2 s) plus 0.5 s slack, via `completeOnTimeout`. That is a hard cap even if JDBC or HTTP ignore their own timeouts.
- `AdminTokenFilter` is deliberately not a Spring bean, so Boot does not also register it as a global servlet filter; it lives only in the security chain.
- `ERROR` dispatches are permitted in the security chain, so a 500 inside `/admin` is not masked as a 401.

## Where AI was wrong, and how it was corrected

1. **A unit test needed Docker.** `F01PaymentsProbeTest` called `Containers.closedPortUrl()`. Loading `Containers` runs its static initialiser, which starts PostgreSQL, so the unit test failed with `ExceptionInInitializerError` when Docker was off. Fixed by moving the helper into `support/Ports.java`, which has no side effects. The assertions did not change; the test was not weakened.
2. **`AuditDraft` first used `Map.copyOf`,** which throws on null values, so a later unit putting `{"reason": null}` in `inputs` would crash an audit write (and so the business transaction). Replaced with an unmodifiable `LinkedHashMap` copy before any test ran.
3. **Wrong diagnosis of the first integration-test failure.** Every `*IT` failed with "Could not find a valid Docker environment", and the first guess was an API incompatibility between Testcontainers 1.21.4 and Docker Engine 29 (a proposed `pom.xml` upgrade). The real cause was that Docker Desktop had exited seconds after starting. Checking `docker version` showed min API 1.40, so no dependency change was needed.
4. **Test count.** `tests.md` reported 66 test methods from a grep that matched helper methods too; the real count is 62 (corrected above).
5. (From `/bolt-test`, already in `tests.md`.) An over-HTTP test with `+06:00` in the query string would have been read as a space or double-encoded; it was moved to MockMvc.

## Small fixes outside the unit (CLAUDE.md small-fix rule)

The first `/code-review` covered the unpushed guardrail commits (`c8344ed`, `0789997`), not the U1 code (untracked files are not in a git diff). The user asked for all 7 findings to be fixed (2026-12-24):

| # | File | Fix | Test |
|---|---|---|---|
| 1 | `.claude/hooks/guard-commands.mjs`, `.claude/settings.json` | Block `git commit -n` (also in clusters like `-anm`), any `hooksPath` mention (`git -c`, `--config-env`), `GIT_CONFIG_*` variables; deny `Bash(git commit -n:*)` | guard table |
| 2 | `.claude/hooks/guard-commands.mjs` | Block `alias.` anywhere in a git command (`git -c alias.p=push p`); quoted option values in the git prefix (`git -C "my dir" push`) | guard table |
| 3 | `.githooks/pre-push` | Refuse when an agent marker is set (`CLAUDECODE`, `CLAUDE_CODE_ENTRYPOINT`, `CURSOR_AGENT`, `GEMINI_CLI`, `CODEX_SANDBOX`, `AIDER_CHAT`) before the tty test; the hook blocks unsetting `CLAUDE*` | run from this agent shell → refused (CLAUDECODE) |
| 4 | `scripts/verify-data.sh` | Root fallback `(cd "$(dirname "$0")/.." && pwd)` | run in a copy without `.git` → OK |
| 5 | `scripts/verify-data.sh`, `.githooks/pre-commit` | `shasum -a 256` fallback; pre-commit prints the script's real output | forced shasum branch: clean OK, tampered FAILED; pre-commit shows `data/orders.csv: FAILED` |
| 6 | `.claude/hooks/guard-commands.mjs` | `*`/`?` before `.env`, and `*env` | guard table |
| 7 | `.claude/hooks/guard-commands.mjs` | Data paths in any form (`.\data\`, absolute, `/c/...`); block `cp`/`Copy-Item`/`robocopy`/… into data/ (last argument, `-t`, `-Destination`), plus `del`, `Clear-Content`, `New-Item`, `dd` | guard table |

Guard test table: **65 block + 34 allow cases, 0 wrong** (the earlier 61 cases plus 38 new, including every bypass the review reported and copy-from-data/ cases that must stay allowed). `./mvnw test` is unaffected (no Java change).

## Code review of the U1 code (2026-12-24)

The second `/code-review` covered `src/`, `pom.xml`, compose, the Dockerfile and the migrations. It reported 4 findings, all checked against the code and confirmed:

| # | Finding | Decision | Change | Test |
|---|---|---|---|---|
| 1 (important) | `ADMIN_TOKEN=REPLACE_ME` (from `.env.example` copied unchanged) worked as a public admin token | fixed | `OrderDeskProperties.Admin`: placeholders (`REPLACE_ME`, `changeme`, `<...>`, `${...}`, …) count as unset, so admin calls get 401; startup WARN | `F04AdminTokenFilterTest.placeholderConfiguredTokenRejectsEvenWhenPresented` (5 values); live: `Bearer REPLACE_ME` → 401 + WARN in the log |
| 2 (nit) | The caller chose the trace id stored in audit rows | fixed | `TraceIdFilter` always generates a UUID; a safe client value goes to MDC `clientTraceId` only | `F04TraceIdFilterTest` (3); live: sent `earlier-refund-trace`, got `X-Trace-Id: 2dff3845-…` |
| 3 (nit) | The app's DB user owns `audit_entry` (and is superuser in compose), so it could disable the append-only triggers | documented, fix in **U8** | `plan.md`: limit recorded under F04 failures and U1-I1 | n/a |
| 4 (nit) | Ports 5432/8080/9000 open on all interfaces with a default password | fixed | ports published on `127.0.0.1` only; password default removed (user: "keep the password inside environment variable") | live: `docker port` shows 127.0.0.1 only; compose without `DB_PASSWORD` → `required variable DB_PASSWORD is missing a value` |

**Found while re-checking 4:** a PostgreSQL installed directly on this Windows machine listens on 5432 (it belongs to the user and was left alone). `127.0.0.1:5432` could not be bound, and worse, `./mvnw spring-boot:run` (default `localhost:5432`) would have connected to that database instead of the compose one. The compose database is now published on host port **5433** (`DB_HOST_PORT`, in `.env.example`), and the app's default `DB_URL` is `localhost:5433`. Inside compose the app still uses `db:5432`.

### Tests after the fixes
```
JAVA_HOME="/c/Program Files/Java/jdk-21" ./mvnw -B test
Tests run: 70, Failures: 0, Errors: 0, Skipped: 0   BUILD SUCCESS (01:57 min)
(+5 F04AdminTokenFilterTest placeholder cases, +3 F04TraceIdFilterTest)
```

### Runtime re-check after the fixes (`DB_PASSWORD` and `ADMIN_TOKEN` set in the shell only, no files)
```
env -u DB_PASSWORD docker compose up -d --build
  error while interpolating services.db.environment.POSTGRES_PASSWORD: required variable DB_PASSWORD is missing a value: Set DB_PASSWORD (copy .env.example to .env and choose a password)

docker compose up -d --build        (ADMIN_TOKEN=REPLACE_ME)
  app       127.0.0.1:8080->8080/tcp
  db        127.0.0.1:5433->5432/tcp  (healthy)
  payments  127.0.0.1:9000->9000/tcp
GET /health  (X-Trace-Id: earlier-refund-trace)
  {"status":"ok","db":"connected","payments":"reachable","tenants":3}  HTTP 200
  X-Trace-Id: 2dff3845-9bfa-465c-862e-3d6b9170bc1a
GET /admin/audit?tenant=aurora  (Bearer REPLACE_ME)  → HTTP 401
  WARN AdminTokenFilter: ADMIN_TOKEN is a placeholder value; it is ignored and every /admin call gets 401.
restart app with a random real ADMIN_TOKEN → same call HTTP 200
verify-data: OK (10 files unchanged); docker compose stop
```

### Still open (for log.md)
- **U8:** separate app DB role with only `INSERT, SELECT` on `audit_entry`; Flyway migrates as the owner (review finding 3).
- Reset the local DB (two `system:demo` audit rows): the user runs `docker compose down -v`.

### Where AI was wrong (review round)
6. The first U1 build shipped a working placeholder admin token path (finding 1), let callers pick audit trace ids (finding 2), published the database on all interfaces with a default password (finding 4), and overstated "append-only from any client" (finding 3). All four came from the AI-written code and plan; the review caught them.
7. The AI-written `DB_URL` default (`localhost:5432`) silently pointed at a different PostgreSQL on the developer machine; found only during the runtime re-check.
