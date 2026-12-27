# OrderDesk bolt state

`/bolt-plan`, `/bolt-test`, `/bolt-implement` and `/bolt-finish` read this file before they act. `/bolt-plan` sets `current` when a bolt starts. `/bolt-finish` is the only command that marks a unit finished and advances `next`.

Chat history is not memory. A command reads only this file, `aidlc/feature.md`, `CLAUDE.md` and `aidlc/bolts/`. It writes its result to those files before it stops. A new session continues from the files.

- current: none
- step: none
- next: none
- finished:
  - U1
  - U2
  - U3
  - U4
  - U5
  - U6
  - U7
  - U8

`current` is the unit being built. `step` is the last command completed for it (`plan-draft`, `plan-accepted`, `tests`, `build`). `next` is the first unit that is not finished. `finished` lists completed ids, one per line, in order. Replace `none` under `finished` with the first id when U1 finishes.

Unit order: U1, U2, U3, U4, U5, U6, U7, U8. Bonus: B1, B2, B3, B4 (only by typed id, after U8).
