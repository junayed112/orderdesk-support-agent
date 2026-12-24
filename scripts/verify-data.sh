#!/bin/sh
# Verify that data/ (the client's data pack) is exactly as delivered:
# same files, same bytes. mock_payments.py in particular must never change.
#
# Used by .githooks/pre-commit and by CI (.github/workflows/guard.yml).
# Run from anywhere:  sh scripts/verify-data.sh
set -eu
cd "$(git rev-parse --show-toplevel 2>/dev/null || dirname "$0"/..)"

sums=scripts/data-checksums.sha256
status=0

# 1. Every listed file exists with the recorded checksum.
if ! sha256sum -c --quiet "$sums"; then
  status=1
fi

# 2. No file was added to data/.
expected=$(sed 's/^[0-9a-f]*  //' "$sums" | sort)
actual=$(find data -type f | sort)
extra=$(printf '%s\n' "$actual" | grep -vxF "$expected" || true)
if [ -n "$extra" ]; then
  echo "verify-data: files added to data/ (it is read-only):" >&2
  printf '  %s\n' $extra >&2
  status=1
fi

if [ "$status" -ne 0 ]; then
  echo "verify-data: FAILED. data/ must stay exactly as the client delivered it." >&2
  echo "verify-data: restore it with: git checkout -- data/  (and remove any added files)" >&2
  exit 1
fi
echo "verify-data: OK ($(wc -l < "$sums" | tr -d ' ') files unchanged)"
