# Postmortem: double refunds, night of 17–18 Dec 2026

**Impact:** between 02:00 and 02:28 (+06:00) on 18 Dec, **12 of 60 orders were refunded twice**. The provider paid out **BDT 89,100** against **BDT 72,590** owed: **BDT 16,510 overpaid**. No customer was refunded three times. Every number below comes from `data/incident/worker.log` (339 lines) with the commands shown.

## What happened

```sh
L=data/incident/worker.log
grep payment.request $L | grep -oE "ORD-[0-9]+" | sort | uniq -d            # 12 orders, each exactly 2 requests
grep payment.error $L                                                         # 7 × "ReadTimeout after=5s", each followed by attempt=2
grep queue.receive $L | grep -oE "msg=m[0-9]+" | sort | uniq -d               # 5 messages delivered twice: m507 m520 m533 m546 m559
grep llm.done $L | awk -F'latency_ms=' '$2>30000'                             # those 5: model call took 41,000 ms
```

| Cause | Orders (BDT each) | Count | BDT |
|---|---|---|---|
| A. Client timeout + retry, no idempotency key | 3004 (820), 3013 (1,600), 3022 (1,450), 3031 (1,900), 3040 (820), 3049 (820), 3058 (1,450) | 7 | 8,860 |
| B. Queue redelivery during a slow model call | 3007 (1,900), 3020 (1,600), 3033 (1,900), 3046 (1,600), 3059 (650) | 5 | 7,650 |
| **Total** | | **12** | **16,510** |

**A, ORD-3004:** request at 02:02:41, worker gives up at 02:02:46 (5 s), retries at 02:02:47 and gets 200. The provider answers slow requests after about 8 s *and completes them* (`report.txt`), so attempt 1 was paid too. Both attempts went out without an `Idempotency-Key` (`grep -ci idempot` = 0), so the provider could not tell them apart.

**B, ORD-3007:** worker-1 receives m507 at 02:04:08 (visibility 30 s); its model call takes 41 s. At 02:04:41 worker-2 receives the same message and pays at 02:04:45; worker-1 finishes and pays again at 02:04:52. The other four repeat this exactly.

## Root causes

1. **The payment call was not idempotent.** No `Idempotency-Key`, so any retry or second worker is a new refund.
2. **Client read timeout (5 s) shorter than the provider's slow answer (~8 s).** A timeout was treated as "not paid" and retried without first asking the provider (`GET /refunds`) whether it had paid.
3. **Visibility timeout (30 s) shorter than the worst model call (41 s).** The model call had no deadline and the message lease was never extended, so a live worker's message was handed to a second worker.
4. **No "already refunded?" check by order before paying.** Two workers could pay the same order because nothing in our own database recorded the refund before the call.

## Immediate fix (done the same day)

- Pause automatic refunds; new ones wait for a person to approve.
- Give finance the 12 orders with both provider refund ids each, to void or recover the second payment (BDT 16,510).
- Stopgap: client read timeout above 8 s, visibility timeout above the slowest model call.

## Change that stops it happening again (built in OrderDesk, U3–U6)

- **One refund per order, recorded before the call:** table `refund` has unique `(tenant, order_id)` and a unique key `refund:<tenant>:<order_id>`. The row is committed as `SENDING` before the provider is called (`F17CommitBeforeCallIT`).
- **Same `Idempotency-Key` on every attempt** (`PaymentsClient.send`), read timeout 20 s (> 8 s), and a **reconcile with `GET /refunds` before every retry** or takeover (U6-I3).
- **Owner-token leases instead of a bare visibility timeout:** the 30 s lease is renewed before each model phase, model calls time out at 6 s, and the app will not start unless the model budget is below the lease (`F05LiveOwnerIT`, `F05LeaseBudgetTest`).
- **Proof:** 100 refunds against the unchanged payment mock (429s, 500s, open circuit) were each paid exactly once; 4 of 4 SIGKILLs mid-refund settled once (`scripts/kill-mid-refund.sh`).
- **Alert (planned):** page on-call when two provider refunds exist for one order, or when a model call exceeds 80 % of the lease.
