#!/usr/bin/env bash
set -euo pipefail
umask 077

if [[ "$(id -u)" -ne 0 ]]; then
    printf 'Run this script as root.\n' >&2
    exit 1
fi

ARCHIVE="${1:?Usage: install-3in1-release.sh <archive.tar.gz> <release-id>}"
RELEASE_ID="${2:?Usage: install-3in1-release.sh <archive.tar.gz> <release-id>}"
ROOT=/opt/golden-cement-3in1
RELEASE="$ROOT/releases/$RELEASE_ID"
CURRENT="$ROOT/current"
NEXT="$ROOT/current.next"

[[ -r "$ARCHIVE" ]] || { printf 'Release archive is not readable: %s\n' "$ARCHIVE" >&2; exit 1; }
[[ "$RELEASE_ID" =~ ^[A-Za-z0-9._-]+$ ]] || { printf 'Invalid release identifier.\n' >&2; exit 1; }
[[ ! -e "$RELEASE" ]] || { printf 'Release already exists: %s\n' "$RELEASE" >&2; exit 1; }
[[ ! -e "$NEXT" && ! -L "$NEXT" ]] || { printf 'Refusing to replace existing path: %s\n' "$NEXT" >&2; exit 1; }
if [[ -e "$CURRENT" || -L "$CURRENT" ]]; then
    [[ -L "$CURRENT" ]] || { printf 'Refusing to replace non-symlink path: %s\n' "$CURRENT" >&2; exit 1; }
fi

command -v docker >/dev/null 2>&1 || { printf 'Docker is required.\n' >&2; exit 1; }
docker compose version >/dev/null

install -d -o gnsw "$RELEASE"
tar -xzf "$ARCHIVE" --no-same-owner -C "$RELEASE"
find "$RELEASE/src" -type d -exec chmod 755 {} +
find "$RELEASE/src" -type f -exec chmod 644 {} +
[[ -r "$RELEASE/src/infra/3in1/.env" ]] || { printf 'Release is missing its private .env file.\n' >&2; exit 1; }
[[ -r "$RELEASE/src/infra/3in1/realm-pms.json" ]] || { printf 'Release is missing its generated Keycloak realm.\n' >&2; exit 1; }
chmod 600 "$RELEASE/src/infra/3in1/.env"
chmod 640 "$RELEASE/src/infra/3in1/realm-pms.json"
chown -R gnsw "$RELEASE"

cd "$RELEASE/src/infra/3in1"
for service in keycloak finance-api finance-web hr; do
    docker compose build "$service"
done

ln -s "$RELEASE" "$NEXT"
mv -Tf "$NEXT" "$CURRENT"

cd "$CURRENT/src/infra/3in1"
docker compose up -d
docker compose ps

bash "$CURRENT/src/scripts/install-3in1-nginx.sh"

printf '3-in-1 release %s is installed under %s.\n' "$RELEASE_ID" "$ROOT"
