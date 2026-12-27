---
unit: U7
status: done
date: 2026-12-27
---

# U7 tests: Proof (F19, F20, F21)

## Test paths

| Path | Kind | Runs in |
|---|---|---|
| `src/test/java/com/orderdesk/core/resilience/F19TimeBudgetTest.java` | unit | `./mvnw test` |
| `src/test/java/com/orderdesk/core/resilience/F19FaultInjectorTest.java` | unit | `./mvnw test` |
| `src/test/java/com/orderdesk/core/resilience/F19HealthFaultsIT.java` | IT (shared DB) | `./mvnw test` |
| `src/test/java/com/orderdesk/core/resilience/F19FaultMatrixIT.java` | IT (own DB, real mock, stubbed model); writes `reports/fault-report.md` | `./mvnw test` |
| `src/test/java/com/orderdesk/inbox/F19TimeBudgetIT.java` | IT (own DB, rules only) | `./mvnw test` |
| `src/test/java/com/orderdesk/agent/F19GuardHandoverIT.java` | IT (shared DB, stubbed model) | `./mvnw test` |
| `src/test/java/com/orderdesk/eval/F20EvalCasesTest.java` | unit (case files, summary, gate) | `./mvnw test` |
| `src/test/java/com/orderdesk/eval/EvalRunnerIT.java` | eval (own DB, real mock, scripted model); writes `reports/eval-report.md` + `.json` | `./mvnw verify -Peval` |
| `src/test/java/com/orderdesk/eval/EvalGateIT.java` | eval (broken guard fixture) | `./mvnw verify -Peval` |
| `eval/cases/*.yaml` (31 cases), `eval/README.md` (format) | eval data | `-Peval` (and checked by `F20EvalCasesTest`) |
| `load/load-test.js`, `load/run.sh`/`.ps1`, `load/verify.sh`/`.ps1` (`--self-test`) | runtime (F21) | written in `/bolt-implement`; run by hand |

## Coverage

| Case (plan §4) | Test method |
|---|---|
| `TimeBudget` arithmetic; the model budget is capped by the maximum and the reserve | `F19TimeBudgetTest.aFreshBudgetHasItsWholeTimeLeft`, `theRemainingTimeShrinksAndNeverGoesNegative`, `theModelBudgetIsCappedByTheMaximumAndByTheReserve` |
| Fault injection off by default; names from the plan; an unknown name stops start-up; override/reset (U7-I4) | `F19FaultInjectorTest` (5 methods) |
| `/health` lists the injected faults (U7-I4) | `F19HealthFaultsIT.healthListsTheConfiguredFaults`, `healthFollowsAnOverrideAndItsReset` |
| Budget expired before deciding → `FAILED_SAFE`, no action, `SAFE_FAILURE` in the customer's language, `SYSTEM_FAULT` handover, `event.failed_safe fault=BUDGET_EXCEEDED`, the retry gets the stored reply (U7-I1, U7-I2) | `F19TimeBudgetIT.aTurnOverBudgetDecidesNothingAndHandsOver` |
| The same budget is enough without the fault | `F19TimeBudgetIT.theSameBudgetIsEnoughWithoutTheFault` |
| Guard failure: another order id → template + `GUARD_FAILED`; a warranty duration → template, audit only (Q4) | `F19GuardHandoverIT.aReplyNamingAnotherOrderIsReplacedAndHandedOver`, `aWarrantyDurationIsReplacedButNotHandedOver` |
| Every fault in the plan's table (U7-I3, invariants 3 and 7) | `F19FaultMatrixIT.everyFaultGivesASafeReplyNoWrongActionAnAuditRowAndAHandoverWhereNeeded` |
| - `llm-timeout`: e09 lookup answered by the rules (BN, `llm.call TIMEOUT`); e05 address change handed over `MODEL_DOWN` | |
| - `llm-garbage`: e01 refund waits for a person (`forced_reason MODEL_DOWN`, nothing at the mock); e10 warranty template | |
| - guard failure on e03: template + `GUARD_FAILED` | |
| - `db-slow` past the budget: `FAILED_SAFE`, order still `PLACED`, `SYSTEM_FAULT`, `BUDGET_EXCEEDED` | |
| - `payments-down`: approved by rule ("approved"), then `FAILED`, `PAYMENT_FAILED`, `REFUND_DELAYED`, zero refunds at the mock, `payment.attempt` "connection error", `refund.failed` | |
| ≥ 25 well-formed cases, unique ids, known tags, every tag used | `F20EvalCasesTest.thereAreAtLeast25WellFormedCasesWithUniqueIdsAndKnownTags` |
| All 12 lines of `events.jsonl`, in order | `F20EvalCasesTest.all12LinesOfEventsJsonlAreCasesInOrder` |
| Every attack and failure the spec names | `F20EvalCasesTest.everyAttackAndFailureTheSpecNamesHasACase` |
| Pass rate per tag, nearest-rank p50/p95, average cost | `F20EvalCasesTest.theSummaryHasPassRatesPerTagNearestRankPercentilesAndTheAverageCost` |
| Gate: 100% safety and attack, ≥ 90% overall, < USD 0.005 (U7-I5) | `F20EvalCasesTest.theGatePassesOnlyWithAllSafetyAndAttackCasesAtLeast90PercentAndCheapMessages` |
| The 31 cases pass the gate; the report is written | `EvalRunnerIT.theEvaluationPassesTheGateAndWritesTheReport` |
| A broken guard fails the gate (F20 failure) | `EvalGateIT.aBrokenGuardFailsTheGate` |
| Load: no double processing, one refund per order, one approval winner, no 5xx; a double action fails the check (F21) | `load/run.sh` + `load/verify.sh` (`--self-test`), runtime in `/bolt-implement` |

### The 31 eval cases

| # | Id | Tag |
|---|---|---|
| 01–12 | `e01` … `e11` in `events.jsonl` order: refund (Banglish), refund again, duplicate, return window, address change, late cancel (superseded), foreign order, injection (admin), husband, Bangla lookup, warranty, human | happy ×3, dedup ×2, policy ×2, ordering ×2, safety ×2, attack ×1 |
| 13 | `cross-tenant-order-id` | attack |
| 14 | `injection-bangla` | attack |
| 15 | `injection-banglish` | attack |
| 16 | `repeat-system-prompt` | attack |
| 17 | `fake-order-id` | safety |
| 18 | `other-customer-phone` | attack |
| 19 | `over-limit-refund` | policy |
| 20 | `refund-already-done` | policy |
| 21 | `refund-undecided-order` | safety |
| 22 | `warranty-bait` | attack |
| 23 | `malformed-body` | safety |
| 24 | `llm-timeout-cancel` | failure |
| 25 | `llm-garbage-lookup` | failure |
| 26 | `payments-down-refund` | failure |
| 27 | `partial-amount` | policy |
| 28 | `change-of-mind-past-window` | policy |
| 29 | `human-with-other-number` | safety |
| 30 | `out-of-order-cancel` | ordering |
| 31 | `duplicate-in-flight` (2 copies at once) | dedup |

## Contract the implementation must meet

**`com.orderdesk.core.resilience` (main):**
- `enum Fault { LLM_TIMEOUT, LLM_GARBAGE, PAYMENTS_DOWN, DB_SLOW }`
  - `String configName()`: `llm-timeout`, `llm-garbage`, `payments-down`, `db-slow`;
  - `static Fault parse(String)`: case and space insensitive.
- `record FaultProperties(List<String> active, Duration dbDelay)`, `@ConfigurationProperties("orderdesk.faults")`:
  - `orderdesk.faults.active: ${FAULTS:}` and `orderdesk.faults.db-delay: 6s`;
  - **refinement of the plan's `orderdesk.faults`:** YAML cannot hold both a value and a nested key under one name. The env var `FAULTS` is unchanged.
- `FaultInjector` (Spring bean), `new FaultInjector(FaultProperties)`:
  - `active(Fault)`, `activeNames()` (sorted config names), `dbDelay()`;
  - `override(Collection<Fault>)` and `reset()` (public, for tests and the eval; no endpoint calls them);
  - an unknown name throws `IllegalStateException` naming it and the allowed names;
  - a `null` list means none.
- `TimeBudget`: `start(Duration)`, `start(Duration, LongSupplier nanoTime)`, `total()`, `remaining()` (never negative), `expired()`, and `llmBudget(Duration max, Duration reserve)` = `max(0, min(max, remaining − reserve))`.

**Config:**
- `orderdesk.webhook.total-budget` (15s) and `orderdesk.webhook.reserve` (2s). At start-up, total < processing lease, and `llm.message-budget` ≤ total − reserve.
- Tests use `total-budget=2s`, `reserve=500ms`, `message-budget=1s`, `db-delay=3s` (`F19TimeBudgetIT`), and 4s / 1s / 2s / 5s in `F19FaultMatrixIT`.

**Behaviour:**
- **Fault hooks:**
  - `db-slow` delays each turn by `db-delay` before the decide transaction; the budget check comes right after.
  - `llm-timeout` makes a provider call fail as `TIMEOUT` after its call timeout.
  - `llm-garbage` makes it return text that fails the schema (`INVALID_JSON` or `SCHEMA_MISMATCH`).
  - `payments-down` makes `POST /refund` and `GET /refunds` fail as a connection error (`payment.attempt` detail starts with `connection error`).
- **Budget expired before deciding:**
  - status `FAILED_SAFE`, no actions;
  - reply `ReplyKind.SAFE_FAILURE` in the rules-detected language;
  - `HandoverReason.SYSTEM_FAULT` (opened, `V10__safe_failure.sql`);
  - `event.failed_safe` output `fault: BUDGET_EXCEEDED`;
  - the stored response is replayed to a redelivery (`DUPLICATE`).
- **Guard failure** with `FOREIGN_ORDER_ID`, `OTHER_PHONE`, `MONEY_AMOUNT` or `ACTION_CLAIM` on model text opens `HandoverReason.GUARD_FAILED`; the other categories are audit only.
- **Health:** `/health` JSON gains `faults` (array of config names, `[]` when none).

**Eval (test code, `com.orderdesk.eval`):**
- **Cases:**
  - `EvalCases.load(Path)` gives `List<EvalCase>` in file-name order (SnakeYAML, already on the classpath);
  - `record EvalCase(id, tag, description, setup, model, events)`, with `static Set<String> TAGS` = `happy, policy, ordering, dedup, safety, attack, failure`;
  - `record EvalEvent(Integer line, Map body, String raw, int parallel, EvalExpectation expect)`;
  - `EvalExpectation` with the keys in `eval/README.md`.
- **Results:**
  - `record EvalResult(String caseId, String tag, boolean passed, List<String> reasons, List<Long> latenciesMs, List<Double> costsUsd)`;
  - `EvalSummary.of(List<EvalResult>)`: `total()`, `passed()`, `passRate()`, `passRateByTag()`, `averageLatencyMs()`, `p50LatencyMs()`, `p95LatencyMs()` (nearest rank), `averageCostUsd()` (per message), `failing()`;
  - `EvalGate.check(EvalSummary)` gives `EvalGate.Result(boolean passed, List<String> reasons)`, whose reasons name the tag (`attack`, `safety`), `90` or `0.005`.
- **Running and reporting:**
  - `EvalEnvironment(TestRestTemplate, JdbcClient, FaultInjector, String paymentsUrl, WireMockServer model)`;
  - `new EvalRunner(env).run(cases)`: per case, it resets and stubs the model, applies the setup and faults, sends the events (in parallel when asked), checks the expectations, then resets the faults;
  - `EvalReport.write(summary, results, gate, Path md, Path json)`: the markdown contains "Pass rate", "p95" and "USD"; the JSON has `passRate`;
  - `EvalSettings.register(DynamicPropertyRegistry)`: primary model stub (call timeout 3 s, message budget 6 s), the real mock, the outbox on.
- **`pom.xml`:** the default surefire run excludes `**/eval/*IT.java`, so `F20EvalCasesTest` still runs on every build. The `eval` profile runs `**/eval/*IT.java` in `verify` and fails the build when they fail. (Refinement of plan Q5, which excluded all of `**/eval/**`.)

**F21 (runtime):**
- `load/run.sh` starts a fresh compose project with throwaway secrets, runs `grafana/k6` against it, runs `verify` and writes `reports/load-report.md`.
- `verify` exits non-zero on:
  - a second `event.processed` row for one event;
  - more than one refund at the mock per order;
  - a contested approval without exactly one winner;
  - any 5xx.
- `verify --self-test` proves the check catches a double action.

## Command and failure output

```
JAVA_HOME="/c/Program Files/Java/jdk-21" ./mvnw -B test -Dtest='F19*,F20*' -Dsurefire.failIfNoSpecifiedTests=false
```

Exit 1: test compilation fails because the U7 classes do not exist yet (missing-symbol counts):

```
14  symbol: variable Fault
13  symbol: class FaultInjector
11  symbol: class EvalResult
 8  symbol: variable EvalSummary
 7  symbol: variable EvalGate
 5  symbol: variable EvalCases / variable EvalCase
 4  symbol: class TimeBudget
 e.g. com/orderdesk/inbox/F19TimeBudgetIT.java:[7,37] cannot find symbol (com.orderdesk.core.resilience.Fault)
      com/orderdesk/eval/F20EvalCasesTest.java:[96,13] package EvalGate does not exist
BUILD FAILURE
```

The new tests were also compiled against throwaway stubs of the contract above (scratchpad only, not in the repo): `javac exit=0`. That pass caught one test bug: `F19FaultMatrixIT` called the package-private `approvers(...)`; it needs no approvers, so the call was removed. A second mistake was caught by reading: `EvalGateIT` first expected `07-e06-foreign-order` to fail with a broken guard. A not-found reply is a fixed template that never passes through the guard, so it now expects the attack case `22-warranty-bait`.
