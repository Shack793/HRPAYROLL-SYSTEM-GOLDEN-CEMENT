CREATE SCHEMA IF NOT EXISTS documents;

CREATE TABLE documents.documents (
  id            uuid        PRIMARY KEY,
  doc_type      text        NOT NULL,
  subject_id    uuid        NOT NULL,
  doc_no        text        NOT NULL,
  version       int         NOT NULL DEFAULT 1,
  storage_key   text        NOT NULL UNIQUE,
  sha256        char(64)    NOT NULL,
  size_bytes    bigint      NOT NULL,
  content_type  text        NOT NULL DEFAULT 'application/pdf',
  customer_id   uuid,
  verify_token  char(32),
  verification  jsonb,
  created_at    timestamptz NOT NULL DEFAULT now(),
  UNIQUE (doc_type, subject_id, version)
);
CREATE INDEX ix_documents_subject ON documents.documents (subject_id);
CREATE INDEX ix_documents_token ON documents.documents (verify_token);

-- Stored documents are records: never edited or removed (a new version is a new row).
CREATE TRIGGER trg_documents_immutable BEFORE UPDATE OR DELETE ON documents.documents
  FOR EACH ROW EXECUTE FUNCTION platform.refuse_change();
