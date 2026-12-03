#!/usr/bin/env bash
# Deploys the Golden Cement stack to a shared TEST server, beside whatever else runs there.
#
#   scripts/deploy-test-server.sh setup    first time: Docker if missing, nginx site, HTTPS, then deploy
#   scripts/deploy-test-server.sh          later: ship the current code and rebuild (data is kept)
#   scripts/deploy-test-server.sh status   containers and recent API log lines
#
# Everything runs in Docker on loopback ports; the host's nginx publishes three names:
#   APP_HOST (the application), ID_HOST (sign-in), MAIL_HOST (test e-mails, password-protected).
# Secrets are generated once into .local/test-server/ (git-ignored) and reused on every deploy.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"

SERVER="${TEST_SERVER:-root@169.58.166.26}"
SSH_KEY="${TEST_SERVER_KEY:-$HOME/.ssh/id_ed25519}"
REMOTE="${TEST_REMOTE_DIR:-/opt/golden-cement-test}"
APP_HOST="${TEST_APP_HOST:-goldencement.169-58-166-26.sslip.io}"
ID_HOST="${TEST_ID_HOST:-id.$APP_HOST}"
MAIL_HOST="${TEST_MAIL_HOST:-mail.$APP_HOST}"
APP_PORT=3310 ID_PORT=3311 MAIL_PORT=3312
STATE="$ROOT/.local/test-server"
SSH=(ssh -i "$SSH_KEY" -o BatchMode=yes -o ConnectTimeout=20 "$SERVER")

mkdir -p "$STATE"
chmod 700 "$STATE"

secret() { openssl rand -hex "${1:-24}"; }
# Meets the realm's password policy: 12+ characters with upper, lower, digit and symbol.
test_password() { printf 'Gc-%s-%s!' "$(openssl rand -hex 4 | tr 'a-f' 'A-F')" "$(openssl rand -hex 4)"; }

if [[ ! -f "$STATE/secrets.env" ]]; then
  umask 077
  cat > "$STATE/secrets.env" <<EOF
DB_OWNER_PASSWORD=$(secret)
DB_APP_PASSWORD=$(secret)
KEYCLOAK_DB_PASSWORD=$(secret)
KEYCLOAK_ADMIN_PASSWORD=$(secret)
REDIS_PASSWORD=$(secret)
SESSION_SECRET=$(secret 32)
FINANCE_WEB_CLIENT_SECRET=$(secret)
FINANCE_ADMIN_CLIENT_SECRET=$(secret)
FINANCE_API_CLIENT_SECRET=$(secret)
INVENTORY_CLIENT_SECRET=$(secret)
SALES_CLIENT_SECRET=$(secret)
PAYMENTS_CLIENT_SECRET=$(secret)
PRODUCTS_CLIENT_SECRET=$(secret)
WEIGHBRIDGE_CLIENT_SECRET=$(secret)
TEST_USER_PASSWORD=$(test_password)
MAIL_VIEWER_PASSWORD=$(secret 9)
EOF
  echo "Generated new test secrets in $STATE/secrets.env"
fi
# Secrets added after a secrets file was first made: generated once, then kept.
for name in WEIGHBRIDGE_CLIENT_SECRET; do
  if ! grep -q "^$name=" "$STATE/secrets.env"; then
    umask 077
    echo "$name=$(secret)" >> "$STATE/secrets.env"
    echo "Added $name to $STATE/secrets.env"
  fi
done
set -a
# shellcheck disable=SC1091
source "$STATE/secrets.env"
set +a

if [[ "${1:-}" == "status" ]]; then
  "${SSH[@]}" "cd $REMOTE/src/infra/test-server && docker compose ps && docker compose logs --tail=25 finance-api"
  exit 0
fi

# ---------------------------------------------------------------- the realm and the compose settings
TEST_APP_URL="https://$APP_HOST" node scripts/build-test-realm.mjs "$STATE/realm-pms.json"
umask 077
cat > "$STATE/compose.env" <<EOF
APP_URL=https://$APP_HOST
ID_URL=https://$ID_HOST
APP_PORT=$APP_PORT
ID_PORT=$ID_PORT
MAIL_UI_PORT=$MAIL_PORT
DB_OWNER_PASSWORD=$DB_OWNER_PASSWORD
DB_APP_PASSWORD=$DB_APP_PASSWORD
KEYCLOAK_DB_PASSWORD=$KEYCLOAK_DB_PASSWORD
KEYCLOAK_ADMIN_PASSWORD=$KEYCLOAK_ADMIN_PASSWORD
REDIS_PASSWORD=$REDIS_PASSWORD
SESSION_SECRET=$SESSION_SECRET
FINANCE_WEB_CLIENT_SECRET=$FINANCE_WEB_CLIENT_SECRET
FINANCE_ADMIN_CLIENT_SECRET=$FINANCE_ADMIN_CLIENT_SECRET
EOF

# ---------------------------------------------------------------- first-time host setup
if [[ "${1:-}" == "setup" ]]; then
  echo "== Host setup on $SERVER"
  "${SSH[@]}" 'command -v docker >/dev/null || (apt-get update -qq && DEBIAN_FRONTEND=noninteractive apt-get install -y -qq docker.io docker-compose-v2 >/dev/null && systemctl enable --now docker >/dev/null); docker --version; docker compose version'
fi

# ---------------------------------------------------------------- ship the code (working tree, minus ignored files)
echo "== Shipping code to $SERVER:$REMOTE"
"${SSH[@]}" "mkdir -p $REMOTE && rm -rf $REMOTE/src.next && mkdir -p $REMOTE/src.next"
git ls-files -z --cached --others --exclude-standard | tar --null -T - -czf - | "${SSH[@]}" "tar -xzf - -C $REMOTE/src.next"
"${SSH[@]}" "rm -rf $REMOTE/src.prev; [ -d $REMOTE/src ] && mv $REMOTE/src $REMOTE/src.prev; mv $REMOTE/src.next $REMOTE/src"
scp -q -i "$SSH_KEY" "$STATE/compose.env" "$SERVER:$REMOTE/src/infra/test-server/.env"
scp -q -i "$SSH_KEY" "$STATE/realm-pms.json" "$SERVER:$REMOTE/src/infra/test-server/realm-pms.json"
# Keycloak runs as uid 1000 inside its container and must be able to read the realm.
"${SSH[@]}" "chmod 700 $REMOTE; chmod 600 $REMOTE/src/infra/test-server/.env; chown 1000 $REMOTE/src/infra/test-server/realm-pms.json; chmod 600 $REMOTE/src/infra/test-server/realm-pms.json"

# ---------------------------------------------------------------- protect legacy operational history before V38 replaces the ticket format
# A fresh installation has no existing database service. On upgrades, inspect the running database
# before starting the new API; no data or migration checksums are changed by this preflight.
echo "== Checking weighbridge upgrade compatibility"
"${SSH[@]}" "cd $REMOTE/src/infra/test-server && if [ -n \"\$(docker compose ps -q postgres)\" ]; then docker compose exec -T postgres psql -U finance -d finance -v ON_ERROR_STOP=1 < ../../scripts/weighbridge/check-upgrade.sql; fi"

# ---------------------------------------------------------------- build and start
echo "== Building and starting containers (first build takes several minutes)"
"${SSH[@]}" "cd $REMOTE/src/infra/test-server && docker compose up -d --build 2>&1 | tail -15 && docker compose ps"

# ---------------------------------------------------------------- roles, users and clients added since the realm was imported
# Keycloak imports the realm only once; anything added to the realm file later is synced here, through a
# tunnel to its loopback port (the admin API is not reachable from the internet). Nobody's password changes.
echo "== Syncing the sign-in realm"
TUNNEL_PORT=18180
ssh -i "$SSH_KEY" -o BatchMode=yes -o ConnectTimeout=20 -o ExitOnForwardFailure=yes -N -L "$TUNNEL_PORT:127.0.0.1:$ID_PORT" "$SERVER" &
TUNNEL=$!
trap 'kill $TUNNEL 2>/dev/null || true' EXIT
for _ in $(seq 1 60); do
  curl -fsS -o /dev/null "http://127.0.0.1:$TUNNEL_PORT/realms/pms/.well-known/openid-configuration" && break
  sleep 5
done
KEYCLOAK_URL="http://127.0.0.1:$TUNNEL_PORT" KEYCLOAK_ADMIN_PASSWORD="$KEYCLOAK_ADMIN_PASSWORD" node scripts/sync-realm.mjs "$STATE/realm-pms.json"
kill $TUNNEL 2>/dev/null || true

# ---------------------------------------------------------------- nginx and HTTPS (first time)
if [[ "${1:-}" == "setup" ]]; then
  echo "== nginx site and certificate"
  sed -e "s/__APP_HOST__/$APP_HOST/g" -e "s/__ID_HOST__/$ID_HOST/g" -e "s/__MAIL_HOST__/$MAIL_HOST/g" \
      -e "s/__APP_PORT__/$APP_PORT/g" -e "s/__ID_PORT__/$ID_PORT/g" -e "s/__MAIL_PORT__/$MAIL_PORT/g" \
      infra/test-server/nginx-site.conf.template | "${SSH[@]}" "cat > /etc/nginx/sites-available/golden-cement-test"
  "${SSH[@]}" "printf 'team:%s\n' \"\$(openssl passwd -apr1 '$MAIL_VIEWER_PASSWORD')\" > /etc/nginx/golden-cement-test.htpasswd && chmod 640 /etc/nginx/golden-cement-test.htpasswd && chown root:www-data /etc/nginx/golden-cement-test.htpasswd"
  "${SSH[@]}" "ln -sf /etc/nginx/sites-available/golden-cement-test /etc/nginx/sites-enabled/golden-cement-test && nginx -t && systemctl reload nginx"
  "${SSH[@]}" "certbot --nginx --non-interactive --agree-tos --redirect --keep-until-expiring -d $APP_HOST -d $ID_HOST -d $MAIL_HOST 2>&1 | tail -6"
fi

umask 077
cat > "$STATE/team-access.txt" <<EOF
Golden Cement Ghana Ltd. - TEST server
Demo data only: the distributors, orders and invoices are made up.

Open:  https://$APP_HOST

Password for every login below:  $TEST_USER_PASSWORD

Distributor portal   portal         (Tema Depot Distributors, account owner)
Sales manager        salesmanager   (Kwaku Mensah)
Sales officer        salesofficer   (Efua Owusu)
Finance manager      manager
Finance officer      officer
Cashier              cashier
Credit controller    credit
Finance supervisor   supervisor
Executive            executive
Auditor              auditor
System admin         sysadmin

Plant operations
Gate officer         gate           (Kofi Boakye)
Weighbridge operator weighbridge    (Yaw Mensah)
Appointment officer  appointments
Raw-material officer rawmaterials
Finished goods       finishedgoods  (also confirms bags at the loading bay)
Operations supervisor opsupervisor  (approves typed weights)
Operations viewer    opsviewer

Also available: salesofficer2 (Kojo Asamoah, a second sales officer).

E-mails the system sends (order confirmations, invitations, etc.) can be read at:
https://$MAIL_HOST   user: team   password: $MAIL_VIEWER_PASSWORD
EOF
echo "== Done. Team access details: $STATE/team-access.txt"
