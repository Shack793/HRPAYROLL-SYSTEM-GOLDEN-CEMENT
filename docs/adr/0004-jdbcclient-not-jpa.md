# 4. Plain SQL through JdbcClient

Status: accepted · 2026-11 (changes the original proposal of JPA plus jOOQ)

## Context
Most of this module is reporting, ageing, allocation and posting: set-based SQL with window functions, `FOR UPDATE SKIP LOCKED`, advisory locks and constraint triggers. An ORM's entity lifecycle adds little here and hides the SQL that auditors and DBAs need to read.

## Decision
Use Spring's `JdbcClient` with SQL in text blocks next to the code that runs it, mapping to Java records. Flyway owns the schema (`V1`..`V16`).

## Consequences
Every query is visible and reviewable; no lazy loading surprises. Type safety comes from records and the integration tests rather than generated classes. jOOQ can still be added later for heavy reports if wanted.
