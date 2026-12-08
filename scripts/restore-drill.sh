#!/usr/bin/env bash
# Restore drill: proves the latest backup can be used. It checks the manifest, decrypts the finance dump
# into a scratch database, and checks the restored books: the audit trail's hash chain is intact, every
# journal balances, and the main tables have rows. Then it drops the scratch database (KEEP=1 keeps it).
# Run it monthly and record the result (docs/security/runbook.md).
#
#   BACKUP_PASSPHRASE_FILE=... scripts/restore-drill.sh            # or with the private key in gpg
#   scripts/restore-drill.sh .local/backups/finance-20261126T010000Z.dump.gpg
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
DIR="${BACKUP_DIR:-$ROOT/.local/backups}"
export PGHOST="${PGHOST:-127.0.0.1}" PGPORT="${PGPORT:-55432}" PGUSER="${BACKUP_DB_USER:-postgres}" PGOPTIONS="--client-min-messages=warning"
SCRATCH="${DRILL_DATABASE:-finance_restore_drill}"
DUMP="${1:-$(ls -t "$DIR"/finance-*.dump.gpg 2>/dev/null | head -1)}"
[ -n "$DUMP" ] && [ -f "$DUMP" ] || { echo "No finance backup found in $DIR" >&2; exit 1; }
STAMP="$(basename "$DUMP" | sed -E 's/^finance-(.*)\.dump\.gpg$/\1/')"

major="$(psql -Atqc 'SHOW server_version_num' | cut -c1-2)"
BIN="${PG_BIN:-}"
for dir in "/opt/homebrew/opt/postgresql@$major/bin" "/usr/local/opt/postgresql@$major/bin" "/usr/lib/postgresql/$major/bin"; do
  [ -z "$BIN" ] && [ -x "$dir/pg_restore" ] && BIN="$dir"
done
BIN="${BIN:-$(dirname "$(command -v pg_restore)")}"

decrypt() {
  if [ -n "${BACKUP_PASSPHRASE_FILE:-}" ]; then
    gpg --batch --quiet --pinentry-mode loopback --passphrase-file "$BACKUP_PASSPHRASE_FILE" --decrypt "$1"
  else
    gpg --batch --quiet --decrypt "$1"
  fi
}
fail() { echo "DRILL FAILED: $*" >&2; exit 1; }

echo "Restore drill for backup $STAMP"
manifest="$DIR/backup-$STAMP.sha256"
if [ -f "$manifest" ]; then
  (cd "$DIR" && shasum -a 256 -c "$(basename "$manifest")" >/dev/null) || fail "the files don't match the manifest"
  echo "  manifest            ok"
else
  echo "  manifest            missing (checksums not verified)"
fi

psql -qc "DROP DATABASE IF EXISTS $SCRATCH WITH (FORCE)" >/dev/null
psql -qc "CREATE DATABASE $SCRATCH" >/dev/null
trap '[ "${KEEP:-0}" = 1 ] || psql -qc "DROP DATABASE IF EXISTS $SCRATCH WITH (FORCE)" >/dev/null' EXIT
started=$(date +%s)
decrypt "$DUMP" | "$BIN/pg_restore" --no-owner --no-acl --exit-on-error --dbname="$SCRATCH" || fail "pg_restore stopped"
echo "  restore             ok ($(( $(date +%s) - started ))s)"

q() { psql -d "$SCRATCH" -Atqc "$1"; }
broken="$(q 'SELECT platform.verify_audit_chain()')"
[ -z "$broken" ] || fail "audit chain broken at row $broken"
echo "  audit chain         intact ($(q 'SELECT count(*) FROM platform.audit_log') rows)"
unbalanced="$(q 'SELECT count(*) FROM (SELECT entry_id FROM ledger.journal_lines GROUP BY entry_id HAVING sum(debit) <> sum(credit)) x')"
[ "$unbalanced" = 0 ] || fail "$unbalanced journal entries don't balance"
echo "  journals            all balanced ($(q 'SELECT count(DISTINCT entry_id) FROM ledger.journal_lines') entries)"
for t in customers.customers billing.invoices receivables.receipts documents.documents; do
  n="$(q "SELECT count(*) FROM $t")"
  [ "$n" -gt 0 ] || fail "$t is empty"
  printf '  %-19s %s rows\n' "$t" "$n"
done
docs="$DIR/documents-$STAMP.tar.gz.gpg"
if [ -f "$docs" ]; then
  n="$(decrypt "$docs" | tar -tzf - | grep -c '\.pdf$' || true)"
  echo "  documents archive   $n PDFs readable"
fi
echo "DRILL PASSED: backup $STAMP restores and checks out."
