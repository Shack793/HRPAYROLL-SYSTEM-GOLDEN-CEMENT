#!/usr/bin/env bash
# Runs Mailpit, the development mail catcher, without Docker: SMTP on 127.0.0.1:1025 (where Keycloak and
# finance-api send in development) and the inbox on http://localhost:8025. Nothing is delivered anywhere.
# Messages are kept in .local/mailpit/mailpit.db (pass --reset to empty it).
#   scripts/dev-mail.sh [--reset]
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
DIR="$ROOT/.local/mailpit"

if [ ! -x "$DIR/mailpit" ]; then
  case "$(uname -s)-$(uname -m)" in
    Darwin-arm64) ASSET="mailpit-darwin-arm64.tar.gz" ;;
    Darwin-x86_64) ASSET="mailpit-darwin-amd64.tar.gz" ;;
    Linux-x86_64) ASSET="mailpit-linux-amd64.tar.gz" ;;
    Linux-aarch64) ASSET="mailpit-linux-arm64.tar.gz" ;;
    *) echo "No Mailpit build for $(uname -s) $(uname -m); use docker compose (infra/docker-compose.yml) instead." >&2; exit 1 ;;
  esac
  echo "Downloading Mailpit ..."
  mkdir -p "$DIR"
  curl -fsSL -o "$DIR/mailpit.tar.gz" "https://github.com/axllent/mailpit/releases/latest/download/$ASSET"
  tar -xzf "$DIR/mailpit.tar.gz" -C "$DIR"
  rm "$DIR/mailpit.tar.gz"
fi

if [ "${1:-}" = "--reset" ]; then
  rm -f "$DIR/mailpit.db"
fi

exec "$DIR/mailpit" --smtp 127.0.0.1:1025 --listen 127.0.0.1:8025 --database "$DIR/mailpit.db" \
  --smtp-auth-accept-any --smtp-auth-allow-insecure
