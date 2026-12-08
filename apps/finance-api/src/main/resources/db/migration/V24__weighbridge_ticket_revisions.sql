ALTER TABLE sales.weighbridge_tickets ADD COLUMN latest_payload jsonb, ADD COLUMN latest_fingerprint text;

CREATE TABLE sales.weighbridge_ticket_events (
 id bigserial PRIMARY KEY, ticket_id uuid NOT NULL REFERENCES sales.weighbridge_tickets(id),
 fingerprint text NOT NULL, payload jsonb NOT NULL, received_at timestamptz NOT NULL DEFAULT now(),
 UNIQUE(ticket_id,fingerprint)
);
