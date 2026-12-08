-- Support case-insensitive reference checks without rejecting historic records during migration.
CREATE INDEX ix_receipts_normalized_reference ON receivables.receipts(method,upper(trim(reference)))
 WHERE reference IS NOT NULL AND status='POSTED';
