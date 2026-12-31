CREATE SCHEMA IF NOT EXISTS mail;
CREATE TABLE mail.mailboxes (
 user_id text PRIMARY KEY, email text NOT NULL UNIQUE, display_name text NOT NULL,
 signature text NOT NULL DEFAULT '', automatic boolean NOT NULL DEFAULT true, created_at timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE mail.messages (
 id uuid PRIMARY KEY, owner_id text NOT NULL REFERENCES mail.mailboxes(user_id),
 folder text NOT NULL CHECK (folder IN ('INBOX','DRAFTS','OUTBOX','SENT','ARCHIVE','SPAM','TRASH')),
 sender text NOT NULL, recipients text NOT NULL DEFAULT '', cc text NOT NULL DEFAULT '', bcc text NOT NULL DEFAULT '',
 subject text NOT NULL DEFAULT '', body text NOT NULL DEFAULT '',
 is_read boolean NOT NULL DEFAULT false, starred boolean NOT NULL DEFAULT false,
 status text NOT NULL DEFAULT 'RECEIVED', attempts integer NOT NULL DEFAULT 0,
 next_attempt_at timestamptz NOT NULL DEFAULT now(), last_error text,
 source_key text, created_at timestamptz NOT NULL DEFAULT now(), sent_at timestamptz,
 UNIQUE(owner_id, source_key)
);
CREATE INDEX mail_messages_owner_folder ON mail.messages(owner_id, folder, created_at DESC);
CREATE INDEX mail_messages_due ON mail.messages(next_attempt_at) WHERE status = 'QUEUED';
CREATE TABLE mail.attachments (
 id uuid PRIMARY KEY, message_id uuid NOT NULL REFERENCES mail.messages(id) ON DELETE CASCADE,
 filename text NOT NULL, content_type text NOT NULL, data bytea NOT NULL,
 CHECK (octet_length(data) <= 10485760)
);
CREATE INDEX mail_attachments_message ON mail.attachments(message_id);
CREATE TABLE mail.delivery_recipients (
 message_id uuid NOT NULL REFERENCES mail.messages(id) ON DELETE CASCADE,
 recipient text NOT NULL, delivered boolean NOT NULL DEFAULT false,
 PRIMARY KEY(message_id, recipient)
);
CREATE TABLE mail.inbound_receipts (
 source_key text PRIMARY KEY, received_at timestamptz NOT NULL DEFAULT now()
);
