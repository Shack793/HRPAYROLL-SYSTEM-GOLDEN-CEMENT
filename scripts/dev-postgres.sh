#!/usr/bin/env bash
# Starts a project-local PostgreSQL cluster on 127.0.0.1:55432 (no Docker needed).
# Data lives in .local/pgdata. Creates the finance, finance_test and keycloak databases, and HR & Payroll's
# own login and schema (hr) in the shared finance database.
#   scripts/dev-postgres.sh          start (initialising on first run)
#   scripts/dev-postgres.sh stop     stop
set -euo pipefail
export LC_ALL="${LC_ALL:-C}"   # macOS: postgres refuses to start without a valid locale in the environment

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
DATA="$ROOT/.local/pgdata"
PORT="${PGPORT_LOCAL:-55432}"

pick_bin() {
  for v in 18 17 16; do
    if [ -x "/opt/homebrew/opt/postgresql@$v/bin/pg_ctl" ]; then echo "/opt/homebrew/opt/postgresql@$v/bin"; return; fi
    if [ -x "/usr/local/opt/postgresql@$v/bin/pg_ctl" ]; then echo "/usr/local/opt/postgresql@$v/bin"; return; fi
  done
  dirname "$(command -v pg_ctl)"
}
BIN="$(pick_bin)"

if [ "${1:-start}" = "stop" ]; then
  "$BIN/pg_ctl" -D "$DATA" stop -m fast
  exit 0
fi

if [ ! -f "$DATA/PG_VERSION" ]; then
  mkdir -p "$DATA"
  "$BIN/initdb" -D "$DATA" -U postgres --auth-local=trust --auth-host=trust -E UTF8 --locale=C >/dev/null
  echo "listen_addresses = '127.0.0.1'" >> "$DATA/postgresql.conf"
  echo "port = $PORT" >> "$DATA/postgresql.conf"
  echo "timezone = 'UTC'" >> "$DATA/postgresql.conf"
fi

if ! "$BIN/pg_ctl" -D "$DATA" status >/dev/null 2>&1; then
  "$BIN/pg_ctl" -D "$DATA" -l "$ROOT/.local/postgres.log" -w start >/dev/null
fi

psql_() { "$BIN/psql" -h 127.0.0.1 -p "$PORT" -U postgres -v ON_ERROR_STOP=1 -qtAc "$1"; }

# Room for the apps, the tunnel's copy and a test run at the same time: with the default 100 the connections ran
# out and HR's pages came back empty. Set once; PostgreSQL restarts that one time to apply it.
if [ "$(psql_ "SHOW max_connections")" -lt 300 ]; then
  psql_ "ALTER SYSTEM SET max_connections = 300"
  "$BIN/pg_ctl" -D "$DATA" -l "$ROOT/.local/postgres.log" -w restart >/dev/null
fi
psql_ "SELECT 1 FROM pg_roles WHERE rolname='finance'" | grep -q 1 || psql_ "CREATE ROLE finance LOGIN PASSWORD 'finance' CREATEDB"
# The application's login: rows only, owns nothing (grants come from db/migration/afterMigrate.sql).
psql_ "SELECT 1 FROM pg_roles WHERE rolname='finance_app'" | grep -q 1 || psql_ "CREATE ROLE finance_app LOGIN PASSWORD 'finance_app' NOSUPERUSER NOCREATEDB NOCREATEROLE"
# HR & Payroll's login: owns its own schema in the shared database and nothing else.
psql_ "SELECT 1 FROM pg_roles WHERE rolname='hr'" | grep -q 1 || psql_ "CREATE ROLE hr LOGIN PASSWORD 'hr' NOSUPERUSER NOCREATEDB NOCREATEROLE"
for db in finance finance_test keycloak; do
  psql_ "SELECT 1 FROM pg_database WHERE datname='$db'" | grep -q 1 || psql_ "CREATE DATABASE $db OWNER finance"
done
for db in finance finance_test; do
  "$BIN/psql" -h 127.0.0.1 -p "$PORT" -U postgres -d "$db" -qtAc "CREATE EXTENSION IF NOT EXISTS btree_gist; CREATE EXTENSION IF NOT EXISTS pgcrypto;" >/dev/null
done
"$BIN/psql" -h 127.0.0.1 -p "$PORT" -U postgres -d finance -qtAc "CREATE SCHEMA IF NOT EXISTS hr AUTHORIZATION hr;" >/dev/null
echo "PostgreSQL $("$BIN/postgres" --version | awk '{print $3}') running on 127.0.0.1:$PORT (databases: finance with schema hr, finance_test, keycloak)"
