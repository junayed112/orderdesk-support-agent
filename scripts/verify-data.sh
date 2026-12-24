#!/bin/sh
# Verify that data/ (the client's data pack) is exactly as delivered:
# same files, same bytes. mock_payments.py in particular must never change.
#
# Used by .githooks/pre-commit and by CI (.github/workflows/guard.yml).
# Run from anywhere:  sh scripts/verify-data.sh
set -eu
root=$(git rev-parse --show-toplevel 2>/dev/null || (cd "$(dirname "$0")/.." && pwd))
cd "$root"

sums=scripts/data-checksums.sha256
status=0

# sha256sum (GNU, Git Bash, Linux) or shasum (macOS); print only failures.
check_sums() {
  if command -v sha256sum >/dev/null 2>&1; then
    sha256sum -c --quiet "$1"
  elif command -v shasum >/dev/null 2>&1; then
    out=$(shasum -a 256 -c "$1" 2>&1) && return 0
    printf '%s\n' "$out" | grep -v ': OK$' >&2
    return 1
  else
    echo "verify-data: neither sha256sum nor shasum is installed" >&2
    return 1
  fi
}

# 1. Every listed file exists with the recorded checksum.
if ! check_sums "$sums"; then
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
