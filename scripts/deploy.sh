#!/usr/bin/env bash
# U8 / F23: deploys one app tag to the EC2 host through SSM Run Command (Q2; no SSH from CI).
# Ships infra/server/deploy-on-host.sh, infra/compose/{docker-compose.prod.yml,Caddyfile,db-setup.sh}
# with the command, so the host always runs the files of the commit being deployed.
#
#   INSTANCE_ID=i-… AWS_REGION=ap-south-1 scripts/deploy.sh [--dry-run] <app-tag|previous>
#
# The payments tag is the SHA-256 of data/mock_payments.py (first 16 hex digits), as release.yml
# tags it. Needs AWS credentials (the OIDC role in CI). Exits with the host script's result.
set -euo pipefail
cd "$(dirname "$0")/.."

DRY_RUN=0
if [ "${1:-}" = "--dry-run" ]; then DRY_RUN=1; shift; fi
TAG="${1:-}"
[ -n "$TAG" ] || { echo "usage: $0 [--dry-run] <app-tag|previous>" >&2; exit 2; }
[[ "$TAG" =~ ^[A-Za-z0-9._-]+$ ]] || { echo "bad tag: $TAG" >&2; exit 2; }
: "${INSTANCE_ID:?set INSTANCE_ID (terraform output instance_id)}"
: "${AWS_REGION:?set AWS_REGION}"
POLL_LIMIT="${POLL_LIMIT:-900}"

sha256() { if command -v sha256sum >/dev/null 2>&1; then sha256sum "$1"; else shasum -a 256 "$1"; fi; }
PAYMENTS_TAG="$(sha256 data/mock_payments.py | cut -c1-16)"
b64() { gzip -9 -n < "$1" | base64 | tr -d '\n'; }

# One shell command per file (gzip keeps the SSM command small): echo <b64> | base64 -d | gunzip > <file>
ship() { printf '"echo %s | base64 -d | gunzip > /opt/orderdesk/%s",' "$(b64 "$1")" "$2"; }
# A path the AWS CLI can open. On Git Bash, aws.exe is a Windows program and cannot read /tmp/...
aws_path() { if command -v cygpath >/dev/null 2>&1; then cygpath -m "$1"; else printf '%s' "$1"; fi; }
PARAMS="$(mktemp)"
trap 'rm -f "$PARAMS"' EXIT
{
  printf '{"executionTimeout":["900"],"commands":["set -e","install -d -m 0700 /opt/orderdesk",'
  ship infra/server/deploy-on-host.sh deploy-on-host.sh
  ship infra/compose/docker-compose.prod.yml docker-compose.prod.yml
  ship infra/compose/Caddyfile Caddyfile
  ship infra/compose/db-setup.sh db-setup.sh
  printf '"bash /opt/orderdesk/deploy-on-host.sh %s %s"]}' "$TAG" "$PAYMENTS_TAG"
} > "$PARAMS"

SEND=(aws ssm send-command --region "$AWS_REGION" --instance-ids "$INSTANCE_ID"
  --document-name AWS-RunShellScript --comment "orderdesk deploy $TAG"
  --parameters "file://$(aws_path "$PARAMS")" --query Command.CommandId --output text)

if [ "$DRY_RUN" = 1 ]; then
  echo "would run: ${SEND[*]}"
  echo "app tag: $TAG  payments tag: $PAYMENTS_TAG  instance: $INSTANCE_ID  region: $AWS_REGION"
  echo "parameters: $(wc -c < "$PARAMS" | tr -d ' ') bytes (deploy-on-host.sh, compose, Caddyfile, db-setup.sh)"
  exit 0
fi

COMMAND_ID="$("${SEND[@]}")"
echo "SSM command $COMMAND_ID: deploying $TAG to $INSTANCE_ID"

waited=0
status=Pending
while [ "$waited" -lt "$POLL_LIMIT" ]; do
  sleep 5
  waited=$((waited + 5))
  status="$(aws ssm get-command-invocation --region "$AWS_REGION" --command-id "$COMMAND_ID" \
    --instance-id "$INSTANCE_ID" --query Status --output text 2>/dev/null || echo Pending)"
  case "$status" in Pending|InProgress|Delayed) continue ;; *) break ;; esac
done

aws ssm get-command-invocation --region "$AWS_REGION" --command-id "$COMMAND_ID" --instance-id "$INSTANCE_ID" \
  --query '[StandardOutputContent,StandardErrorContent]' --output text || true
echo "SSM status: $status"
[ "$status" = Success ]
