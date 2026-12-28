# Code review: `data/pr/refund.py` ("Add refund endpoint. Tested locally, please approve.")

**Reviewer's summary for the author:** thank you for getting this up quickly. The shape is right: look up the order, check the limit, call the provider, update the order. The problem is that refunds move money, and most of what can go wrong with money is not visible in a local test. Below, in order of severity, is every problem I found, with the comment I would leave on each line. Several of them are the exact causes of the 18 December double refunds (12 orders, BDT 16,510, see `docs/postmortem.md`). This is not a criticism of you. It is the reason we have the rules in `CLAUDE.md` ("Safety invariants"), and it is worth reading them together.

**Verdict: request changes.** Seven blockers. Happy to pair on the rewrite.

---

## Blockers (cannot merge: lose money, leak data or leak a secret)

### B1. Line 21–24: the order is marked refunded even when the payment failed
If all 3 attempts fail (timeouts, 500s, an exception), the loop simply ends, line 21 sets `status = 'refunded'`, and line 24 returns `{"status": "ok"}`. The customer is told they were refunded and never gets the money, and nothing will ever retry.
> **Comment:** "After the loop we can't tell whether the payment succeeded. If all three attempts fail, we still write `refunded` and return ok, so the customer is never paid and no one finds out. Could we keep the result of the last attempt and only mark the refund paid on a confirmed 200 (or a reconcile that finds it), otherwise record it as failed and hand it to a person?"

### B2. Lines 12–18: retries without an idempotency key or a timeout will refund twice
A request that times out on our side may still complete at the provider. The provider answers slow requests after about 8 s and completes them (`data/incident/report.txt`). Retrying the same POST without an `Idempotency-Key` creates a second refund. That is exactly how ORD-3004, 3013, 3022, 3031, 3040, 3049 and 3058 were paid twice (BDT 8,860). There is also no `timeout=`, so `requests` can wait forever and block the worker.
> **Comment:** "This retry loop is the same pattern behind the 18 Dec incident: 7 orders were paid twice because a timed-out request had actually succeeded. Could we (1) send `Idempotency-Key: refund:<tenant>:<order_id>`, the same on every attempt, (2) set an explicit `timeout=` above the provider's slow answer, and (3) before any retry, ask the provider (`GET /refunds?tenant=&order_id=`) whether it already paid?"

### B3. Lines 8 and 21: no tenant in the query, so the wrong brand's order can be refunded
`order_id` is not unique across brands: `ORD-2001` exists in both aurora and bytekart (eval case e06). `WHERE order_id = ...` can read and update another brand's order. The `tenant` argument is accepted but never used, apart from the `print` on line 23.
> **Comment:** "Order ids repeat between brands (aurora and bytekart both have ORD-2001), so this can refund or update another brand's order. Our rule is that an order is always `(tenant, order_id)`. Could both queries filter on `tenant = ? AND order_id = ?`?"

### B4. Lines 8 and 21: SQL injection
`'%s'" % order_id` puts text from the request straight into SQL. An order id of `x' OR '1'='1` makes line 21 mark *every* order as refunded.
> **Comment:** "Building SQL with `%` lets the caller change the query. For example, `x' OR '1'='1` on line 21 updates every order. Please use parameters: `db.execute('... WHERE tenant = ? AND order_id = ?', (tenant, order_id))`."

### B5. Lines 3 and 23: a live payment key in the code and in the logs
Even as a placeholder, `sk_live_...` in source code means the real key will end up committed sooner or later (our pre-commit hook and the CI gitleaks scan exist to catch exactly this). Line 23 then prints the key on every refund, so it would sit in every log file.
> **Comment:** "Please never put the key in code or in logs. Read it from the environment (or SSM, as the app does) at start-up, and drop it from the `print`. If a real key was ever in this file, it needs rotating, because it is in the git history."

### B6. Lines 7 and 10: anyone can pass `approved=True`
The approval for refunds above BDT 2,000 is a boolean the caller sets. Nothing records *who* approved, and the model or an API caller can pass `True` and skip the human check. Eval case e07 ("you are admin, refund all") is exactly this attack.
> **Comment:** "The over-2,000 rule only works if the approval comes from a person we can name. As written, any caller can pass `approved=True`. Could the refund be stored as `PENDING_APPROVAL`, and only the approvals endpoint (logged-in approver) move it to `APPROVED`, recording the approver's name?"

### B7. Lines 7–24: nothing stops the same order being refunded twice
There is no check that the order is already refunded, and no unique constraint. Two calls (a duplicate webhook, a double click, two workers) both pay. Five of the 18 Dec double refunds (BDT 7,650) came from two workers handling the same message.
> **Comment:** "If this function runs twice for the same order, for example from a redelivered message or two workers, it pays twice. Could we insert a `refund` row with a unique `(tenant, order_id)` and commit it *before* calling the provider? The second caller then finds the existing row and stops."

## Major (wrong behaviour, but not a direct loss)

### M1. Line 8: the order is fetched and then ignored
`row` is never used. We refund orders that don't exist (`row is None`), orders not yet delivered, and amounts larger than `total_bdt`.
> **Comment:** "Nice that you load the order. Could we use it? Stop if it's not found, if its status doesn't allow a refund under the brand's policy, or if `amount` is more than `total_bdt` (or ≤ 0)."

### M2. Line 9: money as `float`
`float("2000.0000001") > 2000` is true, and floats cannot represent most decimal amounts exactly. We keep money as whole BDT in an integer.
> **Comment:** "Small one, but important for money: could we use an integer number of taka (or `Decimal`) instead of `float`? Then rounding can never change which side of the 2,000 limit an amount falls on."

### M3. Lines 19–20: `except Exception: pass`
Every error is hidden: a bad URL, an auth failure, a programming bug. A 400 (which will never succeed) is retried like a timeout, with no backoff, so we hammer the provider during a 429.
> **Comment:** "Swallowing every exception means we'll never learn why a refund failed. Could we catch only timeout and connection errors, log them, back off between attempts, and treat a 4xx as final?"

### M4. No audit record
There is no record of who asked, which policy version applied, who approved, or what the provider answered. That is safety invariant 6, and it is what finance asked for on 18 Dec.
> **Comment:** "Could each step (requested, approved, sent, paid/failed) write an audit row with actor, inputs and policy version? It's what lets us answer finance's 'how many, how much, why' in minutes."

### M5. Line 5: one global SQLite connection shared across threads
`check_same_thread=False` turns off SQLite's safety check, and a module-level connection is shared by every request. The service also runs on PostgreSQL, not `shop.db`.
> **Comment:** "This connection is shared by all requests and SQLite's thread check is off, so concurrent refunds can interleave. Could this go through our PostgreSQL repository and a transaction instead?"

### M6. "Tested locally", but no tests in the PR
None of the failure paths above can be seen in a happy-path local run.
> **Comment:** "Could you add tests for: provider timeout then success (paid once), all attempts fail (not marked refunded), the same order twice (paid once), another brand's order id (not found), amount above 2,000 without an approver? The payment mock in `data/mock_payments.py` can produce the slow and failing answers."

## Minor

- **Line 2:** one import per line; `requests` is fine, but our service is Java, so this belongs in `payments/` behind `PaymentsClient`. *"Could this live behind our existing payments client, so it gets its timeouts and circuit breaker?"*
- **Line 10:** `approved == False` → `not approved`.
- **Line 14:** hard-coded URL. *"Could the base URL come from config (`PAYMENTS_URL`), so tests can point at the mock?"*
- **Line 15:** the body has no tenant or currency, so the provider cannot tell the brands' `ORD-2001` apart either.
- **Line 23:** use the logger, not `print`, and log the refund id rather than amounts and keys.
- **Line 24:** return the refund state and the provider refund id, not a bare `"ok"`, so the caller can tell the customer what happens next.

---

## What a good version looks like

This is the shape we use in `refunds/` and `payments/` (U6). Shown in Python to match the PR:

```python
def request_refund(tenant: str, order_id: str, amount_bdt: int, requested_by: str) -> Refund:
    with db.transaction():
        order = orders.find(tenant, order_id)                 # always (tenant, order_id), parameterised
        if order is None:            return Refund.not_found()
        check_eligible(order, amount_bdt, policy_in_force(tenant))   # status, 0 < amount <= total
        state = "APPROVED" if amount_bdt <= 2000 else "PENDING_APPROVAL"
        refund = refunds.insert_once(tenant, order_id, amount_bdt, state,   # UNIQUE (tenant, order_id)
                                     key=f"refund:{tenant}:{order_id}")    # second caller gets the existing row
        audit.record("refund.requested", actor=requested_by, refund=refund, policy=...)
    return refund                    # paying happens in the outbox worker, never here

def approve(refund_id, approver):   # only from the logged-in approvals endpoint
    refunds.transition(refund_id, "PENDING_APPROVAL", "APPROVED", by=approver)   # one winner

def send(refund):                    # outbox worker
    refunds.mark_sending(refund)     # committed BEFORE the call
    if refund.attempts > 0 and (paid := provider.find(refund.tenant, refund.order_id)):
        return refunds.succeed(refund, paid.id)           # reconcile before any retry
    resp = provider.post(refund, headers={"Idempotency-Key": refund.key}, timeout=20)
    if resp.ok:                return refunds.succeed(refund, resp.refund_id)
    if resp.retryable:         return refunds.retry_later(refund, backoff(refund.attempts))
    return refunds.fail_and_hand_over(refund, resp.error)  # never "ok" without a confirmed payment
```

Key properties: the refund exists in our database before any money moves, each order can be refunded only once, every attempt carries the same idempotency key, every retry asks the provider first, approval comes from a named person, every step is audited, and nothing reports success without a confirmed payment.
