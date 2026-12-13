-- The look each stored document was printed in (DocumentService.LAYOUT). Documents printed in an older look can be
-- printed again from their record as a new version; the old file stays, unchanged, for its recorded fingerprint.
ALTER TABLE documents.documents ADD COLUMN layout smallint NOT NULL DEFAULT 1;
CREATE INDEX documents_layout_idx ON documents.documents (layout, doc_type);
