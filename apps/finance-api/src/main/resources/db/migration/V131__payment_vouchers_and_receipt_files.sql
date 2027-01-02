-- Payment vouchers: the printed authority for each supplier payment. One per supplier in a payment run, one per
-- supplier advance. Numbered once (GCGL-PV-2027-000001); printed when the run or advance is approved, printed again
-- with the same number and check code when it is paid (stage says what the last print showed).
CREATE TABLE payables.payment_vouchers (
    id           uuid PRIMARY KEY,
    voucher_no   text NOT NULL UNIQUE,
    run_id       uuid REFERENCES payables.payment_runs (id),
    supplier_id  uuid NOT NULL REFERENCES payables.suppliers (id),
    advance_id   uuid REFERENCES payables.advances (id),
    verify_token text NOT NULL,
    stage        text NOT NULL DEFAULT '',
    document_id  uuid,
    created_at   timestamptz NOT NULL DEFAULT now(),
    printed_at   timestamptz,
    CONSTRAINT payment_vouchers_one_subject CHECK ((run_id IS NULL) <> (advance_id IS NULL))
);
CREATE UNIQUE INDEX payment_vouchers_run_supplier ON payables.payment_vouchers (run_id, supplier_id) WHERE run_id IS NOT NULL;
CREATE UNIQUE INDEX payment_vouchers_advance ON payables.payment_vouchers (advance_id) WHERE advance_id IS NOT NULL;

-- Scans of the withholding certificates a customer hands over with a payment, kept with the receipt.
CREATE TABLE receivables.receipt_files (
    id            uuid PRIMARY KEY,
    receipt_id    uuid NOT NULL REFERENCES receivables.receipts (id),
    kind          text NOT NULL CHECK (kind IN ('WHT_CERTIFICATE', 'VAT_CERTIFICATE', 'OTHER')),
    file_name     text NOT NULL,
    content_type  text NOT NULL,
    size_bytes    bigint NOT NULL,
    content       bytea NOT NULL,
    uploaded_by   uuid,
    uploaded_name text,
    uploaded_at   timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX receipt_files_receipt ON receivables.receipt_files (receipt_id);
