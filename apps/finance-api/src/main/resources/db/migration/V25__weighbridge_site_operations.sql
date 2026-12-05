-- Separate material receipts from sales fulfilment. No stock or invoices are rewritten.
CREATE TABLE sales.weighbridge_site_policy (
 id boolean PRIMARY KEY DEFAULT true CHECK(id),
 open_trip_hours integer NOT NULL DEFAULT 24 CHECK(open_trip_hours BETWEEN 1 AND 720),
 tare_alert_kg numeric(14,3) NOT NULL DEFAULT 0 CHECK(tare_alert_kg >= 0),
 require_loader_confirmation boolean NOT NULL DEFAULT true,
 approved_by text, approved_at timestamptz
);
INSERT INTO sales.weighbridge_site_policy(id) VALUES(true);
CREATE TABLE sales.weighbridge_trips (
 id uuid PRIMARY KEY, source text NOT NULL REFERENCES sales.weighbridge_sources(source), trip_no text NOT NULL,
 movement text NOT NULL CHECK(movement IN ('SUPPLIER_RECEIPT','COMPANY_COLLECTION','NON_MATERIAL')),
 vehicle text NOT NULL, material text, counterparty text, purpose text NOT NULL,
 state text NOT NULL DEFAULT 'OPEN', tare_kg numeric(14,3), gross_kg numeric(14,3), net_kg numeric(14,3),
 first_at timestamptz, second_at timestamptz, created_at timestamptz NOT NULL DEFAULT now(),
 confirmed_at timestamptz, confirmed_by text, confirmation_ref text, closed_at timestamptz,
 UNIQUE(source,trip_no),
 CHECK(material IS NULL OR material IN ('CLINKER','LIMESTONE','GYPSUM'))
);
CREATE UNIQUE INDEX uq_weighbridge_open_vehicle ON sales.weighbridge_trips(vehicle) WHERE closed_at IS NULL;
CREATE TABLE sales.weighbridge_trip_events (
 id uuid PRIMARY KEY, trip_id uuid NOT NULL REFERENCES sales.weighbridge_trips(id), event_key text NOT NULL,
 fingerprint text NOT NULL, payload jsonb NOT NULL, status text NOT NULL, message text,
 approved_by text, approval_reason text, received_at timestamptz NOT NULL DEFAULT now(),
 UNIQUE(trip_id,event_key)
);
CREATE TABLE sales.weighbridge_receipt_ledger (
 id uuid PRIMARY KEY, trip_id uuid NOT NULL REFERENCES sales.weighbridge_trips(id),
 entry_key text NOT NULL, kind text NOT NULL CHECK(kind IN ('RECEIPT','ADJUSTMENT')),
 quantity_kg numeric(14,3) NOT NULL, reason text NOT NULL, actor text NOT NULL,
 created_at timestamptz NOT NULL DEFAULT now(), UNIQUE(trip_id,entry_key)
);
CREATE UNIQUE INDEX uq_weighbridge_one_receipt ON sales.weighbridge_receipt_ledger(trip_id) WHERE kind='RECEIPT';
CREATE TABLE sales.weighbridge_gate_exits (
 ticket_id uuid PRIMARY KEY REFERENCES sales.weighbridge_tickets(id),
 document_ref text NOT NULL, actor text NOT NULL, exited_at timestamptz NOT NULL DEFAULT now()
);
