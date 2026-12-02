#!/usr/bin/env bash
set -euo pipefail

COMPOSE_PATH="${1:?compose path}"
TS="$(date +%Y%m%d%H%M%S)"
OLD_TAG="golden-cement-3in1-keycloak:backup-theme-${TS}"
NEW_TAG="golden-cement-3in1-keycloak:theme-${TS}"

BASE_IMAGE="$(docker inspect golden-cement-3in1-keycloak-1 --format '{{.Config.Image}}')"
docker tag "$BASE_IMAGE" "$OLD_TAG"

cd "$(dirname "$0")"
docker build -t "$NEW_TAG" -t golden-cement-3in1-keycloak:latest .

cd "$COMPOSE_PATH"
docker compose up -d --no-deps --force-recreate keycloak

curl -fsS --retry 30 --retry-delay 3 --retry-all-errors \
  -o /dev/null -w 'Keycloak realm HTTP %{http_code}\n' \
  http://127.0.0.1:3321/realms/pms
