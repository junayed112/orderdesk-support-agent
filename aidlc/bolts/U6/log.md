---
unit: U6
name: Money
features: F15, F16, F17, F18
status: done
finished: 2026-12-27
---

# U6 Money: log

## Feature status (final test run, 2026-12-27)

| Feature | Test classes | Tests passing | Runtime verified |
|---|---|---|---|
| F15 Refund request | `refunds/F15RefundEligibilityTest`, `F15AutoApprovalTest`, `F15PartialAmountTest`, `F15RefundRequestIT`, `F15ConcurrentRequestIT`, `F15AutoApproveIT` | 27/27 | yes: e01 → `PENDING_APPROVAL`, e02 and the duplicate report it, e07 refunds nothing |
| F16 Approvals | `core/security/F16ApproverDirectoryTest`, `approvals/F16ApprovalApiIT`, `F16ApprovalPageIT`, `F16ConcurrentDecisionIT` | 14/14 | yes: 401/400/403/404/400/200/409, 403 without CSRF |
| F17 Payment outbox | `payments/F17RefundOutboxWorkerIT`, `F17ConcurrentWorkersIT`, `F17CommitBeforeCallIT`, `F17OutboxRealMockIT` | 13/13 | yes: `SENDING` audited before the call, paid once (late 200 after 12 s), `REFUND_PAID` message |
| F18 Crash recovery | `refunds/F18RecoveryRunnerIT`, `inbox/F18EventRecoveryIT` | 7/7 | yes: `scripts/kill-mid-refund.sh`, 4 of 4 SIGKILL runs settled once |
| Code review fixes | `handover/F14HandoverCloseRaceTest`, cases in `F10ReplyComposerIT`, `F14AgentHandlerRoutingTest` | 6/6 | covered by tests |

- **U6 tests:** 61/61 (16 classes), plus 6 regression tests from the code review.
- **Whole suite (U1 to U6):** 521/521 (`./mvnw -B test`, 4:17).
- `scripts/verify-data.sh`: OK (10 files unchanged).
- **100 refunds against the unchanged `data/mock_payments.py`:** every refund paid exactly once, through 429s, 500s and an open circuit (max 8 attempts).

## Unit

- **U6 Money:** F15 Refund request, F16 Approvals, F17 Payment outbox, F18 Crash recovery.
- **Done when:** refunds are requested, approved and paid exactly once, even through provider failures and a crash.

## Accepted decisions

The user answered the plan's open questions on 2026-12-26: "accepting all the proposals".

1. **Keyword fallback or low confidence:** the refund is created but forced to `PENDING_APPROVAL` (`forced_reason` `MODEL_DOWN` / `LOW_CONFIDENCE`). Cancels and address changes keep U5's handover.
2. **Approvers:** come from `APPROVERS_JSON` (username, BCrypt `passwordHash`, tenants).
   - The app refuses to start on a plaintext or missing hash, and an error never echoes the hash.
   - `scripts/bcrypt-hash.sh` / `.ps1` make a hash with Spring Security's encoder (no new dependency).
3. **The photo:** evidence stays `PHOTO_MISSING`; the approver checks out of band.
4. **Not delivered:** `PLACED`/`PACKED`/`SHIPPED` get no refund and a "not delivered yet" reply. `CANCELLED` goes to a person.
5. **Partial amounts:** code finds amounts in the message (taka/tk/৳/BDT, Bangla digits). One that differs from `total_bdt` goes to a person; the model schema is unchanged.
6. **Conditions code cannot check** (aurora unworn/tags, bytekart sealed box): evidence `CONDITION_UNVERIFIED`, which always needs a person.
7. **Retry budget:** 6 attempts, backoff 2 s × 2 with jitter, at most 60 s. Then `FAILED`, a `PAYMENT_FAILED` handover and a `REFUND_DELAYED` message.
8. **Lease:** a `SENDING` row has a 45 s lease. Only expired leases are taken over.
   - **As built:** the outbox worker's claim also takes expired `SENDING` rows, and reconciles first (`refund.reconciled`). `RecoveryRunner` does the same on start and every 30 s (`refund.recovered`). Whichever claims first wins; both reconcile before any resend.
9. **Stuck events:** `EventRecoverySweeper` re-runs `PROCESSING` events whose lease expired, through the U3 takeover path (`event.recovered`).
10. **Telling the customer later:** `outbound_message` rows only, listed by `GET /admin/outbound?tenant=`.
11. **Security:** a second `SecurityFilterChain` (`@Order(1)`) for `/approvals/**` and `/api/approvals/**`: HTTP Basic, role `APPROVER`, CSRF on the page and off for the API. The existing chain is unchanged.
12. **Kill script:** runs against the compose stack (`docker compose kill -s KILL app`), on 5 different delivered aurora orders; orders are never reset.
    - **As built:** the `.ps1` runs the `.sh` through Git Bash (one implementation), so it has no local-JVM mode.
    - Orders that already have a refund are skipped instead of stopping the script, so it can be rerun.
13. **Resilience4j:** circuit breaker `payments`. Retries are scheduled in the database (`next_attempt_at`, backoff from `IntervalFunction`), with no in-memory `Retry`.
14. **Mock restarts:** the kill script pauses the mock (`docker compose pause`) and never restarts it. `SUCCEEDED` is final.

## Domain words to keep

- **Tables:**
  - `refund`: `id`, `tenant`, `order_id`, `amount_bdt`, `reason`, `evidence`, `forced_reason`, `state`, `idempotency_key`, `requested_event_id`, `policy_version`, `decided_by`, `decided_at`, `decision_reason`, `provider_refund_id`, `attempts`, `next_attempt_at`, `lease_token`, `lease_until`, `last_error`, `created_at`, `updated_at`, `version`.
    - Unique `(tenant, order_id)` and unique `idempotency_key` = `refund:<tenant>:<order_id>`.
    - Checks: `SUCCEEDED` ⇔ a provider refund id is set; never both a forced reason and the auto-approver.
    - Indexes `refund_outbox_idx`, `refund_approvals_idx`.
  - `outbound_message`: `id`, `tenant`, `to_e164`, `text`, `language`, `cause`, `refund_id`, `created_at`; unique `(refund_id, cause)`.
  - `handover.reason` gains `PAYMENT_FAILED`.
- **Packages and classes:**
  - `refunds`: `Refund`, `RefundState`, `Evidence`, `ForcedReason`, `RefundVerdict`, `Eligibility`, `InitialDecision`, `RefundEligibility`, `RefundApprovalRule` (`AUTO_APPROVER = rule:refund-auto-limit`), `PartialAmount`, `RefundRepository`, `RefundRequestAction`, `RefundNotifications`, `RecoveryRunner`, `RefundsProperties`, `RecoveryProperties`.
  - `payments`: `PaymentsClient`, `SendResult` (`Paid`, `Retry`, `Fatal`), `ProviderRefund`, `ReconcileException`, `RefundOutboxWorker`, `RefundSettlement`, `PaymentsProperties`, `OutboxProperties`.
  - `approvals`: `ApprovalService`, `ApprovalController`, `ApprovalPageController`, `ApprovalItem`, `DecisionRequest`, `DecisionResponse`.
  - `core.security`: `Approver`, `ApproverDirectory`, `ApproverConfig`.
  - `core.config.SchedulingConfig`; `core.errors.ForbiddenException`.
  - `inbox`: `OutboundMessage`, `OutboundMessageRepository`, `OutboundAdminController`, `EventRecoverySweeper`, `InboxService.recover`.
- **Enums:**
  - `RefundState`: `PENDING_APPROVAL`, `APPROVED`, `REJECTED`, `SENDING`, `SUCCEEDED`, `FAILED`.
  - `Evidence`: `NONE`, `PHOTO_MISSING`, `CONDITION_UNVERIFIED`.
  - `ForcedReason`: `OVER_LIMIT`, `EVIDENCE`, `MODEL_DOWN`, `LOW_CONFIDENCE`; precedence `MODEL_DOWN` → `LOW_CONFIDENCE` → `EVIDENCE` → `OVER_LIMIT`.
  - `RefundVerdict`: `ELIGIBLE`, `REFUSED`, `NOT_COVERED`, `WINDOW_UNPROVEN`, `NOT_DELIVERED`, `CANCELLED_ORDER`, `UNDECIDED_ORDER`, `PARTIAL_AMOUNT`.
  - `HandoverReason` gains `PAYMENT_FAILED`.
  - `ReplyKind` gains `REFUND_PENDING`, `REFUND_APPROVED`, `REFUND_REFUSED`, `REFUND_NOT_DELIVERED`, `REFUND_STATUS`; all template-only, with no amounts.
  - Outbound causes: `REFUND_PAID`, `REFUND_REJECTED`, `REFUND_DELAYED`.
- **Audit actions:**
  - customer turn and decisions: `action.refund_request` (subject `ORDER`); `refund.requested`, `refund.approved` (`RULE` or `HUMAN`), `refund.rejected`;
  - payment: `refund.sending`, `payment.attempt` (status, detail, outcome, latency), `refund.succeeded`, `refund.reconciled`, `refund.failed`;
  - recovery: `refund.recovered`, `event.recovered`.
  - Actors: `rule:refund-request`, `rule:refund-auto-limit`, `system:payments-outbox`, `system:recovery`, the approver's username.
- **Endpoints:**
  - `GET /api/approvals?tenant=` and `POST /api/approvals/{refundId}/decision` with `{decision: APPROVE|REJECT, reason}` (reason required to reject);
  - the page: `GET /approvals` and `POST /approvals/{refundId}/decision` (form, CSRF);
  - `GET /admin/outbound?tenant=`.
- **Config:**
  - `orderdesk.refunds.auto-approve-max-bdt` (2000);
  - `orderdesk.payments.connect-timeout` (2s) and `read-timeout` (20s);
  - `orderdesk.outbox.*`: `enabled` (`OUTBOX_ENABLED`), `poll-interval` 1s, `batch-size` 10, `concurrency` 4, `lease` 45s, `max-attempts` 6, `backoff-initial` 2s, `backoff-multiplier` 2.0, `backoff-max` 60s;
  - `orderdesk.recovery.*`: `enabled` (`RECOVERY_ENABLED`), `sweep-interval` 30s, `batch-size` 20;
  - `orderdesk.approvers` (`APPROVERS_JSON`, default `[]`);
  - `resilience4j.circuitbreaker.instances.payments`.
- **Invariants:**
  - U6-I1: one refund per (tenant, order_id), one provider refund per key.
  - U6-I2: `SENDING` committed before any call.
  - U6-I3: a reconcile before every retry.
  - U6-I4: over the limit, missing evidence or a fallback understanding means a person decides.
  - U6-I5: a decision only from `PENDING_APPROVAL`.
  - U6-I6: every state change audited.
  - U6-I7: an unprovable window goes to a person.

## Tests

```sh
JAVA_HOME="/c/Program Files/Java/jdk-21" ./mvnw -B test -Dtest='F15*,F16*,F17*,F18*'
JAVA_HOME="/c/Program Files/Java/jdk-21" ./mvnw -B test
scripts/kill-mid-refund.sh 5      # against the compose stack (see the script header)
```

- Test support: `support/MoneyTestSupport`, `StubbedPaymentsTest` (WireMock `/pay`, 1 s read timeout), `RealPaymentsTest` (the real mock container); `src/test/resources/config/application.yml` switches the worker and the recovery off by default.
- Paths: `refunds/F15*`, `refunds/F18RecoveryRunnerIT`, `approvals/F16*`, `core/security/F16ApproverDirectoryTest`, `payments/F17*`, `inbox/F18EventRecoveryIT`, `handover/F14HandoverCloseRaceTest`.

## Files changed

- **New:**
  - the `refunds/`, `payments/` and `approvals/` packages;
  - `core/security/Approver`, `ApproverDirectory`, `ApproverConfig`; `core/config/SchedulingConfig`; `core/errors/ForbiddenException`;
  - `inbox/OutboundMessage`, `OutboundMessageRepository`, `OutboundAdminController`, `EventRecoverySweeper`;
  - `templates/approvals.html`;
  - `scripts/kill-mid-refund.sh` / `.ps1`, `scripts/bcrypt-hash.sh` / `.ps1`, `scripts/BcryptHash.java`.
- **Changed:**
  - `actions/ActionService`, `agent/ReplyKind`, `ReplyTemplates`, `ReplyComposer`, `AgentHandler`;
  - `handover/HandoverReason`, `HandoverService`;
  - `inbox/InboxRepository`, `InboxService`, `ConversationService`;
  - `core/security/SecurityConfig`, `core/errors/ApiExceptionHandler`;
  - `replies/templates.json`, `application.yml`, `.env.example`, `docker-compose.yml`.
- **Tests changed:** `F10WebhookAgentIT`, `F10WebhookFallbackIT`, `F05WebhookIntakeIT` (bolt-test); `F14ActionRepliesTest`, `F10ReplyComposerIT`, `F14AgentHandlerRoutingTest` (implement and review).
- **Migration:** `V9__money.sql`.

## Code review (2026-12-27)

4 findings, all real, all in U5 code that U6 had not changed. The user chose to fix all 4 in U6.

| # | Finding | What was done |
|---|---|---|
| 1 | `HandoverService.openOrNote` threw when a person closed the open handover between the conflicting insert and the note (also on U6's `PAYMENT_FAILED` path) | fixed: the insert is retried, up to 3 attempts; `F14HandoverCloseRaceTest` |
| 2 | The failure-path template (`ReplyComposer.templateReply`) repeated the customer's address without the guard check | fixed: the customer's words are always left out there; `F10ReplyComposerIT` |
| 3 | The last fallback said "nothing was done" in English after a committed change | fixed: `ReplyComposer.decidedFallback(language)`; `F10ReplyComposerIT` |
| 4 | "I want a human" plus another number or an unknown order got a refusal and no handover (invariant 7) | fixed: the HANDOVER intent skips those refusals (injection is still refused); `F14AgentHandlerRoutingTest` |

## Where an AI tool was wrong (for `docs/ai-usage.md` and the README)

1. **Amounts in reply templates:** "BDT {amount}" in refund reply kinds, which `ReplyGuard` refuses. Amounts appear only in the code-written outbound messages.
2. **Missing sample facts** for the new reply kinds (`{statusText}` would stay unfilled).
3. **Check order:** a racing duplicate refund request was answered `SUPERSEDED`, because the late-message check ran before the existing-refund check.
4. **`on conflict (tenant, order_id)` only:** a race on `idempotency_key` still threw `DuplicateKeyException`.
5. **Test data collisions in the shared test database** (bolt-test):
   - a greenleaf count that included other classes' refunds;
   - a customer with a failed refund elsewhere;
   - a synthetic id that fails the intent schema;
   - a `like 'T17-%'` filter that matched 101 rows.
6. **SQL `group by 1` on an aggregate**, and a Node `String.replace` with `$'` in the replacement text that mangled a test file.
7. **No HTTP version pinned:** one IOException against Python's `http.server`; the client is now pinned to HTTP/1.1.
8. **The kill script assumed only `RecoveryRunner` settles a killed refund;** the worker's reconcile-first retry does too.
9. **The script name in `tests.md`** (`kill-test`) did not match the plan (`kill-mid-refund`).
10. **Bugs from earlier units:** the review found 4 bugs in Claude-written U4/U5 code that had passed that unit's review. The reviewer itself gave two line numbers that do not exist.

## Still open

- **Real model:** the runtime check ran without model keys, so every refund was forced to a person (`MODEL_DOWN`). Auto-approval by rule is proven in `F15AutoApproveIT` with WireMock; the real-model run needs the user's `ANTHROPIC_API_KEY`.
- **No send channel:** outbound messages are stored and listed, not delivered.
- **Approver passwords:** each approver has one shared HTTP Basic password, and there is no lockout after failed logins.
- **No photo upload:** `PHOTO_MISSING` is checked out of band by the approver.
- **Kill runs:** 4 runs are on record (one database); `kill-mid-refund.sh 5` on a fresh database runs all five.
- **Left for the user to decide or clean up:**
  - the `orderdesk-u6check` compose project's stopped containers and its `orderdesk-u6check_pgdata` volume, from the runtime check;
  - `reports/cleaning-report.md` has a metadata-only diff from that run.
- **Later units:**
  - `GUARD_FAILED` handovers and the F19 fault design: U7.
  - A DB role for the append-only tables, and the app image build time: U8 (carried forward).
