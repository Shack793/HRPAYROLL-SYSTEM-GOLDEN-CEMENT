// HSE: incidents, corrective actions, hazard register, permits to work, inspections, environment, training and legal register.
package db.migration;

import java.sql.Statement;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

public class V74__Hse extends BaseJavaMigration {

    private static final String[] SQL = {
            "CREATE SCHEMA IF NOT EXISTS hse",
            """
            CREATE FUNCTION hse.refuse_delete() RETURNS trigger LANGUAGE plpgsql AS $$
            BEGIN
              RAISE EXCEPTION '% records are never deleted', replace(TG_TABLE_NAME, '_', ' ') USING ERRCODE = 'P0001';
            END $$
            """,
            """
            CREATE TABLE hse.incidents (
              id               uuid        PRIMARY KEY,
              incident_no      text        NOT NULL UNIQUE,
              kind             text        NOT NULL CHECK (kind IN ('OBSERVATION','NEAR_MISS','FIRST_AID','MEDICAL_TREATMENT','RESTRICTED_WORK',
                                                                    'LOST_TIME','FATALITY','PROPERTY_DAMAGE','FIRE','ENVIRONMENTAL','VEHICLE')),
              occurred_at      timestamptz NOT NULL,
              area             text        NOT NULL CHECK (length(area) BETWEEN 2 AND 120),
              description      text        NOT NULL CHECK (length(description) BETWEEN 5 AND 2000),
              immediate_action text        CHECK (length(immediate_action) <= 1000),
              person_name      text        CHECK (length(person_name) <= 120),
              person_type      text        CHECK (person_type IN ('EMPLOYEE','CONTRACTOR','VISITOR','THIRD_PARTY')),
              days_lost        integer     NOT NULL DEFAULT 0 CHECK (days_lost BETWEEN 0 AND 1000),
              root_cause       text        CHECK (length(root_cause) <= 2000),
              status           text        NOT NULL DEFAULT 'REPORTED' CHECK (status IN ('REPORTED','INVESTIGATING','CLOSED')),
              from_staff       boolean     NOT NULL DEFAULT false,
              reported_by      text        NOT NULL,
              reported_name    text        NOT NULL,
              reported_at      timestamptz NOT NULL DEFAULT now(),
              reviewed_by      text,
              reviewed_name    text,
              reviewed_at      timestamptz,
              closed_by        text,
              closed_name      text,
              closed_at        timestamptz,
              close_note       text,
              version          integer     NOT NULL DEFAULT 0,
              updated_at       timestamptz NOT NULL DEFAULT now(),
              CHECK (status <> 'CLOSED' OR (closed_by IS NOT NULL AND closed_at IS NOT NULL AND close_note IS NOT NULL)),
              CHECK (kind IN ('LOST_TIME','FATALITY') OR days_lost = 0),
              CHECK (kind NOT IN ('FIRST_AID','MEDICAL_TREATMENT','RESTRICTED_WORK','LOST_TIME','FATALITY')
                     OR (person_name IS NOT NULL AND person_type IS NOT NULL))
            )
            """,
            "CREATE INDEX ix_hse_incidents_open ON hse.incidents (status, occurred_at DESC)",
            "CREATE INDEX ix_hse_incidents_kind ON hse.incidents (kind, occurred_at DESC)",
            "CREATE TRIGGER incidents_keep BEFORE DELETE ON hse.incidents FOR EACH ROW EXECUTE FUNCTION hse.refuse_delete()",
            """
            CREATE TABLE hse.actions (
              id             uuid        PRIMARY KEY,
              action_no      text        NOT NULL UNIQUE,
              source         text        NOT NULL CHECK (source IN ('INCIDENT','INSPECTION','RISK','OTHER')),
              source_id      uuid,
              source_no      text,
              title          text        NOT NULL CHECK (length(title) BETWEEN 3 AND 300),
              owner_name     text        NOT NULL CHECK (length(owner_name) BETWEEN 2 AND 120),
              due_on         date        NOT NULL,
              status         text        NOT NULL DEFAULT 'OPEN' CHECK (status IN ('OPEN','DONE','CANCELLED')),
              done_note      text,
              done_by        text,
              done_name      text,
              done_at        timestamptz,
              cancel_reason  text,
              cancelled_by   text,
              cancelled_name text,
              cancelled_at   timestamptz,
              created_by     text        NOT NULL,
              created_name   text        NOT NULL,
              created_at     timestamptz NOT NULL DEFAULT now(),
              version        integer     NOT NULL DEFAULT 0,
              updated_at     timestamptz NOT NULL DEFAULT now(),
              CHECK (source = 'OTHER' OR source_id IS NOT NULL),
              CHECK (status <> 'DONE' OR (done_note IS NOT NULL AND done_at IS NOT NULL)),
              CHECK (status <> 'CANCELLED' OR (cancel_reason IS NOT NULL AND cancelled_at IS NOT NULL))
            )
            """,
            "CREATE INDEX ix_hse_actions_open ON hse.actions (status, due_on)",
            "CREATE INDEX ix_hse_actions_source ON hse.actions (source_id)",
            "CREATE TRIGGER actions_keep BEFORE DELETE ON hse.actions FOR EACH ROW EXECUTE FUNCTION hse.refuse_delete()",
            """
            CREATE TABLE hse.risks (
              id                  uuid        PRIMARY KEY,
              risk_no             text        NOT NULL UNIQUE,
              area                text        NOT NULL CHECK (length(area) BETWEEN 2 AND 120),
              activity            text        NOT NULL CHECK (length(activity) BETWEEN 2 AND 200),
              hazard              text        NOT NULL CHECK (length(hazard) BETWEEN 2 AND 300),
              consequence         text        CHECK (length(consequence) <= 300),
              likelihood          integer     NOT NULL CHECK (likelihood BETWEEN 1 AND 5),
              severity            integer     NOT NULL CHECK (severity BETWEEN 1 AND 5),
              score               integer     GENERATED ALWAYS AS (likelihood * severity) STORED,
              controls            text        NOT NULL CHECK (length(controls) BETWEEN 2 AND 1000),
              control_level       text        NOT NULL CHECK (control_level IN ('ELIMINATION','SUBSTITUTION','ENGINEERING','ADMINISTRATIVE','PPE')),
              residual_likelihood integer     NOT NULL CHECK (residual_likelihood BETWEEN 1 AND 5),
              residual_severity   integer     NOT NULL CHECK (residual_severity BETWEEN 1 AND 5),
              residual_score      integer     GENERATED ALWAYS AS (residual_likelihood * residual_severity) STORED,
              owner_name          text        NOT NULL CHECK (length(owner_name) BETWEEN 2 AND 120),
              review_on           date        NOT NULL,
              status              text        NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE','RETIRED')),
              retire_reason       text,
              created_by          text        NOT NULL,
              created_name        text        NOT NULL,
              created_at          timestamptz NOT NULL DEFAULT now(),
              updated_by          text        NOT NULL,
              updated_name        text        NOT NULL,
              version             integer     NOT NULL DEFAULT 0,
              updated_at          timestamptz NOT NULL DEFAULT now(),
              CHECK (residual_likelihood * residual_severity <= likelihood * severity),
              CHECK (status <> 'RETIRED' OR retire_reason IS NOT NULL)
            )
            """,
            "CREATE INDEX ix_hse_risks_active ON hse.risks (status, residual_score DESC)",
            "CREATE TRIGGER risks_keep BEFORE DELETE ON hse.risks FOR EACH ROW EXECUTE FUNCTION hse.refuse_delete()",
            """
            CREATE TABLE hse.permits (
              id               uuid        PRIMARY KEY,
              permit_no        text        NOT NULL UNIQUE,
              kind             text        NOT NULL CHECK (kind IN ('HOT_WORK','CONFINED_SPACE','WORK_AT_HEIGHT','ELECTRICAL_ISOLATION','EXCAVATION','LIFTING')),
              location         text        NOT NULL CHECK (length(location) BETWEEN 2 AND 120),
              work             text        NOT NULL CHECK (length(work) BETWEEN 5 AND 1000),
              crew             text        NOT NULL CHECK (length(crew) BETWEEN 2 AND 300),
              precautions      text        NOT NULL CHECK (length(precautions) BETWEEN 5 AND 2000),
              isolation_points text        CHECK (length(isolation_points) <= 500),
              gas_test         text        CHECK (length(gas_test) <= 300),
              valid_from       timestamptz NOT NULL,
              valid_to         timestamptz NOT NULL,
              status           text        NOT NULL DEFAULT 'REQUESTED' CHECK (status IN ('REQUESTED','APPROVED','REJECTED','CLOSED','CANCELLED')),
              requested_by     text        NOT NULL,
              requested_name   text        NOT NULL,
              requested_at     timestamptz NOT NULL DEFAULT now(),
              decided_by       text,
              decided_name     text,
              decided_at       timestamptz,
              decision_note    text,
              closed_by        text,
              closed_name      text,
              closed_at        timestamptz,
              close_note       text,
              cancel_reason    text,
              cancelled_by     text,
              cancelled_name   text,
              cancelled_at     timestamptz,
              version          integer     NOT NULL DEFAULT 0,
              updated_at       timestamptz NOT NULL DEFAULT now(),
              CHECK (valid_to > valid_from AND valid_to <= valid_from + interval '24 hours'),
              CHECK (kind <> 'ELECTRICAL_ISOLATION' OR isolation_points IS NOT NULL),
              CHECK (kind <> 'CONFINED_SPACE' OR status NOT IN ('APPROVED','CLOSED') OR gas_test IS NOT NULL),
              CHECK (decided_by IS NULL OR decided_by <> requested_by),
              CHECK (status NOT IN ('APPROVED','REJECTED','CLOSED') OR decided_at IS NOT NULL),
              CHECK (status <> 'REJECTED' OR decision_note IS NOT NULL),
              CHECK (status <> 'CLOSED' OR (closed_at IS NOT NULL AND close_note IS NOT NULL)),
              CHECK (status <> 'CANCELLED' OR (cancel_reason IS NOT NULL AND cancelled_at IS NOT NULL))
            )
            """,
            "CREATE INDEX ix_hse_permits_status ON hse.permits (status, valid_from DESC)",
            "CREATE TRIGGER permits_keep BEFORE DELETE ON hse.permits FOR EACH ROW EXECUTE FUNCTION hse.refuse_delete()",
            """
            CREATE TABLE hse.inspections (
              id            uuid        PRIMARY KEY,
              inspection_no text        NOT NULL UNIQUE,
              kind          text        NOT NULL CHECK (kind IN ('HOUSEKEEPING','PPE','FIRE_EQUIPMENT','ELECTRICAL','MOBILE_EQUIPMENT',
                                                                 'DUST_CONTROL','FIRST_AID','WORK_AT_HEIGHT','GENERAL')),
              area          text        NOT NULL CHECK (length(area) BETWEEN 2 AND 120),
              inspected_on  date        NOT NULL,
              items         jsonb       NOT NULL,
              checked       integer     NOT NULL CHECK (checked BETWEEN 1 AND 50),
              failed        integer     NOT NULL CHECK (failed BETWEEN 0 AND 50),
              note          text        CHECK (length(note) <= 1000),
              created_by    text        NOT NULL,
              created_name  text        NOT NULL,
              created_at    timestamptz NOT NULL DEFAULT now(),
              CHECK (failed <= checked)
            )
            """,
            "CREATE INDEX ix_hse_inspections_on ON hse.inspections (inspected_on DESC)",
            "CREATE TRIGGER inspections_keep BEFORE DELETE ON hse.inspections FOR EACH ROW EXECUTE FUNCTION hse.refuse_delete()",
            """
            CREATE TABLE hse.env_limits (
              parameter    text          PRIMARY KEY CHECK (parameter IN ('PM10','PM2_5','STACK_DUST','NOISE_DAY','NOISE_NIGHT',
                                                                              'WORKPLACE_NOISE','WORKPLACE_DUST')),
              label        text          NOT NULL,
              unit         text          NOT NULL,
              limit_value  numeric(10,3) CHECK (limit_value > 0),
              basis        text          NOT NULL CHECK (length(basis) BETWEEN 2 AND 300),
              position     integer       NOT NULL,
              updated_by   text,
              updated_name text,
              updated_at   timestamptz
            )
            """,
            """
            INSERT INTO hse.env_limits (parameter, label, unit, limit_value, basis, position) VALUES
              ('PM10', 'Dust in the air at the fenceline (PM10, 24-hour)', 'µg/m³', 70, 'GS 1236:2019, ambient air, 24-hour PM10', 1),
              ('PM2_5', 'Fine dust in the air at the fenceline (PM2.5, 24-hour)', 'µg/m³', NULL, 'GS 1236:2019; set the value from the standard or the environmental permit', 2),
              ('STACK_DUST', 'Dust at a stack or dust collector outlet', 'mg/Nm³', NULL, 'Set the value from the environmental permit', 3),
              ('NOISE_DAY', 'Noise at the nearest homes, day (06:00 to 22:00)', 'dB(A)', 55, 'GS 1222:2018, residential, day', 4),
              ('NOISE_NIGHT', 'Noise at the nearest homes, night (22:00 to 06:00)', 'dB(A)', 48, 'GS 1222:2018, residential, night', 5),
              ('WORKPLACE_NOISE', 'Noise exposure at work (8-hour average)', 'dB(A)', 85, '85 dB(A) over 8 hours (ILO and IFC practice; Ghana value to confirm)', 6),
              ('WORKPLACE_DUST', 'Respirable dust at work (8-hour average)', 'mg/m³', NULL, 'Set the occupational exposure limit the company follows', 7)
            """,
            """
            CREATE TABLE hse.env_readings (
              id            uuid          PRIMARY KEY,
              parameter     text          NOT NULL REFERENCES hse.env_limits (parameter),
              point         text          NOT NULL CHECK (length(point) BETWEEN 2 AND 120),
              measured_at   timestamptz   NOT NULL,
              value         numeric(12,3) NOT NULL CHECK (value >= 0 AND value < 1000000),
              limit_value   numeric(10,3),
              exceeded      boolean       GENERATED ALWAYS AS (limit_value IS NOT NULL AND value > limit_value) STORED,
              note          text          CHECK (length(note) <= 500),
              recorded_by   text          NOT NULL,
              recorded_name text          NOT NULL,
              recorded_at   timestamptz   NOT NULL DEFAULT now()
            )
            """,
            "CREATE INDEX ix_hse_env_readings ON hse.env_readings (parameter, measured_at DESC)",
            "CREATE TRIGGER env_readings_keep BEFORE DELETE ON hse.env_readings FOR EACH ROW EXECUTE FUNCTION hse.refuse_delete()",
            """
            CREATE TABLE hse.trainings (
              id            uuid        PRIMARY KEY,
              kind          text        NOT NULL CHECK (kind IN ('INDUCTION','TOOLBOX_TALK','FIRE_DRILL','EVACUATION_DRILL','FIRST_AID','PPE',
                                                               'CONFINED_SPACE','WORK_AT_HEIGHT','OTHER')),
              topic         text        NOT NULL CHECK (length(topic) BETWEEN 2 AND 200),
              held_on       date        NOT NULL,
              facilitator   text        NOT NULL CHECK (length(facilitator) BETWEEN 2 AND 120),
              attendees     integer     NOT NULL CHECK (attendees BETWEEN 1 AND 2000),
              note          text        CHECK (length(note) <= 500),
              recorded_by   text        NOT NULL,
              recorded_name text        NOT NULL,
              recorded_at   timestamptz NOT NULL DEFAULT now()
            )
            """,
            "CREATE INDEX ix_hse_trainings_on ON hse.trainings (held_on DESC)",
            "CREATE TRIGGER trainings_keep BEFORE DELETE ON hse.trainings FOR EACH ROW EXECUTE FUNCTION hse.refuse_delete()",
            """
            CREATE TABLE hse.standards (
              id             uuid        PRIMARY KEY,
              reference      text        NOT NULL UNIQUE CHECK (length(reference) BETWEEN 2 AND 80),
              title          text        NOT NULL CHECK (length(title) BETWEEN 2 AND 300),
              authority      text        NOT NULL CHECK (length(authority) BETWEEN 2 AND 160),
              requirement    text        NOT NULL CHECK (length(requirement) BETWEEN 2 AND 1000),
              how_we_comply  text        CHECK (length(how_we_comply) <= 1000),
              status         text        NOT NULL DEFAULT 'NOT_ASSESSED' CHECK (status IN ('COMPLIANT','PARTLY','NOT_COMPLIANT','NOT_ASSESSED','WATCH')),
              reviewed_on    date,
              next_review_on date,
              owner_name     text        CHECK (length(owner_name) <= 120),
              updated_by     text,
              updated_name   text,
              updated_at     timestamptz NOT NULL DEFAULT now(),
              version        integer     NOT NULL DEFAULT 0,
              CHECK (next_review_on IS NULL OR reviewed_on IS NULL OR next_review_on >= reviewed_on)
            )
            """,
            "CREATE TRIGGER standards_keep BEFORE DELETE ON hse.standards FOR EACH ROW EXECUTE FUNCTION hse.refuse_delete()",
            """
            INSERT INTO hse.standards (id, reference, title, authority, requirement, status) VALUES
              (gen_random_uuid(), 'Act 651, Part XV', 'Labour Act, 2003 (Act 651): occupational health, safety and environment, sections 118 to 121',
               'Labour Department', 'Keep working conditions safe, let workers leave imminent danger, and report occupational accidents and diseases.', 'NOT_ASSESSED'),
              (gen_random_uuid(), 'Act 328', 'Factories, Offices and Shops Act, 1970 (Act 328)', 'Department of Factories Inspectorate',
               'Register the factory, keep machinery guarded and the premises safe, and report accidents and dangerous occurrences.', 'NOT_ASSESSED'),
              (gen_random_uuid(), 'Act 1124', 'Environmental Protection Act, 2025 (Act 1124), which replaced Act 490 of 1994', 'Environmental Protection Authority',
               'Hold a valid environmental permit and meet its conditions.', 'NOT_ASSESSED'),
              (gen_random_uuid(), 'LI 2504', 'Environmental Protection (Environmental Assessment) Regulations, 2025 (LI 2504), which replaced LI 1652',
               'Environmental Protection Authority', 'Meet the environmental assessment, permit and reporting duties (permit term and annual report to confirm).', 'NOT_ASSESSED'),
              (gen_random_uuid(), 'Act 537 / LI 1724', 'Ghana National Fire Service Act, 1997 (Act 537) and Fire Precaution (Premises) Regulations, 2003 (LI 1724, amended by LI 2249)',
               'Ghana National Fire Service', 'Hold a valid fire certificate and keep fire equipment, alarms and escape routes in order.', 'NOT_ASSESSED'),
              (gen_random_uuid(), 'PNDCL 187 / Act 1061', 'Workmen''s Compensation Act, 1987 (PNDCL 187) and Insurance Act, 2021 (Act 1061)',
               'Labour Department and National Insurance Commission', 'Compensate work injuries and diseases, and keep employer''s liability insurance in force.', 'NOT_ASSESSED'),
              (gen_random_uuid(), 'GS 1236:2019', 'Ghana Standard: ambient air quality and point source emissions', 'Ghana Standards Authority and Environmental Protection Authority',
               'Keep dust at the fenceline and at the stacks within the limits.', 'NOT_ASSESSED'),
              (gen_random_uuid(), 'GS 1222:2018', 'Ghana Standard: ambient noise', 'Ghana Standards Authority and Environmental Protection Authority',
               'Keep noise at the nearest homes within the limits for the zone.', 'NOT_ASSESSED'),
              (gen_random_uuid(), 'ISO 45001:2018', 'Occupational health and safety management systems (voluntary)', 'Certification body',
               'Identify hazards, control risks, investigate incidents and improve.', 'NOT_ASSESSED'),
              (gen_random_uuid(), 'ISO 14001:2015', 'Environmental management systems (voluntary)', 'Certification body',
               'Manage environmental aspects, legal compliance and monitoring.', 'NOT_ASSESSED'),
              (gen_random_uuid(), 'National OSH policy', 'National occupational safety and health policy and the OSH bill', 'Ministry of Labour',
               'Follow the policy rollout and the OSH bill; not yet law.', 'WATCH')
            """,
            """
            CREATE TABLE hse.hours (
              month            date          PRIMARY KEY CHECK (extract(day FROM month) = 1),
              employee_hours   numeric(12,1) NOT NULL CHECK (employee_hours >= 0 AND employee_hours < 100000000),
              contractor_hours numeric(12,1) NOT NULL CHECK (contractor_hours >= 0 AND contractor_hours < 100000000),
              updated_by       text          NOT NULL,
              updated_name     text          NOT NULL,
              updated_at       timestamptz   NOT NULL DEFAULT now()
            )
            """,
            """
            CREATE TABLE hse.files (
              id           uuid        PRIMARY KEY,
              subject_type text        NOT NULL CHECK (subject_type IN ('INCIDENT','PERMIT','INSPECTION','STANDARD')),
              subject_id   uuid        NOT NULL,
              file_name    text        NOT NULL CHECK (length(file_name) BETWEEN 1 AND 120),
              content_type text        NOT NULL CHECK (content_type IN ('application/pdf','image/jpeg','image/png','image/webp')),
              size_bytes   integer     NOT NULL CHECK (size_bytes BETWEEN 1 AND 5242880),
              sha256       text        NOT NULL,
              data         bytea       NOT NULL,
              uploaded_by  text        NOT NULL,
              uploaded_name text       NOT NULL,
              uploaded_at  timestamptz NOT NULL DEFAULT now()
            )
            """,
            "CREATE INDEX ix_hse_files_subject ON hse.files (subject_id, uploaded_at)",
            "CREATE TRIGGER files_keep BEFORE DELETE ON hse.files FOR EACH ROW EXECUTE FUNCTION hse.refuse_delete()",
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
