---
name: write-deliverable
description: Write one of the non-code deliverables of the OrderDesk assignment (Part B architecture, code review, team plan, client message, incident postmortem, AI-usage note) into docs/. Use when the user runs /write-deliverable <name>.
argument-hint: "[architecture|code-review|team-plan|client-message|postmortem|ai-usage]"
---

# Write a deliverable

These documents are scored as much as the code. They are not bolts and do not change `aidlc/state.md`. Read `aidlc/feature.md`, `CLAUDE.md` and every `aidlc/bolts/*/log.md` first, so the documents describe what was actually built and decided.

Pick the document from the name the user typed: `$ARGUMENTS`. If none was typed, list the six below with whether each file already exists, and ask which one.

| Name | File | Hard limit | Must cover |
|---|---|---|---|
| `architecture` | `docs/architecture.md` | 2 pages, exactly one diagram (Mermaid) | Growth to 200 brands and 1 million messages a day: data isolation, queues and per-conversation ordering, model choice and the monthly cost estimate with the arithmetic shown, monitoring, rollback. Name the **two choices you are least sure about** and why. |
| `code-review` | `docs/code-review.md` | none | Review of `data/pr/refund.py` as if a junior teammate asked for approval. Problems ordered by severity (blocker → major → minor), each with the line, why it matters, and the exact comment you would post, kind and specific. End with the verdict (request changes) and what a good version looks like. |
| `team-plan` | `docs/team-plan.md` | 1 page | Two junior engineers for two weeks: who builds what, what you keep for yourself (refund state machine, tenant isolation), what you will **not** build, and how you check their work (PR review, eval gate, pairing, demo). |
| `client-message` | `docs/client-message.md` | **250 words at most** (count them and print the count) | Reply to the head of operations who wants "an AI agent that handles everything by next week": what will be ready next week, what will not, and why (money, cross-brand privacy, last month's leak). Plain language, no jargon, a clear next step. |
| `postmortem` | `docs/postmortem.md` | 1 page | From `data/incident/report.txt` and `data/incident/worker.log`: which orders were refunded twice, the total amount, every root cause, the immediate fix, and the change that stops it happening again. |
| `ai-usage` | `docs/ai-usage.md` | none | Which AI coding tools were used, for what, and every place they were wrong (collected from `aidlc/bolts/*/log.md` and `build.md`). |

## Rules
- Facts come from files, not memory. For the postmortem, derive every number from the log with commands you show in the document, for example `grep payment.request data/incident/worker.log | grep -oE "ORD-[0-9]+" | sort | uniq -d`, then trace each duplicate order to its cause (client timeout shorter than the provider's slow answer, retried without an `Idempotency-Key`; or the queue visibility timeout shorter than a slow model call, so a second worker processed the same message). Show the per-order amounts and the sum.
- Keep to the hard limit. Over the limit means cut, not shrink the font.
- Write for the reader named: an engineering panel for architecture and code review, a busy non-technical executive for the client message.
- Use numbers where you can (cost per message, messages per second, BDT amounts).
- Do not invent features that were not built. If something is planned, say "planned".

Write the file, show the user a short summary and (where there is a limit) the length check. Stop.
