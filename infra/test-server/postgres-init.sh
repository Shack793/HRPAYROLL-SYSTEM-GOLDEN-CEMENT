#!/bin/sh
# First start only: Keycloak's database and the application's rows-only login.
# Grants for finance_app are applied by the API's afterMigrate.sql after every migration.
set -eu
psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname "$POSTGRES_DB" <<EOSQL
CREATE ROLE keycloak LOGIN PASSWORD '${KEYCLOAK_DB_PASSWORD}';
CREATE ROLE finance_app LOGIN PASSWORD '${FINANCE_APP_PASSWORD}' NOSUPERUSER NOCREATEDB NOCREATEROLE;
CREATE DATABASE keycloak OWNER keycloak;
CREATE EXTENSION IF NOT EXISTS pgcrypto;
EOSQL
