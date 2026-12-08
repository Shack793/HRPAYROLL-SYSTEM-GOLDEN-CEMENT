-- Read-only preflight before running the V38 ticket-format replacement on an existing installation.
-- V38 is already applied on current development databases. Never edit its checksum or reset history.
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM information_schema.columns
               WHERE table_schema = 'weighbridge' AND table_name = 'tickets' AND column_name = 'first_kg') THEN
        IF EXISTS (SELECT 1 FROM weighbridge.tickets LIMIT 1) THEN
            RAISE EXCEPTION 'Upgrade stopped: legacy weighbridge tickets exist. V38 replaces their tables. Back up and complete a reviewed legacy-ticket conversion before deploying this release.';
        END IF;
    END IF;
END $$;
