// The HSE document register: each policy, procedure and plan with its review cycle, owner, version and next review, every review kept, and its files attached.
package db.migration;

import java.sql.Statement;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

public class V112__Hse_document_register extends BaseJavaMigration {

    private static final String[] SQL = {
            """
            CREATE TABLE hse.documents (
              id                uuid          PRIMARY KEY,
              category          text          NOT NULL CHECK (category IN ('POLICY','PROCEDURE','PLAN','OTHER')),
              name              text          NOT NULL CHECK (length(name) BETWEEN 2 AND 200),
              review_months     smallint      NOT NULL DEFAULT 12 CHECK (review_months BETWEEN 1 AND 60),
              also_when_needed  boolean       NOT NULL DEFAULT false,
              responsible       text          NOT NULL CHECK (length(responsible) BETWEEN 2 AND 120),
              version           integer       NOT NULL DEFAULT 0 CHECK (version BETWEEN 0 AND 999),
              last_reviewed_on  date,
              next_review_on    date,
              last_change       text          CHECK (last_change IS NULL OR length(last_change) <= 500),
              active            boolean       NOT NULL DEFAULT true,
              created_by        text          NOT NULL,
              created_name      text          NOT NULL,
              created_at        timestamptz   NOT NULL DEFAULT now(),
              updated_at        timestamptz   NOT NULL DEFAULT now(),
              CHECK ((last_reviewed_on IS NULL) = (next_review_on IS NULL))
            )
            """,
            "CREATE UNIQUE INDEX ux_hse_documents_name ON hse.documents (lower(name))",
            """
            CREATE TABLE hse.document_reviews (
              id             uuid          PRIMARY KEY,
              document_id    uuid          NOT NULL REFERENCES hse.documents (id),
              reviewed_on    date          NOT NULL,
              version        integer       NOT NULL CHECK (version BETWEEN 0 AND 999),
              change         text          NOT NULL CHECK (length(change) BETWEEN 2 AND 500),
              approved_by    text          CHECK (approved_by IS NULL OR length(approved_by) BETWEEN 2 AND 120),
              recorded_by    text          NOT NULL,
              recorded_name  text          NOT NULL,
              recorded_at    timestamptz   NOT NULL DEFAULT now()
            )
            """,
            "CREATE INDEX ix_hse_document_reviews ON hse.document_reviews (document_id, reviewed_on DESC)",
            """
            CREATE FUNCTION hse.keep_document_review() RETURNS trigger LANGUAGE plpgsql AS $$
            BEGIN
              RAISE EXCEPTION 'Document reviews are kept as recorded' USING ERRCODE = 'P0001';
            END $$
            """,
            "CREATE TRIGGER document_reviews_keep BEFORE UPDATE OR DELETE ON hse.document_reviews FOR EACH ROW EXECUTE FUNCTION hse.keep_document_review()",
            """
            CREATE FUNCTION hse.keep_document() RETURNS trigger LANGUAGE plpgsql AS $$
            BEGIN
              RAISE EXCEPTION 'Documents leave the register by being marked not in use' USING ERRCODE = 'P0001';
            END $$
            """,
            "CREATE TRIGGER documents_keep BEFORE DELETE ON hse.documents FOR EACH ROW EXECUTE FUNCTION hse.keep_document()",
            "ALTER TABLE hse.files DROP CONSTRAINT files_subject_type_check",
            """
            ALTER TABLE hse.files ADD CONSTRAINT files_subject_type_check
              CHECK (subject_type IN ('INCIDENT','PERMIT','INSPECTION','STANDARD','ACTION','DOCUMENT'))
            """,
    };

    @Override
    public void migrate(Context context) throws Exception {
        try (Statement s = context.getConnection().createStatement()) {
            for (String sql : SQL) {
                s.execute(sql);
            }
        }
    }
}
