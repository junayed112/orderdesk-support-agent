---
name: bolt-plan
description: Start or revise the plan for one OrderDesk unit (requirements, design and domain model in one file) from aidlc/feature.md and aidlc/state.md. Use when the user runs /bolt-plan.
argument-hint: "[unit id, e.g. U3]"
disable-model-invocation: true
---

# Bolt plan (requirements + design + domain model)

Follow the session rule in `aidlc/state.md`. Read `aidlc/state.md`, `aidlc/feature.md` and `CLAUDE.md` before you speak.

Pick the unit in this order:

1. The id the user typed: `$ARGUMENTS` (U1 to U8, or a bonus id B1 to B4).
2. `current`, when it is not `none`.
3. `next`.

If that id is under `finished`, stop and name `next`. If it is a bonus id and U8 is not under `finished`, stop and say bonus units start after U8. If `current` is another unit that is not finished, stop and say which unit is in progress and which step it is at.

If `aidlc/bolts/<id>/plan.md` exists with `status: accepted`, stop. Tell them to run `/bolt-test`. If it exists with `status: draft`, revise it with the user's feedback instead of starting over.

Set `current` to this id and `step` to `plan-draft` in `aidlc/state.md`. Leave `next` and `finished` unchanged.

Read every `aidlc/bolts/*/log.md`. Keep the names, decisions and "Still open" items those logs fixed.

Read the existing code the unit will touch (packages, migrations, `application.yml`) so the plan fits what is there.

Write `aidlc/bolts/<id>/plan.md` with `status: draft` and these sections, covering **every feature in the unit**:

## 1. Requirements
For each feature (F-id and title):
- Done when, and who uses it.
- Inputs and API contracts: endpoints, headers, request and response JSON, HTTP codes.
- Failures that must be seen: error cases and HTTP codes, and which `data/events.jsonl` lines prove them.
- Outside this unit.

Then, for the whole unit:
- The safety invariants from `CLAUDE.md` this unit touches, and how each one is kept.
- Open questions: anything ambiguous in the spec. List them; do not invent answers.

## 2. Design
- Components: Java packages under `com.orderdesk`, classes with a one-line responsibility, controllers, workers.
- Request flow: a numbered sequence or a Mermaid `sequenceDiagram`, with transaction boundaries (what commits before an external call).
- Failure design: for each failure above, where it is detected, what the code does, what the caller or customer sees, what is audited. Name the timeouts, retries, idempotency keys and locks.
- Concurrency: what happens when the same input arrives twice at once, and what guarantees only one wins (unique constraint, conditional update, advisory lock, `SKIP LOCKED`).
- Configuration: new `application.yml` keys and environment variables (secrets as placeholders in `.env.example` only).
- How a reviewer sees it work: the `curl` / `Invoke-RestMethod` calls or the page to open.
- What this unit leaves unchanged.

## 3. Domain model
- Tables added or changed: exact columns, PostgreSQL types, nullability, PK, FK, unique constraints, indexes, and the Flyway file name `V<n>__<name>.sql`. Money is `bigint` BDT. Every customer-data table has `tenant`.
- Java types that map them: records, entities and enums with exact field names and types.
- A Mermaid `erDiagram` of the tables and relationships.
- A Mermaid `stateDiagram-v2` for every lifecycle enum (for example refund states).
- Domain words and numbered invariants later code must keep.

## 4. Test plan
- A table: case → test class → unit or integration → which failure or invariant it proves.

Present a short summary to the user: the features, the main decisions, and the open questions. Ask them to answer the open questions and accept or change the plan.

When the user accepts (in this session or a later `/bolt-plan`), write their answers into the plan, set `status: accepted` in `plan.md` and `step: plan-accepted` in `aidlc/state.md`.

Then copy each open question with its proposal and the user's answer into `aidlc/qa/<feature id>/qa.md` (for example `aidlc/qa/F05/qa.md`), filed under the feature the question is about. A question that covers several features goes in each of their files. Create the folder and file if missing (title `# F<id> <feature title>: questions and answers` and the line `Local notes (git-ignored). The binding copy of each answer is in the unit's plan.md.`). Append a section `## <unit id> plan (<date>)` and never rewrite earlier sections. If an answer changes later, append the new answer with its date. `aidlc/qa/` is git-ignored: `plan.md` stays the binding record.

Do not write code or tests. Stop. Tell them to run `/bolt-test` once the plan is accepted.
