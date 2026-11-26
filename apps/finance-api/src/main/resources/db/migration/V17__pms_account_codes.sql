-- Account codes used in the PMS ledger exports. Earlier migrations created this column as sage_code;
-- applied migrations are never edited, so it is renamed here.
ALTER TABLE ledger.accounts RENAME COLUMN sage_code TO pms_code;
COMMENT ON COLUMN ledger.accounts.pms_code IS 'Code of this account in PMS ledger exports (journals and transactions CSV).';
