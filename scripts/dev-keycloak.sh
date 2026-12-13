#!/usr/bin/env bash
# Runs Keycloak locally on http://localhost:8180 without Docker, importing the "pms" realm, the "pms"
# login theme and the blocked-password list. Mail goes to Mailpit (scripts/dev-mail.sh, inbox on
# http://localhost:8025). Keycloak keeps its data in .local/keycloak-*/data (H2); pass --reset to wipe it
# and re-import the realm from infra/keycloak/realm-pms.json.
#   scripts/dev-keycloak.sh [--reset]
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
VERSION="26.8.2"
KC="$ROOT/.local/keycloak-$VERSION"

if [ ! -x "$KC/bin/kc.sh" ]; then
  echo "Downloading Keycloak $VERSION ..."
  mkdir -p "$ROOT/.local"
  curl -fsSL -o "$ROOT/.local/keycloak.zip" "https://github.com/keycloak/keycloak/releases/download/$VERSION/keycloak-$VERSION.zip"
  (cd "$ROOT/.local" && unzip -q keycloak.zip && rm keycloak.zip)
fi

if [ "${1:-}" = "--reset" ]; then
  rm -rf "$KC/data/h2" "$KC/data/import"
fi

bash "$ROOT/scripts/build-keycloak-enrollment.sh" "$KC"

mkdir -p "$KC/data/import"
cp "$ROOT/infra/keycloak/realm-pms.json" "$KC/data/import/realm-pms.json"
rm -rf "$KC/themes/pms"
cp -R "$ROOT/infra/keycloak/themes/pms" "$KC/themes/pms"
mkdir -p "$KC/data/password-blacklists"
cp "$ROOT/infra/keycloak/password-blacklists/"*.txt "$KC/data/password-blacklists/"

# Requests through scripts/dev-gateway.mjs (a forwarded port) carry X-Forwarded-* headers, and Keycloak answers them
# on that address; requests straight to localhost carry none and stay on localhost.
export KC_PROXY_HEADERS="${KC_PROXY_HEADERS:-xforwarded}"
export KC_BOOTSTRAP_ADMIN_USERNAME="${KC_BOOTSTRAP_ADMIN_USERNAME:-admin}"
export KC_BOOTSTRAP_ADMIN_PASSWORD="${KC_BOOTSTRAP_ADMIN_PASSWORD:-admin}"
# Security notices by email: password, authenticator and passkey changes (not every failed sign-in).
exec "$KC/bin/kc.sh" start-dev --http-port=8180 --import-realm --spi-theme--static-max-age=-1 --spi-theme--cache-themes=false \
  --spi-events-listener--email--include-events=UPDATE_PASSWORD,UPDATE_TOTP,REMOVE_TOTP,UPDATE_CREDENTIAL,REMOVE_CREDENTIAL
