-- Who attached a receipt paper is kept like every other "by" in the system: the sign-in id as text (the system's own
-- id is "system", and sign-in ids are not always UUIDs).
ALTER TABLE receivables.receipt_files ALTER COLUMN uploaded_by TYPE text USING uploaded_by::text;
