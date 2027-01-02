-- Microsoft 365 mail.
-- The outbox records which route sent each e-mail (a 365 mailbox, or the SMTP server) and keeps bounced ones apart.
ALTER TABLE notifications.outbox ADD COLUMN IF NOT EXISTS sent_via text;
ALTER TABLE notifications.outbox ADD COLUMN IF NOT EXISTS bounced_at timestamptz;
ALTER TABLE notifications.outbox DROP CONSTRAINT IF EXISTS outbox_status_check;
ALTER TABLE notifications.outbox
    ADD CONSTRAINT outbox_status_check CHECK (status IN ('PENDING', 'SENT', 'FAILED', 'HELD', 'BOUNCED'));

-- Addresses that bounced for good ("no such mailbox"): nothing more goes to them until someone clears them
-- (correcting the customer's e-mail, or Try again in Settings).
CREATE TABLE IF NOT EXISTS notifications.bounced_addresses (
    address    text        PRIMARY KEY CHECK (address = lower(address)),
    reason     text        NOT NULL,
    outbox_id  uuid,
    bounced_at timestamptz NOT NULL DEFAULT now(),
    cleared_at timestamptz,
    cleared_by text
);

-- Bounce reports already read from a 365 mailbox, so each is read once, and how far each mailbox has been read.
CREATE TABLE IF NOT EXISTS notifications.bounce_reports (
    mailbox    text        NOT NULL,
    message_id text        NOT NULL,
    outcome    text        NOT NULL,
    read_at    timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (mailbox, message_id)
);
CREATE TABLE IF NOT EXISTS notifications.bounce_cursor (
    mailbox       text        PRIMARY KEY,
    last_received timestamptz NOT NULL
);

-- My MailBox preferences for staff whose mailbox is in Microsoft 365 (they have no built-in mailbox row).
CREATE TABLE IF NOT EXISTS mail.m365_preferences (
    user_id   text PRIMARY KEY,
    signature text NOT NULL DEFAULT ''
);
