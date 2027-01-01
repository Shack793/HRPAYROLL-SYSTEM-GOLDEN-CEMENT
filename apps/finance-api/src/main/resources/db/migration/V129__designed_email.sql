-- Designed e-mail: each e-mail keeps its HTML next to its plain text, and may carry attachments (a stored
-- document fetched when it is sent, such as an invoice PDF, or the bytes themselves, such as a statement).
-- HELD: a test site that may only e-mail certain addresses keeps the others in the outbox, unsent.
ALTER TABLE notifications.outbox
    ADD COLUMN html     text,
    ADD COLUMN template text;

ALTER TABLE notifications.outbox DROP CONSTRAINT IF EXISTS outbox_status_check;
ALTER TABLE notifications.outbox
    ADD CONSTRAINT outbox_status_check CHECK (status IN ('PENDING', 'SENT', 'FAILED', 'HELD'));

CREATE TABLE notifications.outbox_files (
    id           uuid PRIMARY KEY,
    outbox_id    uuid NOT NULL REFERENCES notifications.outbox (id) ON DELETE CASCADE,
    position     int  NOT NULL,
    filename     text NOT NULL,
    content_type text NOT NULL DEFAULT 'application/pdf',
    doc_type     text,
    subject_id   uuid,
    content      bytea,
    CONSTRAINT outbox_files_source CHECK ((doc_type IS NOT NULL AND subject_id IS NOT NULL) OR content IS NOT NULL)
);
CREATE INDEX ix_outbox_files_outbox ON notifications.outbox_files (outbox_id, position);
