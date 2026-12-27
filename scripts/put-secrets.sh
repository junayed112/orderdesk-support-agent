#!/usr/bin/env bash
# U8 / F22 (Q5): writes the production secrets to SSM Parameter Store as SecureStrings under
# /orderdesk/prod/, from the operator's machine (AWS CLI logged in as the operator). Terraform only
# grants the host read access, so no value is ever in Terraform state or in git (U8-I2).
#
#   scripts/put-secrets.sh [--dry-run]
#
# Each value comes from the environment variable of the same name. When it is not set:
#   DB_PASSWORD, DB_APP_PASSWORD, ADMIN_TOKEN, WEBHOOK_SECRET: generated, but only if the parameter
#     does not exist yet (the database volume keeps its first password); ADMIN_TOKEN and
#     WEBHOOK_SECRET are shown once so you can keep them; passwords are never shown.
#   APPROVERS_JSON: '[]' if missing (nobody can approve; make hashes with scripts/bcrypt-hash.sh).
#   ANTHROPIC_API_KEY, SECONDARY_API_KEY, SECONDARY_BASE_URL, SECONDARY_MODEL: skipped (optional).
# Values go to the AWS CLI through a temporary file (mode 600), never on the command line.
set -euo pipefail
# Git Bash rewrites /orderdesk/prod/... into a Windows path before aws.exe sees it, so the "exists"
# check never matched and every run made new database passwords. No-op on Linux.
export MSYS_NO_PATHCONV=1

DRY_RUN=0
[ "${1:-}" = "--dry-run" ] && DRY_RUN=1
REGION="${AWS_REGION:-ap-south-1}"
PREFIX=/orderdesk/prod/
GENERATED="DB_PASSWORD DB_APP_PASSWORD ADMIN_TOKEN WEBHOOK_SECRET"
OPTIONAL="ANTHROPIC_API_KEY SECONDARY_API_KEY SECONDARY_BASE_URL SECONDARY_MODEL"

# A path the AWS CLI can open. On Git Bash, aws.exe is a Windows program and cannot read /tmp/...
aws_path() { if command -v cygpath >/dev/null 2>&1; then cygpath -m "$1"; else printf '%s' "$1"; fi; }
rand() { head -c 24 /dev/urandom | od -An -tx1 | tr -d ' \n'; }
json_escape() { sed -e 's/\\/\\\\/g' -e 's/"/\\"/g'; }
exists() { aws ssm get-parameter --region "$REGION" --name "$1" --query Parameter.Name --output text >/dev/null 2>&1; }

put() {
  local name="$1" value="$2" file
  if [ "$DRY_RUN" = 1 ]; then
    echo "would put $PREFIX$name (SecureString)"
    return
  fi
  file="$(mktemp)"
  chmod 600 "$file"
  printf '{"Name":"%s%s","Type":"SecureString","Overwrite":true,"Value":"%s"}' \
    "$PREFIX" "$name" "$(printf '%s' "$value" | json_escape)" > "$file"
  aws ssm put-parameter --region "$REGION" --cli-input-json "file://$(aws_path "$file")" >/dev/null
  rm -f "$file"
  echo "put $PREFIX$name"
}

for name in $GENERATED; do
  value="${!name:-}"
  if [ -n "$value" ]; then
    put "$name" "$value"
  elif [ "$DRY_RUN" = 1 ]; then
    echo "would put $PREFIX$name (SecureString; generated if it does not exist)"
  elif exists "$PREFIX$name"; then
    echo "kept $PREFIX$name (exists)"
  else
    value="$(rand)"
    put "$name" "$value"
    case "$name" in
      ADMIN_TOKEN|WEBHOOK_SECRET) echo "  $name (keep it, shown once): $value" ;;
    esac
  fi
done

if [ -n "${APPROVERS_JSON:-}" ]; then
  put APPROVERS_JSON "$APPROVERS_JSON"
elif [ "$DRY_RUN" = 1 ]; then
  echo "would put ${PREFIX}APPROVERS_JSON (SecureString; [] if not set and missing)"
elif ! exists "${PREFIX}APPROVERS_JSON"; then
  put APPROVERS_JSON '[]'
else
  echo "kept ${PREFIX}APPROVERS_JSON (exists)"
fi

for name in $OPTIONAL; do
  value="${!name:-}"
  if [ -n "$value" ]; then
    put "$name" "$value"
  else
    echo "skip $PREFIX$name (optional; not set)"
  fi
done
