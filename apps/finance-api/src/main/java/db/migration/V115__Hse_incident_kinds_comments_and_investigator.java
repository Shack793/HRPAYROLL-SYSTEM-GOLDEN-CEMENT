// Incidents: several kinds per report (the most serious is its class) plus Other, the investigator's name, restricted work hours and monitoring, and comments that are never changed.
package db.migration;

import java.sql.Statement;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

public class V115__Hse_incident_kinds_comments_and_investigator extends BaseJavaMigration {

    private static final String KINDS = "'OBSERVATION','NEAR_MISS','FIRST_AID','MEDICAL_TREATMENT','RESTRICTED_WORK','LOST_TIME','FATALITY',"
            + "'PROPERTY_DAMAGE','FIRE','ENVIRONMENTAL','VEHICLE','CHEMICAL_EXPOSURE','UNSAFE_EQUIPMENT','NON_COMPLIANCE','OTHER'";

    private static final String[] SQL = {
            "ALTER TABLE hse.incidents DROP CONSTRAINT incidents_kind_check",
            "ALTER TABLE hse.incidents ADD CONSTRAINT incidents_kind_check CHECK (kind IN (" + KINDS + "))",
            "ALTER TABLE hse.incidents ADD COLUMN kinds text[]",
            "UPDATE hse.incidents SET kinds = ARRAY[kind]",
            "ALTER TABLE hse.incidents ALTER COLUMN kinds SET NOT NULL",
            "ALTER TABLE hse.incidents ADD CONSTRAINT incidents_kinds_check CHECK (cardinality(kinds) BETWEEN 1 AND 15 AND kind = ANY (kinds)"
                    + " AND kinds <@ ARRAY[" + KINDS + "]::text[])",
            "ALTER TABLE hse.incidents ADD COLUMN investigator_name text CHECK (investigator_name IS NULL OR length(investigator_name) BETWEEN 2 AND 120)",
            "UPDATE hse.incidents SET investigator_name = reviewed_name WHERE status = 'INVESTIGATING' AND length(reviewed_name) BETWEEN 2 AND 120",
            "ALTER TABLE hse.incidents ADD COLUMN hours_off numeric(6,1) CHECK (hours_off IS NULL OR hours_off BETWEEN 0 AND 2000)",
            "ALTER TABLE hse.incidents ADD COLUMN monitoring_until date",
            "ALTER TABLE hse.incidents ADD CONSTRAINT incidents_restricted_check CHECK ((hours_off IS NULL AND monitoring_until IS NULL)"
                    + " OR 'RESTRICTED_WORK' = ANY (kinds))",
            """
            CREATE TABLE hse.incident_comments (
              id           uuid          PRIMARY KEY,
              incident_id  uuid          NOT NULL REFERENCES hse.incidents (id),
              body         text          NOT NULL CHECK (length(body) BETWEEN 2 AND 2000),
              author_id    text          NOT NULL,
              author_name  text          NOT NULL,
              author_role  text          NOT NULL CHECK (length(author_role) BETWEEN 2 AND 60),
              created_at   timestamptz   NOT NULL DEFAULT now()
            )
            """,
            "CREATE INDEX ix_incident_comments ON hse.incident_comments (incident_id, created_at)",
            """
            CREATE FUNCTION hse.keep_incident_comment() RETURNS trigger LANGUAGE plpgsql AS $$
            BEGIN
              RAISE EXCEPTION 'Incident comments are never changed or deleted' USING ERRCODE = 'P0001';
            END $$
            """,
            "CREATE TRIGGER incident_comments_keep BEFORE UPDATE OR DELETE ON hse.incident_comments FOR EACH ROW EXECUTE FUNCTION hse.keep_incident_comment()",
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
