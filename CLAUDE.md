# OrderDesk

Project rules for Claude Code (and anyone else working in this repository). Settings and hooks only add enforcement on top of these rules; they never relax them.

First safe version of an AI support agent for a retail group with three brands (tenants): `aurora` (fashion), `bytekart` (electronics), `greenleaf` (grocery). `POST /webhook` takes one line of `data/events.jsonl` and returns the reply and any action taken. This is the Markopolo FDE take-home assignment (guide: `docs/ASSIGNMENT_GUIDE.md`). Safety under failure beats features.

## Permissions

### Never do (the user does these by hand)
- `git push` in any form (including `--force`, `--no-verify`, pushing tags), and anything that publishes: creating releases, merging pull requests, deploying.
- Rewriting or discarding history or work: `git reset --hard`, `git rebase`, `git commit --amend` on pushed commits, `git clean -fd`, `git checkout -- .`, `git branch -D`.
- Disabling the safety nets: `git config core.hooksPath`, `--no-verify`, editing `.githooks/`, `.claude/settings.json`, `.claude/hooks/` or this file, unless the user asks for that exact change.
- Deleting recursively: `rm -rf`, `Remove-Item -Recurse`.
- Destroying infrastructure or data: `terraform destroy`, `terraform apply` against the live environment, `docker compose down -v`, `docker volume rm`, `docker system prune`, dropping database tables outside a Flyway migration.
- Reading, printing or committing secrets: `.env`, `.env.*` (except `.env.example`), `*.pem`, `*.key`, `terraform.tfvars`, `*.tfstate`, API keys in any file.
- Editing anything in `data/` (the client's data pack). `data/mock_payments.py` must stay byte-for-byte unchanged.
- Installing global software or changing system settings.

### Only when the user asks in this conversation
- `git commit` (and then suggest the message first).
- Adding a dependency to `pom.xml`.
- Calling a paid external API (model providers) outside tests.

### Allowed without asking
- Reading any file except secrets; `git status`, `git diff`, `git log`.
- Editing source, tests, migrations, docs and `aidlc/` files for the current unit.
- `./mvnw` build, test, verify and format commands; `docker compose up -d`, `ps`, `logs`, `stop`.

## How work is done here (AI-DLC)
- The plan is `aidlc/feature.md` (units U1 to U8, feature specs F01 to F24, Build & Architecture). Progress is `aidlc/state.md`. Each unit's artefacts are in `aidlc/bolts/<unit>/`.
- One bolt = one unit: `/bolt-plan [Ux]` → (user accepts) → `/bolt-test` → `/bolt-implement` → `/code-review` → `/bolt-finish`. The steps are skills in `.claude/skills/` and only run when the user types them.
- Part B documents, postmortem, client message and AI-usage note: `/write-deliverable <name>`, output in `docs/`.
- Work only on the current unit. Do not start the next one. The files are the memory, not the chat.
- Small fixes outside a unit (typos, docs wording, comments, formatting, a broken command or config value, a failing build that blocks you) may be made directly, without a bolt, when the user asks. Limits:
  - No new behaviour, endpoint, table, migration or dependency. Those need a bolt.
  - Never touches refunds, approvals, tenant filtering, the model prompt or audit (the safety invariants). Those always go through a bolt.
  - Run `./mvnw test` afterwards; all tests must still pass.
  - If a unit is in progress, note the fix in that unit's `build.md`.

## Commands
- Start dependencies: `docker compose up -d` (PostgreSQL + `data/mock_payments.py` on port 9000)
- Build: `./mvnw -q -DskipTests package` (Windows PowerShell: `.\mvnw.cmd`)
- Run app: `./mvnw spring-boot:run` (port 8080)
- Tests: `./mvnw test` (needs Docker for Testcontainers); one feature: `./mvnw test -Dtest='F05*'`
- Evaluation: `./mvnw verify -Peval` (writes `reports/eval-report.md`)
- Format: `./mvnw spotless:apply` / `spotless:check`

## Code style and architecture
- Java 21, Spring Boot 3, Maven wrapper, PostgreSQL 16, Flyway, Resilience4j. Records for DTOs, enums for every state.
- One package per domain under `com.orderdesk` (see Build & Architecture in `aidlc/feature.md`). Controllers are thin; logic is in services.
- Money is `long` BDT. Never `float` or `double` for money.
- Time comes from an injected `Clock`.
- Schema changes only through a new `src/main/resources/db/migration/V<n>__<name>.sql`. Never edit an applied migration.
- Every external call (model, payments) has an explicit timeout and goes through Resilience4j.
- Tests are `F<id><Name>Test.java` (unit) and `F<id><Name>IT.java` (integration) in `src/test/java/com/orderdesk/...`. Use Testcontainers PostgreSQL and the real payment mock; WireMock for model providers; never a real model in tests.

## Safety invariants of the product (never break these)
1. Every query on orders, conversations, refunds, approvals or audit rows is filtered by `tenant`. Order identity is `(tenant, order_id)`, never `order_id` alone.
2. The model only receives the current customer's own orders (same tenant, same normalised phone) and that tenant's policy version in force. Model output is checked in code before it is sent.
3. The model never decides an action that moves money or reveals data. Code checks every action against order status and the structured policy rules.
4. A refund runs at most once per `(tenant, order_id)`: unique constraint + `Idempotency-Key: refund:<tenant>:<order_id>` + reconcile with `GET /refunds` before any retry. State is committed before calling the provider.
5. Refunds above BDT 2,000 (strictly greater) need a human approver. Missing required evidence also forces human approval.
6. Every reply and action writes an audit row with actor, inputs, policy version and time.
7. When unsure, hand over to a human and tell the customer what happens next. Never guess.

## Notes
- `data/orders.csv` has CRLF line endings; the other data files have LF.
- Record every place an AI tool was wrong in the bolt's `build.md`; the submission must report it.
- If a permission rule or hook blocks a command, do not try another way to run it. Tell the user what you wanted to run and why.
- Personal overrides go in `.claude/settings.local.json` (git-ignored), never in the shared `.claude/settings.json`.

## How these rules are enforced
| Layer | Applies to | What it does |
|---|---|---|
| This file (`CLAUDE.md`) | Claude Code (loaded every session) | Tells Claude the rules (advisory). |
| `.claude/settings.json` + `.claude/hooks/guard-commands.mjs` | Claude Code | Denies the commands and files above before they run, including disguised forms (`git -C . push`, aliases, wildcards, inline `python -c`/`node -e` writes, piping into a shell). A guardrail, not a security boundary. |
| `.githooks/pre-commit` | Everyone, any tool | Refuses a commit that changes `data/`, adds secret files, or adds a key-like secret (gitleaks if installed). |
| `.githooks/pre-push` | Everyone, any tool | Refuses a push unless a person types a confirmation at a real terminal. |
| `.github/workflows/guard.yml` | Everyone, server-side | On every push: `data/` checksums (`scripts/verify-data.sh`) and a gitleaks scan of the history. |
| GitHub ruleset on `main` (set by the user) | Everyone, server-side | Blocks force pushes and deleting `main`; can require a pull request and the guard checks. |

The git hooks are active after `git config core.hooksPath .githooks` (once per clone). `--no-verify` skips them, which is why it is on the "Never do" list and why CI repeats the checks.
