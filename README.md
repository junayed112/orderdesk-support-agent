# OrderDesk

First safe version of an AI support agent for three retail brands (Aurora, ByteKart, GreenLeaf): `POST /webhook` takes one message and returns the reply and any action taken. Java 21 / Spring Boot 3 / PostgreSQL.

Work in progress. It is built one unit at a time with an AI-DLC workflow in Claude Code; the full run instructions are written in unit U8 (F24).

## Layout

| Path | What |
|---|---|
| `aidlc/feature.md` | Inception output: units U1–U8, feature specs F01–F24, architecture |
| `aidlc/state.md` | Which unit is in progress and which is next |
| `aidlc/bolts/<unit>/` | Per-unit artefacts: `plan.md`, `tests.md`, `build.md`, `log.md` |
| `CLAUDE.md` | Project rules, permissions and safety invariants (loaded by Claude Code every session) |
| `.githooks/` | `pre-commit` (no `data/` changes, no secrets) and `pre-push` (a person must confirm). Activate: `git config core.hooksPath .githooks` |
| `scripts/verify-data.sh` | Checks `data/` against `scripts/data-checksums.sha256` |
| `.github/workflows/guard.yml` | CI on every push: `data/` checksums + gitleaks secret scan |
| `.claude/skills/` | `/bolt-plan`, `/bolt-test`, `/bolt-implement`, `/bolt-finish`, `/add-endpoint`, `/write-deliverable` |
| `.claude/settings.json`, `.claude/hooks/` | Permission rules and a command guard (no `git push`, no secrets, `data/` read-only) |
| `.mcp.json` | GitHub MCP server (needs the `GITHUB_PAT` environment variable) |
| `data/` | The client's data pack, read-only (`mock_payments.py` must stay unchanged) |
| `docs/` | Assignment guide, Part B documents, postmortem, AI-usage note |
| `reports/` | Cleaning, evaluation and load-test reports |

## AI-DLC loop (one bolt = one unit)

```
/bolt-plan [Ux]  →  you review and accept  →  /bolt-test  →  /bolt-implement  →  /code-review  →  /bolt-finish
```

Start a fresh Claude Code session for each unit; the files in `aidlc/` are the memory.
