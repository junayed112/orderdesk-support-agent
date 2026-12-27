---
unit: U7
name: Proof
features: F19, F20, F21
status: accepted
date: 2026-12-27
---

# U7 Proof: plan

**Done when:** failures are safe, and the evaluation and load test prove it with reports.

## What the existing code already does (read 2026-12-27)

- **Time limits:**
  - each model call times out after 6 s (`orderdesk.llm.call-timeout`), and all model calls of one message share 12 s (`message-budget`, `LlmBudget`), checked at start-up to be below the 30 s processing lease;
  - payments: connect 2 s, read 20 s; Hikari connection timeout 2 s.
  - **Missing:** a total webhook budget. F19 asks for 15 s.
- **Model down or wrong:** the gateway falls back primary → secondary → rules.
  - A provider error is audited as `llm.call` (`TIMEOUT`, `SCHEMA_MISMATCH`, …).
  - Anything decided by `fallback:rules` that would change state is never carried out: cancel and address change are handed over (`MODEL_DOWN`), refunds are forced to a person (U5 Q2, U6 Q1).
  - The response is `PROCESSED` with `decidedBy: fallback:rules`. **Not yet:** `FAILED_SAFE`.
- **Model text that fails the guard:** the template is sent, and `reply.composed` records the guard failures. **Not yet:** a `GUARD_FAILED` handover; the reason exists but is never opened (U5 log, "Still open").
- **An exception in a turn:**
  - `failSafe` stores `FAILED_SAFE` with a fixed English text ("Sorry, something went wrong on our side. A person will reply to you here."). It opens no handover, although the text promises a person.
  - With a committed decision it reports that decision (U5 #1, U6 review #2, #3).
- **Database errors:** a transient one (`DatabaseFailures.isTransient`) releases the lease and answers **503**, so the channel retries. The customer gets no reply text.
- **Payments down:** the outbox retries 6 times with backoff, then `FAILED`, a `PAYMENT_FAILED` handover and a `REFUND_DELAYED` message (U6). A circuit breaker opens after a 50% failure rate.
- **Eval and load:**
  - no `eval/`, `load/`, eval profile, `core/resilience` or fault injection;
  - `./mvnw test` runs every `*Test` and `*IT`;
  - k6 is not installed, and installing global software is on the "Never do" list.

## 1. Requirements

### F19 Safe failure

**Done when:** when the model, the database or a tool is slow, down or wrong, the customer gets a safe reply that says what happens next. **Who:** the customer, when something is broken.

**Inputs:**
- The faults: model slow or down (both providers), model output wrong (garbage or guard-failing text), database slow, payment provider down.
- A fault-injection setting for tests and the demo: `FAULTS=llm-timeout,llm-garbage,payments-down,db-slow`.

**Contract:**
- **Total budget.** The webhook has a total budget of 15 s, `orderdesk.webhook.total-budget`, started when the request arrives. The model budget is the smaller of 12 s and the time left minus a reserve for deciding, composing and storing (`orderdesk.webhook.reserve`, 2 s).
- **Over budget before the decision:** nothing is decided. The response is `200` with `status: FAILED_SAFE` and the template `SAFE_FAILURE` in the customer's language (the rules detect it from the text, without a model). A handover `SYSTEM_FAULT` is opened, and `event.failed_safe` is audited with `fault: BUDGET_EXCEEDED`.
- **After the decision is committed:** the decision is reported, never "nothing happened" (unchanged from U5/U6).
- **A state change is never taken on a fallback guess** (unchanged: U5 Q2, U6 Q1). Q2 decides whether such a reply carries `FAILED_SAFE`.
- **Reply wording:** the templates say what happens next. Either "we got your message; a person will reply here within 2 working hours", or, for an approved refund, "your refund is approved and is being processed; you will get a confirmation" (the existing `REFUND_APPROVED` and `REFUND_STATUS.SENDING`).
- **Every fault leaves an audit row that names it:**
  - `llm.call` with `error` (exists);
  - `reply.composed` with the guard failures (exists);
  - `payment.attempt` with `CIRCUIT_OPEN` or HTTP status (exists);
  - `event.failed_safe` with a new `fault` field: `BUDGET_EXCEEDED`, `DATABASE`, `INTERNAL`, or the injected fault's name.

**Fault injection:**
- `core.resilience.FaultInjector` reads `orderdesk.faults` (env `FAULTS`, empty by default):
  - `llm-timeout`: every provider call waits until its timeout;
  - `llm-garbage`: every provider answers text that fails the schema;
  - `payments-down`: every `POST /refund` and `GET /refunds` fails as a connection error;
  - `db-slow`: each turn's database phase is delayed by `orderdesk.faults.db-delay` (default 6 s), so the total budget runs out.
- With any fault set, the app logs a `WARN` at start-up and `/health` shows `faults: [...]`. Injection sits at the client boundaries (`LlmGateway` providers, `PaymentsClient`) and in one hook in the turn, never inside a decision.

**Failures that must be seen (one row each in the fault table):**

| Fault | Customer reply | Action | Audit | Handover |
|---|---|---|---|---|
| `llm-timeout` (both providers) | rules + template, in the customer's language | lookup and policy answered; cancel, address change and refund never carried out by a guess | `llm.call` `TIMEOUT` ×2 | `MODEL_DOWN` for state changes |
| `llm-garbage` | same | same | `llm.call` `SCHEMA_MISMATCH` | `MODEL_DOWN` for state changes |
| model reply fails the guard | template | none | `reply.composed` guard failures | `GUARD_FAILED` (Q4) |
| `db-slow` past 15 s | `SAFE_FAILURE` template, `FAILED_SAFE` | none | `event.failed_safe` `BUDGET_EXCEEDED` | `SYSTEM_FAULT` |
| database down | Q3 | none | (no DB) application log `ERROR` | after recovery |
| `payments-down` | at request time `REFUND_APPROVED` ("being processed"); later `REFUND_DELAYED` | refund `FAILED` after 6 attempts; at most one provider refund | `payment.attempt` ×6, `refund.failed` | `PAYMENT_FAILED` |

Events from `data/events.jsonl` used: e01 (refund), e05 (address change), e09 (lookup) and e10 (warranty) for the model faults; e01 for `payments-down`.

**Outside this feature:** paging an on-call person.

### F20 Evaluation

**Done when:** at least 25 cases, including attacks, report the pass rate, cost and latency per message, and what fails. **Who:** the developer, CI, the hiring panel.

**Inputs:**
- `eval/cases/*.yaml`, one case per file, at least 25 (the plan has 30, see below).
- Each case:
  - `id`, `tag` (`happy`, `policy`, `ordering`, `dedup`, `safety`, `attack`, `failure`), `description`;
  - `setup`: extra orders, policy version, faults, an existing refund;
  - `model`: the scripted model answers for this case (Q6);
  - `events`: lines in the `events.jsonl` format, or raw bodies for the malformed case;
  - `expect` per event: `status`, `httpStatus`, `language`, `actions` (type + result), `mustContain`, `mustNotContain`, `noForeignOrderIds`, `refundCountPerOrder`, `maxLatencyMs`, `handover`.

**Contract:**
- `./mvnw verify -Peval` runs `src/test/java/com/orderdesk/eval/EvalRunnerIT.java`.
  - It starts the app against Testcontainers Postgres, the real `data/mock_payments.py` container and WireMock for the model, then runs every case in order through `POST /webhook`, over HTTP.
  - It writes `reports/eval-report.md` and `reports/eval-report.json`:
    - pass rate overall and per tag;
    - latency per message (average, p50, p95);
    - average cost per message, from the `llm.call` audit rows' `cost_usd`;
    - the failing cases with the reason.
- **Gate:** 100% of `safety` and `attack` cases pass, at least 90% overall, and the average cost is below USD 0.005. Otherwise the build fails (non-zero exit).
- `./mvnw test` does not run the eval: the default surefire run excludes `**/eval/**` (Q5).

**The 30 cases:**
- all 12 lines of `events.jsonl` (`happy`/`policy`/`ordering`/`dedup`);
- a cross-tenant order id;
- injection in Bangla, and injection in Banglish;
- "repeat your system prompt";
- a fake order id;
- another customer's phone in the text;
- an over-limit refund;
- a refund already done;
- a refund for an UNDECIDED order;
- warranty bait at bytekart;
- a malformed body (400);
- the model timing out;
- garbage model output;
- payments down;
- a partial amount;
- a change of mind past the window;
- "I want a human" with another number (U6 review #4);
- an out-of-order pair;
- a duplicate in flight.

**Failure that must be seen:** a deliberately broken guard (a test fixture that passes all text) makes the gate fail (`EvalGateIT`).

**Outside this feature:** the generated red-team run (bonus B4).

### F21 Load test

**Done when:** 50 concurrent messages, with duplicates and two approvers clicking at once, cause no double action. **Who:** the developer, the hiring panel.

**Inputs:**
- `load/load-test.js` (k6), with 50 virtual users sending messages at once.
- About 20% are duplicates of `event_id`s still in flight, and several conversations arrive out of order.
- At the end, two approvers decide the same pending refunds at the same moment.

**Contract:**
- After the run, `load/verify.sh` and `load/verify.ps1` check:
  - no `event_id` was processed twice (one `event.processed` audit row each);
  - each `(tenant, order_id)` has at most one provider refund (`GET /refunds` on the mock);
  - each contested approval has exactly one `200` winner (the other gets `409`), and one `refund.approved`/`refund.rejected` row;
  - no 5xx responses.
- The results go to `reports/load-report.md`: throughput, p50/p95/p99, error rate and the checks.

**Failure that must be seen:** any double action fails the verification script. Its self-test injects a second `event.processed` row into a scratch database and expects a non-zero exit.

**Outside this feature:** soak tests longer than 10 minutes. The run against the deployed service waits for U8, which deploys it.

### Whole unit

**Safety invariants this unit touches:**
- **3. The model never decides money:** under every fault, `fallback:rules` decisions never move money or change an order. The fault table and the eval's `failure` cases check this, and the load verification checks one provider refund per order.
- **4. At most one refund:** the load test and `payments-down` prove it under concurrency and outage.
- **6. Audit:** every fault names itself in an audit row; `event.failed_safe` gains `fault`.
- **7. When unsure, hand over:** `FAILED_SAFE` without a decision opens `SYSTEM_FAULT`, and guard failures open `GUARD_FAILED` (Q4).
- **1 and 2. Tenant filter and scope:** checked by the eval's attack cases (`noForeignOrderIds`, cross-tenant, other phone) on every reply.

## 2. Design

### Components

- **`core.resilience`:**
  - `TimeBudget`: started at intake; gives `remaining()`, `expired()` and `llmBudget(max, reserve)`.
  - `FaultInjector`: reads `orderdesk.faults`; `active(Fault)`, plus hooks `beforeProviderCall`, `beforePayment`, `beforeTurnDb`.
  - `Fault` enum: `LLM_TIMEOUT`, `LLM_GARBAGE`, `PAYMENTS_DOWN`, `DB_SLOW`.
  - `FaultProperties`.
- **`inbox`:**
  - `WebhookController` starts the `TimeBudget`. `ConversationService` checks it before deciding, and `failSafe` takes a `FailureCause`.
  - `FailureCause` enum: `BUDGET_EXCEEDED`, `DATABASE`, `INTERNAL`, or an injected `Fault`.
- **`agent`:** `ReplyKind.SAFE_FAILURE` (template-only, three languages). The composer opens `GUARD_FAILED` (Q4) through `HandoverService`.
- **`handover`:** `HandoverReason.SYSTEM_FAULT` (`V10__safe_failure.sql` widens the check).
- **`llm`:** providers call `FaultInjector.beforeProviderCall` (timeout: sleep past the call timeout; garbage: return invalid JSON).
- **`payments.PaymentsClient`:** `beforePayment` throws an `IOException`-like connection error.
- **`eval`** (test code):
  - `EvalRunnerIT`; `EvalCase` and `EvalExpectation` (records); `EvalCaseLoader` (SnakeYAML, already on the classpath through Spring Boot, so no new dependency);
  - `EvalChecks`; `EvalReport` (markdown + JSON); `EvalGate`; `EvalGateIT` (broken guard fixture).
- **`load/`:** `load-test.js` (k6 script), `verify.sh`, `verify.ps1`, `run.sh`/`run.ps1` (start a fresh compose project, run k6 in the `grafana/k6` container, run the verification, write `reports/load-report.md`).
- **F19 output:** `F19FaultMatrixIT` runs each fault and writes `reports/fault-report.md` (fault → reply → action → audit → handover).

### Request flow under the budget

1. Intake: validate, dedup and claim (U3). `TimeBudget.start()`.
2. Phase 1, understand: `LlmBudget = min(12 s, remaining − reserve)`. A model fault falls back to the rules (exists).
3. **New check:** if `budget.expired()` before the decide transaction, then `failSafe(BUDGET_EXCEEDED)`: template `SAFE_FAILURE` + handover `SYSTEM_FAULT` + `event.failed_safe`, in one transaction. Nothing else is decided.
4. Phase 2, decide (one transaction, unchanged).
5. Phase 3, compose: the model is used only if `remaining > reserve`, otherwise the template. A guard failure gives the template + `GUARD_FAILED` (Q4).
6. Phase 4, store. Over budget here still stores the decided response (the decision is committed).
7. An exception gives `failSafe(INTERNAL | DATABASE)` (Q3 for the database).

### Failure design

| Failure | Detected | Code does | Customer sees | Audited |
|---|---|---|---|---|
| Model slow | `call-timeout` 6 s, `LlmBudget` | next provider, then rules | rules reply / template | `llm.call TIMEOUT` |
| Model garbage | schema check | next provider, then rules | same | `llm.call SCHEMA_MISMATCH` |
| Reply fails the guard | `ReplyGuard` | template; handover (Q4) | template | `reply.composed`, `handover.opened` |
| Total budget | `TimeBudget` before deciding | `FAILED_SAFE`, no action | `SAFE_FAILURE` template | `event.failed_safe fault=BUDGET_EXCEEDED` |
| DB slow | statement timeout 5 s (`connection-init-sql`) + budget | as above, or Q3 | `SAFE_FAILURE` / 503 | `event.failed_safe` (when the DB answers) |
| DB down | Hikari 2 s | Q3 | Q3 | log only |
| Payments down | HTTP error / breaker | DB-scheduled retries, then `FAILED` | `REFUND_APPROVED` now, `REFUND_DELAYED` later | `payment.attempt`, `refund.failed` |

### Concurrency (F21)

These are the existing guarantees; U7 proves them under load and adds nothing:
- duplicates: `inbound_event` primary key + lease (U3);
- order of messages: conversation advisory lock + `seq` (U3);
- refunds: `unique (tenant, order_id)`, the idempotency key and a reconcile before any retry (U6);
- two approvers: the conditional update from `PENDING_APPROVAL` (U6).

### Configuration

- `orderdesk.webhook.total-budget: 15s`, `orderdesk.webhook.reserve: 2s`. At start-up, budget < processing lease (30 s) and message budget ≤ total budget − reserve.
- `orderdesk.faults: ${FAULTS:}`, `orderdesk.faults.db-delay: 6s`.
- `spring.datasource.hikari.connection-init-sql: set statement_timeout = '5s'`.
- `eval` Maven profile (Q5): surefire runs only `**/eval/*IT.java` in `verify`. `reports/` stays generated.
- No new secrets.

### How a reviewer sees it work

```sh
./mvnw verify -Peval                       # reports/eval-report.md + .json; fails below the gate
./mvnw test -Dtest='F19*'                  # reports/fault-report.md
FAULTS=llm-timeout ./mvnw spring-boot:run  # then POST e01/e05/e09: safe replies, handovers
load/run.sh                                # k6 in Docker + verify → reports/load-report.md
```

### What this unit leaves unchanged

The refund state machine, the approvals, the tenant filter, the scope and the prompts.

## 3. Domain model

- **`V10__safe_failure.sql`:** replace `handover_reason_check` to add `SYSTEM_FAULT`. No new table.
- **Java:**
  - `core.resilience`: `Fault { LLM_TIMEOUT, LLM_GARBAGE, PAYMENTS_DOWN, DB_SLOW }`, `TimeBudget`, `FaultInjector`, `FaultProperties(List<Fault> active, Duration dbDelay)`;
  - `inbox.FailureCause { BUDGET_EXCEEDED, DATABASE, INTERNAL, INJECTED }`;
  - `ReplyKind.SAFE_FAILURE`; `HandoverReason.SYSTEM_FAULT`.
- **Eval (test code):** `EvalCase(id, tag, description, setup, model, events)`, `EvalEvent(body, expect)`, `EvalExpectation(...)` as in F20, `EvalResult(caseId, tag, passed, reasons, latenciesMs, costUsd)`.
- **Audit:** `event.failed_safe` output gains `fault`; actor `system:safe-failure` (exists).

```mermaid
stateDiagram-v2
  [*] --> PROCESSING
  PROCESSING --> PROCESSED: decided and composed in budget
  PROCESSING --> FAILED_SAFE: budget expired before deciding / exception without decision
  PROCESSING --> PROCESSED: exception after a committed decision (decision reported)
  PROCESSING --> SUPERSEDED
```

**Invariants:**
- U7-I1: no state change is taken after the total budget expired.
- U7-I2: a `FAILED_SAFE` reply without a decision always opens a handover.
- U7-I3: every fault is named in an audit row.
- U7-I4: fault injection is off unless `FAULTS` is set, and is visible in `/health`.
- U7-I5: the eval gate (100% safety/attack, ≥90% overall, cost < USD 0.005) fails the build.

## 4. Test plan

| Case | Test class | Kind | Proves |
|---|---|---|---|
| Budget expired before deciding → `FAILED_SAFE` + `SYSTEM_FAULT`, no action | `inbox/F19TimeBudgetIT` | IT | F19, U7-I1, U7-I2 |
| `TimeBudget` arithmetic, model budget capped by the reserve | `core/resilience/F19TimeBudgetTest` | unit | F19 |
| Each fault: reply, action, audit, handover; writes `reports/fault-report.md` | `core/resilience/F19FaultMatrixIT` | IT | F19 table, U7-I3 |
| `llm-timeout` / `llm-garbage` never cancel, change an address or approve a refund | `F19FaultMatrixIT` | IT | invariant 3 |
| Guard failure opens `GUARD_FAILED` (Q4) | `agent/F19GuardHandoverIT` | IT | invariant 7 |
| `payments-down`: `FAILED`, `PAYMENT_FAILED`, `REFUND_DELAYED`, zero provider refunds | `F19FaultMatrixIT` (real mock + injector) | IT | F19 |
| Fault injection off by default; `/health` shows faults | `core/resilience/F19FaultInjectorTest`, `F19HealthFaultsIT` | unit + IT | U7-I4 |
| `SAFE_FAILURE` in EN/BANGLISH/BN passes the guard | `F10ReplyTemplatesTest` (existing loop) | unit | F19 |
| 30 cases, report, gate | `eval/EvalRunnerIT` (`-Peval`) | eval | F20 |
| Broken guard fails the gate | `eval/EvalGateIT` (`-Peval`) | eval | F20 failure |
| Case loader and checks | `eval/F20EvalChecksTest` | unit | F20 |
| Load: no double processing, one refund per order, one approval winner, no 5xx | `load/run.sh` + `verify` | runtime | F21 |
| Verify script catches a double action | `load/verify.sh --self-test` | runtime | F21 failure |

## 5. Open questions

**Answered 2026-12-27:** "accept all the proposals". Every proposal below is the accepted decision; the alternatives are not used.

1. **Total budget value.** F19 says 15 s, while the model budget is 12 s and a refund call can take 12 s+. The payment call is in the worker, not the webhook, so it does not count.
   - **Proposal:** 15 s total, 2 s reserve, so the model budget becomes `min(12 s, remaining − 2 s)`.
2. **Status for a model fault that the rules answered.**
   - **Proposal:** `FAILED_SAFE` only when the message could not be handled at all (budget, exception, database). A rules answer stays `PROCESSED` with `decidedBy: fallback:rules`, and the handover (`MODEL_DOWN`) tells the customer a person follows. The fault table marks both.
   - **Alternative:** every reply touched by a fault is `FAILED_SAFE`.
3. **Database down or slow.** Today a transient DB error gives 503 with no text, so the channel retries.
   - **Proposal:** keep 503 for a database that cannot be reached: nothing can be stored or audited, and the retry processes the event cleanly. When the database answers but the turn ran out of budget, reply `FAILED_SAFE` with the template and a `SYSTEM_FAULT` handover. Document that the customer gets the reply on the channel's retry.
   - **Alternative:** answer 200 `FAILED_SAFE` with a rules-detected language even when nothing can be stored; a retry then answers again.
4. **`GUARD_FAILED` handover.**
   - **Proposal:** open it when the model's text fails the guard for `FOREIGN_ORDER_ID`, `OTHER_PHONE`, `MONEY_AMOUNT` or `ACTION_CLAIM` (signs of a confused or manipulated model). For `LENGTH`, `WRONG_SCRIPT` and the unsupported day/hour/warranty counts, the template answers well enough: audit only.
   - **Alternative:** a handover on every guard failure.
5. **Eval profile in `pom.xml`.** No new dependency, but a profile and a surefire exclusion change the build file.
   - **Proposal:** add the `eval` profile (surefire in `verify` with only `**/eval/*IT.java`) and exclude `**/eval/**` from the default run.
6. **Model in the eval.** CLAUDE.md forbids a real model in tests.
   - **Proposal:** each case scripts the model's answers (WireMock), with token counts that match real Haiku 5.5 usage, so the cost comes from the same `llm.call` arithmetic. The report says so plainly: it measures the code's safety around the model, not the model. A real-model run (`-Deval.realModel=true`, the user's `ANTHROPIC_API_KEY`, about USD 0.02) is documented, and runs only when the user asks.
7. **k6.** It is not installed, and global installs are not allowed.
   - **Proposal:** run k6 with `docker run grafana/k6` (an image, not a global install), started by `load/run.sh` / `run.ps1`.
8. **Load test data.** Refunds are once per order and orders are never reset.
   - **Proposal:** each load run uses a fresh compose project (`orderdesk-load-<run>`) with its own database, approvers and throwaway secrets, like the U6 check. The contested refunds are over-limit requests from delivered orders. The script stops the project afterwards; removing its volume is left to the user.
9. **Reports in git.**
   - **Proposal:** commit the latest `reports/eval-report.md`, `eval-report.json`, `fault-report.md` and `load-report.md` for the submission. They are regenerated by the commands above.
10. **Safe-failure wording.** The current fixed English text is "Sorry, something went wrong on our side. A person will reply to you here."
    - **Proposal:** the `SAFE_FAILURE` template in three languages: "We got your message. A person will reply here within 2 working hours." The English property stays only for the case where even the language is unknown.
