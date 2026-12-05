CREATE TABLE sales.weighbridge_sources (
 source text PRIMARY KEY, client_id text NOT NULL, created_at timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE sales.weighbridge_tickets (
 id uuid PRIMARY KEY, source text NOT NULL REFERENCES sales.weighbridge_sources(source), ticket_no text NOT NULL,
 payload jsonb NOT NULL, fingerprint text NOT NULL, slip_ref text, phase text NOT NULL,
 status text NOT NULL, message text, slip_id uuid REFERENCES sales.loading_slips(id),
 received_at timestamptz NOT NULL DEFAULT now(), updated_at timestamptz NOT NULL DEFAULT now(),
 UNIQUE(source,ticket_no)
);
CREATE UNIQUE INDEX uq_weighbridge_completed_slip ON sales.weighbridge_tickets(slip_id) WHERE status IN ('DISPATCHED','HELD','CORRECTION_REQUIRED');
