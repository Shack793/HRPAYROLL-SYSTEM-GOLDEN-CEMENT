// HSE escalation from the HSE Operational Process: danger now, potential severity, stop work, statutory notice, lessons, verified actions with priority and department, stepwise escalation, risk type and occasion, lab and contractor checklists.
package db.migration;

import java.sql.Statement;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

public class V79__Hse_escalation extends BaseJavaMigration {

    private static final String DEPARTMENTS = "'PRODUCTION','LABORATORY','MAINTENANCE','WAREHOUSE','WEIGHBRIDGE_GATE','FLEET','OFFICES'";

    private static final String[] SQL = {
            "ALTER TABLE hse.incidents DROP CONSTRAINT incidents_kind_check",
            """
            ALTER TABLE hse.incidents ADD CONSTRAINT incidents_kind_check CHECK (kind IN ('OBSERVATION','NEAR_MISS','FIRST_AID','MEDICAL_TREATMENT',
              'RESTRICTED_WORK','LOST_TIME','FATALITY','PROPERTY_DAMAGE','FIRE','ENVIRONMENTAL','VEHICLE','CHEMICAL_EXPOSURE','UNSAFE_EQUIPMENT',
              'NON_COMPLIANCE'))
            """,
            """
            ALTER TABLE hse.incidents
              ADD COLUMN department         text CHECK (department IN (%s)),
              ADD COLUMN danger_now         boolean NOT NULL DEFAULT false,
              ADD COLUMN potential          text CHECK (potential IN ('LOW','MEDIUM','HIGH','MAJOR')),
              ADD COLUMN escalated_at       timestamptz,
              ADD COLUMN work_stopped_at    timestamptz,
              ADD COLUMN work_stopped_by    text,
              ADD COLUMN work_stopped_name  text,
              ADD COLUMN work_stop_note     text CHECK (length(work_stop_note) <= 500),
              ADD COLUMN work_resumed_at    timestamptz,
              ADD COLUMN work_resumed_by    text,
              ADD COLUMN work_resumed_name  text,
              ADD COLUMN work_resume_note   text CHECK (length(work_resume_note) <= 1000),
              ADD COLUMN authority          text CHECK (length(authority) BETWEEN 2 AND 120),
              ADD COLUMN authority_notified_on date,
              ADD COLUMN authority_ref      text CHECK (length(authority_ref) <= 80),
              ADD COLUMN lessons            text CHECK (length(lessons) <= 2000),
              ADD CONSTRAINT incidents_resume_check CHECK (work_resumed_at IS NULL OR (work_stopped_at IS NOT NULL AND work_resume_note IS NOT NULL)),
              ADD CONSTRAINT incidents_authority_date_check CHECK ((authority IS NULL) = (authority_notified_on IS NULL))
            """.formatted(DEPARTMENTS),
            "CREATE INDEX ix_hse_incidents_stopped ON hse.incidents (work_stopped_at) WHERE work_stopped_at IS NOT NULL AND work_resumed_at IS NULL",
            "ALTER TABLE hse.actions DROP CONSTRAINT actions_status_check",
            "ALTER TABLE hse.actions ADD CONSTRAINT actions_status_check CHECK (status IN ('OPEN','DONE','VERIFIED','CANCELLED'))",
            """
            ALTER TABLE hse.actions
              ADD COLUMN priority      text    NOT NULL DEFAULT 'MEDIUM' CHECK (priority IN ('HIGH','MEDIUM','LOW')),
              ADD COLUMN department    text    CHECK (department IN (%s)),
              ADD COLUMN verified_by   text,
              ADD COLUMN verified_name text,
              ADD COLUMN verified_at   timestamptz,
              ADD COLUMN verify_note   text    CHECK (length(verify_note) <= 1000),
              ADD COLUMN reworks       integer NOT NULL DEFAULT 0 CHECK (reworks >= 0),
              ADD COLUMN rework_note   text    CHECK (length(rework_note) <= 1000),
              ADD COLUMN escalation    integer NOT NULL DEFAULT 0 CHECK (escalation BETWEEN 0 AND 2),
              ADD COLUMN escalated_at  timestamptz,
              ADD CONSTRAINT actions_verified_check CHECK (status <> 'VERIFIED' OR (verified_by IS NOT NULL AND verified_at IS NOT NULL)),
              ADD CONSTRAINT actions_verifier_check CHECK (verified_by IS NULL OR verified_by <> done_by)
            """.formatted(DEPARTMENTS),
            "CREATE INDEX ix_hse_actions_escalation ON hse.actions (due_on) WHERE status = 'OPEN' AND priority = 'HIGH'",
            """
            ALTER TABLE hse.risks
              ADD COLUMN aspect   text NOT NULL DEFAULT 'SAFETY' CHECK (aspect IN ('SAFETY','HEALTH','ENVIRONMENT')),
              ADD COLUMN occasion text NOT NULL DEFAULT 'ROUTINE' CHECK (occasion IN ('ROUTINE','NON_ROUTINE','EMERGENCY','CONTRACTOR','CHANGE'))
            """,
            "ALTER TABLE hse.inspections DROP CONSTRAINT inspections_kind_check",
            """
            ALTER TABLE hse.inspections ADD CONSTRAINT inspections_kind_check CHECK (kind IN ('HOUSEKEEPING','PPE','FIRE_EQUIPMENT','ELECTRICAL',
              'MOBILE_EQUIPMENT','DUST_CONTROL','FIRST_AID','WORK_AT_HEIGHT','GENERAL','LABORATORY','CONTRACTOR_WORK'))
            """,
            "ALTER TABLE hse.files DROP CONSTRAINT files_subject_type_check",
            "ALTER TABLE hse.files ADD CONSTRAINT files_subject_type_check CHECK (subject_type IN ('INCIDENT','PERMIT','INSPECTION','STANDARD','ACTION'))",
    };

    @Override
    public void migrate(Context context) throws Exception {
        try (Statement st = context.getConnection().createStatement()) {
            for (String sql : SQL) {
                st.execute(sql);
            }
        }
    }
}
