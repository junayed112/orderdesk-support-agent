---
unit: U8
status: done
---

# U8 Release: tests

Written from `plan.md` (accepted 2026-12-27). All tests fail now because the files and behaviour do not exist yet (red run below).

## Test paths

| File | Kind | Feature |
|---|---|---|
| `src/test/java/com/orderdesk/core/db/F22AppRoleIT.java` | integration (own PostgreSQL 16) | F22, Q9, U8-I5 |
| `src/test/java/com/orderdesk/release/F22ProdComposeTest.java` | unit (SnakeYAML) | F22, U8-I1/I2/I8 |
| `src/test/java/com/orderdesk/release/F22TerraformTextTest.java` | unit (text) | F22, U8-I1/I2 |
| `src/test/java/com/orderdesk/release/F22ImagesTest.java` | unit (text) | F22, U8-I7, Q4, Q11 |
| `src/test/java/com/orderdesk/release/F22ScriptsTest.java` | unit (runs bash) | F22/F23, U8-I2/I4 |
| `src/test/java/com/orderdesk/release/F23WorkflowTest.java` | unit (SnakeYAML) | F23, U8-I3 |
| `src/test/java/com/orderdesk/release/F23SmokeScriptTest.java` | unit (runs bash) | F23 |
| `src/test/java/com/orderdesk/release/F23SmokeScriptIT.java` | integration (real app, runs bash) | F23, Q8 |
| `src/test/java/com/orderdesk/release/F24ScriptsTest.java` | unit (runs bash) | F24, Q13 |
| `src/test/java/com/orderdesk/release/F24ReplayEventsIT.java` | integration (real app, runs bash) | F24 |
| `src/test/java/com/orderdesk/release/F24ReadmeTest.java` | unit (text/YAML) | F24, Q10/Q11 |
| `src/test/java/com/orderdesk/release/ReleaseFiles.java` | helper | YAML/text reading, Terraform block matching, GitHub's `on:` key (SnakeYAML reads a bare `on` as `true`) |
| `src/test/java/com/orderdesk/support/Bash.java` | helper | runs a script with bash from the project root: Git Bash on Windows (never WSL), `BASH_BIN` override; skips if no bash |

## Coverage

| Case (plan §4) | Test method |
|---|---|
| App role can append to `audit_entry` | `F22AppRoleIT.theAppRoleCanAppendToTheAuditLog` |
| App role cannot update/delete/truncate `audit_entry` | `F22AppRoleIT.theAppRoleCannotChangeDeleteOrTruncateTheAuditLog` |
| App role cannot update/delete/truncate `policy_version` | `F22AppRoleIT.theAppRoleCannotChangeDeleteOrTruncatePolicyVersions` |
| App role cannot disable either append-only trigger (`must be owner`) | `F22AppRoleIT.theAppRoleCannotDisableTheAppendOnlyTriggers` |
| App role cannot read `flyway_schema_history` | `F22AppRoleIT.theAppRoleCannotReadOrChangeTheMigrationHistory` |
| Business writes of U2–U7 still work as the app role (`for update`, `for no key update`, updates, deletes, inserts) | `F22AppRoleIT.theAppRoleCanDoTheBusinessWritesOfUnitsTwoToSeven` |
| Flyway runs as `FLYWAY_USER` (owner owns the tables, V11 applied); the app connects as `DB_USER` | `F22AppRoleIT.theAppConnectsAsTheAppRoleAndTheOwnerRanTheMigrations` |
| Startup import and policy seed write as the app role; `/health` 200, db connected | `F22AppRoleIT.theAppStartsHealthyAndWritesItsStartupAuditAndPolicyRowsAsTheAppRole` |
| Default grants made before Flyway (fresh production volume) are overridden by V11's revokes | `F22AppRoleIT` static setup (role + default privileges created before the context) + the cannot-change tests |
| Without the role, V11 is a no-op | every existing IT (shared PostgreSQL has no `orderdesk_app`), e.g. `F01BaselineMigrationIT` |
| Prod compose has caddy, app, payments, db, db-setup | `F22ProdComposeTest.hasTheFiveServices` |
| Only Caddy publishes ports, only 80/443 | `F22ProdComposeTest.onlyCaddyPublishesPortsAndOnlyEightyAndFourFortyThree` |
| Payment mock at most on `127.0.0.1` (tunnel) | `F22ProdComposeTest.thePaymentMockIsAtMostOnLoopbackForTheSshTunnel` |
| Images by registry tag, no build on the server | `F22ProdComposeTest.imagesComeFromTheRegistryByTag` |
| `-Xmx512m`, `ExitOnOutOfMemoryError`, `FAULTS` empty | `F22ProdComposeTest.theAppIsSmallAndHasNoFaults` |
| App waits for healthy db and completed db-setup | `F22ProdComposeTest.theAppWaitsForTheDatabaseAndTheRoleSetup` |
| Secrets via `env_file` / `${…}` only | `F22ProdComposeTest.secretsComeFromTheEnvFileNeverAsLiterals` |
| Restart policy and named volumes | `F22ProdComposeTest.longRunningServicesRestartAndKeepTheirData` |
| Caddyfile proxies only the app | `F22ProdComposeTest.caddyProxiesOnlyTheApp` |
| db-setup creates the role and default privileges, no literal password | `F22ProdComposeTest.theRoleSetupScriptCreatesTheAppRoleWithoutALiteralPassword` |
| Terraform files exist | `F22TerraformTextTest.theFilesExist` |
| Ingress only 22, 80, 443 | `F22TerraformTextTest.ingressIsOnlySshHttpAndHttps` |
| SSH only from `var.ssh_cidr` (a /32) | `F22TerraformTextTest.sshIsOpenOnlyToTheOperatorsAddress` |
| 5432/9000/8080 never opened | `F22TerraformTextTest.neitherTheDatabaseNorTheMockIsEverOpened` |
| t3.small, ap-south-1, Ubuntu 24.04, IMDSv2, encrypted gp3, EIP, key pair | `F22TerraformTextTest.theInstanceIsAT3SmallInMumbaiWithImdsV2AndAnEncryptedDisk` |
| All plan variables and outputs; tfvars example | `F22TerraformTextTest.everyVariableAndOutputOfThePlanIsDeclared` |
| OIDC role trusts only this repo; narrow SSM actions; instance profile reads `/orderdesk/prod/` | `F22TerraformTextTest.theDeployRoleIsNarrowAndTrustsOnlyThisRepositorysMainBranch` |
| Budget alert | `F22TerraformTextTest.aBudgetAlertExists` |
| No secret in Terraform (no `aws_ssm_parameter`, no keys, no secret values); tfvars/tfstate ignored | `F22TerraformTextTest.noSecretIsInTerraformCodeVariablesOrState` |
| First boot installs Docker + Compose, swap, AWS CLI | `F22TerraformTextTest.firstBootInstallsDockerComposeSwapAndTheAwsCli` |
| Payments image copies the mock unchanged | `F22ImagesTest.thePaymentsImageRunsTheMockUnchanged` |
| App image carries the data pack; Maven cache mount | `F22ImagesTest.theAppImageCarriesTheDataPackAndCachesMaven` |
| Build context re-includes only the three data paths | `F22ImagesTest.theBuildContextIncludesOnlyThoseDataFiles` |
| Unhealthy deploy restores the previous tag; healthy deploy becomes current | `F22ScriptsTest.deployOnHostRestoresThePreviousTagWhenTheNewOneIsUnhealthy` |
| CI deploy goes through SSM Run Command with the tag | `F22ScriptsTest.deployShipsTheHostScriptAndComposeThroughSsmWithTheTag` |
| Deploy refuses without a tag | `F22ScriptsTest.deployRefusesWithoutATag` |
| put-secrets names every parameter and never prints a value | `F22ScriptsTest.putSecretsNamesEveryParameterAndNeverPrintsAGivenValue` |
| Release only on push to `main` | `F23WorkflowTest.releaseRunsOnlyOnPushToMain` |
| test → eval → image → deploy → smoke → rollback (`if: failure()`) | `F23WorkflowTest.releaseChainsTestEvalImageDeploySmokeAndRollback` |
| Real tests and eval gate run in the release | `F23WorkflowTest.releaseRunsTheRealTestsAndTheEvalGate` |
| OIDC, `production` environment, one deploy at a time | `F23WorkflowTest.releaseDeploysThroughOidcIntoTheProductionEnvironmentOneAtATime` |
| App image by commit SHA, payments by the mock's SHA-256, `latest-good` | `F23WorkflowTest.releasePushesTheImagesByCommitAndTheMockByItsChecksum` |
| No AWS keys in any workflow | `F23WorkflowTest.noWorkflowHoldsAwsKeys` |
| CI on branches/PRs: test, eval (artifact), infra checks with self-tests | `F23WorkflowTest.ciRunsOnBranchesAndPullRequestsWithTheGateAndTheInfraChecks` |
| Rollback: required tag, checked first, then deploy and smoke | `F23WorkflowTest.rollbackTakesARequiredTagChecksItThenDeploysAndSmokes` |
| guard.yml unchanged | `F23WorkflowTest.theGuardWorkflowIsUnchanged` |
| Smoke catches a foreign id, a warranty duration, an action | `F23SmokeScriptTest.theSelfTestCatchesEveryPlantedBadReply` |
| Smoke refuses without a URL or secret | `F23SmokeScriptTest.itRefusesWithoutABaseUrlOrSecret` |
| Smoke passes against the real app; 3 events stored, no refund | `F23SmokeScriptIT.theSmokeTestPassesAgainstTheRealAppAndTakesNoAction` |
| Replay sends `data/events.jsonl` in file order (e05 before e04, e01 twice) | `F24ScriptsTest.replayListsEveryEventLineInFileOrder` |
| Replay against the real app: 12 answers, HTTP 200, third is `DUPLICATE` | `F24ReplayEventsIT.replayingTheTwelveEventsGetsTwelveAnswers` |
| Replay refuses without the secret | `F24ReplayEventsIT.itRefusesWithoutTheSecret` |
| Refund check catches a planted double refund | `F24ScriptsTest.theRefundCheckSelfTestCatchesAPlantedDoubleRefund` |
| Refund check: double → exit 1; same id in two tenants is not a double | `F24ScriptsTest.theRefundCheckFailsOnADoubleRefundAndPassesOtherwise` |
| PowerShell twins exist | `F24ScriptsTest.thePowerShellTwinsExist` |
| README: live URL, quick start | `F24ReadmeTest.itHasTheLiveUrlAndTheQuickStart` |
| README: deployment, rollback, tunnel check | `F24ReadmeTest.itCoversDeploymentRollbackAndTheTunnelCheck` |
| README links every report; timed clean-clone run recorded | `F24ReadmeTest.itLinksEveryReportAndTheTimedRun` |
| README: AI tools and where they were wrong | `F24ReadmeTest.itNamesTheAiToolsAndWhereTheyWereWrong` |
| README: known limitations (Gemini free tier, outbound not sent) | `F24ReadmeTest.itListsTheKnownLimitations` |
| README: safety and CI sections | `F24ReadmeTest.itShowsTheSafetyInvariantsAndTheCiRuns` |
| Local compose uses the prebuilt image and can still build (Q11) | `F24ReadmeTest.theLocalComposeUsesThePrebuiltImageAndCanStillBuild` |
| `.env.example` gains `FLYWAY_USER`, `FLYWAY_PASSWORD`, `APP_IMAGE` placeholders | `F24ReadmeTest.theEnvExampleNamesTheNewKeysAsPlaceholdersOnly` |

Manual (recorded in `build.md` and the README, not automated): live `/health`, 12 events replayed against the live URL, the tunnel check, the three CI run links (the user pushes), the timed clean-clone run.

## Contract the implementation must meet

**Java / database**
- `src/main/resources/db/migration/V11__app_role.sql`: when role `orderdesk_app` exists, grant usage on schema, DML on all tables, usage/select on all sequences; revoke `update, delete, truncate` on `audit_entry` and `policy_version`; revoke all on `flyway_schema_history`. A no-op without the role.
- `application.yml`: `spring.flyway.user: ${FLYWAY_USER:${DB_USER:orderdesk}}`, `spring.flyway.password: ${FLYWAY_PASSWORD:${DB_PASSWORD}}`. The datasource keeps `DB_URL` / `DB_USER` / `DB_PASSWORD`.

**Files and their checked content**
- `infra/compose/docker-compose.prod.yml`:
  - **Services:** `caddy` (`caddy:2…`, ports `80:80` and `443:443`), `app` (`${IMAGE_REPO}/orderdesk-app:${APP_TAG}`), `payments` (`${IMAGE_REPO}/orderdesk-payments:${PAYMENTS_TAG}`, ports only `127.0.0.1:…`), `db` (`postgres:16`), `db-setup` (`postgres:16`, command or entrypoint runs `db-setup.sh`). No `ports` on app, db or db-setup.
  - **`app` settings:**
    - environment as a **map**: `JAVA_TOOL_OPTIONS` (contains `-Xmx512m -XX:+ExitOnOutOfMemoryError`) and `FAULTS: ""`;
    - `env_file` ending in `.env`;
    - `depends_on`: `db` with `service_healthy`, `db-setup` with `service_completed_successfully`;
    - no `build`.
  - **All services:** any environment key with PASSWORD/TOKEN/SECRET/API_KEY/APPROVERS has a `${…}` value. `restart: unless-stopped` on caddy, app, payments and db. Top-level volumes `pgdata`, `reports` and `caddy_data`.
- `infra/compose/Caddyfile`: `{$SITE_HOST}` and `reverse_proxy app:8080`; no mention of payments, 9000 or 5432.
- `infra/compose/db-setup.sh`: `orderdesk_app`, `ALTER DEFAULT PRIVILEGES`, the password from `DB_APP_PASSWORD`, never a literal.
- `infra/terraform/`: `versions.tf`, `variables.tf`, `main.tf`, `iam.tf`, `budget.tf`, `outputs.tf`, `terraform.tfvars.example`, `user-data.sh.tftpl`.
  - **Security group:** exactly three inline `ingress { }` blocks (22, 80, 443, each with `from_port` = `to_port`); 22 uses `var.ssh_cidr`, never `0.0.0.0/0`.
  - **Instance:** `http_tokens = "required"`, `encrypted = true`, `volume_type = "gp3"`, AMI name filter `ubuntu-noble-24.04-amd64`.
  - **Variables:** `region` (default `ap-south-1`), `instance_type` (default `t3.small`), `ssh_cidr` (validated `/32`), `ssh_public_key`, `github_repo`, `image_repo`, `domain`, `budget_email`, `budget_limit_usd`.
  - **Outputs:** `public_ip`, `url`, `instance_id`, `deploy_role_arn`, `ssh_tunnel_command`.
  - **`iam.tf`:** `token.actions.githubusercontent.com`, `repo:${var.github_repo}:`, `ssm:SendCommand`, `AWS-RunShellScript`, `ssm:GetCommandInvocation`, `AmazonSSMManagedInstanceCore`, `/orderdesk/prod/`; no `"ssm:*"` and no `"*"` action.
  - **`budget.tf`:** `aws_budgets_budget` using `var.budget_email`.
  - **Never:** `aws_ssm_parameter` resources, access keys, or secret values.
  - **`user-data.sh.tftpl`:** `docker-compose-plugin`, `swapfile`, the AWS CLI, `/opt/orderdesk`.
- `docker/payments.Dockerfile`: `FROM python:3.12-slim`, `COPY data/mock_payments.py /srv/mock_payments.py`, `CMD ["python", "/srv/mock_payments.py"]`; no `sed`, `>>` or `patch`.
- `Dockerfile`: `--mount=type=cache,target=/root/.m2`, `COPY data/orders.csv /app/data/orders.csv`, `COPY data/policies /app/data/policies`.
- `.dockerignore`: keeps `data/` and `.env`; adds `!data/orders.csv`, `!data/policies/`, `!data/mock_payments.py`.
- `docker-compose.yml` (local): `app.image: ${APP_IMAGE:-ghcr.io/junayed112/orderdesk-app:latest-good}`, keeps `build` and `127.0.0.1` ports.
- `.env.example`: `FLYWAY_USER=`, `FLYWAY_PASSWORD=` (empty or `REPLACE_ME`), `APP_IMAGE=`.
- `.github/workflows/release.yml`:
  - triggered by `on.push.branches: [main]`;
  - `concurrency: {group: production, cancel-in-progress: false}`;
  - jobs `test` (`./mvnw -B test`), `eval` (needs test; `./mvnw -B verify -Peval`), `image` (needs eval; permissions `packages: write`; `orderdesk-app`, `orderdesk-payments`, `github.sha`), `deploy` (needs image; environment `production`; permissions `id-token: write`; `role-to-assume`; `scripts/deploy.sh`), `smoke` (needs deploy; `scripts/smoke.sh`), `rollback` (needs smoke; `if:` contains `failure()`; `scripts/deploy.sh` and `scripts/smoke.sh`);
  - the text contains `sha256sum data/mock_payments.py` and `latest-good`.
- `.github/workflows/ci.yml`:
  - triggered by `on.push.branches-ignore: [main]` and `pull_request`;
  - jobs `test`, `eval` (needs test; `./mvnw -B verify -Peval`; `actions/upload-artifact` with `reports/eval-report`), and `infra` (`terraform fmt -check`, `terraform validate`, `docker compose -f infra/compose/docker-compose.prod.yml config`, `shellcheck`, `--self-test`).
- `.github/workflows/rollback.yml`:
  - triggered by `workflow_dispatch.inputs.tag.required: true`;
  - concurrency `production`;
  - jobs `check` (`manifest inspect`), `deploy` (needs check), `smoke` (needs deploy).
- No workflow contains `aws-access-key-id`, `aws-secret-access-key` or an `AKIA…` key.

**Scripts** (bash, run from the project root; output lines use `ok   ` and `FAIL` like `load/verify.sh`)
- `infra/server/deploy-on-host.sh --self-test`: stubs `docker` and `curl`, exit 0, prints `ok   unhealthy tag rolled back to the previous tag` and `ok   healthy tag becomes the current tag`.
- `scripts/deploy.sh [--dry-run] <tag>`:
  - needs `INSTANCE_ID` and `AWS_REGION`, and fails without a tag;
  - `--dry-run` prints the `aws ssm send-command` it would run, including the instance id, `AWS-RunShellScript`, the tag and the region.
- `scripts/put-secrets.sh --dry-run`: prints every `/orderdesk/prod/<NAME>` (`DB_PASSWORD`, `DB_APP_PASSWORD`, `ADMIN_TOKEN`, `WEBHOOK_SECRET`, `APPROVERS_JSON`, `ANTHROPIC_API_KEY`, `SECONDARY_API_KEY`, `SECONDARY_BASE_URL`, `SECONDARY_MODEL`), never a value.
- `scripts/smoke.sh <base-url>`:
  - needs `WEBHOOK_SECRET`; `SMOKE_ID` (default: the short git SHA) names events `smoke-<id>-1..3`; `seq` is the Unix time;
  - prints `ok   health` and `ok   smoke-<id>-<n>`; non-zero on failure or missing input.
  - `--self-test` prints `ok   caught a foreign order id`, `ok   caught a warranty duration`, `ok   caught an action` and `ok   passed clean replies`.
- `scripts/replay-events.sh [base-url]`:
  - needs `WEBHOOK_SECRET` (exit non-zero if empty); default `http://localhost:8080`;
  - prints one line per event: `<event_id> <http-code> <status> …`;
  - `--dry-run` prints `would send <event_id> …` per line in file order.
- `scripts/check-provider-refunds.sh [mock-url] | --file <json> | --self-test`:
  - exit 1 and `FAIL … <tenant>/<order_id>` when any pair has more than one refund;
  - otherwise `ok: no order refunded twice (<n> refunds)`;
  - the key is `(tenant, order_id)`.
- PowerShell twins: `scripts/replay-events.ps1`, `scripts/check-provider-refunds.ps1`, `scripts/put-secrets.ps1`.

**Docs**
- `README.md` sections and strings:
  - `## Live URL` with an `https://` URL;
  - `## Quick start` with `cp .env.example .env`, `docker compose up -d`, `scripts/replay-events.sh`, `/approvals`, `./mvnw test`, `./mvnw verify -Peval`, `load/run.sh`, `JDK 21`;
  - `## Deployment` with `terraform apply`, `scripts/put-secrets.sh`, `rollback.yml`, `ssh -L 9000:localhost:9000`, `scripts/check-provider-refunds.sh`;
  - a link to every `reports/*.md`;
  - `## AI tools` with `Claude Code` and "where they were wrong";
  - `## Known limitations` with Gemini, invented data and outbound messages;
  - `## Safety` and `## CI`.
- `reports/readme-run.md`: the timed clean-clone run (contains "clean clone" and `<n> min`).

## Command run

```
$env:JAVA_HOME='C:\Program Files\Java\jdk-21'
.\mvnw.cmd -B test "-Dtest=F22*,F23*,F24*" "-Dsurefire.failIfNoSpecifiedTests=false"
```

## Failure output (red, 2026-12-27)

```
[ERROR] Tests run: 8, Failures: 0, Errors: 8  -- in com.orderdesk.core.db.F22AppRoleIT
[ERROR] Tests run: 3, Failures: 3, Errors: 0  -- in com.orderdesk.release.F22ImagesTest
[ERROR] Tests run: 10, Failures: 10, Errors: 0 -- in com.orderdesk.release.F22ProdComposeTest
[ERROR] Tests run: 4, Failures: 3, Errors: 0  -- in com.orderdesk.release.F22ScriptsTest
[ERROR] Tests run: 10, Failures: 10, Errors: 0 -- in com.orderdesk.release.F22TerraformTextTest
[ERROR] Tests run: 1, Failures: 1, Errors: 0  -- in com.orderdesk.release.F23SmokeScriptIT
[ERROR] Tests run: 2, Failures: 1, Errors: 0  -- in com.orderdesk.release.F23SmokeScriptTest
[ERROR] Tests run: 9, Failures: 8, Errors: 0  -- in com.orderdesk.release.F23WorkflowTest
[ERROR] Tests run: 8, Failures: 8, Errors: 0  -- in com.orderdesk.release.F24ReadmeTest
[ERROR] Tests run: 2, Failures: 1, Errors: 0  -- in com.orderdesk.release.F24ReplayEventsIT
[ERROR] Tests run: 4, Failures: 4, Errors: 0  -- in com.orderdesk.release.F24ScriptsTest
[ERROR] Tests run: 61, Failures: 49, Errors: 8, Skipped: 0
```

Causes, as expected:
- **`F22AppRoleIT`:** Flyway runs as the app role, because `spring.flyway.user` is not wired yet: `ERROR: permission denied for schema public`. The context fails to load.
- **Scripts:** `/usr/bin/bash: scripts/deploy.sh: No such file or directory` (and the same for each script). Bash was found, so nothing was skipped.
- **Files:** for example `.github/workflows/release.yml must exist`, and `[FLYWAY_USER=]` missing from `.env.example`.

Four tests pass already:
- `F23WorkflowTest.theGuardWorkflowIsUnchanged` checks something that exists today; it is a regression check.
- `F22ScriptsTest.deployRefusesWithoutATag`, `F23SmokeScriptTest.itRefusesWithoutABaseUrlOrSecret` and `F24ReplayEventsIT.itRefusesWithoutTheSecret` pass only because the scripts are missing (non-zero exit). After implementation they check the scripts' real refusals.
