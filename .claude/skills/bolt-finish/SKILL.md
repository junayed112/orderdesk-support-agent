---
name: bolt-finish
description: Record the finished OrderDesk unit and advance aidlc/state.md. Use when the user runs /bolt-finish.
disable-model-invocation: true
---

# Bolt finish

Follow the session rule in `aidlc/state.md`. Read `aidlc/state.md` and every file in `aidlc/bolts/<current>/`.

If `current` is `none`, or `build.md` is missing, stop. Tell them to run `/bolt-implement`.

If `aidlc/bolts/<current>/log.md` exists with `status: done`, and the id is already under `finished`, stop. Name `next`.

Run `./mvnw test` once more. If anything fails, stop and tell them to run `/bolt-implement`.

Ask the user whether `/code-review` was run on this unit's changes and what was done with the findings. If it was not run, recommend it and stop unless they choose to skip it.

Write `aidlc/bolts/<current>/log.md` with `status: done` and:
- the feature status table from `build.md`, updated with the counts from the test run you just did (one row per feature: test classes, tests passing, runtime verified). If any feature is not fully passing, stop and tell them to run `/bolt-implement` instead of finishing.
- the unit id, its features, and its "Done when"
- the accepted decisions (including answers to the plan's open questions)
- the domain words to keep: tables, classes, enums, endpoints, config keys
- the tests: paths, counts, the command
- the files changed and the migrations added
- the code-review findings and what was done with each
- where an AI tool was wrong (from `build.md`), for `docs/ai-usage.md` and the README
- what is still open

Then update `aidlc/state.md`:

- Append the id under `finished` (replace `none` if it is the first one).
- Set `current` to `none` and `step` to `none`.
- Set `next` to the following unit in the order listed in `aidlc/state.md`. After U8, or after a bonus id, set `next` to `none`.

Suggest a commit message, in the form `U<n>: <unit name> (F.., F..)`. Commit only if the user asks; never push.

Do not start the next unit. Stop. Tell them to open a fresh session and run `/bolt-plan`.
