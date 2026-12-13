# 2. The database enforces the accounting rules

Status: accepted · 2026-11

## Context
Application checks can be bypassed by a bug, a script or a manual SQL session. Auditors and the GRA need to trust that the books cannot be quietly altered.

## Decision
PostgreSQL enforces the rules that must never break:
- a deferred constraint trigger refuses any journal entry whose debits and credits differ;
- posted journal lines and the audit log are append-only (update and delete are refused by trigger);
- no entry can be dated in a closed period;
- issued invoices, posted receipts and approved bills cannot be edited, only reversed or credited;
- a partial unique index lets each delivery line be billed once, even under concurrent billing runs;
- price list items cannot overlap in time (exclusion constraint, `btree_gist`);
- every audit row stores a SHA-256 hash of its content and the previous row's hash, so a removed or altered row breaks the chain (`GET /api/v1/audit/verify`).

## Consequences
Corrections are always new documents (credit notes, reversals), which is what accounting practice requires anyway. Tests prove each rule against a real PostgreSQL.
