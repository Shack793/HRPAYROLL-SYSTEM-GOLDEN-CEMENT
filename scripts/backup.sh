#!/usr/bin/env bash
# Encrypted backup: the finance database (and Keycloak's, when it runs on PostgreSQL) plus issued
# documents, each encrypted with GnuPG before it touches disk, with a SHA-256 manifest.
#
#   BACKUP_GPG_RECIPIENT=backups@goldencement.example scripts/backup.sh   # public key (production)
#   BACKUP_PASSPHRASE_FILE=/run/secrets/backup_passphrase scripts/backup.sh  # passphrase (small sites)
#
# Settings (environment): PGHOST, PGPORT, BACKUP_DB_USER (a role that can read everything),
# BACKUP_DATABASES ("finance" or "finance keycloak"), FINANCE_DOCUMENTS_DIR, BACKUP_DIR,
# BACKUP_KEEP_DAYS (local copies; default 35), BACKUP_UPLOAD_CMD (run with the files as arguments,
# e.g. "rclone copy --immutable" to an off-site bucket with object lock).
# Nightly at 01:00 from cron; point-in-time recovery comes from WAL archiving (docs/security/README.md).
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
OUT="${BACKUP_DIR:-$ROOT/.local/backups}"
export PGHOST="${PGHOST:-127.0.0.1}" PGPORT="${PGPORT:-55432}" PGUSER="${BACKUP_DB_USER:-postgres}"
DATABASES="${BACKUP_DATABASES:-finance}"
DOCS="${FINANCE_DOCUMENTS_DIR:-$ROOT/apps/finance-api/.documents}"
KEEP="${BACKUP_KEEP_DAYS:-35}"
STAMP="$(date -u +%Y%m%dT%H%M%SZ)"

# pg_dump must be the server's major version or newer.
pg_bin() {
  if [ -n "${PG_BIN:-}" ]; then echo "$PG_BIN"; return; fi
  local major; major="$(psql -Atqc 'SHOW server_version_num' 2>/dev/null | cut -c1-2 || true)"
  for dir in "/opt/homebrew/opt/postgresql@$major/bin" "/usr/local/opt/postgresql@$major/bin" "/usr/lib/postgresql/$major/bin"; do
    [ -x "$dir/pg_dump" ] && { echo "$dir"; return; }
  done
  dirname "$(command -v pg_dump)"
}

encrypt() { # stdin -> $1
  if [ -n "${BACKUP_GPG_RECIPIENT:-}" ]; then
    gpg --batch --yes --trust-model always --encrypt --recipient "$BACKUP_GPG_RECIPIENT" --output "$1"
  elif [ -n "${BACKUP_PASSPHRASE_FILE:-}" ]; then
    gpg --batch --yes --pinentry-mode loopback --passphrase-file "$BACKUP_PASSPHRASE_FILE" --symmetric --cipher-algo AES256 --output "$1"
  else
    echo "Set BACKUP_GPG_RECIPIENT (public key) or BACKUP_PASSPHRASE_FILE: backups are never written unencrypted." >&2
    exit 2
  fi
}

BIN="$(pg_bin)"
mkdir -p "$OUT"
chmod 700 "$OUT"
files=()
for db in $DATABASES; do
  f="$OUT/$db-$STAMP.dump.gpg"
  "$BIN/pg_dump" --format=custom --compress=6 --dbname="$db" | encrypt "$f"
  files+=("$f")
done
if [ -d "$DOCS" ]; then
  f="$OUT/documents-$STAMP.tar.gz.gpg"
  tar -C "$DOCS" -czf - . | encrypt "$f"
  files+=("$f")
fi
manifest="$OUT/backup-$STAMP.sha256"
(cd "$OUT" && shasum -a 256 $(for f in "${files[@]}"; do basename "$f"; done)) > "$manifest"
files+=("$manifest")

if [ -n "${BACKUP_UPLOAD_CMD:-}" ]; then
  # shellcheck disable=SC2086
  $BACKUP_UPLOAD_CMD "${files[@]}"
fi
find "$OUT" -type f \( -name '*.gpg' -o -name '*.sha256' \) -mtime +"$KEEP" -delete

echo "Backup $STAMP: ${#files[@]} files in $OUT"
for f in "${files[@]}"; do printf '  %s  %s\n' "$(du -h "$f" | cut -f1)" "$(basename "$f")"; done
