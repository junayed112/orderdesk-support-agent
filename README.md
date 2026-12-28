# OrderDesk

The first safe version of an AI support agent for a retail group with three brands (tenants): **Aurora** (fashion), **ByteKart** (electronics) and **GreenLeaf** (grocery). `POST /webhook` takes one customer message (one line of `data/events.jsonl`) in Bangla, English or Banglish and returns the reply and any action taken: order lookup, cancel, address change, refund request (a person approves anything above BDT 2,000) or handover to a person.

Java 21 · Spring Boot 3.5 · PostgreSQL 16 · Flyway · Resilience4j · Claude Haiku (primary model) with an OpenAI-compatible secondary and a rules fallback · Docker Compose · Terraform on AWS · GitHub Actions.

Safety beats features: the model never decides anything that moves money or reveals data, and when the system is unsure it hands over to a person and tells the customer what happens next.

## Live URL

**<https://52-66-19-163.sslip.io/health>**

AWS `ap-south-1`, one EC2 `t3.small` with an Elastic IP, behind Caddy with a Let's Encrypt certificate. It stays up for 7 days after submission.

```bash
curl -s https://52-66-19-163.sslip.io/health
# {"status":"ok","db":"connected","payments":"reachable","tenants":3,"faults":[]}
```

| Path | What it is |
|---|---|
| `POST /webhook` | the channel endpoint; needs the `X-Webhook-Secret` header |
| `/approvals` | the approval page for refunds that need a person (HTTP Basic, approvers from `APPROVERS_JSON`) |
| `/admin/...` | operator API; needs `Authorization: Bearer <ADMIN_TOKEN>` |
| `/` | no page; answers `401` |

**Send a message** (one line of `data/events.jsonl`; the secret is shared separately):

```bash
curl -s https://52-66-19-163.sslip.io/webhook \
  -H "Content-Type: application/json" \
  -H "X-Webhook-Secret: <WEBHOOK_SECRET>" \
  -d '{"event_id":"r01","tenant":"aurora","from":"+8801711000001","seq":10,"sent_at":"2026-12-29T10:00:00+06:00","text":"Amar saree ta te ekta chhera ache, taka ferot chai. ORD-2001"}'
```

- Use a new `event_id` for each new message. Sending the same one again returns the stored reply and does nothing twice.
- Use a higher `seq` than that phone's last message. A lower `seq` is out of order: it is answered but changes nothing.
- Without the header, or with a wrong secret, the call is refused.

**Ready-made demo scenarios** are in [demo/](demo/README.md): lookup, refund to approval, not delivered, cancelled, someone else's order, cross-brand, prompt injection, Bangla, duplicate, out of order and handover. Each run makes a new `event_id` and a larger `seq`, and no secret is stored in them.

```powershell
$env:WEBHOOK_SECRET = "<WEBHOOK_SECRET>"; . .\demo\demo.ps1; Show-Demo; Send-Demo01   # Windows PowerShell
```
```bash
export WEBHOOK_SECRET='<WEBHOOK_SECRET>'; demo/demo.sh list; demo/demo.sh 01             # bash
```

**Production runs without a model key,** so every message goes through the rules and templates. Every refund therefore waits for a person (`forced_reason = MODEL_DOWN`), whatever the amount.

**Checked live on 28 Dec 2026:**
- a damaged-item refund request for aurora `ORD-1009` (BDT 5,800) waited as `PENDING_APPROVAL`;
- it was approved on `/approvals` and ended `SUCCEEDED`, with `attempts` 1;
- the payment mock holds exactly one refund for that order.

**The payment mock and the database are not public.** Reach them through the SSH tunnel ([Deployment](#deployment)), or open a shell with **EC2 → Connect → Session Manager**.

## Quick start

Prerequisites: **Docker** (Desktop on Windows/macOS). **JDK 21** is needed only to build and run the tests. Python runs only inside the payment-mock container. Windows: run the `.sh` scripts from Git Bash, or use the `.ps1` twins.

```bash
git clone https://github.com/junayed112/orderdesk-support-agent.git && cd orderdesk-support-agent
cp .env.example .env                   # then set DB_PASSWORD, ADMIN_TOKEN, WEBHOOK_SECRET (any long random strings)
docker compose up -d                   # db + payment mock + app, built from this checkout (first build: a few minutes)
#   faster, with the released image instead: docker compose -f docker-compose.yml -f docker-compose.release.yml up -d
curl -s http://localhost:8080/health
WEBHOOK_SECRET=<your value> scripts/replay-events.sh     # the 12 events of data/events.jsonl, in file order
```

- **Approvals page:** <http://localhost:8080/approvals>. Approvers come from `APPROVERS_JSON` in `.env`, with BCrypt hashes only. Make one with `scripts/bcrypt-hash.sh`.
- **Admin API** (Bearer `ADMIN_TOKEN`): `/admin/audit?tenant=aurora`, `/admin/handovers?tenant=…`, `/admin/outbound?tenant=…`, `/admin/policies/{tenant}`, `/admin/orders/cleaning-report`.
- **Model keys are optional.** With no `ANTHROPIC_API_KEY`, the rules and templates answer, and every state-changing request goes to a person.
- **Tests:** `./mvnw test` runs the unit and integration tests (Docker needed, for Testcontainers).
- **Evaluation:** `./mvnw verify -Peval` runs 31 cases with a scripted model and writes [reports/eval-report.md](reports/eval-report.md).
- **Load test:** `load/run.sh` runs k6 in Docker against a throwaway stack and writes [reports/load-report.md](reports/load-report.md).
- **Kill mid-refund:** `scripts/kill-mid-refund.sh` (needs an aurora approver in `.env`).
- **Development loop:** `docker compose up -d db payments`, then `./mvnw spring-boot:run`.

Timed clean start: [reports/readme-run.md](reports/readme-run.md).

## Architecture (summary)

```
customer channel ──POST /webhook──▶ Caddy (HTTPS) ──▶ app (Spring Boot)
                                                      │ 1 validate + dedup (tenant, event_id)
                                                      │ 2 conversation lock + seq order (tenant, phone)
                                                      │ 3 scope: only this customer's orders + the brand's policy in force
                                                      │ 4 understand: Haiku → secondary → rules (12 s budget)
                                                      │ 5 decide in code against order status + policy rules
                                                      │ 6 reply: templates for actions, model text checked by ReplyGuard
                                                      │ 7 audit row for every reply and action
                                                      ▼
                       PostgreSQL ◀── refund outbox worker ──▶ payment provider (mock_payments.py)
                       (orders, policies, events,     idempotency key per order, reconcile with
                        refunds, approvals, audit)    GET /refunds before any retry, crash recovery
```

The full write-up is in `docs/architecture.md` (Part B). The unit plans are in `aidlc/bolts/U1`–`U8`.

## Safety

| # | Invariant | Where it is enforced |
|---|---|---|
| 1 | Every query is filtered by `tenant`; an order is `(tenant, order_id)` | repositories; `ScopeService` (an ArchUnit rule forbids other order reads) |
| 2 | The model sees only this customer's own orders and the brand's policy in force; its output is checked | `CustomerScope`, `OrderIdRedactor`, `ReplyGuard` |
| 3 | The model never decides money or data actions | `ActionGates`, `CancelPolicy`, `AddressChangePolicy`, refund rules in code |
| 4 | A refund runs at most once per order | `unique (tenant, order_id)`, `Idempotency-Key: refund:<tenant>:<order_id>`, reconcile before retry, state committed before the call |
| 5 | More than BDT 2,000, or missing evidence, needs a person | refund rules; `/approvals` with a conditional update (one approver wins) |
| 6 | An audit row for every reply and action | `AuditService` in the same transaction. Append-only triggers; in production the app's database role cannot change, delete or truncate audit rows or disable the triggers (U8) |
| 7 | When unsure, hand over and say what happens next | handover reasons; `FAILED_SAFE` replies; the time budget |

## Reports

- [reports/cleaning-report.md](reports/cleaning-report.md): `orders.csv`, 185 rows: 182 imported (39 clean, 117 fixed, 26 undecided), 2 rejected, 1 duplicate dropped.
- [reports/eval-report.md](reports/eval-report.md): 31 cases, 100% pass, under USD 0.005 per message, with p50/p95 latency.
- [reports/load-report.md](reports/load-report.md): k6 run with duplicates and contested approvals; no double processing, no double refund.
- [reports/fault-report.md](reports/fault-report.md): model timeout and garbage, payments down, slow database.
- [reports/readme-run.md](reports/readme-run.md): the timed clean start of this README.

## Documents

- [docs/architecture.md](docs/architecture.md): growth to 200 brands and 1M messages a day, cost about USD 16,000/month, the two least-certain choices.
- [docs/postmortem.md](docs/postmortem.md): 12 orders refunded twice on 18 Dec, BDT 16,510, two root causes and the fix.
- [docs/code-review.md](docs/code-review.md): review of `data/pr/refund.py` (7 blockers, request changes).
- [docs/team-plan.md](docs/team-plan.md): two junior engineers for two weeks.
- [docs/client-message.md](docs/client-message.md): reply to the head of operations (248 words).
- [docs/ai-usage.md](docs/ai-usage.md): AI tools used, what they were not allowed to do, every place they were wrong.

## Deployment

AWS `ap-south-1`: one EC2 `t3.small` running Docker Compose, created by Terraform (`infra/terraform/`).
- **Services:** Caddy (HTTPS), the app, PostgreSQL, the payment mock and a one-shot `db-setup` (`infra/compose/docker-compose.prod.yml`).
- **Public ports:** only Caddy, on 80/443. The payment mock and the database are never reachable from the internet.
- **Secrets:** stored in SSM Parameter Store (`/orderdesk/prod/`), never in git, images or Terraform state.

Runbook (the operator runs these by hand):

1. Install Terraform and the AWS CLI, then run `aws configure` with your own credentials.
2. `cd infra/terraform && cp terraform.tfvars.example terraform.tfvars`, then set your IP (`/32`), SSH public key and budget email.
3. `terraform init && terraform apply`, then note the outputs `url`, `instance_id`, `deploy_role_arn` and `ssh_tunnel_command`.
4. `scripts/put-secrets.sh` (or `.ps1`) writes the SSM parameters. It generates the passwords and tokens and shows `ADMIN_TOKEN` / `WEBHOOK_SECRET` once. Set `APPROVERS_JSON` and `ANTHROPIC_API_KEY` in the environment first to store them too.
5. On GitHub:
   - repository variables `AWS_DEPLOY_ROLE_ARN`, `AWS_REGION` (`ap-south-1`), `INSTANCE_ID` and `SITE_URL` (the `url` output);
   - an environment `production` with the secret `SMOKE_WEBHOOK_SECRET` (the live `WEBHOOK_SECRET`). **Limit it to `main`:** in the environment, **Deployment branches and tags → Selected branches → add `main`**. AWS trusts any job in this environment, and without the limit a workflow pushed to any branch could deploy or read the secrets;
   - after the first release, make the `orderdesk-app` and `orderdesk-payments` packages public.
6. Merge to `main` and push. `release.yml` tests, evaluates, builds, deploys and smoke-tests.

**Rollback:**
- **Automatic:** a new version that is not healthy within 90 s is replaced by the previous one on the host. A version that fails the smoke test is rolled back by the `rollback` job.
- **By hand:** Actions → `rollback.yml` → Run workflow, with the tag (git SHA) to restore.
- **Migrations are additive,** so an older image runs on the newer schema.

**Proving "no order refunded twice" on the live server.** The mock is not public, so open an SSH tunnel and check through it:

```bash
ssh -N -L 9000:localhost:9000 ubuntu@<elastic-ip>      # terminal 1 (only your IP may SSH)
scripts/check-provider-refunds.sh                        # terminal 2: "ok: no order refunded twice (n refunds)"
```

The same check works locally against `http://localhost:9000` (`ssh -L 9000:localhost:9000` is not needed there).

## CI

- **`ci.yml`** runs on every branch push and pull request: tests, then the evaluation gate (report uploaded), plus Terraform fmt/validate, the production compose file, shellcheck and the scripts' self-tests.
- **`release.yml`** runs on `main`: test → eval → images to GHCR → deploy (SSM Run Command, GitHub OIDC, no stored AWS keys) → smoke test → tag `latest-good`. A failed smoke test triggers rollback.
- **`rollback.yml`** is run by hand with a tag.
- **`guard.yml`** checks the `data/` checksums and runs a gitleaks secret scan on every push.

Run links:

| Run | Result |
|---|---|
| **Blocked:** [release #52166874650](https://github.com/junayed112/orderdesk-support-agent/actions/runs/52166874650) | `test` failed (`F18RecoveryRunnerIT`: a test-isolation fault that showed only on the Linux runner), so eval, image, deploy, smoke and promote were all skipped. Nothing reached the server. |
| **Good release:** [release #52176887589](https://github.com/junayed112/orderdesk-support-agent/actions/runs/52176887589) | test → eval → image → deploy → smoke → promote, all green; rollback skipped. Attempt 1 failed at `deploy` (the OIDC trust lacked GitHub's immutable subject; fixed in `iam.tf`); attempt 2 passed after the fix. |
| **Rollback:** [rollback #52229766519](https://github.com/junayed112/orderdesk-support-agent/actions/runs/52229766519) | run by hand with tag `148c41dd…`: check → deploy → smoke, all green. |

The eval gate has blocked a build only locally and in its own test (`EvalGateIT`), not yet in a GitHub run. All runs: <https://github.com/junayed112/orderdesk-support-agent/actions>.

## AI tools and where they were wrong

Built with **Claude Code** (Claude Opus), one unit at a time with the AI-DLC loop in `aidlc/`: plan → tests first → implement → independent code review → finish. Every place an AI tool was wrong is recorded in that unit's `aidlc/bolts/<unit>/log.md` and collected in [docs/ai-usage.md](docs/ai-usage.md).

The AI was not allowed to push, read secrets, reach the server directly, or change cloud infrastructure and deployment settings. These are enforced by `.claude/settings.json`, the guard hook, the git hooks and CI. The developer ran `terraform apply`, stored the secrets in SSM and set the GitHub environment rules.

The main patterns:

- **Security gaps in AI-written code, caught by review, not by the tests written from the plan:**
  - a placeholder admin token that worked;
  - caller-chosen audit trace ids;
  - the database published on all interfaces (U1);
  - a cross-tenant admin action and an address check a model could satisfy with a fragment (U5);
  - a refused prompt injection that could still get a model reply claiming a refund (U4);
  - four refund-outbox defects, including marking a refund `FAILED` without reconciling (U6/U7).
- **Wrong assumptions about the data:**
  - the plan predicted every date parses, but line 72 is `31/11/2026` (U2);
  - tests assumed order ids and phone numbers are unique across brands; they are not (U5).
- **Concurrency mistakes:**
  - a dedup insert that blocked behind another event's transaction (U3);
  - a racing duplicate refund answered `SUPERSEDED`;
  - an unhandled race on the idempotency key (U6).
- **Library and platform defaults:**
  - Jackson coercion was not as strict as assumed (U2);
  - the Anthropic SDK's auth header and cold start (U4);
  - Python's `http.server` needed HTTP/1.1 (U6);
  - Bangla mangled by the Windows command line (U4/U7).
- **Test and harness mistakes:**
  - racy sleeps;
  - tests sharing one database;
  - two eval classes sharing one payment mock, which made eval case 26 fail (U7 fix);
  - invalid YAML in eval cases;
  - a k6 per-VU counter that faked "wrong winners".
- **Wrong diagnoses:** test failures were blamed on Testcontainers vs Docker 29; the real cause was Docker Desktop exiting (U1).
- **U8:** see `aidlc/bolts/U8/build.md` and [docs/ai-usage.md](docs/ai-usage.md).

The lesson that held throughout: tests written from the plan prove the planned cases. A separate review looking for unplanned paths found the serious bugs.

## Known limitations

- **Secondary model:** the demo setting uses Gemini's free tier, whose prompts may be used by Google. Use it only with invented data like this pack, never with real customer data.
- **Outbound messages are stored, not sent.** There is no channel integration; `/admin/outbound` lists them.
- **No photo upload.** A damaged-item refund stays `PHOTO_MISSING` and the approver checks the photo outside the system. Vision checking is a bonus unit.
- **The time budget stops a decision, not a slow call:** a 16 s injected delay gave a 16.3 s reply (U7).
- **Payment outages:** an outage alone fails refunds after about a minute (6 attempts), then hands over to a person (U7 review #2, kept by design).
- **A very late provider payment:** when the last payment request timed out, the refund is checked again after 60 s and then marked `FAILED` for a person. If the provider pays even later, the database says `FAILED` while the money moved. The handover note warns the person to check `GET /refunds` before paying by hand (code review U8 #7). Reconciling `FAILED` refunds automatically is not built.
- **The payment mock keeps refunds in memory.** A host reboot empties it, while `SUCCEEDED` refunds stay final in the database. The tunnel check then counts only refunds since that boot.
- **Deploys:** a deploy restarts the app (about 30 s of `502`). The channel retries, and dedup makes retries safe.
- **Infrastructure:** one host, with no backups beyond its encrypted EBS disk and no monitoring dashboard (the dashboard is a bonus unit). The AWS budget alert covers cost, not health.
- **Approvers:** one shared HTTP Basic password each, with no lockout.
- **The CI eval uses a scripted model.** It measures the code around the model, not the model's own quality on Banglish.

## Layout

| Path | What |
|---|---|
| `src/main/java/com/orderdesk/` | one package per domain: `inbox`, `scope`, `llm`, `agent`, `actions`, `refunds`, `approvals`, `payments`, `audit`, … |
| `src/main/resources/db/migration/` | Flyway migrations V1–V11 |
| `eval/cases/` | the 31 evaluation cases (YAML) |
| `load/` | k6 load test and its verifier |
| `demo/` | live demo requests to `/webhook` (PowerShell and bash), one per scenario |
| `infra/terraform/`, `infra/compose/`, `infra/server/`, `docker/` | AWS, production compose, the host deploy script, the payments image |
| `scripts/` | deploy, smoke, replay, refund check, secrets, kill-mid-refund, bcrypt hash |
| `aidlc/` | plan (`feature.md`), progress (`state.md`), per-unit plan/tests/build/log |
| `data/` | the client's data pack, read-only (`mock_payments.py` unchanged; checksums in CI) |
| `docs/` | assignment guide, Part B documents, postmortem |
| `reports/` | cleaning, evaluation, fault, load and README-run reports |
| `CLAUDE.md`, `.claude/`, `.githooks/` | rules and guardrails for AI and human contributors |
