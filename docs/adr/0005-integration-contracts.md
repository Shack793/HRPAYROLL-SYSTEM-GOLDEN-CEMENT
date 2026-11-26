# 5. How other modules integrate

Status: accepted · 2026-11

## Decision
- **REST first.** `contracts/openapi.json` is the contract. Writes from other modules carry an `Idempotency-Key`; a repeat returns the first answer with `Idempotent-Replayed: true`. Billable events are also unique by their source (module, type, reference).
- **Events second.** Finance publishes facts (`invoice.issued`, `receipt.posted`, `payout.requested`, ...) to the RabbitMQ topic exchange `finance.events` from a transactional outbox, so an event is sent if and only if its transaction committed. See `contracts/asyncapi.yaml`.
- **Finance never reads another module's database**, and no module reads finance's.
- Money is sent as decimal strings (`"76140.00"`), never floating point.

## Consequences
Teammates can integrate with only an HTTP client and a Keycloak client secret. RabbitMQ is optional (`rabbit` profile) until the plant's broker is in place.
