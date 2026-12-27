#!/usr/bin/env bash
# F21 (U7): checks what a load run left behind. Reads only files, so it can be self-tested:
#   load/verify.sh <dir>          the files load/run.sh wrote (see below); exit 1 on any violation
#   load/verify.sh --self-test    proves each check catches a planted double action
# Files in <dir>:
#   processed.tsv   tenant<TAB>event_id<TAB>event.processed rows   (every load event)
#   approvals.tsv   refund_id<TAB>refund.approved rows             (every contested refund)
#   provider.json   GET /refunds of the payment mock (all refunds it paid)
#   k6-counts.tsv   name<TAB>value from load-test.js (server_errors, approval_wrong_winners, ...)
set -u

check_dir() {
  local dir="$1" bad=0
  for f in processed.tsv approvals.tsv provider.json k6-counts.tsv; do
    if [ ! -f "$dir/$f" ]; then
      echo "FAIL missing $dir/$f"
      return 1
    fi
  done

  # 1. No event is processed twice.
  local twice
  twice=$(awk -F'\t' '$3 > 1 { print "  " $1 "/" $2 " processed " $3 " times" }' "$dir/processed.tsv")
  if [ -n "$twice" ]; then
    echo "FAIL an event was processed more than once:"
    echo "$twice"
    bad=1
  else
    echo "ok   no double processing ($(wc -l < "$dir/processed.tsv" | tr -d ' ') events)"
  fi

  # 2. At most one refund at the provider per (tenant, order_id).
  local doubles
  doubles=$(grep -oE '"tenant": *"[^"]*", *"order_id": *"[^"]*"' "$dir/provider.json" | sed 's/ //g' | sort | uniq -d)
  if [ -n "$doubles" ]; then
    echo "FAIL the provider paid more than one refund for:"
    echo "$doubles" | sed 's/^/  /'
    bad=1
  else
    echo "ok   one refund per order at the provider ($(grep -oE '"order_id"' "$dir/provider.json" | wc -l | tr -d ' ') refunds)"
  fi

  # 3. Every contested approval has exactly one winner (database and HTTP).
  local approvals
  approvals=$(awk -F'\t' '$2 != 1 { print "  refund " $1 " approved " $2 " times" }' "$dir/approvals.tsv")
  local wrong
  wrong=$(awk -F'\t' '$1 == "approval_wrong_winners" { print $2 }' "$dir/k6-counts.tsv")
  if [ -n "$approvals" ] || [ "${wrong:-0}" != "0" ]; then
    echo "FAIL a contested approval did not have exactly one winner (HTTP: ${wrong:-0}):"
    [ -n "$approvals" ] && echo "$approvals"
    bad=1
  else
    echo "ok   one winner per contested approval ($(wc -l < "$dir/approvals.tsv" | tr -d ' ') refunds)"
  fi

  # 4. No 5xx.
  local errors
  errors=$(awk -F'\t' '$1 == "server_errors" { print $2 }' "$dir/k6-counts.tsv")
  if [ "${errors:-missing}" != "0" ]; then
    echo "FAIL server errors (5xx): ${errors:-not reported}"
    bad=1
  else
    echo "ok   no 5xx"
  fi
  return $bad
}

self_test() {
  local root
  root=$(mktemp -d)
  write_good() {
    mkdir -p "$1"
    printf 'aurora\tload-1\t1\nbytekart\tload-2\t1\n' > "$1/processed.tsv"
    printf 'r-1\t1\nr-2\t1\n' > "$1/approvals.tsv"
    printf '{"refunds": [{"tenant": "aurora", "order_id": "ORD-1", "amount_bdt": 500, "refund_id": "a"}, {"tenant": "aurora", "order_id": "ORD-2", "amount_bdt": 500, "refund_id": "b"}]}' > "$1/provider.json"
    printf 'requests\t10\nserver_errors\t0\napproval_wrong_winners\t0\n' > "$1/k6-counts.tsv"
  }
  local failures=0
  expect() { # expect <pass|fail> <name> <dir>
    if check_dir "$3" > "$root/out.txt" 2>&1; then got=pass; else got=fail; fi
    if [ "$got" = "$1" ]; then
      echo "ok   self-test: $2 -> $got"
    else
      echo "FAIL self-test: $2 -> $got (expected $1)"
      sed 's/^/     /' "$root/out.txt"
      failures=$((failures + 1))
    fi
  }
  write_good "$root/good"; expect pass "clean run" "$root/good"
  write_good "$root/p"; printf 'aurora\tload-1\t2\n' >> "$root/p/processed.tsv"; expect fail "event processed twice" "$root/p"
  write_good "$root/r"
  printf '{"refunds": [{"tenant": "aurora", "order_id": "ORD-1", "amount_bdt": 500, "refund_id": "a"}, {"tenant": "aurora", "order_id": "ORD-1", "amount_bdt": 500, "refund_id": "c"}]}' > "$root/r/provider.json"
  expect fail "two refunds for one order" "$root/r"
  write_good "$root/a"; printf 'r-3\t2\n' >> "$root/a/approvals.tsv"; expect fail "refund approved twice" "$root/a"
  write_good "$root/w"; sed -i 's/approval_wrong_winners\t0/approval_wrong_winners\t1/' "$root/w/k6-counts.tsv"; expect fail "two approvers won" "$root/w"
  write_good "$root/e"; sed -i 's/server_errors\t0/server_errors\t3/' "$root/e/k6-counts.tsv"; expect fail "5xx" "$root/e"
  write_good "$root/m"; rm "$root/m/provider.json"; expect fail "missing file" "$root/m"
  if [ "$failures" -eq 0 ]; then
    echo "SELF-TEST PASSED: every check catches its violation"
    return 0
  fi
  echo "SELF-TEST FAILED: $failures check(s) missed a violation"
  return 1
}

if [ "${1:-}" = "--self-test" ]; then
  self_test
  exit $?
fi
if [ $# -ne 1 ]; then
  echo "usage: $0 <dir> | --self-test" >&2
  exit 2
fi
if check_dir "$1"; then
  echo "LOAD CHECK PASSED"
  exit 0
fi
echo "LOAD CHECK FAILED"
exit 1
