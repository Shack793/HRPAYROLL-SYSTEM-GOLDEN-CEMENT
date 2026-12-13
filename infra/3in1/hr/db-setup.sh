#!/bin/sh
# HR & Payroll's own login and schema in the shared Golden Cement database.
# Runs on every start as the database owner: creates the login and the schema when they are missing,
# keeps the login's password equal to HR_DB_PASSWORD, and changes nothing else.
set -eu
psql -v ON_ERROR_STOP=1 -v hr_password="$HR_DB_PASSWORD" <<'EOSQL'
SELECT format('CREATE ROLE hr LOGIN PASSWORD %L NOSUPERUSER NOCREATEDB NOCREATEROLE', :'hr_password')
 WHERE NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'hr') \gexec
SELECT format('ALTER ROLE hr WITH LOGIN PASSWORD %L', :'hr_password') \gexec
CREATE SCHEMA IF NOT EXISTS hr AUTHORIZATION hr;
EOSQL
