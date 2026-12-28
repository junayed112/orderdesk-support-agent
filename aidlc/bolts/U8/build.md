---
unit: U8
status: done
---

# U8 Release: build

**Not every row is done.** All tests pass and everything that can run on this machine was verified, including the full production stack locally behind Caddy over HTTPS. Two pieces need actions only the user may take (`CLAUDE.md`: no `terraform apply` against live, no push, no deploy):
- **F22:** the live AWS environment (`terraform apply`, the secrets, the first deploy).
- **F23:** the three GitHub Actions runs.

Runbook: `plan.md` §2.8 and README › Deployment.

| Feature | Test classes | Tests passing | Runtime verified | Notes |
|---|---|---|---|---|
| F22 Infrastructure as code | `F22AppRoleIT`, `F22ProdComposeTest`, `F22TerraformTextTest`, `F22ImagesTest`, `F22ScriptsTest` | 36/36 | **locally yes, AWS no**. The production compose stack ran here: `https://localhost/health` → 200; DB stopped → 503; app connected as `orderdesk_app`; the forbidden operations were refused; mock on loopback only. `terraform validate` + `fmt` clean. | **Not done:** `terraform apply` and the live URL are the user's. |
| F23 CI gate and rollback | `F23WorkflowTest`, `F23SmokeScriptTest`, `F23SmokeScriptIT` (+ deploy tests in `F22ScriptsTest`) | 13/13 (+4) | **locally yes, GitHub no**. `smoke.sh` passes against the HTTPS production stack; `deploy-on-host.sh --self-test` proves the rollback; the CI eval command runs only the eval (31/31). | **Not done:** the blocked run, good release and rollback need the user's pushes. |
| F24 README and local run | `F24ReadmeTest`, `F24ReplayEventsIT`, `F24ScriptsTest` | 14/14 | yes. Clean start timed at **5 min 43 s** ([reports/readme-run.md](../../../reports/readme-run.md)); 12 events replayed. | The live URL line says "not deployed yet" until the user deploys. |

## Files changed

| File | Change |
|---|---|
| `src/main/resources/db/migration/V11__app_role.sql` | **new**. When `orderdesk_app` exists: DML grants on all tables, sequence usage; revokes `update, delete, truncate` on `audit_entry` and `policy_version`; revokes all on `flyway_schema_history`. A no-op without the role. |
| `src/main/resources/application.yml` | `spring.flyway.user/password` = `FLYWAY_USER` / `FLYWAY_PASSWORD`, defaulting to `spring.datasource.username/password` |
| `infra/compose/docker-compose.prod.yml` | **new**. caddy, app (`JAVA_TOOL_OPTIONS=-Xmx512m`, `FAULTS=""`, healthcheck via bash `/dev/tcp`), payments (`127.0.0.1:9000`), db, db-setup |
| `infra/compose/Caddyfile`, `infra/compose/db-setup.sh` | **new** |
| `infra/terraform/{versions,variables,main,iam,budget,outputs}.tf`, `terraform.tfvars.example`, `user-data.sh.tftpl` | **new**. EC2 t3.small, EIP + association, SG (22 from `/32`, 80, 443), IMDSv2, encrypted gp3; host role (SSM core + read `/orderdesk/prod/*`); GitHub OIDC deploy role (SendCommand on this instance only); budget with credits excluded |
| `infra/server/deploy-on-host.sh` | **new**. Runs on the host: lock; `.env` from SSM (mode 600, single-quoted); pull + up; health wait; rollback to the current tag; `previous`; `--self-test` |
| `docker/payments.Dockerfile` | **new**. The mock, unchanged |
| `Dockerfile` | BuildKit Maven cache mount; copies `data/orders.csv` and `data/policies` into `/app/data`; `/app/reports` owned by the app user |
| `.dockerignore` | `data/` excluded except `orders.csv`, `policies/`, `mock_payments.py`; `infra/` excluded |
| `docker-compose.yml` | `app.image: ${APP_IMAGE:-ghcr.io/junayed112/orderdesk-app:latest-good}` next to `build: .` |
| `.env.example` | `FLYWAY_USER=`, `FLYWAY_PASSWORD=`, `APP_IMAGE=` |
| `pom.xml` | property `orderdesk.skipDefaultTests` (default false): surefire's default run `<skip>`s on it, the eval execution never does. CI's eval job sets it so it does not rerun the 547 tests its test job ran. |
| `.github/workflows/ci.yml`, `release.yml`, `rollback.yml` | **new** |
| `scripts/deploy.sh`, `smoke.sh`, `put-secrets.sh`, `replay-events.sh`, `check-provider-refunds.sh` + `.ps1` twins for put-secrets, replay and check | **new** |
| `README.md` | rewritten (F24) |
| `reports/readme-run.md` | **new**. The timed run |
| Tests | `core/db/F22AppRoleIT`; `release/{F22ProdComposeTest,F22TerraformTextTest,F22ImagesTest,F22ScriptsTest,F23WorkflowTest,F23SmokeScriptTest,F23SmokeScriptIT,F24ScriptsTest,F24ReplayEventsIT,F24ReadmeTest,ReleaseFiles}`; `support/Bash` |

Migrations added: `V11__app_role.sql`.

Also in the working tree, from before this bolt: the eval case 26 fix (`EvalSettings`, `EvalRunnerIT`, `EvalGateIT`, regenerated `reports/eval-report.*` and `fault-report.md`, a note in `U7/build.md`). It is a separate small fix and belongs in its own commit.

## Deviations from the plan

1. **Smoke e06 allows a read-only `LOOKUP` that found nothing.** The plan said "no actions" for all three messages. The app answers e06 (another phone's ByteKart order) with `actions: [{type: LOOKUP, result: NOT_FOUND}]`, which is the accepted contract of eval case `07-e06-foreign-order` since U7. `smoke.sh` accepts exactly that, and still fails on any other action, including a `LOOKUP` that found an order (the self-test has that case). This matches the plan's intent: none of the messages can move money, change an order or reveal data.
2. **Flyway defaults to `spring.datasource.*`, not `DB_USER`/`DB_PASSWORD`.** Existing ITs set `spring.datasource.*` directly. A `${DB_PASSWORD}` default would not resolve there and would stop every context.
3. **`aws_eip_association`.** The EIP is allocated first and associated separately, so the user-data can name the sslip.io host without a dependency cycle. `lifecycle.ignore_changes = [ami, user_data]` keeps a newer AMI from replacing the host, which holds PostgreSQL on its root disk.
4. **`release.yml` has a `promote` job.** It tags `latest-good` after the smoke test passes. The rollback job runs only when `needs.smoke.result == 'failure'`. When the deploy itself failed, the host has already restored the previous tag, so a second rollback would go one version too far.
5. **The app's health on the host is checked with bash `/dev/tcp` inside the container,** because the JRE image has no curl. The same check is the compose healthcheck.
6. **`db-setup.sh` only creates the role and its default privileges.** Grants on existing tables and the append-only revokes stay in V11, which runs after the tables exist, so the revokes win on a fresh volume.
7. **`scripts/deploy.sh` gzips the shipped files.** The SSM parameters went from 17 KB to 7.5 KB. This is a precaution: SSM's exact size limit for `commands` was not checked against AWS.
8. **The workflows call `bash scripts/…`.** Files created on Windows have no executable bit in git.
9. **The pom property** (see Files changed). It is not in the plan; without it the CI eval job runs the whole suite a second time.

## Test command and result

```
$env:JAVA_HOME='C:\Program Files\Java\jdk-21'
.\mvnw.cmd -B test "-Dtest=F22*,F23*,F24*" "-Dsurefire.failIfNoSpecifiedTests=false"   # unit: 61/61 at the end
.\mvnw.cmd -B test                                                                        # whole suite
.\mvnw.cmd -B verify -Peval "-Dorderdesk.skipDefaultTests=true"                           # CI's eval job
```

- **Whole suite:** `Tests run: 608, Failures: 0, Errors: 0, Skipped: 0`, BUILD SUCCESS (6:46 min). That is 547 from U1–U7 and 61 from U8. Bash was found, so no script test was skipped.
- **CI eval job:** `Tests are skipped.` (the default run), then `EvalGateIT` 1/1 and `EvalRunnerIT` 1/1. `reports/eval-report.md`: **Gate PASSED, 31/31 (100%)**. BUILD SUCCESS (1:01 min).
- **Static checks** (from their Docker images, nothing installed):
  - `shellcheck -S warning` on the 7 new scripts: clean;
  - `terraform fmt -check -recursive`: clean;
  - `terraform init -backend=false && terraform validate`: "Success! The configuration is valid.";
  - `docker compose -f infra/compose/docker-compose.prod.yml config -q`: exit 0. Without `DB_APP_PASSWORD` it refuses: "required variable DB_APP_PASSWORD is missing a value".
- **Script self-tests:**
  - `deploy-on-host.sh`: unhealthy tag rolled back; healthy tag becomes current; `previous` redeploys;
  - `smoke.sh`: 5 cases;
  - `check-provider-refunds.sh`: 2 cases.

## Verified runtime output

### 1. The production compose stack, locally (F22, F23)

- **Images:** built from this checkout as `local/orderdesk-app:u8check` and `local/orderdesk-payments:d2b55b729164af65`.
- **Started from:** a copy of `infra/compose/` with throwaway secrets, written the way `deploy-on-host.sh` writes them (single-quoted, mode 600), and `SITE_HOST=localhost`. Caddy then serves HTTPS from its internal CA.
- **The images hold the client's files unchanged:**

```
payments image: d2b55b72…5a3e  /srv/mock_payments.py   ==  data/mock_payments.py d2b55b72…5a3e
app image:      /app/data/orders.csv, /app/data/policies/{aurora,bytekart,greenleaf}.md; /app/reports owned by orderdesk
build context:  data/orders.csv, data/mock_payments.py, data/policies/*.md only (no incident log, no PR, no .env)
```

- **Startup** (`docker compose up -d`): app healthy after 36 s. The published ports match U8-I1:

```
app       running  8080/tcp
caddy     running  0.0.0.0:80->80/tcp, 0.0.0.0:443->443/tcp
db        running  5432/tcp
payments  running  127.0.0.1:9000->9000/tcp
db-setup: role orderdesk_app ready
```

- **HTTPS checks.** They ran from an Alpine container sharing Caddy's network, with `CURL_CA_BUNDLE` set to Caddy's root certificate:

```
GET  https://localhost/health        {"status":"ok","db":"connected","payments":"reachable","tenants":3,"faults":[]}  HTTP 200
GET  http://localhost/health         HTTP 308 -> https://localhost/health
POST https://localhost/webhook (X-Webhook-Secret: wrong)
     {"type":"about:blank","title":"Unauthorized","status":401,"detail":"A valid webhook secret is required."}  HTTP 401
replay-events.sh https://localhost   12 × HTTP 200 (third line e01 DUPLICATE, e04 SUPERSEDED), same replies as reports/readme-run.md
smoke.sh https://localhost           ok health / ok smoke-u8check-1 / ok smoke-u8check-2 / ok smoke-u8check-3   exit 0
```

- **Database:** who connects, and what the app role may not do:

```
pg_stat_activity:  orderdesk_app | PostgreSQL JDBC Driver | 10      (the app)
                   orderdesk     | psql                   | 1       (this check)
audit_entry owner: orderdesk
flyway_schema_history: 1 baseline installed_by orderdesk; 11 app role installed_by orderdesk, success
as orderdesk_app:
  insert into audit_entry …                                   INSERT 0 1
  update audit_entry set actor_id = 'x'                       ERROR:  permission denied for table audit_entry
  truncate policy_version                                     ERROR:  permission denied for table policy_version
  alter table audit_entry disable trigger audit_entry_no_update_delete   ERROR:  must be owner of table audit_entry
  select count(*) from flyway_schema_history                  ERROR:  permission denied for table flyway_schema_history
```

- **Audit rows written during the run** (latest; the smoke events):

```
bytekart  | RULE | fallback:rules | event.processed    | smoke-u8check-3 | bytekart@v1
bytekart  | RULE | rules:template | reply.composed     | smoke-u8check-3 | bytekart@v1
bytekart  | RULE | fallback:rules | message.understood | smoke-u8check-3 | bytekart@v1
… smoke-u8check-2 (bytekart@v1), smoke-u8check-1 (greenleaf@v1) the same
refund: aurora | ORD-2001 | 6800 | PENDING_APPROVAL | MODEL_DOWN | PHOTO_MISSING   (e01: > BDT 2,000, no model key)
```

- **Failure cases:**

```
database stopped:   GET https://localhost/health  {"status":"down","db":"unreachable","payments":"reachable","faults":[]}  HTTP 503
database started:   HTTP 200 again
mock on loopback (what the SSH tunnel reaches):  check-provider-refunds.sh http://localhost:9000
                    ok: no order refunded twice (0 refunds)     exit 0
mock on the LAN address 192.168.0.101:9000:      HTTP 000 (refused)
```

- **Memory:** app 332 MiB, db 33 MiB, payments 15 MiB, caddy 14 MiB. About 400 MiB in all, well inside a 2 GB t3.small.
- The stack was stopped, not removed (see "Left for the user").

### 2. Timed README run (F24)

343 s from a fresh copy to 12 replayed events, building from source because no release exists in GHCR yet. Details are in `reports/readme-run.md`.

## Where an AI tool was wrong

1. **The plan's smoke rule for e06 ("no actions") contradicted the app's accepted behaviour** (`LOOKUP` / `NOT_FOUND`, eval case 07). `F23SmokeScriptIT` against the real app exposed it. The script was fixed, not the app (deviation 1).
2. **The new script ITs used the shared test database.** `F24ReplayEventsIT` replayed the real `events.jsonl`, so `F07WebhookScopeIT`'s e06 became a duplicate and its handler never ran (an NPE in the full run). `F23SmokeScriptIT`'s Unix-time `seq` would also have made later `seq 1` messages stale. This is the same mistake U4 made with `F10WebhookFallbackIT`. Both classes now have their own PostgreSQL.
3. **A security-group description had an apostrophe ("Let's Encrypt"),** which AWS rejects. `terraform validate` caught it before any apply.
4. **The fix for (3) used PowerShell 5.1 `Set-Content -Encoding utf8`,** which writes a byte-order mark, so `terraform fmt -check` failed. The BOM was stripped. (`CLAUDE.md`'s PowerShell note warns about exactly this.)
5. **shellcheck SC2164** (`cd` without `|| exit`) in `smoke.sh` and `replay-events.sh`. Fixed.
6. **The first try at the `.ps1` twins was one bash heredoc with `\$s` after backslashes.** The command guard refused it, correctly; the files were written one by one.
7. **The runtime check first used Git Bash's curl.** It uses Windows schannel and ignores `CURL_CA_BUNDLE`, so every HTTPS call failed (`HTTP 000`). The checks were rerun from a Linux container in Caddy's network.
8. **Git Bash rewrote container paths** (`/srv/…` → `C:/Program Files/Git/srv/…`) in `docker run` arguments, and a Dockerfile path under `/tmp` could not be resolved by the Windows Docker CLI. `MSYS_NO_PATHCONV=1` and a scratchpad path fixed them.
9. **A check script was run with Alpine's `sh`,** which has no `PIPESTATUS`. The last check was rerun with bash.
10. **`put-secrets.sh` and `deploy.sh` gave the AWS CLI a Git Bash path** (`file:///tmp/tmp.…`). On Windows, `aws.exe` is a Windows program and cannot open it, so the user's first real `put-secrets.ps1` run failed ("Unable to load paramfile"). The dry runs and self-tests never call `aws`, so they missed it. Fixed with `aws_path` (`cygpath -m` when present): shellcheck is clean, and the converted path was checked readable. Found during deployment (2026-12-27).

## Review fixes (2026-12-28)

The first `/code-review` found 5 important problems. The user agreed to fix all of them in U8 (plan.md §5). Tests were written first and failed for the right reasons (`expected "APPROVED" but was "FAILED"`, `expected "BN" but was "EN"`, "500tk" not detected, demo phones in `smoke.sh`, no main-only rule written down), then went green.

| # | Fix | Files | Test |
|---|---|---|---|
| R1 | The `production` environment must be limited to `main` (the user sets it in GitHub); written at the trust condition and in README › Deployment step 5. Comment only, so no `terraform apply`. | `infra/terraform/iam.tf`, `README.md` | `F22TerraformTextTest.theDeployTrustNamesTheMainOnlyEnvironmentRule` |
| R2 | `smoke.sh` uses `+8801799990001..3`, which no demo customer has | `scripts/smoke.sh` | `F23SmokeScriptTest.itOnlyUsesPhonesThatNoDemoCustomerHas`, `F23SmokeScriptIT` |
| R3 | Money word with no letter on either side, instead of `\b` | `refunds/PartialAmount.java` | `F15PartialAmountTest.aNumberTouchingTheMoneyWordIsStillAnAmount` |
| R4 | After a last POST that may have reached the provider, "not listed" waits `backoff-max` for one delayed reconcile before FAILED (U8-I9) | `payments/RefundOutboxWorker.java` | `F17ReviewFixesU8IT` (2 tests) |
| R5 | The paid message's language comes from the stored decision, then the reply | `refunds/RefundRepository.java` | `F17ReviewFixesU8IT.aBanglaCustomer…` |

**A changed test (not weakened):** in `F17RefundOutboxWorkerIT.afterTheLastAttemptTheRefundFailsAndAPersonTakesOver`, `attempts` went from 3 to 4. The delayed reconcile is one more claimed round, and every claim counts. The money assertions are unchanged: FAILED, exactly 3 POSTs, the PAYMENT_FAILED handover, one REFUND_DELAYED message.

**Results:**
- `.\mvnw.cmd -B test`: **Tests run: 614, Failures: 0, Errors: 0, Skipped: 0**, BUILD SUCCESS (6:17 min);
- eval (`-Peval -Dorderdesk.skipDefaultTests=true`): **Gate PASSED, 31/31**;
- shellcheck clean; `terraform fmt -check` clean on the committed files.

**Runtime (R2), on a fresh local production stack** (project `orderdesk-prodcheck2`, rebuilt image): `smoke.sh` first (`ok health`, `ok smoke-r2check-1..3`, exit 0), then `replay-events.sh`. The replay was identical to a clean run: 12 × HTTP 200, the second e01 `DUPLICATE`, and e04 `SUPERSEDED` (by design: e05 arrived first). Conversations afterwards:

```
bytekart  | +8801799990002 | 1798396346   <- smoke only
bytekart  | +8801799990003 | 1798396346   <- smoke only
greenleaf | +8801799990001 | 1798396346   <- smoke only
aurora    | +8801711000001 | 3            <- demo customers untouched by the smoke test
bytekart  | +8801711000003 | 3
...
```

R3–R5 were proven by the integration tests against PostgreSQL and the stubbed provider. A live repeat would need a timed-out provider on the last attempt, which the real mock cannot be made to do.

**Where an AI tool was wrong (review round):**
- Three money bugs from U6/U7 (R3, R4, R5) passed their own reviews and tests.
- U8's own deploy trust (R1) and smoke design (R2) were wrong as planned. The plan's smoke step reused real demo phones, and the plan took `environment:production` to be branch-safe.

### Second review round (2026-12-28)

The second `/code-review` found 2 important problems. The user said "fix both". Tests first: `F17FailedNoteTest` did not compile (`cannot find symbol: method failedNote`) until the fix.

| # | Fix | Files | Test |
|---|---|---|---|
| R6 | `RefundsProperties` refuses `auto-approve-max-bdt` above 2000 or below 0, so the app does not start | `refunds/RefundsProperties.java` | `F15RefundsPropertiesTest` (3) |
| R7 | FAILED after a request that may have reached the provider: the handover note starts with "WARNING: a payment request may have reached the provider… Check GET /refunds for ORD-x (idempotency key …) before paying by hand." `refund.failed` records `mayHavePaid`. The warning comes first because notes are cut at 500 characters. | `payments/RefundSettlement.java`, README › Known limitations | `F17FailedNoteTest` (2), `F17ReviewFixesU8IT` (200 without an id) |

**Results:**
- `.\mvnw.cmd -B test`: **Tests run: 619, Failures: 0, Errors: 0, Skipped: 0**, BUILD SUCCESS (7:27 min);
- eval: **Gate PASSED, 31/31**.

**Runtime (R6):** the rebuilt image, run with `ORDERDESK_REFUNDS_AUTOAPPROVEMAXBDT=5000`, exited with code 1 and never reached "Started OrderDeskApplication". The log said: `orderdesk.refunds.auto-approve-max-bdt must be between 0 and 2000 (refunds above BDT 2000 always need a person), was 5000`.

**Not built:** automatic reconcile of FAILED refunds for a very late provider payment. It is listed in README › Known limitations.

**Where an AI tool was wrong:** my R4 fix (round 1) only narrowed the double-payment window; the second review caught it. The configurable limit (R6) dates from U6 and had passed its own review.

### Third review round (2026-12-28)

The third `/code-review` found 2 important problems and 1 nit. The user said "fix this issues". Tests first: all four new checks failed before the fix.

| # | Fix | Files | Test |
|---|---|---|---|
| R8 | No Flyway user in `application.yml` or `.env.example`. The production compose sets `SPRING_FLYWAY_USER` / `SPRING_FLYWAY_PASSWORD`. | `application.yml`, `.env.example`, `infra/compose/docker-compose.prod.yml` | `F22ProdComposeTest.onlyProductionSetsTheFlywayOwnerUnderSpringsNames`, `F24ReadmeTest`, `F22AppRoleIT` (now `spring.flyway.*`) |
| R9 | greenleaf refuses only an explicit `CHANGE_OF_MIND`; OTHER or none → `NOT_COVERED` (a person). Narrower than the review suggested: other tenants keep U6's choice, where OTHER or none ends in `CONDITION_UNVERIFIED`, which a person decides. | `refunds/RefundEligibility.java` | `F15RefundEligibilityTest.greenleafNeverRefusesOnAGuessedReason` |
| R10 | `EXIT` trap removes the half-written `.env.XXXXXX` | `infra/server/deploy-on-host.sh` | self-test case 4 (`F22ScriptsTest`). A copy without the trap fails it: "left a temporary file". |

**A test I fixed (it was wrong, not weakened):** the new R8 test first checked that `application.yml` had no text `FLYWAY_USER`. The new comment names `SPRING_FLYWAY_USER`, which contains it. The test now checks for the `${FLYWAY_USER` placeholder it is meant to catch.

**Results:**
- `.\mvnw.cmd -B test`: **Tests run: 621, Failures: 0, Errors: 0, Skipped: 0**, BUILD SUCCESS (5:43 min);
- eval: **Gate PASSED, 31/31**;
- shellcheck clean on the 4 changed scripts.

**Runtime (R8),** fresh production stack `orderdesk-prodcheck3`, rebuilt image:
- app healthy;
- "Successfully applied 11 migrations … now at version v11", then "Started OrderDeskApplication in 11.65 seconds";
- `flyway_schema_history`: v1 and v11 `installed_by orderdesk`;
- `pg_stat_activity`: `orderdesk_app | PostgreSQL JDBC Driver | 10`.

**Where an AI tool was wrong:** R8 was my U8 design. The Flyway default looked safe, but an empty value is not a missing one, and `.env.example` shipped the empty value. My first R8 test was also too broad. R9 dates from U6.

### Fourth review round (2026-12-28)

The fourth `/code-review` found 1 important problem: with both `image:` and `build: .` in `docker-compose.yml`, `docker compose up -d` ran the last release instead of the checkout. That is how the timed run left a local image tagged `ghcr.io/…:latest-good`. The user said "fix the issues"; I took option A, the one I had recommended. This changes plan Q11 (the prebuilt image is now opt-in).

| # | Fix | Files | Test |
|---|---|---|---|
| R11 | `docker-compose.yml` has `build: .` only. The new `docker-compose.release.yml` adds `image: ${APP_IMAGE:-ghcr.io/…:latest-good}` with `pull_policy: always`. CI validates both files together. README quick start, `.env.example` and `reports/readme-run.md` (whose 343 s is now the default path) were updated. | `docker-compose.yml`, `docker-compose.release.yml` (new), `.github/workflows/ci.yml`, `README.md`, `.env.example`, `reports/readme-run.md` | `F24ReadmeTest.theLocalComposeBuildsTheCheckoutAndTheReleaseFileOptsIntoThePrebuiltImage` (replaces the U8 test that required the image in the local file) |

**Results:** `.\mvnw.cmd -B test`: **Tests run: 621, Failures: 0, Errors: 0, Skipped: 0**, BUILD SUCCESS. No application code changed, so the eval of round 3 (31/31) stands. I did not run the replaced test red before the fix; that step was skipped this round.

**Runtime:** `docker compose config --images` gives `orderdesk-r11-app` (a build of this checkout) for plain `docker compose up -d`, and `ghcr.io/junayed112/orderdesk-app:latest-good` with `-f docker-compose.release.yml`.

**Where an AI tool was wrong:** Q11 was my proposal. I did not see that `image` plus `build` makes the release the default for development too, although the timed run had already shown the symptom (a local image under the registry name).

## Left for the user

- **AWS** (runbook in README › Deployment):
  1. `terraform apply`;
  2. `scripts/put-secrets.sh`;
  3. the GitHub variables and environment;
  4. merge and push to `main`;
  5. make the GHCR packages public;
  6. record the live URL in the README and the three CI run links (blocked, good, rollback).
- **Git:** nothing is committed. Executable bits are not needed because the workflows call `bash scripts/…`. Suggested commits: (1) the eval case 26 fix, (2) U8.
- **Docker leftovers from the checks:**
  - stopped projects `orderdesk-readme`, `orderdesk-prodcheck`, `orderdesk-prodcheck2` and `orderdesk-prodcheck3`;
  - their volumes `orderdesk-readme_pgdata`, `orderdesk-prodcheck_{pgdata,reports,caddy_data,caddy_config}`, `orderdesk-prodcheck2_{…same}`, `orderdesk-prodcheck3_{…same}`;
  - images `local/orderdesk-app:u8check` and `local/orderdesk-payments:d2b55b729164af65`;
  - **a local image tagged `ghcr.io/junayed112/orderdesk-app:latest-good`**, built by the timed run. While it exists, `docker compose up -d` on this machine uses it instead of pulling the real release. Remove it with `docker compose -p orderdesk-readme rm` and then `docker image rm ghcr.io/junayed112/orderdesk-app:latest-good`.
- **Still open, carried forward:** U7 review #2 (an outage alone fails refunds after about a minute); the unexplained single 5xx in load run 2; `spotless:check` on U1 files (Q15).

## Fix after finish (2026-12-28): `put-secrets.sh` on Windows

On Windows, Git Bash rewrote `/orderdesk/prod/<NAME>` into a Windows path before `aws.exe` saw it. So `exists` always failed (`ParameterNotFound`), and every run of `put-secrets.ps1` generated new `DB_PASSWORD` / `DB_APP_PASSWORD`. SSM showed both at version 2 after the user's second run. It did no harm here, because no database existed before the first deploy. After that deploy, another run would have broken the app: the volume keeps its first password.

**Fix:** `export MSYS_NO_PATHCONV=1` in the script (a no-op on Linux).

**Verified:** with the fix, `exists` finds all 4 existing parameters and reports a made-up one as missing; shellcheck is clean. The dry runs and self-tests never call `aws`, which is why they missed it. It is the same family of mistake as the `/tmp` path fix (mistake 10).

## Fix after finish (2026-12-28): the first release failed on the CI runner

The first `release` run (and `ci` on `dev_junayed`) failed in `test`. It was reproduced from a fresh clone of `main` in a Linux container: 621 run, 1 failure, `F18RecoveryRunnerIT.aRefundTheProviderNeverSawIsQueuedAgainAndPaidOnce:66` (expected `SUCCEEDED`, was `APPROVED`).

**Cause:**
- The `StubbedPaymentsTest` subclasses share one PostgreSQL.
- Refunds that other classes left due (log: `aurora/ORD-1043`, `ORD-1004`, `bytekart/ORD-1053`, `aurora/ORD-1055`) were claimed by `runOnce()`, which takes at most 4 a round, instead of the test's own `ORD-1018`.
- The Linux class order put those leftovers first; on Windows they never were. This is the shared-database mistake again (U4, and U8's script ITs).
- My first guess, the background poller racing the test, was wrong: with the pollers off it still failed.

**Fix (tests only):**
- `MoneyTestSupport` parks every APPROVED/SENDING refund of earlier tests before each test (`next_attempt_at` and SENDING leases moved to the year 9999).
- `StubbedPaymentsTest` also switches off the scheduled outbox and recovery, since its tests drive both themselves.

**Verified:**
- Linux from a fresh clone with the fix: `F18RecoveryRunnerIT` 4/4. One `F17OutboxRealMockIT` error was a connect timeout to the mock through my nested-Docker routing (`host.docker.internal`); the same class passed in the first Linux run and on CI.
- Windows: the whole suite; result below.
- **Windows:** `.\mvnw.cmd -B test`: Tests run: 621, Failures: 0, Errors: 0, Skipped: 0, BUILD SUCCESS.

## Fix after finish (2026-12-28): the deploy job could not assume the AWS role

The second release run reached `deploy` and failed with "Could not assume role with OIDC: Not authorized to perform sts:AssumeRoleWithWebIdentity".

**Cause:** the repository uses GitHub's immutable OIDC subjects (`GET /repos/…/actions/oidc/customization/sub`: `use_immutable_subject: true`, `sub_claim_prefix: repo:junayed112@54529889/orderdesk-support-agent@1509633551`). The role trusted only `repo:junayed112/orderdesk-support-agent:…`.

**Fix:** the new variable `github_repo_immutable` (default: the repository's immutable name). The trust condition lists both forms for `environment:production` and `ref:refs/heads/main`.

**Verified:**
- `terraform fmt` + `validate` clean;
- `terraform plan` gives `aws_iam_role.deploy will be updated in-place`, the two immutable lines added, `Plan: 0 to add, 1 to change, 0 to destroy`;
- `F22TerraformTextTest.theDeployTrustAcceptsTheImmutableSubjectForm` passes.

The user runs `terraform apply`.

**Also confirmed:** the `production` environment has custom branch policies (R1 is in place).

**Where an AI tool was wrong:** the plan assumed GitHub's classic subject format and never checked the repository's OIDC settings.
