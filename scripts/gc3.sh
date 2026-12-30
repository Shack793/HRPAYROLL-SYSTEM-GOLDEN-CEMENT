#!/usr/bin/env bash
# gc3, the team's live 3-in-1 test site (HR & Payroll, Finance & Billing, Plant): release, roll back,
# reset Finance's demo data, and check its state. Runs from the admin's machine over SSH as gnsw.
#
#   scripts/gc3.sh status
#   scripts/gc3.sh release <commit> <label> <service>...  e.g. scripts/gc3.sh release HEAD signout finance-web
#   scripts/gc3.sh rollback <release-id>                   undo that release (it must be the live one)
#   scripts/gc3.sh reset-finance --yes                     fresh Finance & Plant demo data; HR is kept
#   scripts/gc3.sh seed-admin                              idempotently seed platformadmin, admin and chef in live Keycloak, platformadmin and chef in HR
#
# Services: finance-web, finance-api, hr, keycloak. A release builds while the old one keeps serving, keeps gc3's own
# settings (infra/3in1 on the server: .env, Keycloak realm, compose), tags the images it replaces as
# before-<release-id>, then switches /opt/golden-cement-3in1/current and starts only the services named.
# sudo (needed only to switch releases) reads its password from GC3_SUDO_PASSWORD or asks; it is never printed.
#
# Two extras for a release that changes more than code (rollback undoes both):
#   GC3_SETTINGS_EDIT='<shell>'  run in the new release's copy of infra/3in1 before it builds, e.g. a sed on .env or
#                                docker-compose.yml; the live release keeps its own copy, unchanged
#   GC3_NGINX_SITE=<file>        gc3's nginx site to use from this release on: checked with nginx -t before anything
#                                switches (refused: the old one stays and nothing is released), loaded right after
set -euo pipefail

HOST="${GC3_HOST:-gnsw@169.58.166.26}"
KEY="${GC3_SSH_KEY:-$HOME/.ssh/id_ed25519}"
SITE="${GC3_SITE:-https://gc3.169-58-166-26.sslip.io}"
ROOT=/opt/golden-cement-3in1
NGINX_SITE=/etc/nginx/sites-available/golden-cement-3in1
PROJECT=golden-cement-3in1
SSH=(ssh -i "$KEY" -o BatchMode=yes -o ConnectTimeout=20 -o ServerAliveInterval=15 "$HOST")
REPO="$(cd "$(dirname "$0")/.." && pwd)"

die() { echo "gc3: $*" >&2; exit 1; }
remote() { "${SSH[@]}" "$@" </dev/null; }
live_release() { remote "basename \$(readlink $ROOT/current)"; }

need_sudo() {
  if [ -z "${GC3_SUDO_PASSWORD:-}" ]; then
    read -rsp "sudo password for $HOST: " GC3_SUDO_PASSWORD
    echo >&2
  fi
}
# One command as root on the server. The password reaches sudo on stdin, never on a command line.
as_root() { printf '%s\n' "$GC3_SUDO_PASSWORD" | "${SSH[@]}" "sudo -S -p '' sh -c '$1'"; }

switch_to() {
  as_root "test -d $ROOT/releases/$1/src && ln -sfn $ROOT/releases/$1 $ROOT/current.next && mv -Tf $ROOT/current.next $ROOT/current"
  [ "$(live_release)" = "$1" ] || die "current did not switch to $1"
}

start() { # services..., always from current and with --no-deps, so PostgreSQL and Keycloak are never recreated
  remote "cd $ROOT/current/src/infra/3in1 && docker compose up -d --no-deps $*" 2>&1 | grep -E 'Started|Error|error' || true
}

read_live_env() {
  remote "grep -m1 '^$1=' $ROOT/current/src/infra/3in1/.env | cut -d= -f2-"
}

seed_platform_admin_keycloak() {
  local admin_user admin_pw test_pw id_port port tunnel attempt ok=1
  admin_user=$(read_live_env KEYCLOAK_ADMIN) || true
  admin_user="${admin_user:-admin}"
  admin_pw=$(read_live_env KEYCLOAK_ADMIN_PASSWORD) || return 1
  test_pw=$(read_live_env TEST_USER_PASSWORD) || return 1
  id_port=$(read_live_env ID_PORT) || true
  id_port="${id_port:-3321}"
  [ -n "$admin_pw" ] && [ -n "$test_pw" ] || {
    echo "gc3: live Keycloak env is missing KEYCLOAK_ADMIN_PASSWORD or TEST_USER_PASSWORD" >&2
    return 1
  }
  # gc3's public sign-in address serves only the pms realm's pages, so the admin API is reached over SSH on the
  # server's own Keycloak port.
  port=$((20000 + RANDOM % 20000))
  ssh -i "$KEY" -o BatchMode=yes -o ConnectTimeout=20 -o ExitOnForwardFailure=yes -N -L "$port:127.0.0.1:$id_port" "$HOST" &
  tunnel=$!
  for attempt in $(seq 1 40); do nc -z 127.0.0.1 "$port" 2>/dev/null && break; sleep 0.25; done
  for attempt in 1 2 3 4 5; do
    # platformadmin signs in with gc3's shared test password; admin with the demo password the owner chose for it.
    if KEYCLOAK_URL="http://127.0.0.1:$port" KEYCLOAK_ADMIN="$admin_user" KEYCLOAK_ADMIN_PASSWORD="$admin_pw" \
      PLATFORM_ADMIN_PASSWORD="$test_pw" node "$REPO/scripts/seed-platform-admin.mjs" \
      && KEYCLOAK_URL="http://127.0.0.1:$port" KEYCLOAK_ADMIN="$admin_user" KEYCLOAK_ADMIN_PASSWORD="$admin_pw" \
      PLATFORM_ADMIN_USERNAME=admin PLATFORM_ADMIN_EMAIL=admin@pms.local PLATFORM_ADMIN_FIRST_NAME=System \
      PLATFORM_ADMIN_PASSWORD='Cement@2026!' node "$REPO/scripts/seed-platform-admin.mjs" \
      && KEYCLOAK_URL="http://127.0.0.1:$port" KEYCLOAK_ADMIN="$admin_user" KEYCLOAK_ADMIN_PASSWORD="$admin_pw" \
      PLATFORM_ADMIN_USERNAME=chef PLATFORM_ADMIN_EMAIL=chef@pms.local PLATFORM_ADMIN_FIRST_NAME=Cement \
      PLATFORM_ADMIN_LAST_NAME=Chef PLATFORM_ADMIN_ROLES=employee \
      PLATFORM_ADMIN_PASSWORD='Cement@2026!' node "$REPO/scripts/seed-platform-admin.mjs"; then
      ok=0
      break
    fi
    [ "$attempt" -eq 5 ] || sleep 4
  done
  kill "$tunnel" 2>/dev/null || true
  wait "$tunnel" 2>/dev/null || true
  return "$ok"
}

seed_admin() {
  seed_platform_admin_keycloak || die "Keycloak admin seed failed; check connectivity and retry: scripts/gc3.sh seed-admin"
  remote "cd $ROOT/current/src/infra/3in1 && docker compose exec -T hr php artisan db:seed --class='Database\\Seeders\\PlatformAdminSeeder' --force" \
    || die "HR admin seed failed; deploy the HR release first, then retry: scripts/gc3.sh seed-admin"
  # The chef's HR account carries HR's own chef role (Meal Menus, Chef Submissions), which Keycloak doesn't hold.
  remote "cd $ROOT/current/src/infra/3in1 && docker compose exec -T hr php artisan db:seed --class='Database\\Seeders\\ChefSignInSeeder' --force" \
    || die "HR chef seed failed; deploy the HR release first, then retry: scripts/gc3.sh seed-admin"
  echo "gc3: platformadmin and chef are seeded in Keycloak and HR; admin in Keycloak (HR makes its account at first sign-in)"
}

status() {
  echo "live release: $(live_release)"
  remote "cd $ROOT/current/src/infra/3in1 && docker compose ps --format '{{.Service}}\t{{.Status}}'"
  sleep 1
  for path in / /finance /operations /hr/login; do
    printf '%-16s %s\n' "$path" "$(curl -s -o /dev/null -w '%{http_code} %{time_total}s' "$SITE$path")"
  done
}

release() {
  [ $# -ge 3 ] || die "usage: scripts/gc3.sh release <commit> <label> <service>..."
  local commit="$1" label="$2"; shift 2
  local svc sha id rel prev
  for svc in "$@"; do
    case "$svc" in finance-web|finance-api|hr|keycloak) ;; *) die "unknown service $svc (finance-web, finance-api, hr, keycloak)";; esac
  done
  sha=$(git -C "$REPO" rev-parse --short "$commit^{commit}") || die "unknown commit $commit"
  id="gc3-$sha-$label-$(date -u +%Y%m%d)"
  rel="$ROOT/releases/$id"
  prev=$(live_release)
  [ "$prev" != "$id" ] || die "$id is already live"
  remote "test ! -e $rel" || die "$rel already exists; pick another label"
  need_sudo
  echo "== $id, replacing $prev: $*"

  as_root "install -d -o gnsw -g gnsw $rel"
  # Only what changed crosses the line: start from the live release's source on the server, then rsync the commit
  # over it, compared by checksum and compressed. On a slow or lossy line a dropped upload is retried and resumes.
  remote "cp -a $ROOT/current/src $rel/src"
  local tree try=1
  tree=$(mktemp -d)
  git -C "$REPO" archive "$sha" | tar xf - -C "$tree"
  until rsync -a --checksum --compress --delete --partial --timeout=60 \
      -e "ssh -i $KEY -o BatchMode=yes -o ConnectTimeout=20 -o ServerAliveInterval=15" "$tree/" "$HOST:$rel/src/"; do
    [ $try -lt 8 ] || { rm -rf "$tree"; die "the upload kept dropping; nothing was switched ($rel is not live)"; }
    echo "   upload dropped; trying again ($try)"; try=$((try + 1)); sleep 10
  done
  rm -rf "$tree"
  # gc3's own settings come from the live release, not from git.
  remote "set -e; rm -r $rel/src/infra/3in1; cp -a $ROOT/current/src/infra/3in1 $rel/src/infra/3in1
          printf 'PREVIOUS=%s\nSERVICES=\"%s\"\nCOMMIT=%s\n' $prev '$*' $sha > $rel/release.env"
  # Keycloak (user keycloak, group root) reads realm-pms.json from the live release every time it starts, a server
  # reboot included. Copied as gnsw the file loses its root group, and Keycloak then can't start: no one can sign in.
  as_root "chgrp root $rel/src/infra/3in1/realm-pms.json && chmod 640 $rel/src/infra/3in1/realm-pms.json"
  if [ -n "${GC3_SETTINGS_EDIT:-}" ]; then
    echo "== changing gc3's settings for this release (the live release keeps its own)"
    printf '%s\n' "$GC3_SETTINGS_EDIT" | "${SSH[@]}" "cd $rel/src/infra/3in1 && sh -se"
    remote "echo SETTINGS_EDITED=yes >> $rel/release.env"
  fi
  if [ -n "${GC3_NGINX_SITE:-}" ]; then
    [ -f "$GC3_NGINX_SITE" ] || die "no file $GC3_NGINX_SITE"
    "${SSH[@]}" "cat > $rel/nginx-site.conf" < "$GC3_NGINX_SITE"
    remote "cp $NGINX_SITE $rel/nginx-site.before.conf"
  fi
  for svc in "$@"; do
    remote "! docker image inspect $PROJECT-$svc:latest >/dev/null 2>&1 || docker image tag $PROJECT-$svc:latest $PROJECT-$svc:before-$id"
  done

  echo "== building (the live release keeps serving)"
  # Detached on the server, so a dropped connection doesn't stop the build.
  remote "cd $rel/src/infra/3in1 && nohup sh -c 'docker compose build $* > $rel/build.log 2>&1; echo exit=\$? >> $rel/build.log' >/dev/null 2>&1 </dev/null &"
  local waited=0
  until remote "grep -q '^exit=' $rel/build.log" 2>/dev/null; do
    sleep 15; waited=$((waited + 15))
    [ $waited -lt 3600 ] || die "build still running after an hour; nothing was switched (log: $rel/build.log)"
  done
  if ! remote "grep -q '^exit=0' $rel/build.log"; then
    remote "tail -n 30 $rel/build.log"
    die "build failed; nothing was switched (log: $rel/build.log)"
  fi

  if [ -n "${GC3_NGINX_SITE:-}" ]; then
    echo "== checking the new nginx site (nginx keeps running the old one until the switch)"
    as_root "cp $rel/nginx-site.conf $NGINX_SITE && if nginx -t 2>/dev/null; then exit 0; else cp $rel/nginx-site.before.conf $NGINX_SITE; exit 1; fi" \
      || die "nginx -t refused $GC3_NGINX_SITE; the old site is back and nothing was switched"
  fi

  echo "== switching to $id"
  switch_to "$id"
  start "$@"
  [ -z "${GC3_NGINX_SITE:-}" ] || as_root "systemctl reload nginx"
  sleep 8
  echo "== ensuring the seeded platform administrator in Keycloak"
  seed_platform_admin_keycloak || die "Keycloak admin seed failed after switching to $id; fix connectivity, then run: scripts/gc3.sh seed-admin"
  status
  echo "Undo with: scripts/gc3.sh rollback $id"
}

rollback() {
  [ $# -eq 1 ] || die "usage: scripts/gc3.sh rollback <release-id>"
  local id="$1" meta prev services svc
  [ "$(live_release)" = "$id" ] || die "$id is not the live release"
  meta=$(remote "cat $ROOT/releases/$id/release.env") || die "$id has no release.env (released by hand); roll back by hand"
  prev=$(sed -n 's/^PREVIOUS=//p' <<<"$meta")
  services=$(sed -n 's/^SERVICES="\(.*\)"$/\1/p' <<<"$meta")
  need_sudo
  echo "== rolling back $id to $prev: $services"
  for svc in $services; do
    remote "docker image tag $PROJECT-$svc:before-$id $PROJECT-$svc:latest"
  done
  switch_to "$prev"
  start $services
  if remote "test -f $ROOT/releases/$id/nginx-site.before.conf"; then
    echo "== putting back the nginx site from before $id"
    as_root "cp $ROOT/releases/$id/nginx-site.before.conf $NGINX_SITE && nginx -t 2>/dev/null && systemctl reload nginx"
  fi
  sleep 8
  status
}

reset_finance() {
  [ "${1:-}" = "--yes" ] || die "this deletes all Finance & Plant data on gc3 (HR is kept). Run: scripts/gc3.sh reset-finance --yes"
  # HR shares the finance database (schema hr), so only Finance's own schemas are dropped, never the database.
  "${SSH[@]}" bash -s <<'REMOTE'
set -euo pipefail
cd /opt/golden-cement-3in1/current/src/infra/3in1
psql() { docker compose exec -T postgres psql -U finance -d finance -v ON_ERROR_STOP=1 "$@" </dev/null; }
B=/opt/golden-cement-3in1/backups/finance-reset-$(date -u +%Y%m%dT%H%M%SZ)
mkdir -p "$B" && chmod 700 "$B"
docker compose exec -T postgres pg_dump -U finance -Fc finance </dev/null > "$B/finance-postgres.dump"
echo "backup of the whole database: $B"
hr_before=$(psql -Atc "select count(*) from pg_tables where schemaname = 'hr'")
docker compose stop finance-web finance-api </dev/null
schemas=$(psql -Atc "select string_agg(quote_ident(nspname), ', ') from pg_namespace where nspname <> 'hr' and nspname <> 'information_schema' and nspname not like 'pg\_%'")
echo "dropping: $schemas"
psql -qc "SET client_min_messages = warning; DROP SCHEMA $schemas CASCADE; CREATE SCHEMA public AUTHORIZATION pg_database_owner; GRANT USAGE ON SCHEMA public TO PUBLIC; CREATE EXTENSION IF NOT EXISTS pgcrypto;"
hr_after=$(psql -Atc "select count(*) from pg_tables where schemaname = 'hr'")
[ "$hr_before" = "$hr_after" ] || { echo "HR tables changed ($hr_before -> $hr_after): stopping"; exit 1; }
echo "HR kept: $hr_after tables"
docker run --rm -v golden-cement-3in1_documents:/d postgres:16-alpine sh -c 'find /d -mindepth 1 -delete' </dev/null
docker compose up -d --no-deps finance-api finance-web </dev/null 2>&1 | grep -E 'Started|rror' || true
echo "waiting for Finance to migrate and load its demo data"
for i in $(seq 1 60); do
  docker compose logs --since 10m finance-api 2>/dev/null | grep -q 'Started ' && break
  sleep 5
done
docker compose logs --since 10m finance-api 2>/dev/null | grep -E 'Started |ERROR' | tail -n 3
REMOTE
  status
}

case "${1:-}" in
  status) status ;;
  release) shift; release "$@" ;;
  rollback) shift; rollback "$@" ;;
  reset-finance) shift; reset_finance "$@" ;;
  seed-admin) seed_admin ;;
  *) sed -n '2,19p' "$0"; exit 1 ;;
esac
