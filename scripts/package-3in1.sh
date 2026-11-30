#!/usr/bin/env bash
set -euo pipefail
umask 077

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
HR_ROOT="$(cd "$ROOT/.." && pwd)"
STATE_DIR="${GC3_STATE_DIR:-$ROOT/.local/3in1}"
RELEASE_DIR="$STATE_DIR/release.XXXXXX"
CURRENT_BRANCH="$(git -C "$ROOT" branch --show-current)"
FINANCE_REF="${1:-origin/$CURRENT_BRANCH}"
HR_REF="${2:-origin/deploy/3in1-trusted-proxy}"
SECRETS_FILE="$STATE_DIR/.env"
REALM_FILE="$STATE_DIR/realm-pms.json"
PORTAL_HOST="${PORTAL_HOST:-gc3.169-58-166-26.sslip.io}"

fail() {
    printf 'ERROR: %s\n' "$*" >&2
    exit 1
}

for command in git node openssl tar; do
    command -v "$command" >/dev/null 2>&1 || fail "Required command not found: $command"
done

git -C "$ROOT" cat-file -e "${FINANCE_REF}^{commit}" 2>/dev/null \
    || fail "Finance/Plant ref not found: $FINANCE_REF"
git -C "$HR_ROOT" cat-file -e "${HR_REF}^{commit}" 2>/dev/null \
    || fail "HR ref not found: $HR_REF"

mkdir -p "$STATE_DIR"
chmod 700 "$STATE_DIR"
RELEASE_DIR="$(mktemp -d "$RELEASE_DIR")"

if [[ ! -f "$SECRETS_FILE" ]]; then
    {
        printf 'PORTAL_HOST=%s\n' "$PORTAL_HOST"
        printf 'PORTAL_URL=https://%s\n' "$PORTAL_HOST"
        printf 'FINANCE_URL=https://%s/finance\n' "$PORTAL_HOST"
        printf 'ID_URL=https://id.%s\n' "$PORTAL_HOST"
        printf 'ID_HOST=id.%s\n' "$PORTAL_HOST"
        printf 'MAIL_HOST=mail.%s\n' "$PORTAL_HOST"
        printf 'HR_PORT=3320\nID_PORT=3321\nMAIL_UI_PORT=3322\nFINANCE_PORT=3323\n'
        printf 'SITE_LABEL="Golden Cement 3-in-1 test"\n'
        printf 'MAIL_UI_USERNAME=gc3-team\n'
        printf 'MAIL_UI_PASSWORD=%s\n' "$(openssl rand -hex 24)"
        printf 'DB_OWNER_PASSWORD=%s\n' "$(openssl rand -hex 32)"
        printf 'DB_APP_PASSWORD=%s\n' "$(openssl rand -hex 32)"
        printf 'KEYCLOAK_DB_PASSWORD=%s\n' "$(openssl rand -hex 32)"
        printf 'HR_DB_PASSWORD=%s\n' "$(openssl rand -hex 32)"
        printf 'HR_DB_ROOT_PASSWORD=%s\n' "$(openssl rand -hex 32)"
        printf 'REDIS_PASSWORD=%s\n' "$(openssl rand -hex 32)"
        printf 'KEYCLOAK_ADMIN_PASSWORD=%s\n' "$(openssl rand -hex 32)"
        printf 'SESSION_SECRET=%s\n' "$(openssl rand -hex 48)"
        printf 'HR_APP_KEY=base64:%s\n' "$(openssl rand -base64 32 | tr -d '\n')"
        printf 'TEST_USER_PASSWORD=Gc3-%s!aA9\n' "$(openssl rand -hex 16)"
        for secret in FINANCE_WEB_CLIENT_SECRET FINANCE_ADMIN_CLIENT_SECRET FINANCE_API_CLIENT_SECRET INVENTORY_CLIENT_SECRET SALES_CLIENT_SECRET PAYMENTS_CLIENT_SECRET PRODUCTS_CLIENT_SECRET HR_WEB_CLIENT_SECRET; do
            printf '%s=%s\n' "$secret" "$(openssl rand -hex 32)"
        done
    } >"$SECRETS_FILE"
    chmod 600 "$SECRETS_FILE"
fi

set -a
# The file is generated above and uses shell-safe values only.
. "$SECRETS_FILE"
set +a

mkdir -p "$RELEASE_DIR/src/hr/docker"

git -C "$ROOT" archive "$FINANCE_REF" | tar -x -C "$RELEASE_DIR/src"
git -C "$HR_ROOT" archive "$HR_REF" | tar -x -C "$RELEASE_DIR/src/hr"

cp "$ROOT/infra/3in1/hr/Dockerfile" "$RELEASE_DIR/src/hr/Dockerfile"
cp "$ROOT/infra/3in1/hr/.dockerignore" "$RELEASE_DIR/src/hr/.dockerignore"
cp "$ROOT/infra/3in1/hr/apache-vhost.conf" "$RELEASE_DIR/src/hr/docker/apache-vhost.conf"
cp "$ROOT/infra/3in1/hr/entrypoint.sh" "$RELEASE_DIR/src/hr/docker/entrypoint.sh"
cp "$ROOT/infra/3in1/hr/bootstrap-demo-users.php" "$RELEASE_DIR/src/infra/3in1/hr/bootstrap-demo-users.php"

node "$RELEASE_DIR/src/scripts/build-3in1-realm.mjs" "$REALM_FILE"
cp "$REALM_FILE" "$RELEASE_DIR/src/infra/3in1/realm-pms.json"

SUBJECTS="$(node --input-type=module -e '
import { readFileSync } from "node:fs";
const realm = JSON.parse(readFileSync(process.argv[1], "utf8"));
for (const name of ["manager", "employee"]) {
  const user = realm.users.find((candidate) => candidate.username === name);
  if (!user?.id) throw new Error(`Missing Keycloak user ${name}`);
  console.log(`${name === "manager" ? "KEYCLOAK_MANAGER_SUBJECT" : "KEYCLOAK_EMPLOYEE_SUBJECT"}=${user.id}`);
}
' "$REALM_FILE")"
grep -v '^KEYCLOAK_\(MANAGER\|EMPLOYEE\)_SUBJECT=' "$SECRETS_FILE" >"$SECRETS_FILE.tmp"
printf '%s\n' "$SUBJECTS" >>"$SECRETS_FILE.tmp"
mv "$SECRETS_FILE.tmp" "$SECRETS_FILE"
chmod 600 "$SECRETS_FILE"
cp "$SECRETS_FILE" "$RELEASE_DIR/src/infra/3in1/.env"

tar -czf "$STATE_DIR/golden-cement-3in1.tar.gz" -C "$RELEASE_DIR" src
chmod 600 "$STATE_DIR/golden-cement-3in1.tar.gz"
printf 'Prepared isolated test release at %s\n' "$STATE_DIR/golden-cement-3in1.tar.gz"
printf 'Finance/Plant ref: %s\nHR ref: %s\n' "$FINANCE_REF" "$HR_REF"
printf 'Test URL: %s\nFinance & Plant: %s\nSign-in: %s\n' "$PORTAL_URL" "$FINANCE_URL" "$ID_URL"
