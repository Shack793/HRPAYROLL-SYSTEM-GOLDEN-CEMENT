-- Gateway telemetry is separate from immutable operational weights. No credentials are stored here.
CREATE TABLE weighbridge.gateways (
    client_id text NOT NULL,
    source text NOT NULL,
    last_seen_at timestamptz NOT NULL DEFAULT now(),
    source_reachable boolean NOT NULL,
    pending integer NOT NULL CHECK (pending >= 0),
    parked integer NOT NULL CHECK (parked >= 0),
    scan_errors integer NOT NULL CHECK (scan_errors >= 0),
    PRIMARY KEY (client_id, source)
);
CREATE TABLE weighbridge.gateway_receipts (
    client_id text NOT NULL,
    client_ref text NOT NULL,
    source text NOT NULL,
    ticket_id uuid NOT NULL REFERENCES weighbridge.tickets(id),
    vehicle_reg text NOT NULL,
    weight_kg numeric(12,1) NOT NULL,
    captured_at timestamptz NOT NULL,
    received_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (client_id, client_ref)
);
CREATE INDEX ix_gateway_receipts_received ON weighbridge.gateway_receipts(received_at DESC);
