#!/usr/bin/env bash
# U8 / F24 (Q13): "no order was refunded twice", checked at the payment provider itself.
#   scripts/check-provider-refunds.sh [mock-url]   default http://localhost:9000 (the live host through
#                                                  ssh -N -L 9000:localhost:9000 ubuntu@<elastic-ip>)
#   scripts/check-provider-refunds.sh --file <refunds.json>
#   scripts/check-provider-refunds.sh --self-test
# Reads GET /refunds and fails (exit 1) if any (tenant, order_id) has more than one refund. The key
# is the pair: the same order id in two brands is two orders (invariant 1).
set -uo pipefail

# One "tenant/order_id" line per refund object in the provider's JSON.
pairs() {
  tr '{' '\n' | awk '
    match($0, /"tenant": *"[^"]*"/) {
      t = substr($0, RSTART, RLENGTH); sub(/^"tenant": *"/, "", t); sub(/"$/, "", t)
      if (match($0, /"order_id": *"[^"]*"/)) {
        o = substr($0, RSTART, RLENGTH); sub(/^"order_id": *"/, "", o); sub(/"$/, "", o)
        print t "/" o
      }
    }'
}

check() {
  local json="$1" all twice n
  if ! grep -q '"refunds"' <<<"$json"; then
    echo "FAIL not a GET /refunds answer: ${json:0:200}"
    return 2
  fi
  all="$(pairs <<<"$json")"
  n="$(grep -c . <<<"$all")"
  twice="$(sort <<<"$all" | uniq -d)"
  if [ -n "$twice" ]; then
    echo "FAIL refunded more than once:"
    while IFS= read -r p; do echo "  $p: $(grep -cx "$p" <<<"$all") refunds"; done <<<"$twice"
    return 1
  fi
  echo "ok: no order refunded twice ($n refunds)"
}

self_test() {
  local bad=0
  if check '{"refunds": [{"tenant": "greenleaf", "order_id": "ORD-3004", "amount_bdt": 820, "refund_id": "a"},
      {"tenant": "greenleaf", "order_id": "ORD-3004", "amount_bdt": 820, "refund_id": "b"}]}' >/dev/null; then
    echo "FAIL a double refund passed"; bad=1
  else
    echo "ok   caught a double refund"
  fi
  if check '{"refunds": [{"tenant": "aurora", "order_id": "ORD-2001", "amount_bdt": 6800, "refund_id": "a"},
      {"tenant": "bytekart", "order_id": "ORD-2001", "amount_bdt": 900, "refund_id": "b"}]}' >/dev/null; then
    echo "ok   passed a clean list"
  else
    echo "FAIL a clean list (same id, two tenants) failed"; bad=1
  fi
  return "$bad"
}

case "${1:-}" in
  --self-test) self_test; exit $? ;;
  --file) [ -f "${2:-}" ] || { echo "usage: $0 --file <refunds.json>" >&2; exit 2; }
          check "$(cat "$2")"; exit $? ;;
esac

URL="${1:-http://localhost:9000}"
json="$(curl -sS --max-time 10 "${URL%/}/refunds")" || { echo "FAIL cannot reach $URL (is the SSH tunnel open?)"; exit 2; }
check "$json"
