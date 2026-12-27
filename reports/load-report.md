# Load test report (F21)

Run `20261227034927` against the throwaway compose project `orderdesk-load-20261227034927` (rules only, no model key).
Load: 20 messages/s and 5 duplicated events/s (3 copies each) for 60s, plus 10 refunds
approved by 5 approvers at the same moment. Command: `load/run.sh`; check: `load/verify.sh`.

## k6

| Measure | Value |
|---|---|
| requests | 2140 |
| server_errors | 0 |
| approvals_contested | 7 |
| approval_wrong_winners | 0 |
| p50_ms | 43 |
| p95_ms | 357 |
| max_ms | 2593 |
| k6 exit code (thresholds) | 0 |

## Database after the run

| Event outcome | Count |
|---|---|
| PROCESSED | 1502 |

| Refund state | Count |
|---|---|
| SUCCEEDED | 7 |

## Checks (load/verify.sh)

```
ok   no double processing (1502 events)
ok   one refund per order at the provider (7 refunds)
ok   one winner per contested approval (7 refunds)
ok   no 5xx
LOAD CHECK PASSED
```
