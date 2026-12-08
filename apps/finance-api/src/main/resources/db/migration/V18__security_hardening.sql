-- Security hardening (November 2026).

-- 1. The event publication table, created here instead of by the application at start-up, so the
--    application's database login needs no right to create tables.
CREATE TABLE IF NOT EXISTS public.event_publication (
    id                     uuid                     NOT NULL PRIMARY KEY,
    listener_id            text                     NOT NULL,
    event_type             text                     NOT NULL,
    serialized_event       text                     NOT NULL,
    publication_date       timestamp with time zone NOT NULL,
    completion_date        timestamp with time zone,
    status                 text,
    completion_attempts    integer,
    last_resubmission_date timestamp with time zone
);
CREATE INDEX IF NOT EXISTS event_publication_by_completion_date_idx ON public.event_publication (completion_date);
CREATE INDEX IF NOT EXISTS event_publication_serialized_event_hash_idx ON public.event_publication USING hash (serialized_event);

-- 2. State for the staff security jobs: when the dormant-account check first ran, the last sign-in
--    event already examined, the last audit-chain check.
CREATE SCHEMA IF NOT EXISTS staff;
CREATE TABLE IF NOT EXISTS staff.watch_state (
    key        text        PRIMARY KEY,
    value      text        NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now()
);
COMMENT ON TABLE staff.watch_state IS 'Bookmarks for the security jobs (dormant accounts, sign-in alerts, audit chain).';

-- 3. Giving someone the finance manager or system administrator role needs a second person:
--    the finance manager decides, with a fresh second factor.
INSERT INTO approvals.policies (id, action_type, min_amount, max_amount, required_role, require_step_up, description)
SELECT gen_random_uuid(), 'STAFF_ROLE_GRANT', 0, NULL, 'finance_manager', true,
       'Giving someone the finance manager or system administrator role'
WHERE NOT EXISTS (SELECT 1 FROM approvals.policies WHERE action_type = 'STAFF_ROLE_GRANT');
