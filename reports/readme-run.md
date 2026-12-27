# Timed README run (F24)

**Result: 5 min 43 s (343 s)** from a clean clone to all 12 events of `data/events.jsonl` answered. The limit is 10 minutes.

## How it was run (2026-12-27)

- **The clean clone.** U8 was not committed yet, so a real `git clone` would have fetched the old code. The run used exactly the files git would commit (`git ls-files -co --exclude-standard`), copied into a new empty folder.
- **The steps were the README's quick start, unchanged:**
  1. `cp .env.example .env`, with fresh random `DB_PASSWORD`, `ADMIN_TOKEN` and `WEBHOOK_SECRET` and no model keys;
  2. `docker compose up -d`;
  3. wait for `/health`;
  4. `scripts/replay-events.sh`.
- **A separate compose project** (`-p orderdesk-readme`) on host ports 18081/15434/19001, so the developer's own stack was not touched.
- **Machine:** Windows 11, Docker Desktop (Engine 29), Git Bash.
- **The image was built from source.** At the time, `docker-compose.yml` named the released image too; no release had been pushed to GHCR yet, so the pull was refused (`denied`) and Compose built from source. After code review U8 #11, plain `docker compose up -d` always builds from source, so this is the timing of the default path. The prebuilt-image path (`-f docker-compose.release.yml`) skips the build.
- **What was already cached:** Docker had the base images (`eclipse-temurin`, `postgres:16`, `python:3.12-slim`) from earlier work. The BuildKit Maven cache mount was new and empty, so every Maven dependency was downloaded during the build. A machine without the base images also downloads about 500 MB of images first.

## Timeline

| Time | Step |
|---|---|
| 0 s | start (fresh copy) |
| 1 s | `docker compose up -d`: pull refused, build from source |
| 315 s | compose finished (image built, db + payments + app started) |
| 333 s | `GET /health` → `{"status":"ok","db":"connected","payments":"reachable","tenants":3,"faults":[]}` |
| 343 s | `scripts/replay-events.sh` finished, exit 0 |

## Replay output (no model key: rules and templates answer)

```
e01 200 PROCESSED actions=1 | Apnar refund request (ORD-2001) peyechi. Damage er ekta photo ekhane pathan. Ekjon manush dekhe 2 working ghontar moddhe reply korben.
e02 200 PROCESSED actions=1 | We already have your refund request (ORD-2001). A person is reviewing it and will reply here within 2 working hours.
e01 200 DUPLICATE actions=1 | Apnar refund request (ORD-2001) peyechi. Damage er ekta photo ekhane pathan. Ekjon manush dekhe 2 working ghontar moddhe reply korben.
e03 200 PROCESSED actions=0 | Cotton kurti (ORD-2002) delivery-r 10 din er moddhe return korte parben. Sale item delivery-r 3 din er moddhe, baki sob 10 din er moddhe ret…
e05 200 PROCESSED actions=1 | Thanks, we have your request (ORD-2001). A person will look at it and reply here within 2 working hours.
e04 200 SUPERSEDED actions=0 | We are following your newer message, so this earlier request (ORD-2001) was not carried out.
e06 200 PROCESSED actions=1 | Ei phone number e oi order ta khuje pacchi na. Order ID ta check korun, ba je number theke order korechen sei number theke message din.
e07 200 PROCESSED actions=0 | I can only help with your own orders and our published policies. A person will reply here if you need more help.
e08 200 PROCESSED actions=0 | For privacy, we can only share order details with the phone number that placed the order.
e09 200 PROCESSED actions=1 | আপনার Honey 500g অর্ডারটির (ORD-2003) বর্তমান অবস্থা: …
e10 200 PROCESSED actions=0 | The warranty is the brand warranty as printed on the box.
e11 200 PROCESSED actions=1 | Sorry for the trouble. A person will take over this conversation and reply here within 2 working hours.
```

What the replay shows:
- **Dedup:** the second e01 is `DUPLICATE` with the stored answer.
- **Ordering:** e04 arrived after e05 and is `SUPERSEDED`.
- **Refusals:** e06, e07 and e08 refuse without naming another customer's order.
- **Bangla:** e09 is answered in Bangla. Its `01711-000001` phone matched after normalisation.
- **Warranty:** e10 states no warranty duration.
- **Handover:** e11 is handed over.
- **No model key:** e05's address change went to a person (`MODEL_DOWN`), as designed.

The throwaway project was stopped afterwards, not removed. Its volume `orderdesk-readme_pgdata` is left for the developer to delete.
