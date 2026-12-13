-- The two scale PCs, entry and exit, each sending its own tickets. A PC numbers its tickets itself, so its number is
-- mapped to a plant number (ENTRY-1001, EXIT-1001) and the two never collide. The plant ticket is still the whole visit:
-- the exit PC's weighing completes the entry PC's ticket, as before.
CREATE TABLE weighbridge.scales (
    -- Letters and digits only, so the plant number (ENTRY-1001) can't be read two ways.
    scale_id text PRIMARY KEY CHECK (scale_id ~ '^[a-z][a-z0-9]{0,14}$'),
    bridge text NOT NULL CHECK (bridge IN ('ENTRY', 'EXIT')),
    label text NOT NULL CHECK (length(label) BETWEEN 1 AND 60),
    -- The service account (token client) allowed to send as this scale.
    client_id text NOT NULL CHECK (length(client_id) BETWEEN 1 AND 120),
    enabled boolean NOT NULL DEFAULT true,
    last_seen_at timestamptz,
    last_heartbeat_at timestamptz,
    source_reachable boolean,
    pending integer NOT NULL DEFAULT 0 CHECK (pending >= 0),
    parked integer NOT NULL DEFAULT 0 CHECK (parked >= 0 AND parked <= pending),
    scan_errors integer NOT NULL DEFAULT 0 CHECK (scan_errors >= 0),
    agent text CHECK (length(agent) <= 120),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now()
);
INSERT INTO weighbridge.scales(scale_id, bridge, label, client_id) VALUES
    ('entry', 'ENTRY', 'Entry weighbridge', 'weighbridge-entry'),
    ('exit', 'EXIT', 'Exit weighbridge', 'weighbridge-exit');

-- Each PC ticket as last received, and the plant ticket (the visit) it went to.
CREATE TABLE weighbridge.scale_tickets (
    scale_id text NOT NULL REFERENCES weighbridge.scales(scale_id),
    source_ticket_no text NOT NULL CHECK (source_ticket_no ~ '^[A-Za-z0-9][A-Za-z0-9._/-]{0,47}$'),
    internal_no text NOT NULL UNIQUE,
    ticket_id uuid REFERENCES weighbridge.tickets(id),
    payload jsonb NOT NULL DEFAULT '{}',
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (scale_id, source_ticket_no)
);
CREATE INDEX ix_scale_tickets_feed ON weighbridge.scale_tickets(scale_id, updated_at DESC, source_ticket_no);
CREATE INDEX ix_scale_tickets_visit ON weighbridge.scale_tickets(ticket_id);

-- Every changed submission exactly as the PC sent it: evidence, kept apart from the current snapshot and never changed.
CREATE TABLE weighbridge.scale_submissions (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    scale_id text NOT NULL,
    source_ticket_no text NOT NULL,
    ticket_id uuid NOT NULL REFERENCES weighbridge.tickets(id),
    payload jsonb NOT NULL,
    received_at timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (scale_id, source_ticket_no) REFERENCES weighbridge.scale_tickets(scale_id, source_ticket_no)
);
CREATE INDEX ix_scale_submissions_ticket ON weighbridge.scale_submissions(scale_id, source_ticket_no, id);
CREATE FUNCTION weighbridge.guard_scale_submission() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Scale submissions are append-only' USING ERRCODE = 'P0001';
END $$;
CREATE TRIGGER scale_submissions_guard BEFORE UPDATE OR DELETE ON weighbridge.scale_submissions
    FOR EACH ROW EXECUTE FUNCTION weighbridge.guard_scale_submission();
