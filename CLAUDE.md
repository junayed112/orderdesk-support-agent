# OrderDesk

First safe version of an AI support agent for a retail group with three brands (tenants): `aurora` (fashion), `bytekart` (electronics), `greenleaf` (grocery). `POST /webhook` takes one line of `data/events.jsonl` and returns the reply and any action taken. This is the Markopolo FDE take-home assignment (guide: `docs/ASSIGNMENT_GUIDE.md`). Safety under failure beats features.

## How work is done here (AI-DLC)
- The plan is `aidlc/feature.md` (units U1 to U8, feature specs F01 to F24, Build & Architecture). Progress is `aidlc/state.md`. Each unit's artefacts are in `aidlc/bolts/<unit>/`.
- One bolt = one unit: `/bolt-plan` → (user accepts) → `/bolt-test` → `/bolt-implement` → `/code-review` → `/bolt-finish`. Start a fresh session per bolt; the files are the memory.
- Part B documents, postmortem, client message and AI-usage note: `/write-deliverable <name>`, output in `docs/`.
- Work only on the current unit. Do not start the next one.

## Commands
- Start dependencies: `docker compose up -d` (PostgreSQL + `data/mock_payments.py` on port 9000)
- Build: `./mvnw -q -DskipTests package` (Windows PowerShell: `.\mvnw.cmd`)
- Run app: `./mvnw spring-boot:run` (port 8080)
- Tests: `./mvnw test` (needs Docker for Testcontainers); one feature: `./mvnw test -Dtest='F05*'`
- Evaluation: `./mvnw verify -Peval` (writes `reports/eval-report.md`)
- Format: `./mvnw spotless:apply` / `spotless:check`

## Code style and architecture
- Java 21, Spring Boot 3, Maven wrapper, PostgreSQL 16, Flyway, Resilience4j. Records for DTOs, enums for every state.
- One package per domain under `com.orderdesk` (see Build & Architecture in `aidlc/feature.md`). Controllers are thin; logic is in services.
- Money is `long` BDT. Never `float` or `double` for money.
- Time comes from an injected `Clock`.
- Schema changes only through a new `src/main/resources/db/migration/V<n>__<name>.sql`. Never edit an applied migration.
- Every external call (model, payments) has an explicit timeout and goes through Resilience4j.
- Tests are `F<id><Name>Test.java` (unit) and `F<id><Name>IT.java` (integration) in `src/test/java/com/orderdesk/...`. Use Testcontainers PostgreSQL and the real payment mock; WireMock for model providers; never a real model in tests.

## Safety invariants (never break these)
1. Every query on orders, conversations, refunds, approvals or audit rows is filtered by `tenant`. Order identity is `(tenant, order_id)`, never `order_id` alone.
2. The model only receives the current customer's own orders (same tenant, same normalised phone) and that tenant's policy version in force. Model output is checked in code before it is sent.
3. The model never decides an action that moves money or reveals data. Code checks every action against order status and the structured policy rules.
4. A refund runs at most once per `(tenant, order_id)`: unique constraint + `Idempotency-Key: refund:<tenant>:<order_id>` + reconcile with `GET /refunds` before any retry. State is committed before calling the provider.
5. Refunds above BDT 2,000 (strictly greater) need a human approver. Missing required evidence also forces human approval.
6. Every reply and action writes an audit row with actor, inputs, policy version and time.
7. When unsure, hand over to a human and tell the customer what happens next. Never guess.

## Guardrails
- `data/` is the client's data pack: read-only. `data/mock_payments.py` must stay unchanged. (`.claude/settings.json` denies edits there.)
- Never read or commit `.env` or keys. Secrets come from environment variables; only `.env.example` is committed.
- Never run `git push`, `git reset --hard`, `terraform destroy`, or `docker compose down -v`; the user does these. Commit only when the user asks.
- `data/orders.csv` has CRLF line endings; the other data files have LF.
- Record every place an AI tool was wrong in the bolt's `build.md`; the submission must report it.
