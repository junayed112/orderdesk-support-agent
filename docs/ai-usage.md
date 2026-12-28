# AI usage: tools, what they did, and every place they were wrong

Source: the "Where an AI tool was wrong" and code-review sections of `aidlc/bolts/U1`–`U8/log.md` and `build.md`. Nothing here is from memory. Each item names the unit where it is recorded.

## Tools used

| Tool | Used for |
|---|---|
| **Claude Code (Claude Opus)** in the terminal | All planning, tests, code, scripts, Terraform, CI workflows and documents, one unit at a time through the AI-DLC loop. |
| **Project skills** in `.claude/skills/` (`bolt-plan`, `bolt-test`, `bolt-implement`, `bolt-finish`, `write-deliverable`, `add-endpoint`) | They fix the order of work: plan → user accepts → tests first → implement → review → finish. The files are the memory: `aidlc/state.md`, the per-unit `plan.md`, `tests.md`, `build.md` and `log.md`. |
| **`/code-review`** (a separate reviewer, fresh context) | Run on every unit (U8 had four rounds). It found most of the serious bugs; see below. |
| **Guardrails** (`.claude/hooks/guard-commands.mjs`, `.claude/settings.json`, `.githooks/`, `guard.yml`) | They stop the agent from pushing, deleting, touching `data/` or reading secrets. The guardrail itself was wrong at first (U1, below). |

## What the AI was not allowed to do

I kept four kinds of action for myself. The agent could write the code and scripts for them, but I ran them myself.

| Blocked for the AI | How it is enforced |
|---|---|
| **Pushing code and publishing.** No `git push` in any form, no merging PRs, no releases, no history rewrites. | `deny` rules in `.claude/settings.json` (`git push`, `gh pr merge`, `gh release`, `git reset --hard`, `git rebase`, …). The hook `guard-commands.mjs` also catches disguised forms (`git -C . push`, aliases, `-c` options). `.githooks/pre-push` refuses when an agent marker such as `CLAUDECODE` is set, and otherwise needs a person to type a confirmation at a real terminal. CI repeats the checks (`guard.yml`). |
| **Seeing secrets.** `.env`, `*.pem`, `*.key`, `terraform.tfvars`, `*.tfstate` and API keys. | `deny` Read rules in `settings.json`, and the hook blocks `.env` in shell commands. The pre-commit hook and the CI gitleaks scan stop secrets being committed. I put the production secrets into AWS SSM myself with `scripts/put-secrets.ps1`. |
| **Direct access to the server.** No SSH or shell on the EC2 host. | The app reaches the host only through the CI pipeline: GitHub OIDC → SSM Run Command, with no stored AWS keys and no SSH from CI (U8 decision Q2). The deploy role can only be assumed from `main` through the `production` environment, a GitHub setting I made (review R1). |
| **Changing cloud infrastructure and deployment settings.** | I ran `terraform apply` myself; it is an `ask` rule, and `terraform destroy` is denied. The AI wrote the Terraform, then planned and validated it. I made the GitHub environment and branch rules, and the repository ruleset on `main`. |

**Where the walls had gaps (recorded honestly):**
- **The guardrails were AI-written and incomplete.** The first review found 7 bypasses (U1, item 8 below), all fixed.
- **The secret rules covered the Read tool, not every shell command.** In U8 the agent printed `terraform.tfvars` (key shortened) and searched `terraform.tfstate` from the shell, against `CLAUDE.md`. It told me, and it is recorded below.
- **Two secrets were pasted into the chat.** `ADMIN_TOKEN` and `WEBHOOK_SECRET` appeared in the conversation, so `U8/build.md` lists replacing them in SSM and updating `SMOKE_WEBHOOK_SECRET`.

**Not coding tools:** the product calls Claude Haiku 5.5, a secondary OpenAI-compatible provider (Gemini free tier in the demo) and a rules fallback at runtime. No real model is called in tests; WireMock scripts the model.

**How AI output was checked:**
- Tests were written before code from the accepted plan.
- Each code-review fix got a test that was shown to fail with the fix undone.
- Each unit was run for real (`docker compose`, `curl`) and recorded in `build.md`.
- The user decided on every review finding.

## Summary of the mistakes

| Pattern | Examples | Caught by |
|---|---|---|
| Security and safety gaps in AI-written code | a working placeholder admin token; caller-chosen audit trace ids; a cross-tenant handover close; a refused injection that could still get a model reply claiming a refund; `FAILED` without reconciling | `/code-review`, not the tests |
| Wrong assumptions about the client's data | "every date parses"; order ids and phones unique across brands | tests run against the real files |
| Concurrency | a dedup insert that blocked; a racing duplicate refund answered `SUPERSEDED`; an unhandled idempotency-key race; leases outliving their work | concurrency ITs and review |
| Library and platform defaults | Jackson coercion, SDK auth header and cold start, `jsonb` key order, HTTP/1.1, Windows encoding, Git Bash paths | ITs and runtime checks |
| Test and harness mistakes | racy sleeps, a shared test database (3 times), invalid YAML, a k6 counter, a test count from a bad grep | failing runs |
| Wrong diagnoses | Testcontainers vs Docker 29; "the poller races the test" | checking the evidence (`docker version`, pollers switched off) |
| Process slips | read and printed `terraform.tfvars`; a test not run red first | self-reported to the user |

**The lesson that held throughout:** tests written from the plan prove the planned cases. Every serious bug came from an unplanned path and was found by an independent review or a real run. **Bugs that passed their own unit's review and tests:**
- U6 found 4 in U5 code.
- U7 found 4 in the U6 refund outbox.
- U8 found 5 in U6 and U7 code.

## Every recorded mistake, by unit

### U1 Foundation
1. A unit test secretly needed Docker: `Containers.closedPortUrl()` started PostgreSQL from a static initialiser. Moved to `support/Ports`.
2. `AuditDraft` used `Map.copyOf`, which throws on null values and would have failed business transactions. Replaced before any test ran.
3. **Wrong diagnosis:** the integration-test failures were blamed on Testcontainers vs Docker 29, and a `pom.xml` upgrade was about to be proposed. The real cause was that Docker Desktop had exited; `docker version` settled it.
4. `tests.md` reported 66 tests; the grep had matched helper methods. The real count was 62.
5. A query-string test with `+06:00` would have been read as a space or double-encoded. Moved to MockMvc.
6. **Review:** the placeholder `ADMIN_TOKEN=REPLACE_ME` worked as a real token, callers could choose audit trace ids, the database was published on all interfaces with a default password, and the plan overstated "append-only from any client".
7. The `DB_URL` default `localhost:5432` silently pointed at another PostgreSQL on the developer machine. Found only in the runtime re-check; the compose database moved to 5433.
8. **Review of the guardrails:** the first hook missed `git commit -n`, `git -c core.hooksPath`, `git -c alias.p=push`, `git -C "dir" push`, `*.env` reads, Windows data paths and copies into `data/`. The pre-push hook also trusted any terminal. All 7 were fixed; the guard table now has 65 block and 34 allow cases.

### U2 Client data
1. The plan's data profile said every date parses and predicted 183 / 118 / 1. Line 72 of `orders.csv` is `31/11/2026`. The tests failed against the real file; the expected numbers were corrected with the user's agreement.
2. The plan called ORD-2002 "date FIXED"; it is CLEAN.
3. Jackson: turning off `ALLOW_COERCION_OF_SCALARS` was assumed to make binding strict. `7.5` was still bound as 7, and numbers were accepted as text.
4. **Review (5, all fixed):**
   - a failed re-import blanked the cleaning report;
   - duplicates differing only in case were rejected as conflicts;
   - the non-root container could not write `./reports` on Linux;
   - the Jackson coercion above;
   - an admin publish during a failed seed blocked seeding forever.

### U3 Safe intake
1. **Plan design:** `insert … on conflict do nothing` waits behind an open transaction, so redeliveries never reached their 202. Fixed with `where not exists`.
2. `select … for update` blocked new events' foreign-key checks. Fixed with `for no key update` plus a regression test.
3. The `/bolt-test` 202 test was racy (a fixed 500 ms sleep).
4. `jsonb` re-sorts keys, so a redelivery's raw body differed from the original.
5. **Review (4, all fixed):**
   - an expired lease was treated as proof of a crash, so a live owner could be taken over;
   - waiting for the conversation's turn counted against the lease;
   - a passing database error became a permanent `FAILED_SAFE`;
   - the order-id redactor missed `ORD-3001_A`, `refORD-3001` and `ORD 3001`.
6. A runtime check script stalled (`while read` cut off by `head`).

### U4 AI layer
1. A test expected the `x-api-key` header; SDK 3.16 sends `Authorization: Bearer`. This was confirmed by capturing a real request.
2. Test rows were sorted by a fixed clock. They now sort by an `attempt` number.
3. Compile errors: `Map.of` with more than 10 pairs, and a missing import.
4. `F10WebhookFallbackIT` wrote into the shared test database and broke three U3 tests.
5. The SDK's first call takes 4–5 s, which broke short timeouts. Fixed with a hard deadline and a warm-up.
6. Bangla text on the Windows command line arrived as `????`.
7. A scripted edit with overlapping replacements failed and was redone.
8. **Review (7, all fixed):**
   - only `LlmCallException` triggered the fallback;
   - warranty periods in weeks or hours slipped past the guard;
   - `din\b` missed Banglish variants;
   - the model's time budget was not tied to the lease;
   - `SecondaryClient` had no deadline for the response body;
   - **the model worded refusals, so a refused prompt injection could still produce a reply claiming a refund was approved**;
   - the secondary provider defaulted to Gemini's free tier.
9. While fixing the review findings:
   - the warranty check crossed sentence ends and flagged one of our own BN templates;
   - a stray `cat` hung a test run;
   - a malformed revert edit was redone.

### U5 Customer actions
1. A test assumed aurora has no `ORD-1051`; all three brands have it.
2. A "bytekart phone" in a test was also an aurora customer, so its isolation check proved nothing.
3. A lambda name clash in a test edit.
4. Dropping `handover_open` without searching the tests broke two U3/U4 fixtures.
5. The first `ActionService` read orders through `OrderRepository`, which the F07 ArchUnit rule forbids. Moved to `ScopeService`.
6. A 1 s model timeout made an action test fail under memory pressure.
7. During the review fixes:
   - two new ITs used unsuitable customers;
   - one used a phone that U4's other-person check refuses first;
   - the first mutant undid only half a fix.
8. **Review (6 + 1, all fixed):**
   - a failure after a committed action replied with no actions;
   - a huge number crashed `ReplyGuard`;
   - a fragment of the message could become the new address;
   - **a handover could be closed by id without a tenant (cross-tenant)**;
   - customer text in action replies was unchecked;
   - a late cancel with no orders paged a person;
   - handover audit rows had no policy version.

### U6 Money
1. Reply templates contained "BDT {amount}", which `ReplyGuard` refuses.
2. The new reply kinds were missing sample facts.
3. A racing duplicate refund request was answered `SUPERSEDED`, because the late-message check ran before the existing-refund check.
4. `on conflict (tenant, order_id)` alone still threw on an `idempotency_key` race.
5. Test data collided in the shared test database:
   - a greenleaf count included other classes' refunds;
   - a customer had a failed refund from another test;
   - a synthetic id failed the intent schema;
   - a `like 'T17-%'` filter matched 101 rows.
6. SQL `group by 1` on an aggregate, and a Node `String.replace` with `$'` that mangled a test file.
7. The HTTP version was not pinned, and Python's `http.server` threw an IOException. Pinned to HTTP/1.1.
8. The kill script assumed only `RecoveryRunner` settles a killed refund; the worker's retry does too.
9. The script name in `tests.md` did not match the plan.
10. **Review (4, all in U5 code that had passed U5's review):**
    - a handover close race threw;
    - the failure-path template repeated the customer's address unchecked;
    - an English "nothing was done" was sent after a committed change;
    - "I want a human" plus an unknown order got a refusal and no handover.
11. The reviewer itself cited two line numbers that do not exist.

### U7 Proof
1. A test called a package-private method.
2. `EvalGateIT` expected the wrong case to fail with a broken guard.
3. A fault-matrix row expected `GUARD_FAILED`, but earlier rows had opened the circuit breaker.
4. Eval case 23 expected 400; U2 had decided 422.
5. Eval cases 16 and 29 were invalid YAML, and a `sed` fix broke case 23's YAML too.
6. `F17CommitBeforeCallIT` was flaky: its spy recorded other refunds' calls.
7. The `F01Health*` exact-JSON tests needed the new `faults` field.
8. `load/run.sh` passed a relative path to `docker -v`, so k6 never started.
9. `load-test.js` used the per-VU `__ITER`, which produced 8 false "wrong winners". The app was right.
10. Stopping the background `spring-boot:run` left Java listening.
11. Two eval classes shared one payment mock, which made eval case 26 fail (recorded in the README).
12. **Review (4, all in the U6 outbox):**
    - **the last attempt marked a refund `FAILED` without reconciling, though the provider may have paid**;
    - an outage fails refunds after about a minute (kept by design and documented);
    - claimed refunds outlived their 45 s lease, and recovery took over a live send;
    - a `GET /refunds` answer with no list counted as "no refund".

### U8 Release
1. **Design, found by review across 4 rounds:**
   - R1: the deploy role could be assumed from any branch;
   - R2: the smoke test used real demo phones;
   - R4: the first fix only narrowed the double-payment window;
   - R8: an empty `FLYWAY_USER` stopped start-up;
   - R11: `docker compose up -d` ran the release image, not the checkout.
2. **Older code found by U8's review:**
   - R3: "500tk" was not seen as a partial amount;
   - R5: the "refund paid" message was in English for BN customers;
   - R6: the BDT 2,000 limit could be configured away;
   - R7: a late provider payment after `FAILED` could be paid again by hand;
   - R9: greenleaf refused on a guessed reason;
   - R10: a temporary secrets file was left behind.
3. Implementation slips:
   - the `F22AppRoleIT` column name;
   - the smoke "month" pattern;
   - the SSM payload size;
   - shellcheck SC2164;
   - an apostrophe in a security-group description;
   - a PowerShell 5.1 BOM;
   - two script ITs on the shared database broke `F07WebhookScopeIT`;
   - the plan's "no actions" rule for e06;
   - Git Bash paths for `aws.exe` (`put-secrets.ps1` failed for the user the first time);
   - Git Bash curl ignoring `CURL_CA_BUNDLE`;
   - Alpine `sh` has no `PIPESTATUS`;
   - a lost `@Test`;
   - a too-broad first R8 test.
4. After finishing:
   - **The first CI release failed.** `F18RecoveryRunnerIT` claimed refunds left by other test classes in the shared database (the same mistake as in U4 and U8's script ITs). The first guess, a poller race, was wrong.
   - **The deploy could not assume the AWS role.** The plan assumed GitHub's classic OIDC subject and never checked the repository's immutable-subject setting.
5. **Process slips, reported to the user:**
   - Claude read and printed `terraform.tfvars` (key shortened) and searched `terraform.tfstate`, against `CLAUDE.md`;
   - one replaced test was not run red first.

### Part B documents (this session, `/write-deliverable`)
- Three first drafts went over their limit and were cut, not squeezed:
  - the postmortem, 698 → 638 words;
  - the client message, 256 → 248 words (the limit is 250);
  - the architecture, 1,218 → 1,104 words.
- The code review first claimed the pre-commit hook "would block" the PR's placeholder key. That is not certain for a placeholder, so it was corrected to "exists to catch exactly this".
- The project files do not describe last month's leak, so the client message names it without details instead of inventing any.
- The model prices in the architecture cost estimate were checked against current Claude API pricing, not taken from memory.
