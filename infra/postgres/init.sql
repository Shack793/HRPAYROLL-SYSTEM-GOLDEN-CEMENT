-- First start of the Postgres container: one database for finance, one for Keycloak.
CREATE ROLE keycloak LOGIN PASSWORD 'keycloak';
-- The application's login: rows only, owns nothing (grants: apps/finance-api db/migration/afterMigrate.sql).
CREATE ROLE finance_app LOGIN PASSWORD 'finance_app' NOSUPERUSER NOCREATEDB NOCREATEROLE;
CREATE DATABASE keycloak OWNER keycloak;
CREATE DATABASE finance_test OWNER finance;
