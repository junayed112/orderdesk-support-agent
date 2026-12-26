#!/usr/bin/env bash
# F18 (U6 Q12): kill the app in the middle of a refund, start it again, and check the refund ends
# exactly once at the provider. Runs against the compose stack (`docker compose up -d --build`).
#
# Each run uses its own delivered aurora order (orders are client data and are never reset); orders
# that already have a refund are skipped, so five runs in all per database. Per run:
#   1. a damaged-item refund request through POST /webhook (no model keys: the rules understand it,
#      so the refund waits for a person, U6 Q1),
#   2. approval through POST /api/approvals/{id}/decision,
#   3. the payment mock is paused (docker compose pause: its memory is kept, it is never
#      restarted, U6 Q14), so the worker's POST hangs while the refund is SENDING,
#   4. the app container is killed with SIGKILL, the mock is unpaused, the app is started again,
#   5. the script waits until the refund is SUCCEEDED (or FAILED with a handover) and checks that
#      GET /refunds on the mock holds exactly one refund for the order. After the 45 s lease the
#      row is claimed again (by the worker or the recovery sweep), which reconciles before any resend.
#
# Needs in the environment (or .env): WEBHOOK_SECRET, APPROVER_USER, APPROVER_PASSWORD (an approver
# for aurora in APPROVERS_JSON), DB_USER. Usage: scripts/kill-mid-refund.sh [runs, default 5]
set -euo pipefail
cd "$(dirname "$0")/.."

if [ -f .env ]; then set -a; . ./.env; set +a; fi
: "${WEBHOOK_SECRET:?set WEBHOOK_SECRET}"
: "${APPROVER_USER:?set APPROVER_USER (an approver for aurora)}"
: "${APPROVER_PASSWORD:?set APPROVER_PASSWORD}"
DB_USER=${DB_USER:-orderdesk}
APP=http://localhost:8080
MOCK=http://localhost:9000
RUNS=${1:-5}

# Delivered aurora orders that no event of data/events.jsonl touches: tenant, order, phone (E.164).
ORDERS=(
  "ORD-1004 +8801788590039"
  "ORD-1007 +8801718302983"
  "ORD-1009 +8801717933677"
  "ORD-1017 +8801781924865"
  "ORD-1024 +8801730246633"
)

sql() { docker compose exec -T db psql -U "$DB_USER" -d orderdesk -tAc "$1" | tr -d '[:space:]'; }

wait_health() {
  for _ in $(seq 1 90); do
    if curl -fsS "$APP/health" >/dev/null 2>&1; then return 0; fi
    sleep 2
  done
  echo "the app did not become healthy" >&2; return 1
}

state_of() { sql "select state from refund where tenant = 'aurora' and order_id = '$1'"; }

run() {
  local order=$1 phone=$2 n=$3
  echo "== run $n: aurora $order"
  if [ -n "$(state_of "$order")" ]; then
    echo "   $order already has a refund ($(state_of "$order")); stopping (orders are never reset)" >&2
    return 1
  fi
  local seq; seq=$(date +%s)
  local body
  body=$(printf '{"event_id":"kill-%s-%s","tenant":"aurora","from":"%s","seq":%s,"sent_at":"%s","text":"%s arrived damaged, refund please"}' \
    "$order" "$seq" "$phone" "$seq" "$(date -u +%Y-%m-%dT%H:%M:%SZ)" "$order")
  local reply; reply=$(curl -fsS -X POST "$APP/webhook" -H "Content-Type: application/json" \
    -H "X-Webhook-Secret: $WEBHOOK_SECRET" -d "$body")
  local id; id=$(printf '%s' "$reply" | sed -n 's/.*"refundId":"\([0-9a-f-]\{36\}\)".*/\1/p')
  if [ -z "$id" ]; then echo "   no refund was created: $reply" >&2; return 1; fi
  echo "   refund $id: $(state_of "$order")"

  docker compose pause payments >/dev/null
  curl -fsS -u "$APPROVER_USER:$APPROVER_PASSWORD" -X POST "$APP/api/approvals/$id/decision" \
    -H "Content-Type: application/json" -d '{"decision":"APPROVE","reason":"kill-mid-refund test"}' >/dev/null
  for _ in $(seq 1 50); do
    [ "$(state_of "$order")" = "SENDING" ] && break
    sleep 0.2
  done
  echo "   before the kill: $(state_of "$order")"
  docker compose kill -s KILL app >/dev/null
  docker compose unpause payments >/dev/null
  docker compose up -d app >/dev/null
  wait_health

  local final=""
  for _ in $(seq 1 120); do # the 45 s lease expires, then the recovery sweep reconciles
    final=$(state_of "$order")
    case "$final" in SUCCEEDED|FAILED) break ;; esac
    sleep 2
  done
  local at_mock
  at_mock=$(curl -fsS "$MOCK/refunds?tenant=aurora&order_id=$order" | grep -o '"refund_id"' | wc -l | tr -d ' ')
  # Settled after the crash either by the worker (lease expired, reconcile first: refund.reconciled)
  # or by the recovery sweep (refund.recovered), whichever claims the row first.
  local how; how=$(sql "select coalesce(string_agg(action, ','), 'none') from audit_entry where tenant = 'aurora' and subject_id = '$id' and action in ('refund.reconciled', 'refund.recovered')")
  echo "   after the restart: $final, refunds at the mock: $at_mock, settled by: $how"
  if [ "$final" = "SUCCEEDED" ] && [ "$at_mock" = "1" ]; then echo "   OK"; return 0; fi
  if [ "$final" = "FAILED" ] && [ "$at_mock" -le 1 ]; then
    echo "   OK (failed, handed over: $(sql "select reason from handover where tenant = 'aurora' and from_e164 = '$phone' and status = 'OPEN'"))"
    return 0
  fi
  echo "   NOT OK" >&2; return 1
}

docker compose ps app payments db >/dev/null
wait_health
ok=0
i=0
for entry in "${ORDERS[@]}"; do
  [ "$i" -ge "$RUNS" ] && break
  order=${entry%% *}
  if [ -n "$(state_of "$order")" ]; then echo "   skipping $order: it already has a refund"; continue; fi
  i=$((i + 1))
  # shellcheck disable=SC2086
  if run $entry "$i"; then ok=$((ok + 1)); else break; fi
done
[ "$i" -lt "$RUNS" ] && echo "only $i unused orders were left (orders are never reset)" >&2
echo "kill-mid-refund: $ok of $RUNS runs OK"
[ "$ok" = "$RUNS" ]
