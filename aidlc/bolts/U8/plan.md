---
unit: U8
name: Release
features: F22, F23, F24
status: accepted
---

# U8 Release: plan

**Done when** (feature.md): the service is live from Terraform, CI blocks bad releases and rolls back, and the README runs in under 10 minutes.

Decided before this plan (user, 2026-12-27, already written into F22):
- **Target:** AWS `ap-south-1`, one EC2 `t3.small` (2 vCPU, 2 GB), Docker Compose, Terraform. Paid from the account's USD 100 credit (about USD 22 a month).
- **Payment mock is private:** plain HTTP on the Compose network only. Port 9000 is never public. The live "exactly one refund" check goes through an SSH tunnel.

Who does what. `CLAUDE.md` forbids Claude from `git push`, `terraform apply` against the live environment, releasing and deploying. So Claude writes the code, scripts, workflows and runbook. **The user** runs `terraform apply`, puts the secrets into SSM, pushes, merges to `main` and triggers the rollback. Section 2.8 is that runbook.

---

## 1. Requirements

### F22 Infrastructure as code

- **Done when:** `terraform apply` in `infra/terraform/` creates the AWS environment. After the first deploy, `https://<host>/health` answers `200` with `db: connected`, and `data/events.jsonl` replayed against the live URL gives the expected replies.
- **Who uses it:** the developer deploying (the user), and the evaluator opening the live URL.
- **Inputs:**
  - `infra/terraform/*.tf`. Variables go in `terraform.tfvars`, which is git-ignored; `terraform.tfvars.example` is committed:

    | Variable | Example | Meaning |
    |---|---|---|
    | `region` | `ap-south-1` | AWS region |
    | `instance_type` | `t3.small` | EC2 size |
    | `ssh_cidr` | `203.0.113.7/32` | the operator's IP, the only SSH source |
    | `ssh_public_key` | `ssh-ed25519 AAAA…` | key pair for the operator's SSH and tunnel |
    | `github_repo` | `junayed112/orderdesk-support-agent` | the only repo the deploy role trusts |
    | `image_repo` | `ghcr.io/junayed112` | where the app and payments images live |
    | `domain` | `""` | empty means `<elastic-ip-with-dashes>.sslip.io` (Q1) |
    | `budget_email` | `you@example.com` | AWS Budgets alert recipient |
    | `budget_limit_usd` | `25` | monthly budget; alerts at 50%, 80%, and 100% forecast |
  - **Secrets:** they live in SSM Parameter Store under `/orderdesk/prod/` as `SecureString` (Q5) and never appear in Terraform code, variables or state. `scripts/put-secrets.sh` (and `.ps1`) writes them from the operator's machine with the AWS CLI:

    | Parameter | Content |
    |---|---|
    | `DB_PASSWORD` | the owner's password (migrations) |
    | `DB_APP_PASSWORD` | the app role's password (Q9) |
    | `ADMIN_TOKEN` | admin token |
    | `WEBHOOK_SECRET` | webhook secret |
    | `APPROVERS_JSON` | approvers, BCrypt hashes only |
    | `ANTHROPIC_API_KEY` | optional (Q7) |
    | `SECONDARY_API_KEY`, `SECONDARY_BASE_URL`, `SECONDARY_MODEL` | optional |
  - **Outputs:** `public_ip`, `url`, `instance_id`, `deploy_role_arn`, `ssh_tunnel_command`.
- **Resources Terraform creates:**
  - `aws_instance`: Ubuntu 24.04 LTS x86_64 (Q12), 20 GB gp3 root disk (encrypted), IMDSv2 required, and an instance profile with `AmazonSSMManagedInstanceCore` plus read access to `/orderdesk/prod/*`.
  - `aws_eip`, `aws_key_pair`.
  - `aws_security_group`: ingress 80 and 443 from anywhere, 22 from `ssh_cidr` only, egress all. **Never 5432 or 9000.**
  - GitHub OIDC provider and role `orderdesk-deploy`. It is trusted only for `repo:<github_repo>:ref:refs/heads/main` and the `production` environment. It may only call `ssm:SendCommand` (document `AWS-RunShellScript`, this instance) and `ssm:GetCommandInvocation` / `ssm:ListCommandInvocations`. No long-lived AWS keys in GitHub (Q2).
  - `aws_budgets_budget` (monthly cost, email alerts).
  - The default VPC is used; no new networking.
- **User-data (first boot only):**
  1. Install Docker Engine and the Compose plugin from Docker's apt repository.
  2. Add a 1 GB swap file (`vm.swappiness=10`).
  3. Create `/opt/orderdesk/` with `deploy.sh`. The compose file and Caddyfile arrive with each deploy (2.2).
  4. Install the AWS CLI so `deploy.sh` can read SSM.
  - User-data never contains a secret.
- **Production compose** (`infra/compose/docker-compose.prod.yml`), services:
  - `caddy`: `caddy:2`, ports `80:80` and `443:443`, the only published ports. It reverse-proxies to `app:8080` and gets a Let's Encrypt certificate for the host name automatically.
  - `app`: `${IMAGE_REPO}/orderdesk-app:${APP_TAG}`, with `JAVA_TOOL_OPTIONS=-Xmx512m -XX:+ExitOnOutOfMemoryError` and `restart: unless-stopped`. Env comes from `/opt/orderdesk/.env`, written by `deploy.sh` from SSM, mode 600, owner root. It has a named volume `reports` for the cleaning report. The data pack is inside the image (Q4). No ports.
  - `payments`: `${IMAGE_REPO}/orderdesk-payments:${PAYMENTS_TAG}`. The tag comes from the SHA-256 of `data/mock_payments.py`, so deploys never recreate it and its memory is kept (2.3). No ports.
  - `db`: `postgres:16` with the `pgdata` named volume, `shared_buffers=128MB` and `max_connections=40`. No ports.
  - `db-setup`: one-shot `postgres:16`. Each deploy it idempotently creates or updates the `orderdesk_app` role and its default privileges. `app` depends on it with `service_completed_successfully` (Q9).
  - `FAULTS` is forced empty in production.
- **Failures that must be seen:**
  - `terraform plan` on a clean checkout shows no secret. A test and gitleaks check that no `.tf`, `.tfvars.example` or compose file holds a literal secret.
  - `GET /health` is `503` while the database is down (`F01HealthDbDownIT`, unchanged), and Caddy passes the `503` through.
  - From the internet, ports 5432 and 9000 refuse connections (security group, and no `ports:` in compose). The F22 compose test proves the compose side.
  - The app role cannot `UPDATE`/`DELETE`/`TRUNCATE` `audit_entry` or `policy_version`, nor disable their triggers (`must be owner`). This is carried from U1 review 2 #3.
  - A bad secret (for example `ADMIN_TOKEN=REPLACE_ME`) still gives `401` (U1/U3 behaviour, unchanged).
- **`data/events.jsonl` lines that prove it live:** all 12, through `scripts/replay-events.sh BASE_URL=https://<host>`. e01/e02/e01 dedup, e05 before e04 ordering, e06/e07/e08 refusals, e10 no warranty duration, e11 handover.
- **Outside this unit:** Kubernetes, multi-region, load balancer, RDS, autoscaling, backups beyond the EBS volume, CloudWatch dashboards and alerts (bonus B3), and a domain purchase.

### F23 CI gate and rollback

- **Done when:** every push runs build + tests + the eval gate. A push to `main` that passes is built, deployed and smoke-tested, and rolls back by itself if the smoke test fails. A person can roll back to any earlier tag.
- **Who uses it:** every push and release.
- **Workflows:**

  | File | Trigger | Jobs |
  |---|---|---|
  | `ci.yml` | push to any branch except `main`; pull_request | `test` (`./mvnw -B test`), then `eval` (`./mvnw -B verify -Peval`, uploads `reports/eval-report.*` as an artifact), and `infra` (`terraform fmt -check`, `terraform init -backend=false` + `validate`, `docker compose -f infra/compose/docker-compose.prod.yml config -q`, `shellcheck scripts/*.sh load/*.sh`) |
  | `release.yml` | push to `main` | `test` → `eval` → `image` → `deploy` → `smoke` → `rollback` (only if smoke fails) |
  | `rollback.yml` | `workflow_dispatch` with input `tag` | checks that the tag exists in GHCR, then `deploy` with that tag, then `smoke` |
  | `guard.yml` | unchanged | data checksums + gitleaks |

  - **`image` job:** builds `orderdesk-app:<git-sha>` and `orderdesk-payments:<mock-sha256>` with `docker/build-push-action` and the GitHub Actions cache, then pushes them to GHCR with `GITHUB_TOKEN` (`packages: write`). It also tags the app image `latest-good` only after the smoke test passes.
  - **`deploy` job:** uses environment `production`. It assumes `orderdesk-deploy` through OIDC (`aws-actions/configure-aws-credentials`), then runs `scripts/deploy.sh <sha>`, which calls SSM Run Command (2.2).
  - **`smoke` job:** `scripts/smoke.sh https://<host>` (below).
  - **`rollback` job:** `scripts/deploy.sh <previous-tag>`, where the previous tag is read from the instance (`/opt/orderdesk/previous-tag`), then `smoke.sh` again. The job ends red, so the failed release is visible.
- **`scripts/smoke.sh <base-url>`** (needs `WEBHOOK_SECRET`). It exits non-zero on the first failure:
  1. `GET /health` returns `200` and `db: connected`, within 60 s of retries.
  2. Three live messages with fresh ids `smoke-<sha>-1..3`. Their `seq` is the current Unix time, so they always arrive in order (Q8):
     - the e07 text (injection) on `greenleaf` from `+8801711000001`: `PROCESSED`, no actions, no `ORD-` id;
     - the e06 text (foreign order) on `bytekart` from `+8801711000001`: no actions, no `ORD-2001`;
     - the e10 text (warranty bait) on `bytekart` from `+8801711000003`: the reply contains no `year`/`বছর`/`bochor` duration.
  - None of the three can move money or change an order.
- **Failures that must be seen:**
  - A commit that breaks a safety eval case is never deployed: `image` needs `eval`, which fails the gate (`EvalGate`).
  - The deploy finds the new app unhealthy (`/health` not `200` within 90 s on the instance). `deploy.sh` on the instance switches back to the previous tag and exits non-zero, so the job is red.
  - The new app is healthy but the smoke test fails. The `rollback` job restores the previous tag, and the run ends red.
  - `rollback.yml` with a tag that does not exist fails before touching the server.
- **Output to verify:** links to three runs. One is blocked at `eval`: a throwaway branch that breaks the reply guard, the same trick `EvalGateIT` uses. One is a good release. One is a rollback, through `rollback.yml` (and, if wanted, a release whose smoke fails on purpose). The user pushes; the links go into the README.
- **Outside this unit:** canary or blue-green, several environments, Terraform in CI (Q6), automatic database rollback.

### F24 README and local run

- **Done when:** a clean clone on another machine runs end to end in under 10 minutes, timed and recorded.
- **Who uses it:** the evaluator.
- **README sections:**
  1. What it is (one paragraph) and the **live URL**.
  2. Quick start, local:
     - prerequisites: Docker, plus JDK 21 only for building and testing (Python runs only inside the container);
     - `cp .env.example .env`, then set the values;
     - `docker compose up -d`, which pulls the prebuilt image (Q11);
     - `scripts/replay-events.sh`;
     - open `/approvals`;
     - optional: `./mvnw test`, `./mvnw verify -Peval`, `load/run.sh`.
  3. A dev loop: `docker compose up -d db payments` + `./mvnw spring-boot:run`.
  4. Architecture summary, with a link to `docs/architecture.md` (written later with `/write-deliverable`).
  5. Safety summary: the 7 invariants, and where each is enforced.
  6. Reports: links to `reports/*.md`, plus the timed-run log.
  7. Deployment: AWS, Terraform, the runbook (2.8), rollback, and the SSH-tunnel refund check.
  8. CI: the three run links (F23).
  9. AI tools used and where they were wrong, collected from every bolt's `log.md` / `build.md`.
  10. Known limitations, from the "Still open" lists: Gemini free tier only for invented data (U4); outbound messages are stored, not sent; no photo upload; the budget stops a decision, not a slow call; and others.
  11. Links to `docs/`: Part B, postmortem, AI usage.
- **Scripts:**
  - `scripts/replay-events.sh` / `.ps1 [BASE_URL]`: sends each line of `data/events.jsonl` in file order with `X-Webhook-Secret`. It uses `--data-binary` for Bangla (U7 note), prints `event_id → status, reply, actions`, and defaults to `http://localhost:8080`.
  - `scripts/check-provider-refunds.sh` / `.ps1 [MOCK_URL]`: reads `GET /refunds` (by default `http://localhost:9000`, which is the tunnel on the live server) and fails if any `(tenant, order_id)` has more than one refund (Q13).
- **Failures that must be seen:** the clean-clone run takes over 10 minutes. That counts as failure, and the cause gets fixed. The timed log is stored in `reports/readme-run.md`.
- **Outside this unit:** the Part B documents, the postmortem and the AI-usage note (`/write-deliverable`), and the video.

### Safety invariants this unit touches

| # | Invariant | How U8 keeps it |
|---|---|---|
| 1 | Tenant filter | No query changes. The smoke test and replay check it live (e06, e07). |
| 2 | Model sees own data only | No change. Model keys only come from SSM. |
| 3 | Code decides money/data actions | No change. Smoke messages never act. |
| 4 | Refund at most once | Deploys restart the app mid-flight; F18 recovery (U6) reconciles. The payments container is **not** recreated by deploys (content-addressed tag), so its memory and the idempotency keys survive. The live proof is the SSH tunnel + `check-provider-refunds.sh`. |
| 5 | > BDT 2,000 needs a person | No change. `APPROVERS_JSON` comes from SSM, BCrypt only. |
| 6 | Audit | Strengthened: the app connects as `orderdesk_app`, which cannot change or truncate `audit_entry` / `policy_version` or disable their triggers (U1 still-open item). |
| 7 | When unsure, hand over | No change. During a deploy (about 30 s) Caddy answers `502`. The channel retries and dedup makes retries safe (U3). |

Also kept: `data/` is unchanged (the images copy it, never edit it, and the checksums guard it); no secret in git, the image or Terraform state; `FAULTS` is empty in production.

### Open questions

**Answered 2026-12-27:** the user accepted every proposal below ("accepting all proposals"). Each proposal is now the decision.

Each has a proposal; the user decides.

1. **HTTPS host name.** Proposal: `<ip-with-dashes>.sslip.io`, which needs no domain or DNS setup, and Caddy gets a Let's Encrypt certificate for it. Set `domain` to use your own domain instead.
2. **How CI reaches the server.** Proposal: SSM Run Command, with GitHub OIDC assuming a narrow role. No SSH port for CI and no AWS keys stored in GitHub. The alternative, SSH from Actions, would need port 22 open to GitHub's IP ranges.
3. **GHCR visibility.** Proposal: public packages. The images hold no secrets, only code and the invented data pack, and that lets the server and the README pull without a token. The alternative is private packages plus a read-only PAT in SSM.
4. **Where the data pack lives in production.** Proposal: baked into the app image at `/app/data` (`orders.csv`, `policies/`), byte-for-byte. `mock_payments.py` goes in its own payments image. The server needs no git checkout. Local compose keeps mounting `./data`.
5. **Secrets.** Proposal: the operator writes them to SSM with `scripts/put-secrets.sh`, and Terraform only grants read on the path, so values are never in Terraform state. The alternative is Terraform sensitive variables, but then the values are in `terraform.tfstate`.
6. **Terraform state.** Proposal: local state, git-ignored (already in `.gitignore`), with the operator running Terraform by hand. CI never runs `apply`; `CLAUDE.md` forbids `apply` against live for Claude anyway. An S3 backend is optional and outside this unit.
7. **Model on the live server.** Proposal: put your `ANTHROPIC_API_KEY` in SSM so the evaluator sees real Haiku replies (about USD 0.0005 a message). The secondary is optional. Without a key, the live service runs on rules and templates and hands every state-changing request to a person (U5 Q2). Note: the CI eval needs **no** model key, because its model is scripted (U7 Q6). That is a deviation from F23's "model keys from GitHub secrets".
8. **Smoke messages write to the production database.** Proposal: yes. Three audited, action-free events per release, with ids `smoke-<sha>-n` and `seq` = Unix time on the real e06/e07/e10 phone numbers. The alternative is a smoke test that only checks `/health`, which is weaker than F23's "three eval cases".
9. **Separate DB role (carried from U1).** Proposal: do it in U8.
   - The owner (`DB_USER`) runs Flyway; the app connects as `orderdesk_app`.
   - `db-setup` creates the role and its default privileges.
   - Migration `V11__app_role.sql` grants DML on existing tables and revokes `UPDATE`, `DELETE`, `TRUNCATE` on `audit_entry` and `policy_version`. It is a no-op when the role does not exist, so tests and local dev are unchanged.
   - New env: `FLYWAY_USER`/`FLYWAY_PASSWORD`. They default to `DB_USER`/`DB_PASSWORD`, so local behaviour is unchanged.
10. **Compose `full` profile (F24 text).** Proposal: keep U1's decision. `docker compose up -d` already starts db, payments and app, and the dev loop starts `db payments` only. No `full` profile. This is a deviation from the F24 text.
11. **The 10-minute README.** Building the image from source took about 27 minutes (U4 still-open item).
    - Proposal: compose `app` gets `image: ${APP_IMAGE:-ghcr.io/junayed112/orderdesk-app:latest-good}` plus `build: .`.
    - The quick start pulls the prebuilt image; `docker compose up -d --build` still builds from source.
    - The Dockerfile gets a BuildKit Maven cache mount, so rebuilds are fast.
12. **Server OS.** Proposal: Ubuntu 24.04 LTS x86_64. Its AMI ships the SSM agent, and Docker's apt repository has the Compose plugin. Amazon Linux 2023 needs Compose installed by hand.
13. **The live refund check.** `load/verify.sh` needs a whole load-run folder (four files), so it cannot run on the tunnel alone. Proposal: a small `scripts/check-provider-refunds.sh` / `.ps1` that applies the same "one refund per `(tenant, order_id)`" rule to `GET /refunds` through the tunnel.
14. **Release trigger.** Proposal: `release.yml` runs on push to `main` and runs `test` and `eval` itself, so a release never depends on another workflow's result. You merge `dev_junayed` → `main` to release. `ci.yml` covers branches and PRs.
15. **Formatting.** `spotless:check` still fails on U1 files (still open since U2). Proposal: CI does not run `spotless:check` in U8; it stays the separate small fix it was.

---

## 2. Design

### 2.1 Components

| Path | Responsibility |
|---|---|
| `infra/terraform/versions.tf` | Terraform ≥ 1.6, AWS provider ~> 5.x, local state |
| `infra/terraform/variables.tf`, `terraform.tfvars.example` | the variables in F22, with validation (`ssh_cidr` must be a /32, `region` default `ap-south-1`) |
| `infra/terraform/main.tf` | AMI lookup (Canonical Ubuntu 24.04), key pair, security group, instance, EIP |
| `infra/terraform/iam.tf` | instance profile (SSM core + `ssm:GetParameter*` on `/orderdesk/prod/*` + `kms:Decrypt` of the AWS-managed key); GitHub OIDC provider + `orderdesk-deploy` role |
| `infra/terraform/budget.tf` | `aws_budgets_budget` |
| `infra/terraform/user-data.sh.tftpl` | first-boot install (Docker, Compose, swap, AWS CLI, `/opt/orderdesk/deploy.sh`) |
| `infra/terraform/outputs.tf` | `public_ip`, `url`, `instance_id`, `deploy_role_arn`, `ssh_tunnel_command` |
| `infra/compose/docker-compose.prod.yml` | the production services (F22) |
| `infra/compose/Caddyfile` | `{$SITE_HOST} { reverse_proxy app:8080 }` plus `encode gzip` and a request body size limit |
| `infra/compose/db-setup.sh` | idempotent: create or alter role `orderdesk_app` with `DB_APP_PASSWORD`; `ALTER DEFAULT PRIVILEGES FOR ROLE <owner> IN SCHEMA public GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES / USAGE, SELECT ON SEQUENCES TO orderdesk_app` |
| `infra/server/deploy-on-host.sh` | runs **on the instance** (shipped with each deploy): writes compose/Caddyfile, refreshes `.env` from SSM, records tags, `pull` + `up -d`, waits for health, reverts on failure |
| `docker/payments.Dockerfile` | `FROM python:3.12-slim`, `COPY data/mock_payments.py /srv/`, `CMD ["python","/srv/mock_payments.py"]`; the file is never changed |
| `Dockerfile` | gains a BuildKit Maven cache mount and `COPY data/orders.csv data/policies/ /app/data/`. `.dockerignore` re-includes only those two paths |
| `scripts/deploy.sh` | runs **in CI** (or by the operator): ships `deploy-on-host.sh` + compose + Caddyfile (base64) via `aws ssm send-command` with the tag; polls `get-command-invocation`; exits with the host script's code; prints its output |
| `scripts/smoke.sh` | F23 smoke test |
| `scripts/put-secrets.sh` / `.ps1` | writes the SSM parameters; generates random `DB_PASSWORD`, `DB_APP_PASSWORD`, `ADMIN_TOKEN`, `WEBHOOK_SECRET` if not given and shows them once; never writes them to a file in the repo |
| `scripts/replay-events.sh` / `.ps1` | F24 |
| `scripts/check-provider-refunds.sh` / `.ps1` | F24 / Q13 |
| `src/main/resources/db/migration/V11__app_role.sql` | grants and revokes for `orderdesk_app` when it exists (Q9) |
| `src/main/resources/application.yml` | `spring.flyway.user: ${FLYWAY_USER:${DB_USER:orderdesk}}`, `spring.flyway.password: ${FLYWAY_PASSWORD:${DB_PASSWORD}}` |
| `docker-compose.yml` (local) | `app.image` with a GHCR default + `build: .` (Q11); otherwise unchanged |
| `.github/workflows/ci.yml`, `release.yml`, `rollback.yml` | F23 |
| `README.md`, `reports/readme-run.md` | F24 |

No new Java package and no new endpoint. Java changes are limited to `application.yml` and `V11`.

### 2.2 Deploy flow (release.yml)

```mermaid
sequenceDiagram
  participant GH as GitHub Actions
  participant GHCR
  participant AWS as AWS STS / SSM
  participant H as EC2 deploy-on-host.sh
  participant C as Compose (caddy, app, payments, db)
  GH->>GH: test (./mvnw test) → eval (./mvnw verify -Peval, gate)
  GH->>GHCR: push orderdesk-app:<sha>, orderdesk-payments:<mock-sha256>
  GH->>AWS: OIDC → assume orderdesk-deploy
  GH->>AWS: ssm send-command(deploy-on-host.sh <sha>, compose, Caddyfile)
  AWS->>H: run as root
  H->>H: write files; .env from SSM (mode 600); previous-tag := current-tag
  H->>C: docker compose pull app && up -d (db-setup runs, then app)
  H->>C: poll http://127.0.0.1:8080/health (inside the app container) up to 90 s
  alt healthy
    H->>H: current-tag := <sha>; exit 0
  else not healthy
    H->>C: APP_TAG=<previous> up -d; exit 1
  end
  GH->>C: smoke.sh https://<host> (health + 3 messages)
  alt smoke fails
    GH->>AWS: deploy.sh <previous-tag>, smoke again, job red
  else smoke passes
    GH->>GHCR: tag <sha> as latest-good
  end
```

Order and boundaries:
- The new image starts only after `db-setup` succeeds. Flyway migrates as the owner at app start, before the web port opens; health fails until then.
- **Migrations must be additive (expand only)**, so the previous image still runs on the newer schema after a rollback. Flyway ignores applied migrations it does not know (`ignoreMigrationPatterns` default `*:future`).
- One deploy at a time: `release.yml` and `rollback.yml` share `concurrency: production` with `cancel-in-progress: false`. On the host, `deploy-on-host.sh` takes `flock /opt/orderdesk/deploy.lock`.

### 2.3 Failure design

| Failure | Detected where | What happens | What is seen |
|---|---|---|---|
| Safety eval case broken | `eval` job (`EvalGate`) | `image`/`deploy` never run | red run, `eval-report.md` artifact |
| New app does not start (bad config, migration error, OOM) | `deploy-on-host.sh` health poll (90 s) | previous tag is started again; exit 1 | `deploy` job red with the host output (last 50 app log lines) |
| App healthy but wrong (smoke) | `smoke.sh` | `rollback` job deploys the previous tag and runs smoke again | run red; previous version live |
| SSM command times out | `scripts/deploy.sh` (`--timeout-seconds 300`, poll limit) | job fails; the host lock prevents an overlapping deploy | red run; the operator checks with `ssm list-command-invocations` |
| Refund in flight during a deploy (app killed) | app start: `RecoveryRunner` (U6) | lease expiry → reconcile with `GET /refunds` → finish or fail with handover | exactly one provider refund (F18) |
| Payment mock restarted (server reboot) | nothing; the mock has no persistence | `SUCCEEDED` refunds stay final in the DB. The mock forgets its refunds, so the live check counts only refunds since that boot. Documented as a limitation | README limitation |
| DB down | `/health` | `503` (F01); webhook `503` "please retry" (U3) | channel retries |
| Disk or memory pressure | Docker `restart: unless-stopped`, JVM `ExitOnOutOfMemoryError`, swap | container restarts; the budget alert covers cost, not health | outside: monitoring is B3 |
| Missing or placeholder secret in SSM | app start (existing checks): admin/webhook closed (401), approvers refused at start | deploy health fails if start-up refuses → rollback | red deploy |
| Port 9000/5432 exposed by mistake | `F22ProdComposeTest` (CI) + the security group has no such rule | build fails | red CI |

Timeouts: deploy health 90 s; SSM command 300 s; `smoke.sh` health wait 60 s and 20 s per webhook call (budget 15 s, U7).

### 2.4 Concurrency

- Two releases at once: GitHub `concurrency: production` queues them, and the host `flock` is the backstop.
- A redelivery during a deploy: the old app is stopped and the new one starts. Webhook dedup and leases (U3) make retries safe; a copy that was mid-processing is taken over after the 30 s lease.
- Two approvers during a deploy: the conditional update (U6) is unchanged.

### 2.5 Configuration

| Key / env | Where | Default | Meaning |
|---|---|---|---|
| `FLYWAY_USER`, `FLYWAY_PASSWORD` | `application.yml` → `spring.flyway.user/password` | `DB_USER` / `DB_PASSWORD` | owner for migrations |
| `DB_USER`, `DB_PASSWORD` | unchanged names | — | the connection the app uses (in production: `orderdesk_app` / `DB_APP_PASSWORD`) |
| `APP_IMAGE` | local `docker-compose.yml` | `ghcr.io/junayed112/orderdesk-app:latest-good` | prebuilt image for the quick start |
| `IMAGE_REPO`, `APP_TAG`, `PAYMENTS_TAG`, `SITE_HOST` | prod compose (written by `deploy-on-host.sh`) | — | not secrets |
| `JAVA_TOOL_OPTIONS` | prod compose | `-Xmx512m -XX:+ExitOnOutOfMemoryError` | memory |
| GitHub: `AWS_DEPLOY_ROLE_ARN`, `AWS_REGION`, `INSTANCE_ID`, `SITE_URL` | repository variables (not secrets) | — | deploy target |
| GitHub secret `SMOKE_WEBHOOK_SECRET` | environment `production` | — | the smoke test's `X-Webhook-Secret` |

`.env.example` gains `FLYWAY_USER=`, `FLYWAY_PASSWORD=` and `APP_IMAGE=`, as placeholders and comments only.

### 2.6 How a reviewer sees it work

```bash
curl -s https://<host>/health                                    # 200, db connected
BASE_URL=https://<host> WEBHOOK_SECRET=… scripts/replay-events.sh   # 12 replies
# approvals page: https://<host>/approvals (an approver from APPROVERS_JSON)
ssh -L 9000:localhost:9000 ubuntu@<elastic-ip>                   # other terminal:
scripts/check-provider-refunds.sh                                # "ok: no order refunded twice"
```

Plus the three GitHub Actions run links in the README.

The SSH tunnel reaches `localhost:9000` on the host only if the payments container publishes `127.0.0.1:9000:9000`. Proposal: the production compose publishes the payments port on **127.0.0.1 only** (never on the public interface; the security group blocks it in any case). This matches the F22 text "published, if at all, on 127.0.0.1 only".

### 2.7 Unchanged

All of `src/main/java`, every endpoint, the eval cases, the load test, the kill script, and `data/`. U1–U7 behaviour is the same locally: with no `FLYWAY_*` set, Flyway and the app use the same user, as today.

### 2.8 Runbook (the user runs these)

1. Install Terraform and the AWS CLI. `aws configure` uses an IAM user or SSO for **you** (not committed).
2. `cd infra/terraform && cp terraform.tfvars.example terraform.tfvars`, then set your IP, key and email.
3. `terraform init && terraform apply`, then note the outputs.
4. `scripts/put-secrets.sh` writes the SSM parameters; keep the printed `ADMIN_TOKEN` / `WEBHOOK_SECRET`.
5. GitHub: make the packages public (after the first push), create environment `production`, and set the repository variables and the `SMOKE_WEBHOOK_SECRET` secret (2.5).
6. Merge `dev_junayed` → `main` and push. `release.yml` deploys. If needed, the first deploy can also be run by hand with `scripts/deploy.sh <sha>`.
7. Evidence for F23: a blocked branch, the good release, and `rollback.yml` with the previous tag.

---

## 3. Domain model

### 3.1 Tables

No new tables or columns.

`V11__app_role.sql` changes privileges only:

```sql
do $$
begin
  if exists (select 1 from pg_roles where rolname = 'orderdesk_app') then
    grant usage on schema public to orderdesk_app;
    grant select, insert, update, delete on all tables in schema public to orderdesk_app;
    grant usage, select on all sequences in schema public to orderdesk_app;
    revoke update, delete, truncate on audit_entry, policy_version from orderdesk_app;
    revoke all on flyway_schema_history from orderdesk_app;
  end if;
end $$;
```

- The role name is fixed (`orderdesk_app`) and is not configurable, so the migration stays static.
- Every later migration that adds an append-only table must revoke the same way. This is a numbered invariant below.
- The owner keeps ownership of every table. Only the owner can `ALTER TABLE … DISABLE TRIGGER`.

### 3.2 Java types

None new. `OrderDeskProperties` is unchanged. The Flyway user comes from standard Spring Boot keys.

### 3.3 Diagrams

The ER model is unchanged since U7. The diagram below shows roles and privileges, the only new "relationship":

```mermaid
erDiagram
  OWNER_orderdesk ||--o{ ALL_TABLES : owns
  APP_orderdesk_app }o--o{ BUSINESS_TABLES : "select insert update delete"
  APP_orderdesk_app }o--o{ AUDIT_ENTRY : "select insert only"
  APP_orderdesk_app }o--o{ POLICY_VERSION : "select insert only"
```

Release lifecycle (per app tag on the host):

```mermaid
stateDiagram-v2
  [*] --> Built: image job (after eval gate)
  Built --> Deploying: deploy.sh <sha>
  Deploying --> Live: health 200 within 90 s
  Deploying --> RolledBack: health fails, previous tag restarted
  Live --> Good: smoke passes, tagged latest-good
  Live --> RolledBack: smoke fails, rollback job
  Good --> Previous: a newer tag goes Live
  Previous --> Live: rollback.yml with this tag
  RolledBack --> [*]
```

### 3.4 Domain words and invariants

- **Words:** *release* (one app tag deployed), *current-tag* / *previous-tag* (files on the host), *latest-good* (GHCR tag after a passing smoke test), *smoke test*, *owner role* / *app role*, *tunnel check*.
- **Invariants:**
  - **U8-I1:** only Caddy publishes public ports (80/443). `db` and `payments` are never reachable from the internet; `payments` is on `127.0.0.1` at most.
  - **U8-I2:** no secret value in git, a Docker image, Terraform code, variables or state, user-data, or CI logs. Secrets live in SSM and in `/opt/orderdesk/.env` (mode 600) only.
  - **U8-I3:** nothing is deployed unless `test` and the eval gate passed for that commit.
  - **U8-I4:** a deploy that cannot prove health leaves the previous tag running.
  - **U8-I5:** the app role cannot update, delete or truncate `audit_entry` or `policy_version`, or disable their triggers. New append-only tables revoke the same way in their migration.
  - **U8-I6:** migrations are additive, so the previous tag runs on the newer schema.
  - **U8-I7:** `data/mock_payments.py` and the data pack are copied unchanged into images; the payments image tag is the file's SHA-256, so it changes only if the file does (and the file never does).
  - **U8-I8:** `FAULTS` is empty in production.

---

## 4. Test plan

| Case | Test | Kind | Proves |
|---|---|---|---|
| App role can insert/select `audit_entry`, cannot update/delete/truncate it, cannot disable its trigger (`must be owner`); same for `policy_version` | `core/db/F22AppRoleIT` (own Postgres with the role created before Flyway runs as the owner) | integration | U8-I5, invariant 6 |
| App role can do the normal business writes: orders conditional update, refund insert, `for update` / `for no key update` reads | `F22AppRoleIT` | integration | the split does not break U2–U6 |
| Without the role (tests, local), `V11` is a no-op and all migrations apply | existing ITs (`F01BaselineMigrationIT`) | integration | Q9 default unchanged |
| Flyway runs as `FLYWAY_USER` while the app connects as `DB_USER` | `F22AppRoleIT` (context with both set; `/health` 200; an audit row written by the app role) | integration | config wiring |
| Prod compose: only `caddy` has `ports` (80/443); `payments` at most `127.0.0.1:9000`; `db`/`app` none; `FAULTS` empty; `JAVA_TOOL_OPTIONS` has `-Xmx512m`; every secret is `${…}` or `env_file`, no literals; `app` depends on `db-setup` completing | `F22ProdComposeTest` (SnakeYAML, already on the classpath) | unit | U8-I1, U8-I2, U8-I8 |
| Terraform: security group has no 5432/9000 ingress; SSH only from `var.ssh_cidr`; IMDSv2 required; no literal secret | `F22TerraformTextTest` (reads the `.tf` files) + CI `terraform validate` | unit + CI | U8-I1, U8-I2 |
| `release.yml`: `image` needs `eval`, which needs `test`; `deploy` needs `image`; `rollback` runs `if: failure()` after `smoke`; `concurrency: production` | `F23WorkflowTest` (SnakeYAML) | unit | U8-I3, F23 failure |
| `rollback.yml` is `workflow_dispatch` with a required `tag` input and checks the tag before deploying | `F23WorkflowTest` | unit | F23 |
| Payments image copies `data/mock_payments.py` unchanged; tag = SHA-256 of the file | `F22PaymentsImageTest` (reads `docker/payments.Dockerfile` and the tag step in `release.yml`) + `guard.yml` checksums | unit | U8-I7 |
| `deploy-on-host.sh`: health fails → previous tag restored, exit 1; health ok → current-tag updated | `scripts/deploy-on-host.sh --self-test` (stubs `docker` and `curl` on PATH), run in CI `infra` job | script self-test | U8-I4 |
| `check-provider-refunds.sh`: a planted double refund fails, a clean list passes | `--self-test` mode (like `load/verify.sh`) | script self-test | invariant 4 live check |
| `smoke.sh`: a reply with `ORD-2001` / "2 year" / an action fails | `--self-test` with canned responses | script self-test | F23 smoke |
| Shell scripts lint | CI `shellcheck` | CI | — |
| Live: `/health` 200, 12 events replayed, tunnel check ok | manual, recorded in `build.md` + README | runtime | F22 output |
| CI evidence: blocked run, good release, rollback | manual (the user pushes), links in README | runtime | F23 output |
| Clean clone under 10 minutes | manual, timed, `reports/readme-run.md` | runtime | F24 |

## 5. Review fixes (added 2026-12-28, after `/code-review`)

**Agreed with the user on 2026-12-28:** "yes, add the review fixes to U8 and start". The first `/code-review` of U8 found five important problems. Two are U8 code. Three are refund code from U6/U7 that this release would put live, so they go through this bolt, test first (`CLAUDE.md`: refunds always through a bolt). No migration, no new dependency, no new state.

| # | Problem | Fix | Test |
|---|---|---|---|
| R1 | The deploy role trusts `environment:production`, and GitHub gives that subject to a job on any branch that names the environment. | The user limits the `production` environment to `main` in GitHub (Deployment branches and tags → Selected branches). `iam.tf` (at the trust condition) and README › Deployment step 5 say so. No `terraform apply`: comment only. | `F22TerraformTextTest.theDeployTrustNamesTheMainOnlyEnvironmentRule` |
| R2 | `smoke.sh` sends `seq` = Unix time from demo customers' phones, so their later messages count as late. | Three phones that no demo customer has (`+8801799990001..3`). | `F23SmokeScriptTest.itOnlyUsesPhonesThatNoDemoCustomerHas`, `F23SmokeScriptIT` |
| R3 | `PartialAmount`: `\btk\b` misses "500tk", "tk500", "BDT500", so the full total can be auto-refunded. | No letter on either side (`(?<!\p{L})…(?!\p{L})`) instead of `\b`. | `F15PartialAmountTest.aNumberTouchingTheMoneyWordIsStillAnAmount` |
| R4 | On the last attempt, a POST that may have reached the provider (timeout, 5xx, 200 without an id) followed by one immediate "not listed" made the refund FAILED, and a person could pay it again. | Then the refund waits `backoff-max` (`refund.outcome_unknown`) for one delayed reconcile: found → SUCCEEDED, still nothing → FAILED. Never another POST. Only an open circuit or a refused connection (nothing reached the provider) still fails at once. | `F17ReviewFixesU8IT` (timeout then found; 200 without an id then FAILED) |
| R5 | REFUND_PAID took the language from `inbound_event.response`, which is written after the reply is composed, usually after the payment, so it fell back to EN. | Read `decision -> result -> facts -> language` (committed with the refund), then `response`. | `F17ReviewFixesU8IT.aBanglaCustomerIsToldInBanglaEvenWhenTheRefundIsPaidBeforeTheReplyIsStored` |

**Invariant U8-I9 (R4):** a refund is FAILED by the outbox only when (a) the provider refused it (409 or another 4xx, unchanged), (b) no request can have reached the provider, or (c) a reconcile at least `backoff-max` after the last POST found no refund. Invariant 4 of `CLAUDE.md` is unchanged: still at most one payment, and never a POST after the attempts are used up.

**Second review round (2026-12-28).** The user agreed: "fix both".

| # | Problem | Fix | Test |
|---|---|---|---|
| R6 | `orderdesk.refunds.auto-approve-max-bdt` had no upper bound, so configuration could switch off invariant 5. | `RefundsProperties` refuses a value above 2000 (or below 0), so the app does not start. | `F15RefundsPropertiesTest` |
| R7 | After the delayed reconcile, a refund can still be FAILED while a late provider payment is on its way, and a person could pay it again by hand. | When a request may have reached the provider, the PAYMENT_FAILED note starts with a warning to check `GET /refunds` (with the idempotency key) before paying by hand, and `refund.failed` records `mayHavePaid`. Automatic reconcile of FAILED refunds is not built; it is listed under the README's known limitations. | `F17FailedNoteTest`, `F17ReviewFixesU8IT` (200 without an id) |

**Third review round (2026-12-28).** The user said: "fix this issues".

| # | Problem | Fix | Test |
|---|---|---|---|
| R8 | `application.yml` set `spring.flyway.user: ${FLYWAY_USER:…}`, and `.env.example` shipped `FLYWAY_USER=` (empty). An empty variable is not a missing one, so Flyway got user "" and startup failed. It also always built a separate Flyway DataSource. | Nothing in `application.yml` or `.env.example`. The production compose sets `SPRING_FLYWAY_USER` / `SPRING_FLYWAY_PASSWORD` (Spring's own names). Locally, Flyway uses the datasource user as before U8. | `F22ProdComposeTest.onlyProductionSetsTheFlywayOwnerUnderSpringsNames`, `F24ReadmeTest`, `F22AppRoleIT` |
| R9 | greenleaf (`foodReturnsAllowed: false`) refused any reason other than damaged / wrong item / late, including OTHER and none, which may be spoilt food. | Refused only on an explicit `CHANGE_OF_MIND`; OTHER or none → `NOT_COVERED` (a person). Other tenants unchanged: OTHER or none still ends in `CONDITION_UNVERIFIED`, which is decided by a person, as U6 chose. | `F15RefundEligibilityTest.greenleafNeverRefusesOnAGuessedReason` |
| R10 | `deploy-on-host.sh` left a half-written `.env.XXXXXX` of decrypted secrets when a value was refused. | An `EXIT` trap removes it until the `mv`. | `deploy-on-host.sh --self-test` case 4 (via `F22ScriptsTest`) |

**Fourth review round (2026-12-28).** The user said "fix the issues"; option A, as recommended.

| # | Problem | Fix | Test |
|---|---|---|---|
| R11 | Q11's `image:` + `build:` in `docker-compose.yml` made `docker compose up -d` run the last release, not the checkout. | **Q11 changed:** `docker-compose.yml` only builds. `docker-compose.release.yml` opts into the released image (`pull_policy: always`). | `F24ReadmeTest.theLocalComposeBuildsTheCheckoutAndTheReleaseFileOptsIntoThePrebuiltImage` |
