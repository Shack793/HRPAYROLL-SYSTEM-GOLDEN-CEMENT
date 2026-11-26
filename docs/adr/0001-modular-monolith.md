# 1. One deployable, many modules

Status: accepted · 2026-11

## Context
Finance covers billing, receivables, credit control, wallets, banking, collections, payables, ledger, costing, budgets and reporting. These areas post to one ledger, often in the same transaction (an invoice and its journal entry must commit together). The team is small and the plant needs one system it can run reliably.

## Decision
`finance-api` is a single Spring Boot application split into modules with Spring Modulith (`billing`, `receivables`, `ledger`, ...). Each module owns a PostgreSQL schema of the same name and exposes a small public API in its base package; everything under `internal` is private. `ModularityTests` fails the build if a module reaches into another's internals or forms a cycle. Modules talk through their public interfaces inside a transaction, or through events after commit (`@ApplicationModuleListener`, stored in the event publication table).

## Consequences
- One deploy, one database, real ACID transactions across billing and the ledger.
- A module can later be split into its own service: its schema, API and events are already separate.
- Teammates' modules (inventory, payments, products, sales) are separate services and integrate over HTTP and RabbitMQ, never through this database.
