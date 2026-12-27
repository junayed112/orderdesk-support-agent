#!/usr/bin/env bash
# U8 / F24: sends every line of data/events.jsonl to POST /webhook in file order (so e01 arrives
# twice and e05 before e04, as the client's channel would deliver them).
#   WEBHOOK_SECRET=… scripts/replay-events.sh [base-url, default http://localhost:8080]
#   scripts/replay-events.sh --dry-run      lists what would be sent
# Prints one line per event: <event_id> <http-code> <status> actions=<n> | <reply text>
# Each line is sent byte for byte from a file (curl --data-binary), so Bangla arrives intact.
set -uo pipefail
cd "$(dirname "$0")/.." || exit 2

EVENTS="${EVENTS:-data/events.jsonl}"
field() { sed -n "s/.*\"$1\": *\"\{0,1\}\([^\",}]*\)\"\{0,1\}.*/\1/p" <<<"$2" | head -1; }

if [ "${1:-}" = "--dry-run" ]; then
  while IFS= read -r line || [ -n "$line" ]; do
    [ -n "$line" ] || continue
    echo "would send $(field event_id "$line") $(field tenant "$line") $(field from "$line") seq=$(field seq "$line")"
  done < "$EVENTS"
  exit 0
fi

BASE_URL="${1:-http://localhost:8080}"
BASE_URL="${BASE_URL%/}"
[ -n "${WEBHOOK_SECRET:-}" ] || { echo "set WEBHOOK_SECRET (the X-Webhook-Secret of the target)" >&2; exit 2; }

TMP="$(mktemp)"
trap 'rm -f "$TMP" "$TMP.out"' EXIT
failed=0
while IFS= read -r line || [ -n "$line" ]; do
  [ -n "$line" ] || continue
  printf '%s' "$line" > "$TMP"
  code="$(curl -sS --max-time 30 -o "$TMP.out" -w '%{http_code}' -H 'Content-Type: application/json; charset=utf-8' \
    -H "X-Webhook-Secret: $WEBHOOK_SECRET" --data-binary @"$TMP" "$BASE_URL/webhook" 2>/dev/null || echo 000)"
  body="$(cat "$TMP.out" 2>/dev/null)"
  status="$(sed -n 's/.*"status":"\([A-Z_]*\)".*/\1/p' <<<"$body" | head -1)"
  actions="$(grep -o '"type":"[A-Z_]*"' <<<"$body" | wc -l | tr -d ' ')"
  text="$(sed -n 's/.*"text":"\(\([^"\\]\|\\.\)*\)".*/\1/p' <<<"$body" | head -1 | cut -c1-140)"
  echo "$(field event_id "$line") $code ${status:-?} actions=$actions | $text"
  case "$code" in 200|202) ;; *) failed=1 ;; esac
done < "$EVENTS"
exit "$failed"
