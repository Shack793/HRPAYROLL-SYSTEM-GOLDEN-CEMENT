-- A payment can be proved with several photos or PDFs (both sides of a bank slip, a MoMo message and a statement line),
-- so the proof moves out of the notice into its own table. Each notice's single slip becomes its first file.
CREATE TABLE sales.payment_notice_files (
  id           uuid        PRIMARY KEY,
  notice_id    uuid        NOT NULL REFERENCES sales.payment_notices (id) ON DELETE CASCADE,
  position     int         NOT NULL CHECK (position BETWEEN 1 AND 5),
  filename     text        NOT NULL,
  content_type text        NOT NULL,
  bytes        bytea       NOT NULL CHECK (octet_length(bytes) <= 5242880),
  created_at   timestamptz NOT NULL DEFAULT now(),
  UNIQUE (notice_id, position)
);

INSERT INTO sales.payment_notice_files (id, notice_id, position, filename, content_type, bytes, created_at)
SELECT gen_random_uuid(), n.id, 1, coalesce(nullif(n.slip_name, ''), 'payment-proof'), coalesce(nullif(lower(n.slip_type), ''), 'application/octet-stream'),
       n.slip_bytes, n.created_at
FROM sales.payment_notices n
WHERE n.slip_bytes IS NOT NULL AND octet_length(n.slip_bytes) > 0;

ALTER TABLE sales.payment_notices DROP COLUMN slip_name, DROP COLUMN slip_type, DROP COLUMN slip_bytes;

-- A field visit can carry several photos.
CREATE INDEX IF NOT EXISTS ix_activity_attachments_activity ON sales.activity_attachments (activity_id);
