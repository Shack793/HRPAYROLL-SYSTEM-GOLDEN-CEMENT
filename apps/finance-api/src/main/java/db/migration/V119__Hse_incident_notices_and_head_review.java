// Serious incidents: the general manager's notices to the authorities (DFI, Police, Labour office, GNFS), and each report's review by its department head.
package db.migration;

import java.sql.Statement;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

public class V119__Hse_incident_notices_and_head_review extends BaseJavaMigration {

    private static final String[] SQL = {
            """
            CREATE TABLE hse.incident_notices (
              id             uuid          PRIMARY KEY,
              incident_id    uuid          NOT NULL REFERENCES hse.incidents (id),
              authority      text          NOT NULL CHECK (authority IN ('DFI','POLICE','LABOUR_OFFICE','GNFS')),
              notified_on    date          NOT NULL,
              reference      text          CHECK (reference IS NULL OR length(reference) <= 80),
              recorded_by    text          NOT NULL,
              recorded_name  text          NOT NULL,
              recorded_at    timestamptz   NOT NULL DEFAULT now(),
              UNIQUE (incident_id, authority)
            )
            """,
            """
            CREATE FUNCTION hse.keep_incident_notice() RETURNS trigger LANGUAGE plpgsql AS $$
            BEGIN
              RAISE EXCEPTION 'Notices to the authorities are never changed or deleted' USING ERRCODE = 'P0001';
            END $$
            """,
            "CREATE TRIGGER incident_notices_keep BEFORE UPDATE OR DELETE ON hse.incident_notices FOR EACH ROW EXECUTE FUNCTION hse.keep_incident_notice()",
            "ALTER TABLE hse.incidents ADD COLUMN head_review_by text",
            "ALTER TABLE hse.incidents ADD COLUMN head_review_name text",
            "ALTER TABLE hse.incidents ADD COLUMN head_review_at timestamptz",
            "ALTER TABLE hse.incidents ADD COLUMN head_review_note text CHECK (head_review_note IS NULL OR length(head_review_note) BETWEEN 2 AND 2000)",
            "ALTER TABLE hse.incidents ADD CONSTRAINT incidents_head_review_check CHECK ((head_review_at IS NULL) = (head_review_note IS NULL))",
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
