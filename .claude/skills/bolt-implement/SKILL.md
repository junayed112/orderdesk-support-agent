---
name: bolt-implement
description: Implement the current OrderDesk unit until its tests pass, and verify the real runtime output. Use when the user runs /bolt-implement.
disable-model-invocation: true
---

# Bolt implement

Follow the session rule in `aidlc/state.md`. Read `aidlc/state.md`, `CLAUDE.md`, the Build & Architecture section of `aidlc/feature.md`, and every file in `aidlc/bolts/<current>/`.

If `current` is `none`, or `tests.md` is missing, stop. Tell them to run `/bolt-test`.

If `aidlc/bolts/<current>/build.md` exists with `status: done`, run the tests named there. If they pass, stop and tell them to run `/code-review`, then `/bolt-finish`. If they fail, fix this unit and update `build.md`.

Implement only this unit, following the plan and the Build & Architecture section:
- Feature code goes in its package under `com.orderdesk`; shared infrastructure in `core/`.
- Schema changes only through new Flyway files. Never edit an applied migration.
- Keep every safety invariant in `CLAUDE.md`: tenant filter on every query, at-most-once refunds, the model never decides money or data access, an audit row for every decision.
- Every external call has a timeout and goes through Resilience4j. Commit state before calling the payment provider.
- New config in `application.yml` with environment overrides; new secrets in `.env.example` as placeholders only.
- Use the exact domain words from `plan.md`.
- Do not weaken a test to make it pass. If a test is wrong, explain why, fix it, and record it in `build.md`.
- If the plan turns out wrong, stop and tell the user what must change; update `plan.md` only with their agreement.

Run this unit's tests until they pass, then the whole suite `./mvnw test` to check nothing earlier broke.

Verify the real runtime output:
- Start `docker compose up -d` and `./mvnw spring-boot:run` (run it in the background and stop it afterwards).
- Call the real endpoints (`curl` or `Invoke-RestMethod`) or open the page, with the inputs from the plan, including at least one failure case and the matching `data/events.jsonl` lines.
- Capture the HTTP status and response JSON, the relevant database rows (`docker compose exec db psql ...`) and the audit rows, and show them to the user.

Write `aidlc/bolts/<current>/build.md` with `status: done`. Start it with a **feature status table**, one row per feature in the unit, filled from the actual test run and runtime check (never from expectation):

| Feature | Test classes | Tests passing | Runtime verified | Notes |
|---|---|---|---|---|
| F05 Title | `F05XxxTest`, `F05XxxIT` | 6/6 | yes: `POST /webhook` → 200 | |

A feature counts as done only when every one of its tests passes and its runtime check was run. If any row is not done, say so at the top of the file and to the user.

Then: files changed (table), migrations added, the test command and summary output, the verified runtime output, and every place an AI suggestion was wrong and how it was corrected. Set `step: build` in `aidlc/state.md`.

Do not start the next unit. Stop. Tell them to run `/code-review` on the changes, then `/bolt-finish`.
