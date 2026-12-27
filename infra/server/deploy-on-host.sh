#!/usr/bin/env bash
# U8 / F22-F23: runs ON THE EC2 HOST as root, sent by scripts/deploy.sh through SSM Run Command
# together with docker-compose.prod.yml, Caddyfile and db-setup.sh.
#
#   deploy-on-host.sh <app-tag|previous> <payments-tag>
#   deploy-on-host.sh --self-test        (stubs docker and aws; runs anywhere bash runs)
#
# 1. Takes the deploy lock (one deploy at a time).
# 2. Writes /opt/orderdesk/.env (mode 600) from SSM /orderdesk/prod/ plus the non-secret settings.
# 3. Pulls and starts the tag, waits up to HEALTH_TIMEOUT for GET /health = 200 inside the app.
# 4. Healthy: current-tag := tag, previous-tag := the old current tag. Exit 0.
#    Not healthy: prints the app's last log lines, starts the old current tag again, exit 1 (U8-I4).
# "previous" as the tag deploys previous-tag (the rollback job and rollback.yml use it).
set -euo pipefail

ROOT="${ORDERDESK_ROOT:-/opt/orderdesk}"
HEALTH_TIMEOUT="${HEALTH_TIMEOUT:-90}"
HEALTH_INTERVAL="${HEALTH_INTERVAL:-3}"
REQUIRED_SECRETS="DB_PASSWORD DB_APP_PASSWORD ADMIN_TOKEN WEBHOOK_SECRET"

log() { echo "deploy: $*"; }

compose() { docker compose --project-directory "$ROOT" -f "$ROOT/docker-compose.prod.yml" "$@"; }

# GET /health from inside the app container (the JRE image has bash, not curl).
app_healthy() {
  compose exec -T app bash -c \
    "exec 3<>/dev/tcp/127.0.0.1/8080 && printf 'GET /health HTTP/1.0\r\n\r\n' >&3 && head -1 <&3 | grep -q ' 200 '" \
    >/dev/null 2>&1
}

write_env() {
  local app_tag="$1" payments_tag="$2" tmp name value
  tmp="$(mktemp "$ROOT/.env.XXXXXX")"
  # Code review U8 #10: any exit before the mv removes the half-written file of secrets.
  # shellcheck disable=SC2064 # expand $tmp now: it is local and gone when the trap runs
  trap "rm -f '$tmp'" EXIT
  chmod 600 "$tmp"
  # One "name<TAB>value" line per parameter; the name's last path part is the variable.
  aws ssm get-parameters-by-path --region "$AWS_REGION" --path "$SSM_PATH" --with-decryption \
    --query 'Parameters[].[Name,Value]' --output text |
    while IFS=$'\t' read -r name value; do
      name="${name##*/}"
      case "$value" in
        *"'"*) log "refusing $name: values may not contain a single quote"; exit 1 ;;
      esac
      # Single quotes: compose reads the value literally (BCrypt hashes contain "$").
      printf "%s='%s'\n" "$name" "$value"
    done > "$tmp"
  for name in $REQUIRED_SECRETS; do
    if ! grep -q "^$name='..*'$" "$tmp"; then
      rm -f "$tmp"
      log "missing $SSM_PATH$name in SSM (run scripts/put-secrets.sh)"
      exit 1
    fi
  done
  {
    printf "IMAGE_REPO='%s'\n" "$IMAGE_REPO"
    printf "SITE_HOST='%s'\n" "$SITE_HOST"
    printf "APP_TAG='%s'\n" "$app_tag"
    printf "PAYMENTS_TAG='%s'\n" "$payments_tag"
  } >> "$tmp"
  mv "$tmp" "$ROOT/.env"
  trap - EXIT
}

set_app_tag() {
  sed -i "s/^APP_TAG=.*/APP_TAG='$1'/" "$ROOT/.env"
}

start() {
  log "starting app tag $1"
  set_app_tag "$1"
  compose pull --quiet app payments
  compose up -d --remove-orphans
}

wait_healthy() {
  local waited=0
  while [ "$waited" -lt "$HEALTH_TIMEOUT" ]; do
    if app_healthy; then
      return 0
    fi
    sleep "$HEALTH_INTERVAL"
    waited=$((waited + HEALTH_INTERVAL))
  done
  return 1
}

deploy() {
  local tag="$1" payments_tag="$2" current=""
  # shellcheck source=/dev/null
  . "$ROOT/deploy.conf"
  : "${IMAGE_REPO:?deploy.conf}" "${SITE_HOST:?deploy.conf}" "${AWS_REGION:?deploy.conf}" "${SSM_PATH:?deploy.conf}"

  exec 9>"$ROOT/deploy.lock"
  if command -v flock >/dev/null 2>&1; then
    flock -w 600 9 || { log "another deploy holds the lock"; exit 1; }
  fi

  [ -f "$ROOT/current-tag" ] && current="$(cat "$ROOT/current-tag")"
  if [ "$tag" = "previous" ]; then
    tag="$(cat "$ROOT/previous-tag" 2>/dev/null || true)"
    [ -n "$tag" ] || { log "no previous tag recorded"; exit 1; }
  fi
  [[ "$tag" =~ ^[A-Za-z0-9._-]+$ ]] || { log "bad tag: $tag"; exit 1; }

  write_env "$tag" "$payments_tag"
  start "$tag"
  if wait_healthy; then
    if [ -n "$current" ] && [ "$current" != "$tag" ]; then
      echo "$current" > "$ROOT/previous-tag"
    fi
    echo "$tag" > "$ROOT/current-tag"
    log "ok: $tag is live (previous: ${current:-none})"
    return 0
  fi

  log "FAIL: $tag not healthy after ${HEALTH_TIMEOUT}s; last app log lines:"
  compose logs --no-color --tail 50 app || true
  if [ -n "$current" ] && [ "$current" != "$tag" ]; then
    start "$current"
    if wait_healthy; then
      log "rolled back to $current"
    else
      log "FAIL: $current is not healthy either"
    fi
  fi
  exit 1
}

# ---- self-test: stub docker and aws, deploy a bad tag and a good tag ----------------------------
self_test() {
  local dir bin bad=0 out
  dir="$(mktemp -d)"
  bin="$dir/bin"
  mkdir -p "$bin" "$dir/root"
  cat > "$bin/docker" <<'STUB'
#!/usr/bin/env bash
# Healthy only when .env names a tag in STUB_HEALTHY.
echo "docker $*" >> "$ORDERDESK_ROOT/docker.log"
case " $* " in
  *" exec "*)
    tag="$(sed -n "s/^APP_TAG='\(.*\)'$/\1/p" "$ORDERDESK_ROOT/.env")"
    case " $STUB_HEALTHY " in *" $tag "*) exit 0 ;; *) exit 1 ;; esac ;;
esac
exit 0
STUB
  cat > "$bin/aws" <<'STUB'
#!/usr/bin/env bash
if [ -n "${STUB_QUOTE:-}" ]; then printf "/orderdesk/prod/DB_PASSWORD\tit's-bad\n"; exit 0; fi
printf '/orderdesk/prod/DB_PASSWORD\towner-pw\n/orderdesk/prod/DB_APP_PASSWORD\tapp-pw\n'
printf '/orderdesk/prod/ADMIN_TOKEN\tadmin\n/orderdesk/prod/WEBHOOK_SECRET\thook\n'
printf '/orderdesk/prod/APPROVERS_JSON\t[{"username":"a","passwordHash":"$2a$10$x","tenants":["aurora"]}]\n'
STUB
  chmod +x "$bin/docker" "$bin/aws"
  printf 'IMAGE_REPO=ghcr.io/test\nSITE_HOST=test.example\nAWS_REGION=ap-south-1\nSSM_PATH=/orderdesk/prod/\n' \
    > "$dir/root/deploy.conf"
  echo good1 > "$dir/root/current-tag"

  export ORDERDESK_ROOT="$dir/root" HEALTH_TIMEOUT=2 HEALTH_INTERVAL=1 STUB_HEALTHY="good1 good3"
  export PATH="$bin:$PATH"

  # 1. An unhealthy tag: exit 1, good1 started again, current-tag unchanged.
  if out="$(bash "$0" bad2 pay1 2>&1)"; then
    echo "FAIL unhealthy tag reported success"; bad=1
  elif [ "$(cat "$dir/root/current-tag")" = good1 ] && grep -q "^APP_TAG='good1'$" "$dir/root/.env" \
      && grep -q "rolled back to good1" <<<"$out"; then
    echo "ok   unhealthy tag rolled back to the previous tag"
  else
    echo "FAIL unhealthy tag: current=$(cat "$dir/root/current-tag")"; echo "$out"; bad=1
  fi

  # 2. A healthy tag: exit 0, current-tag good3, previous-tag good1, secrets file mode 600.
  if out="$(bash "$0" good3 pay1 2>&1)" && [ "$(cat "$dir/root/current-tag")" = good3 ] \
      && [ "$(cat "$dir/root/previous-tag")" = good1 ] && grep -q "^DB_APP_PASSWORD='app-pw'$" "$dir/root/.env" \
      && grep -q "^APPROVERS_JSON='\[.*\$2a\$10\$x.*\]'$" "$dir/root/.env"; then
    echo "ok   healthy tag becomes the current tag"
  else
    echo "FAIL healthy tag: current=$(cat "$dir/root/current-tag" 2>/dev/null)"; echo "$out"; bad=1
  fi

  # 3. "previous" deploys good1 again.
  if bash "$0" previous pay1 >/dev/null 2>&1 && [ "$(cat "$dir/root/current-tag")" = good1 ]; then
    echo "ok   previous redeploys the previous tag"
  else
    echo "FAIL previous"; bad=1
  fi

  # 4. A secret with a single quote is refused: exit 1, no .env.XXXXXX left, .env unchanged.
  local before
  before="$(cat "$dir/root/.env")"
  if STUB_QUOTE=1 bash "$0" good3 pay1 >/dev/null 2>&1; then
    echo "FAIL a secret with a quote was accepted"; bad=1
  elif compgen -G "$dir/root/.env.*" >/dev/null; then
    echo "FAIL a refused secret left a temporary file: $(ls "$dir/root"/.env.*)"; bad=1
  elif [ "$(cat "$dir/root/.env")" != "$before" ]; then
    echo "FAIL a refused secret changed .env"; bad=1
  else
    echo "ok   a refused secret leaves no temporary file"
  fi

  rm -rf "$dir"
  return "$bad"
}

case "${1:-}" in
  --self-test) self_test ;;
  ""|-h|--help) echo "usage: $0 <app-tag|previous> <payments-tag> | --self-test" >&2; exit 2 ;;
  *) [ -n "${2:-}" ] || { echo "usage: $0 <app-tag|previous> <payments-tag>" >&2; exit 2; }
     deploy "$1" "$2" ;;
esac
