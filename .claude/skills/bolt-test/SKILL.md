---
name: bolt-test
description: Write failing tests for the current OrderDesk unit from its accepted plan. Use when the user runs /bolt-test.
disable-model-invocation: true
---

# Bolt test

Follow the session rule in `aidlc/state.md`. Read `aidlc/state.md`, `CLAUDE.md`, the Build & Architecture section of `aidlc/feature.md`, and `aidlc/bolts/<current>/plan.md`.

If `current` is `none`, or `plan.md` is missing, or its status is not `accepted`, stop. Tell them to run `/bolt-plan`.

If `aidlc/bolts/<current>/tests.md` exists with `status: done`, stop. Tell them to run `/bolt-implement`.

If the Maven project does not exist yet (unit U1), create only the minimum needed to compile and run tests: `pom.xml` with the Build & Architecture dependencies, the Maven wrapper, the `com.orderdesk` application class. No feature code.

Write tests in Java (JUnit 5 + AssertJ) under `src/test/java/com/orderdesk/<package>/`, named `F<id><Name>Test.java` (unit) and `F<id><Name>IT.java` (integration), for this unit only, following the test plan in `plan.md`:
- Cover the happy path and **every** failure listed in the plan's requirements.
- Use Testcontainers PostgreSQL for anything touching the database, and the real `data/mock_payments.py` container for anything touching payments. Do not mock the database for concurrency tests.
- Use WireMock for model providers. Never call a real model in tests.
- Use an injected fixed `Clock` for time and policy effective dates.
- For duplicate, concurrency or crash cases, write a real concurrent test (`ExecutorService` + `CountDownLatch`) and assert the outcome happened exactly once.
- For tenant-isolation cases, assert the response and the model prompt contain no data from another tenant or phone.
- Where `data/events.jsonl` lines prove a requirement, use those exact lines as input.

The tests must fail because the behaviour is not implemented yet (missing classes count as failure).

Run `./mvnw test` (Windows: `.\mvnw.cmd test`) for this unit's tests and show the failure output.

Write `aidlc/bolts/<current>/tests.md` with `status: done`: the test paths, a coverage table (case → test method), the contract the implementation must meet (class names, method signatures, endpoints), the command you ran, and the failure output. Set `step: tests` in `aidlc/state.md`.

Do not implement the features. Stop. Tell them to run `/bolt-implement`.
