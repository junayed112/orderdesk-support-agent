#!/usr/bin/env bash
# Prints a BCrypt hash for an approver password (U6 / F16), using Spring Security from the
# project's own classpath: no new dependency. The password is read without echo.
# Usage: scripts/bcrypt-hash.sh   (or: printf '%s\n' "$PW" | scripts/bcrypt-hash.sh)
set -euo pipefail
cd "$(dirname "$0")/.."
cp_file=target/bcrypt-classpath.txt
if [ ! -s "$cp_file" ]; then
  ./mvnw -q -B dependency:build-classpath -Dmdep.outputFile="$cp_file" -Dmdep.includeScope=runtime >/dev/null
fi
java -cp "$(cat "$cp_file")" scripts/BcryptHash.java
