#!/usr/bin/env bash
# F21 (U7): load test against a fresh, throwaway compose project (U7 Q8), so the real stack and its
# data are never touched. Needs Docker; k6 runs from the grafana/k6 image (U7 Q7), nothing installed.
#   load/run.sh                      default: 10 msg/s + 2 duplicated events/s for 60 s, 10 contested refunds
#   RATE=20 DUP_RATE=5 DURATION=120s REFUNDS=20 load/run.sh
# Writes target/load/<run>/ (raw files) and reports/load-report.md, then runs load/verify.sh.
# No model key is passed: every message is handled by the rules, so no paid API is called.
# Afterwards the project is stopped, not removed; its volume name is printed for you to delete.
set -euo pipefail
cd "$(dirname "$0")/.."

RUN_ID=$(date +%Y%m%d%H%M%S)
PROJECT="orderdesk-load-$RUN_ID"
OUT="target/load/$RUN_ID"
RATE="${RATE:-10}"; DUP_RATE="${DUP_RATE:-2}"; DURATION="${DURATION:-60s}"; REFUNDS="${REFUNDS:-10}"
K6_IMAGE="${K6_IMAGE:-grafana/k6:latest}"
APP_PORT="${LOAD_APP_PORT:-18080}"; PAY_PORT="${LOAD_PAYMENTS_PORT:-19000}"; DB_PORT="${LOAD_DB_PORT:-15433}"
mkdir -p "$OUT"

rand() { head -c 24 /dev/urandom | od -An -tx1 | tr -d ' \n'; }
# Absolute host path for docker -v (Git Bash on Windows needs the Windows form).
winpath() { local abs; abs=$(cd "$1" && pwd); if command -v cygpath >/dev/null 2>&1; then cygpath -w "$abs"; else echo "$abs"; fi; }

# Throwaway secrets for this run only; never written to the repository.
export COMPOSE_PROJECT_NAME="$PROJECT"
export DB_USER=orderdesk DB_PASSWORD="$(rand)" WEBHOOK_SECRET="$(rand)" ADMIN_TOKEN="$(rand)"
APPROVER_USER=load-approver
APPROVER_PASSWORD="$(rand)"
echo "Hashing a throwaway approver password..."
HASH=$(printf '%s\n' "$APPROVER_PASSWORD" | scripts/bcrypt-hash.sh | tail -1)
export APPROVERS_JSON="[{\"username\":\"$APPROVER_USER\",\"passwordHash\":\"$HASH\",\"tenants\":[\"aurora\",\"bytekart\",\"greenleaf\"]}]"
export ANTHROPIC_API_KEY="" SECONDARY_API_KEY="" FAULTS=""
export DB_HOST_PORT="$DB_PORT" APP_HOST_PORT="$APP_PORT" PAYMENTS_HOST_PORT="$PAY_PORT"
: > "$OUT/empty.env"
dc() { docker compose --env-file "$OUT/empty.env" -p "$PROJECT" "$@"; }
psql_q() { dc exec -T db psql -U orderdesk -d orderdesk -v ON_ERROR_STOP=1 -At -F $'\t' -c "$1"; }

echo "Starting $PROJECT (app :$APP_PORT, payments :$PAY_PORT, db :$DB_PORT)..."
dc up -d --build
for i in $(seq 1 90); do
  if curl -fsS "http://127.0.0.1:$APP_PORT/health" >/dev/null 2>&1; then break; fi
  if [ "$i" -eq 90 ]; then echo "the app did not become healthy"; dc logs app | tail -40; exit 1; fi
  sleep 2
done
for i in $(seq 1 30); do
  [ "$(psql_q 'select count(*) from import_run')" != "0" ] && break
  sleep 2
done

# Synthetic delivered orders dated today (Dhaka), one refund each, for the contested approvals.
echo "[" > "$OUT/refund-orders.json"
TENANTS=(aurora bytekart greenleaf)
for i in $(seq 1 "$REFUNDS"); do
  t=${TENANTS[$(( (i - 1) % 3 ))]}
  id=$(printf 'ORD-97%05d' "$i")
  phone=$(printf '+88017993%05d' "$i")
  psql_q "insert into orders (tenant, order_id, phone_e164, item, qty, total_bdt, order_date, status, payment,
    data_quality, import_id, updated_at) values ('$t', '$id', '$phone', 'Load test item', 1, 500,
    (now() at time zone 'Asia/Dhaka')::date, 'DELIVERED', 'COD', 'CLEAN',
    (select id from import_run order by ordinal limit 1), now()) on conflict do nothing" >/dev/null
  sep=","; [ "$i" -eq "$REFUNDS" ] && sep=""
  echo "  {\"tenant\": \"$t\", \"orderId\": \"$id\", \"phone\": \"$phone\"}$sep" >> "$OUT/refund-orders.json"
done
echo "]" >> "$OUT/refund-orders.json"

echo "Running k6 ($RATE msg/s, $DUP_RATE duplicated/s, $DURATION, $REFUNDS contested refunds)..."
set +e
MSYS_NO_PATHCONV=1 docker run --rm --network "${PROJECT}_default" \
  -v "$(winpath load):/load:ro" -v "$(winpath "$OUT"):/out" \
  -e BASE_URL=http://app:8080 -e WEBHOOK_SECRET -e APPROVER_USER="$APPROVER_USER" \
  -e APPROVER_PASSWORD="$APPROVER_PASSWORD" -e RATE="$RATE" -e DUP_RATE="$DUP_RATE" -e DURATION="$DURATION" \
  -e RUN_ID="$RUN_ID" "$K6_IMAGE" run --quiet /load/load-test.js
K6_EXIT=$?
set -e

echo "Waiting for the outbox to settle the approved refunds (at most 3 minutes)..."
for i in $(seq 1 90); do
  open=$(psql_q "select count(*) from refund where requested_event_id like 'load-%' and state in ('APPROVED','SENDING')")
  [ "$open" = "0" ] && break
  sleep 2
done

psql_q "select e.tenant, e.event_id, (select count(*) from audit_entry a where a.tenant = e.tenant
  and a.subject_id = e.event_id and a.action = 'event.processed') from inbound_event e
  where e.event_id like 'load-%' order by 1, 2" > "$OUT/processed.tsv"
psql_q "select r.id, (select count(*) from audit_entry a where a.tenant = r.tenant and a.action = 'refund.approved'
  and a.subject_id = r.id::text) from refund r where r.requested_event_id like 'load-%' order by 1" > "$OUT/approvals.tsv"
curl -fsS "http://127.0.0.1:$PAY_PORT/refunds" > "$OUT/provider.json"
psql_q "select state, count(*) from refund where requested_event_id like 'load-%' group by 1 order by 1" > "$OUT/refund-states.tsv"
psql_q "select outcome, count(*) from inbound_event where event_id like 'load-%' group by 1 order by 1" > "$OUT/outcomes.tsv"

set +e
VERIFY=$(bash load/verify.sh "$OUT" 2>&1)
VERIFY_EXIT=$?
set -e
echo "$VERIFY"

{
  echo "# Load test report (F21)"
  echo
  echo "Run \`$RUN_ID\` against the throwaway compose project \`$PROJECT\` (rules only, no model key)."
  echo "Load: $RATE messages/s and $DUP_RATE duplicated events/s (3 copies each) for $DURATION, plus $REFUNDS refunds"
  echo "approved by 5 approvers at the same moment. Command: \`load/run.sh\`; check: \`load/verify.sh\`."
  echo
  echo "## k6"
  echo
  echo "| Measure | Value |"; echo "|---|---|"
  awk -F'\t' '{ print "| " $1 " | " $2 " |" }' "$OUT/k6-counts.tsv" 2>/dev/null || true
  echo "| k6 exit code (thresholds) | $K6_EXIT |"
  echo
  echo "## Database after the run"
  echo
  echo "| Event outcome | Count |"; echo "|---|---|"
  awk -F'\t' '{ print "| " $1 " | " $2 " |" }' "$OUT/outcomes.tsv"
  echo
  echo "| Refund state | Count |"; echo "|---|---|"
  awk -F'\t' '{ print "| " $1 " | " $2 " |" }' "$OUT/refund-states.tsv"
  echo
  echo "## Checks (load/verify.sh)"
  echo
  echo '```'
  echo "$VERIFY"
  echo '```'
} > reports/load-report.md
echo "Wrote reports/load-report.md and $OUT/"

dc stop >/dev/null
echo "Stopped $PROJECT. Its database volume is ${PROJECT}_pgdata; remove it yourself when done:"
echo "  docker compose -p $PROJECT rm -f && docker volume rm ${PROJECT}_pgdata"
if [ "$K6_EXIT" -ne 0 ] || [ "$VERIFY_EXIT" -ne 0 ]; then
  exit 1
fi
