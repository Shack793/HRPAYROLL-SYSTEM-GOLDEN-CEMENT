// Licences and permits carry their files: photos or PDFs of the licence itself, several each, kept for good.
package db.migration;

import java.sql.Statement;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

public class V117__Compliance_licence_files extends BaseJavaMigration {

    private static final String[] SQL = {
            """
            CREATE TABLE compliance.licence_files (
              id             uuid          PRIMARY KEY,
              licence_id     uuid          NOT NULL REFERENCES compliance.licences (id),
              file_name      text          NOT NULL CHECK (length(file_name) BETWEEN 1 AND 200),
              content_type   text          NOT NULL CHECK (content_type IN ('image/jpeg','image/png','image/webp','application/pdf')),
              size_bytes     integer       NOT NULL CHECK (size_bytes BETWEEN 1 AND 5242880),
              sha256         text          NOT NULL,
              data           bytea         NOT NULL,
              uploaded_by    text          NOT NULL,
              uploaded_name  text          NOT NULL,
              uploaded_at    timestamptz   NOT NULL DEFAULT now()
            )
            """,
            "CREATE INDEX ix_licence_files ON compliance.licence_files (licence_id, uploaded_at)",
            """
            CREATE FUNCTION compliance.keep_licence_file() RETURNS trigger LANGUAGE plpgsql AS $$
            BEGIN
              RAISE EXCEPTION 'Licence files are never changed or deleted' USING ERRCODE = 'P0001';
            END $$
            """,
            "CREATE TRIGGER licence_files_keep BEFORE UPDATE OR DELETE ON compliance.licence_files FOR EACH ROW EXECUTE FUNCTION compliance.keep_licence_file()",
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
