#!/usr/bin/env bash
# Drops and recreates the local finance database (and stored documents). Development only.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
PORT="${PGPORT_LOCAL:-55432}"
BIN="$(dirname "$(ls /opt/homebrew/opt/postgresql@1[678]/bin/psql 2>/dev/null | tail -1)")"
"$BIN/psql" -h 127.0.0.1 -p "$PORT" -U postgres -qc "DROP DATABASE IF EXISTS finance WITH (FORCE)"
"$BIN/psql" -h 127.0.0.1 -p "$PORT" -U postgres -qc "CREATE DATABASE finance OWNER finance"
"$BIN/psql" -h 127.0.0.1 -p "$PORT" -U postgres -d finance -qc "CREATE EXTENSION IF NOT EXISTS btree_gist"
rm -rf "$ROOT/apps/finance-api/.documents"
echo "finance database recreated"
