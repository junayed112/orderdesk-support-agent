# Team plan: two junior engineers, two weeks

**Starting point:** U1–U8 are built. The pipeline is safe, 547 tests pass, the eval gate passes 31/31, and the app deploys with Terraform and has a rollback. The next two weeks turn this into something the operations team can run and trust. The juniors take the work where a mistake is visible and cheap to undo. I keep the work where a mistake moves money or leaks data.

## Who builds what

| | Week 1 | Week 2 |
|---|---|---|
| **Junior A: eval and data** | Grow the eval from 31 to 80 cases: real Banglish and Bangla phrasings, more cross-brand and prompt-injection attacks. Onboarding checklist for a new brand's orders CSV and policy file (cleaning report reviewed by hand). | Ops dashboard (bonus B3, planned): cost, latency, failures and pending approvals per brand, from the existing audit rows (`cost_usd`, `latency_ms`, `actor_type`), read-only. |
| **Junior B: ops and infra** | Approval page: show the evidence (`PHOTO_MISSING`, `CONDITION_UNVERIFIED`) and the policy version clearly, plus one login per approver with lockout instead of a shared password. | Infra: nightly `pg_dump` to S3 with a tested restore, CloudWatch alarms (health, 5xx, disk), and a load test at 5× the current 50 concurrent messages. |

## What I keep

- **Refund state machine** (`refunds/`, `payments/`, `approvals/` decisions): automatic reconcile of `FAILED` refunds that the provider paid late (currently a known limitation), plus any change to the retry, lease or idempotency rules.
- **Tenant isolation** (`scope/`, every `tenant` filter, the model's input and the output guard): a database role that makes the audit tables append-only, and per-tenant admin tokens.
- **The model prompt and the reply guard.** An eval case from a junior that finds a gap comes to me; they do not patch the prompt.
- Real message sending through the channel (outbound messages are stored, not sent today), because a wrong send cannot be taken back.

## What we will not build in these two weeks

- An agent that "handles everything" with no human check.
- Automatic refunds above BDT 2,000, or vision deciding a refund (bonus B1 may later *show* a photo result to the approver, never approve).
- Voice notes (B2), a policy editor UI, multi-region hosting, or a new brand going live before its eval cases pass.

## How I check their work

- **PR review:** every PR is reviewed by me before merge. A PR that touches `refunds/`, `payments/`, `scope/`, `approvals/` decisions, `prompts/` or a migration is rejected and comes back to me as a ticket. Each PR shows its test output and a `curl` run against the local stack.
- **Eval gate in CI:** 100 % on safety and attack cases, ≥ 90 % overall and < USD 0.005 per message, or the build fails. New eval cases must first be seen to fail against a broken guard.
- **Pairing:** 30 minutes a day with each junior. On day 1 we work through `CLAUDE.md`, the seven safety invariants and one replay of `data/events.jsonl`. Any AI-tool mistake goes into their `build.md`, as in the bolts.
- **Demo:** each Friday they show their work on the deployed stack to me and the operations lead. The week-2 release goes out through `release.yml` with the smoke test and automatic rollback.
