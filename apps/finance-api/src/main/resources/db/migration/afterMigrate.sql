-- Runs after every Flyway migrate, as the schema owner. The application connects as finance_app,
-- which may read and write rows but owns nothing: it can't alter or drop tables, disable the ledger
-- and audit triggers, or truncate anything. The audit log is append-only for it.
-- Nothing happens if the finance_app role doesn't exist (for example a fresh CI database).
DO $$
DECLARE
    s text;
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'finance_app') THEN
        RAISE NOTICE 'Role finance_app not found: grants skipped';
        RETURN;
    END IF;
    FOR s IN
        SELECT n.nspname FROM pg_namespace n
        WHERE n.nspowner = (SELECT oid FROM pg_roles WHERE rolname = current_user)
          AND n.nspname NOT LIKE 'pg\_%' AND n.nspname <> 'information_schema'
        UNION SELECT 'public'
    LOOP
        EXECUTE format('GRANT USAGE ON SCHEMA %I TO finance_app', s);
        EXECUTE format('GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA %I TO finance_app', s);
        EXECUTE format('GRANT USAGE, SELECT, UPDATE ON ALL SEQUENCES IN SCHEMA %I TO finance_app', s);
        EXECUTE format('GRANT EXECUTE ON ALL FUNCTIONS IN SCHEMA %I TO finance_app', s);
    END LOOP;
    -- Never create objects, in any schema.
    REVOKE CREATE ON SCHEMA public FROM finance_app;
    -- The audit trail: add and read, never change or remove.
    REVOKE UPDATE, DELETE, TRUNCATE ON platform.audit_log FROM finance_app;
    -- A distributor's stock record: add and read; a correction is a new line.
    IF to_regclass('sales.stock_moves') IS NOT NULL THEN
        REVOKE UPDATE, DELETE, TRUNCATE ON sales.stock_moves FROM finance_app;
    END IF;
    IF to_regclass('sales.retailer_allocations') IS NOT NULL THEN
        REVOKE UPDATE, DELETE, TRUNCATE ON sales.retailer_allocations FROM finance_app;
    END IF;
    -- What the scale PCs sent: add and read only.
    IF to_regclass('weighbridge.scale_submissions') IS NOT NULL THEN
        REVOKE UPDATE, DELETE, TRUNCATE ON weighbridge.scale_submissions FROM finance_app;
    END IF;
    -- Flyway's own history is the owner's business.
    REVOKE INSERT, UPDATE, DELETE ON public.flyway_schema_history FROM finance_app;
END
$$;
