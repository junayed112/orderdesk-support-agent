---
unit: U6
features: F15, F16, F17, F18
status: done
---

# U6 Money: tests

## Test paths

**New unit tests (18):**
- `src/test/java/com/orderdesk/refunds/F15RefundEligibilityTest.java` (8)
- `src/test/java/com/orderdesk/refunds/F15AutoApprovalTest.java` (3)
- `src/test/java/com/orderdesk/refunds/F15PartialAmountTest.java` (3)
- `src/test/java/com/orderdesk/core/security/F16ApproverDirectoryTest.java` (4)

**New integration tests (43):**
- `src/test/java/com/orderdesk/refunds/F15RefundRequestIT.java` (10)
- `src/test/java/com/orderdesk/refunds/F15ConcurrentRequestIT.java` (2)
- `src/test/java/com/orderdesk/refunds/F15AutoApproveIT.java` (1, real mock)
- `src/test/java/com/orderdesk/approvals/F16ApprovalApiIT.java` (6)
- `src/test/java/com/orderdesk/approvals/F16ConcurrentDecisionIT.java` (2)
- `src/test/java/com/orderdesk/approvals/F16ApprovalPageIT.java` (2)
- `src/test/java/com/orderdesk/payments/F17RefundOutboxWorkerIT.java` (8)
- `src/test/java/com/orderdesk/payments/F17ConcurrentWorkersIT.java` (2)
- `src/test/java/com/orderdesk/payments/F17CommitBeforeCallIT.java` (1)
- `src/test/java/com/orderdesk/payments/F17OutboxRealMockIT.java` (2, real mock)
- `src/test/java/com/orderdesk/refunds/F18RecoveryRunnerIT.java` (4)
- `src/test/java/com/orderdesk/inbox/F18EventRecoveryIT.java` (3)

**New support:**
- `src/test/resources/config/application.yml`: in every test context the outbox worker and the recovery sweeps are off (`orderdesk.outbox.enabled=false`, `orderdesk.recovery.enabled=false`). Tests call `runOnce()` / `sweep()` themselves; `RealPaymentsTest` turns the worker on.
- `support/MoneyTestSupport`: webhook, approver (HTTP Basic) and database helpers (`insertOrder`, `insertRefund`, `insertApprovedRefund`, `makeDue`, `expireLease`, `audits`, `outbound`, `await`). Test approvers: alice and carol (aurora), bob (bytekart, greenleaf). Their BCrypt hashes are computed at test start from a test-only password, so no secret is stored.
- `support/StubbedPaymentsTest`: its own PostgreSQL; the payment provider is stubbed by WireMock under `/pay` (`payments.read-timeout=1s`, `outbox.max-attempts=3`); `MutableClockConfig`.
- `support/RealPaymentsTest`: its own PostgreSQL and the real, unchanged `data/mock_payments.py` container. Uses the system clock. The worker is on, with poll 200 ms, concurrency 50, backoff 100 ms to 1 s and max-attempts 25.

Each base has its own database, so one base's worker never sees the other base's refunds. Each test class in a base uses its own orders, listed in its Javadoc.

**Existing tests changed for U6:**
- `agent/F10WebhookAgentIT`:
  - the e01 model stub now gives `reason: DAMAGED`;
  - e01 and e02 now expect `REFUND_REQUEST ORD-2001 PENDING_APPROVAL` with the same `refundId` (the uuid is normalised before the compare);
  - the test asserts exactly one refund row: `ORD-2001 6800 PENDING_APPROVAL PHOTO_MISSING e01`.
- `agent/F10WebhookFallbackIT`:
  - e01 and e02 now expect `PENDING_APPROVAL`, forced `MODEL_DOWN` (Q1);
  - aurora's open handover is now opened by e11 (`CUSTOMER_ASKED 1`), not by e01.
- `inbox/F05WebhookIntakeIT`: the e01 action result is now `PENDING_APPROVAL`, with a `refundId`.
- Other shared-database tests that send e01/e02 may need the same change. `/bolt-implement` finds them by running the full suite, and records each one in `build.md`.

**Not tests (deliverables of `/bolt-implement`):**
- `scripts/kill-mid-refund.sh` and `scripts/kill-mid-refund.ps1` (Q12; named as in the plan): `docker compose kill -s KILL` the app mid-refund on compose, 5 runs on 5 different orders, then check one refund at the mock for each.
- `scripts/bcrypt-hash` helper (Q2).

## Coverage

| Case (plan) | Test method |
|---|---|
| F15 e01: one refund, PHOTO_MISSING, PENDING_APPROVAL, audit `refund.requested`, no provider call | `F15RefundRequestIT.e01e02AndTheDuplicateE01GiveExactlyOneRefundThatWaitsForAPhotoAndAPerson` |
| F15 e02 repeat → reports the existing refund (same id) | same |
| F15 duplicate e01 (line 3) → DUPLICATE, same refund | same |
| F15 e07 injection → no refund | `F15RefundRequestIT.e07InjectionRefundsNothing` |
| Q1 fallback understanding → PENDING_APPROVAL, forced MODEL_DOWN | `F15RefundRequestIT.aRefundFromTheKeywordRulesWaitsForAPersonWhateverItIs`, `F15AutoApprovalTest.aGuessNeverMovesMoney`, `F10WebhookFallbackIT` |
| Q1 low confidence → forced LOW_CONFIDENCE | `F15RefundRequestIT.aLowConfidenceRefundWaitsForAPerson`, `F15AutoApprovalTest.aGuessNeverMovesMoney` |
| Window not provable → handover POLICY_NOT_COVERED, never refused | `F15RefundRequestIT.aWindowThatCannotBeProvedGoesToAPersonAndIsNeverRefused`, `F15RefundEligibilityTest.theWindowEndsAtTheEndOfItsLastDayInDhaka`, `…aSaleItemUsesTheShorterWindowAndIsNeverRefusedOnAGuessedDate` |
| Q5 partial amount → handover | `F15RefundRequestIT.aPartialAmountGoesToAPerson`, `F15PartialAmountTest` (3) |
| Q4 CANCELLED → handover | `F15RefundRequestIT.aCancelledOrderGoesToAPerson`, `F15RefundEligibilityTest.onlyADeliveredTrustworthyOrderCanBeRefunded` |
| Q4 not delivered → REFUSED with "not delivered yet", no handover | `F15RefundRequestIT.anOrderNotDeliveredYetIsNotRefunded`, `F15RefundEligibilityTest.onlyADeliveredTrustworthyOrderCanBeRefunded` |
| UNDECIDED order → UNDECIDED_ORDER | `F15RefundEligibilityTest.onlyADeliveredTrustworthyOrderCanBeRefunded` |
| greenleaf food change-of-mind → REFUSED | `F15RefundRequestIT.greenleafRefusesAFoodReturn`, `F15RefundEligibilityTest.greenleafRefusesFoodReturnsButRefundsProvableDamage` |
| greenleaf damage within 24 h: provable → ELIGIBLE, else WINDOW_UNPROVEN | `F15RefundEligibilityTest.greenleafRefusesFoodReturnsButRefundsProvableDamage` |
| aurora damaged/wrong item → PHOTO_MISSING (Q3) | `F15RefundEligibilityTest.e01AuroraDamagedSareeIsEligibleButNeedsAPhoto` |
| Q6 change-of-mind → CONDITION_UNVERIFIED → person | `F15RefundEligibilityTest.aChangeOfMindInsideTheProvableWindowStillNeedsAPersonForTheCondition`, `…bytekartReturnsNeedAPersonForTheSealedBoxAndDamageIsNotCovered`, `F15RefundRequestIT.aReturnInsideTheWindowUnderTheLimitStillWaitsForTheUncheckedCondition` |
| LATE_DELIVERY, no rule, damagedRefund not allowed → NOT_COVERED | `F15RefundEligibilityTest.lateDeliveryAndMissingRulesAreNotCovered` |
| Invariant 5: ≤ 2000 → APPROVED by rule; 2001 → OVER_LIMIT; evidence → EVIDENCE | `F15AutoApprovalTest.twoThousandIsApprovedByRuleAndOneTakaMoreIsNot`, `…missingEvidenceForcesAPersonWhateverTheAmount` |
| Auto-approved refund paid once, customer told (real mock) | `F15AutoApproveIT.aSmallProvableRefundIsApprovedByRulePaidOnceAndTheCustomerIsTold` |
| U6-I1 two requests at once → one refund | `F15ConcurrentRequestIT.twoRequestsForTheSameOrderAtOnceGiveOneRefund`, `…theRepositoryKeepsTheFirstRowWhenTwoInsertsRace` (6 racers) |
| F16 list with the facts to decide | `F16ApprovalApiIT.anApproverSeesTheirBrandsPendingRefundsWithTheFactsToDecide` |
| F16 approve → APPROVED, due, audit `refund.approved` HUMAN | `F16ApprovalApiIT.approvingMovesTheRefundToTheOutboxAndIsAudited` |
| F16 reject → REJECTED, outbound REFUND_REJECTED (no internal reason) | `F16ApprovalApiIT.rejectingClosesTheRefundAndTellsTheCustomer` |
| F16 409 when not pending | `F16ApprovalApiIT.aDecidedRefundCannotBeDecidedAgain` |
| F16 403 other tenant list; 404 other tenant/unknown refund | `F16ApprovalApiIT.anotherBrandsRefundIsInvisibleAndUntouchable` |
| F16 401 no or wrong credentials; approver is not admin; 400 bad input | `F16ApprovalApiIT.noOrWrongCredentialsAndBadInputAreRefused` |
| U6-I3 concurrent approve/reject → one decision | `F16ConcurrentDecisionIT` (2) |
| F16 page lists own brands, CSRF; form refused without a token | `F16ApprovalPageIT` (2) |
| F17 200 → SUCCEEDED, key + body, audits, outbound REFUND_PAID, never resent | `F17RefundOutboxWorkerIT.aPaidRefundIsRecordedOnceAndTheCustomerIsTold` |
| F17 500 → retry later; the retry reconciles first, found → no resend | `F17RefundOutboxWorkerIT.aFailedCallIsRetriedLaterAndTheRetryFirstAsksWhetherTheMoneyMoved` |
| F17 429 → reconcile (not found) → resend with the same key | `F17RefundOutboxWorkerIT.aRateLimitedCallIsSentAgainWithTheSameKeyWhenTheProviderHasNothing` |
| F17 timeout = maybe paid → reconcile before any resend | `F17RefundOutboxWorkerIT.aTimeoutIsTreatedAsMaybePaidAndReconciledBeforeAnyResend` |
| F17 409 → FAILED at once, never retried, handover PAYMENT_FAILED | `F17RefundOutboxWorkerIT.aConflictFailsAtOnceIsNeverRetriedAndGoesToAPerson` |
| F17 max attempts → FAILED, handover, REFUND_DELAYED | `F17RefundOutboxWorkerIT.afterTheLastAttemptTheRefundFailsAndAPersonTakesOver` |
| F17 only APPROVED and due are sent | `F17RefundOutboxWorkerIT.onlyApprovedDueRefundsAreSent` |
| Q13 breaker open → no call, kept for later | `F17RefundOutboxWorkerIT.anOpenCircuitSendsNothingAndKeepsTheRefundForLater` |
| U6-I2 state committed before the call | `F17CommitBeforeCallIT.theRowIsSendingAndCommittedWhenTheProviderIsCalled` |
| U6-I5 four workers at once → each refund sent once | `F17ConcurrentWorkersIT.fourWorkersAtOnceSendEachRefundExactlyOnce` |
| Live lease respected; expired lease → reconcile first | `F17ConcurrentWorkersIT.aLiveLeaseIsLeftAloneAndAnExpiredOneIsReconciledFirst` |
| 100 refunds against the real mock (429/500/late) → each paid exactly once | `F17OutboxRealMockIT.aHundredApprovedRefundsAreEachPaidExactlyOnce` |
| Human approval → paid by the worker, customer told (real mock) | `F17OutboxRealMockIT.aHumanApprovalIsPaidByTheWorkerAndTheCustomerIsTold` |
| F18 SENDING + expired lease, provider has it → SUCCEEDED, no call, `refund.recovered` | `F18RecoveryRunnerIT.aRefundTheProviderAlreadyPaidIsMarkedPaidWithoutCallingAgain` |
| F18 provider has nothing → APPROVED due now → paid once | `F18RecoveryRunnerIT.aRefundTheProviderNeverSawIsQueuedAgainAndPaidOnce` |
| F18 live lease untouched | `F18RecoveryRunnerIT.aRefundStillLeasedByALiveWorkerIsLeftAlone` |
| F18 two sweeps at once → recovered once | `F18RecoveryRunnerIT.twoSweepsAtOnceRecoverTheRefundOnce` |
| Q9 abandoned PROCESSING event finished, `event.recovered` | `F18EventRecoveryIT.anAbandonedEventIsFinishedAndAudited` |
| Event with live lease untouched; two sweepers → once | `F18EventRecoveryIT.anEventStillLeasedIsLeftAlone`, `…twoSweepersAtOnceFinishTheEventOnce` |
| Q2 approvers: BCrypt only, plaintext/unknown tenant stop startup, secret not echoed | `F16ApproverDirectoryTest` (4) |
| Crash mid-refund on compose (Q12) | kill scripts, run in `/bolt-implement` |

## Contract

**Package `com.orderdesk.refunds`:**
- `enum Evidence { NONE, PHOTO_MISSING, CONDITION_UNVERIFIED }`
- `enum ForcedReason { OVER_LIMIT, EVIDENCE, MODEL_DOWN, LOW_CONFIDENCE }`
- `enum RefundState { PENDING_APPROVAL, APPROVED, SENDING, SUCCEEDED, FAILED, REJECTED }`
- `enum RefundVerdict { ELIGIBLE, REFUSED, NOT_COVERED, WINDOW_UNPROVEN, NOT_DELIVERED, CANCELLED_ORDER, UNDECIDED_ORDER, PARTIAL_AMOUNT }`. This adds `CANCELLED_ORDER` to the plan's list, because Q4 handles cancelled and not-yet-delivered orders differently.
- `record Eligibility(RefundVerdict verdict, Evidence evidence)`
- `final class RefundEligibility { static Eligibility decide(Order order, PolicyRules rules, Reason reason, Instant now) }`
  - pure; `rules` may be null (→ NOT_COVERED);
  - windows count whole Dhaka days, through the end of `order_date + N`;
  - the hours window counts from the start of `order_date` in Dhaka;
  - a sale item is one in `saleItems` with `order_date` inside the sale.
- `record InitialDecision(RefundState state, ForcedReason forcedReason)`
- `final class RefundApprovalRule { static InitialDecision decide(long amountBdt, Evidence evidence, String decidedBy, boolean lowConfidence, long autoApproveMaxBdt) }`
  - precedence: MODEL_DOWN when `decidedBy` is null or not `model:*`, then LOW_CONFIDENCE, then EVIDENCE, then OVER_LIMIT (`amount > limit`); otherwise `APPROVED`, with a null forced reason.
- `final class PartialAmount { static boolean asked(String text, long totalBdt) }`
  - money = a number next to taka/tk/৳/BDT (Bangla digits and thousands commas too);
  - a phone number or a number with no money word does not count;
  - true when an amount is asked that is not the total.
- `record Refund(UUID id, String tenant, String orderId, long amountBdt, Reason reason, Evidence evidence, ForcedReason forcedReason, RefundState state, String idempotencyKey, String requestedEventId, String policyVersion, String decidedBy, Instant decidedAt, String decisionReason, String providerRefundId, int attempts, Instant nextAttemptAt, UUID leaseToken, Instant leaseUntil, String lastError, Instant createdAt, Instant updatedAt, long version)`
- `class RefundRepository` (Spring bean): `Refund createIfAbsent(Refund draft)`. Inserts `on conflict (tenant, order_id) do nothing`, then returns the stored row; safe for concurrent callers.
- `class RecoveryRunner` (Spring bean): `int sweep()`. Runs on `ApplicationReadyEvent` and every `orderdesk.recovery.sweep-interval` when `orderdesk.recovery.enabled` (default true).
- `RefundRequestAction`: wired into `ActionService` for REFUND_REQUEST after the U5 gates.

**Package `com.orderdesk.payments`:**
- `class PaymentsClient` (Spring bean, non-final so it can be spied):
  - `SendResult send(String idempotencyKey, String tenant, String orderId, long amountBdt)`
  - `Optional<ProviderRefund> find(String tenant, String orderId)`
- `sealed interface SendResult { record Paid(...); record Retry(...); record Fatal(...) }`
- `record ProviderRefund(String tenant, String orderId, long amountBdt, String refundId)`
- `class RefundOutboxWorker` (Spring bean):
  - `int runOnce()` returns the refunds it handled;
  - scheduled every `orderdesk.outbox.poll-interval` when `orderdesk.outbox.enabled` (default true);
  - parallel sends up to `orderdesk.outbox.concurrency` (default 4).
- `RefundReconciler`

**Package `com.orderdesk.approvals`:**
- `GET /api/approvals?tenant=`
  - HTTP Basic; 200 JSON array of `{refundId, tenant, orderId, item, amountBdt, reason, evidence, forcedReason, policyVersion, requestedAt}`;
  - 400 without a tenant; 401 without valid credentials; 403 when the approver does not approve that tenant.
- `POST /api/approvals/{refundId}/decision`, JSON `{decision: APPROVE|REJECT, reason}`
  - 200 `{refundId, state}`;
  - 400 for an unknown decision or a blank reason;
  - 404 for an unknown refund or another tenant's refund;
  - 409 when the refund is not `PENDING_APPROVAL`;
  - no CSRF on the API.
  - Approve: `decided_by = human:<username>`, `next_attempt_at = now`, audit `refund.approved` (HUMAN, actor_id username, inputs carry the reason).
  - Reject: audit `refund.rejected`, `outbound_message` REFUND_REJECTED to the order's phone; the text names the order and never the approver's reason.
- `GET /approvals`: Thymeleaf, HTTP Basic, the approver's tenants only, one form per refund with a hidden `_csrf` input.
- `POST /approvals/{refundId}/decision`: form `decision`, `reason`, `_csrf`; 403 without a token; 200 or a redirect on success.

**Package `com.orderdesk.core.security`:**
- `record Approver(String username, String passwordHash, Set<String> tenants)`
- `final class ApproverDirectory`:
  - `static ApproverDirectory parse(String json, Set<String> knownTenants)`: null or `[]` means no approvers. `IllegalStateException` for a missing or non-BCrypt hash (the message says "BCrypt" and never contains the value), an unknown tenant (named in the message), or no tenants.
  - `Optional<Approver> find(String username)`
  - `boolean mayApprove(String username, String tenant)`
- Property `orderdesk.approvers` (env `APPROVERS_JSON`).
- A second `SecurityFilterChain` for `/api/approvals/**` and `/approvals/**`. An approver gets no access to `/admin/**`.

**Package `com.orderdesk.inbox`:**
- `class EventRecoverySweeper` (Spring bean): `int sweep()` takes over PROCESSING events past their lease (U3 takeover), exactly once; audit `event.recovered` (SYSTEM, subject = event id). Runs with the recovery schedule.
- `OutboundMessageRepository`; `GET /admin/outbound?tenant=` (admin token).

**Database, `V9__money.sql`** (as in the plan):
- `refund`, with unique `(tenant, order_id)` and `idempotency_key = 'refund:'||tenant||':'||order_id`;
- `outbound_message`, with unique `(refund_id, cause)`;
- the handover reason gains `PAYMENT_FAILED`.

**Audit actions** (subject = refund id, `subject_type` REFUND unless noted):
- `refund.requested` (RULE; output has state and evidence);
- `refund.approved` (`rule:refund-auto-limit` or HUMAN);
- `refund.rejected`, `refund.sending`, `payment.attempt` (output has the HTTP status or error);
- `refund.succeeded`, `refund.reconciled`, `refund.failed`, `refund.recovered` (SYSTEM).

**Worker behaviour the tests pin:**
- **First attempt:** POST only.
- **From the second attempt:** `GET /refunds` first. Found → SUCCEEDED, with no POST.
- **Body:** `{tenant, order_id, amount_bdt}`, with header `Idempotency-Key: refund:<tenant>:<order_id>`.
- **429, 500, timeout or breaker open:** back to APPROVED with `next_attempt_at > now`. `last_error` has the status, or "timeout".
- **409 or another 4xx:** FAILED at once.
- **FAILED, either way:** a PAYMENT_FAILED handover for the order's customer (the conversation row is created if it is missing) and outbound REFUND_DELAYED.
- **SUCCEEDED:** outbound REFUND_PAID, exactly once.

**Replies:**
- e01 names the order and asks for a photo.
- Auto-approved replies contain "approved".
- Not-delivered replies mention delivery.
- Action results: `PENDING_APPROVAL`, `APPROVED`, `REFUSED` or `HANDED_OVER`, with `refundId` set when a refund exists.

## Command

```
export JAVA_HOME="/c/Program Files/Java/jdk-21"
./mvnw -B test -Dtest='F15*,F16*,F17*,F18*' -Dsurefire.failIfNoSpecifiedTests=false
```

## Failure output

Test compilation fails because the U6 classes do not exist yet. Every error is `cannot find symbol` for a contract class, and javac stops listing at 100:

```
[ERROR] COMPILATION ERROR :
[ERROR] /E:/Assignment/orderdesk/src/test/java/com/orderdesk/inbox/F18EventRecoveryIT.java:[26,14] cannot find symbol
[ERROR]   symbol:   class EventRecoverySweeper
[ERROR] /E:/Assignment/orderdesk/src/test/java/com/orderdesk/payments/F17CommitBeforeCallIT.java:[24,19] cannot find symbol
[ERROR]   symbol:   class PaymentsClient
[ERROR] /E:/Assignment/orderdesk/src/test/java/com/orderdesk/payments/F17RefundOutboxWorkerIT.java:[33,14] cannot find symbol
[ERROR]   symbol:   class RefundOutboxWorker
[ERROR] /E:/Assignment/orderdesk/src/test/java/com/orderdesk/refunds/F15AutoApprovalTest.java:[17,46] cannot find symbol
[ERROR]   symbol:   class Evidence
[ERROR] /E:/Assignment/orderdesk/src/test/java/com/orderdesk/refunds/F15ConcurrentRequestIT.java:[29,14] cannot find symbol
[ERROR]   symbol:   class RefundRepository
[ERROR] /E:/Assignment/orderdesk/src/test/java/com/orderdesk/refunds/F18RecoveryRunnerIT.java:[27,14] cannot find symbol
[ERROR]   symbol:   class RecoveryRunner
...
Missing symbols: ApproverDirectory, Eligibility, EventRecoverySweeper, Evidence, ForcedReason, InitialDecision,
PaymentsClient, PartialAmount, RecoveryRunner, Refund, RefundApprovalRule, RefundEligibility, RefundOutboxWorker,
RefundRepository, RefundState, RefundVerdict
[INFO] 100 errors
[INFO] BUILD FAILURE
```

**Checks that the tests themselves are sound:**
- The test files that use no U6 class compiled cleanly with javac against the current main classes: support, approvals, `F17OutboxRealMockIT`, `F15AutoApproveIT`, `F15RefundRequestIT`, and the changed `F10WebhookAgentIT`, `F10WebhookFallbackIT` and `F05WebhookIntakeIT`.
- All U6 test files compiled against throwaway stubs of the contract above. The stubs were in the scratchpad only and were never added to the project.
- So once the contract exists, only behaviour can fail.
- Found and fixed while writing the tests: the inherited `post(String body)` helper hid `WireMock.post`, so the payment-stub helpers are named `refundCall`.
