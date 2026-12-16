// Corporate affairs and compliance: pillars, requests through approval to evidence, their trail, evidence files and the licence register.
package db.migration;

import java.sql.Statement;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

public class V76__Compliance extends BaseJavaMigration {

    private static final String[] SQL = {
            "CREATE SCHEMA IF NOT EXISTS compliance",
            """
            CREATE FUNCTION compliance.refuse_delete() RETURNS trigger LANGUAGE plpgsql AS $$
            BEGIN
              RAISE EXCEPTION '% records are never deleted', replace(TG_TABLE_NAME, '_', ' ') USING ERRCODE = 'P0001';
            END $$
            """,
            """
            CREATE TABLE compliance.pillars (
              pillar        text        PRIMARY KEY CHECK (pillar IN ('GOVERNMENT','STAKEHOLDER','COMMUNICATIONS','SUSTAINABILITY','POLICY')),
              label         text        NOT NULL,
              weight_pct    integer     NOT NULL CHECK (weight_pct BETWEEN 1 AND 100),
              position      integer     NOT NULL,
              approver_id   text,
              approver_name text,
              updated_by    text,
              updated_name  text,
              updated_at    timestamptz,
              CHECK ((approver_id IS NULL) = (approver_name IS NULL))
            )
            """,
            """
            INSERT INTO compliance.pillars (pillar, label, weight_pct, position) VALUES
              ('GOVERNMENT', 'Government and regulatory', 20, 1),
              ('STAKEHOLDER', 'Stakeholder and industry', 20, 2),
              ('COMMUNICATIONS', 'Communications', 20, 3),
              ('SUSTAINABILITY', 'Sustainability and community', 20, 4),
              ('POLICY', 'Policy and enablement', 20, 5)
            """,
            """
            CREATE TABLE compliance.licences (
              id                uuid        PRIMARY KEY,
              name              text        NOT NULL UNIQUE CHECK (length(name) BETWEEN 2 AND 160),
              authority         text        NOT NULL CHECK (length(authority) BETWEEN 2 AND 160),
              law               text        CHECK (length(law) <= 200),
              reference_no      text        CHECK (length(reference_no) <= 80),
              issued_on         date,
              expires_on        date,
              renew_days_before integer     NOT NULL DEFAULT 60 CHECK (renew_days_before BETWEEN 0 AND 365),
              owner_name        text        CHECK (length(owner_name) <= 120),
              note              text        CHECK (length(note) <= 500),
              active            boolean     NOT NULL DEFAULT true,
              updated_by        text,
              updated_name      text,
              updated_at        timestamptz NOT NULL DEFAULT now(),
              version           integer     NOT NULL DEFAULT 0,
              CHECK (expires_on IS NULL OR issued_on IS NULL OR expires_on >= issued_on)
            )
            """,
            "CREATE TRIGGER licences_keep BEFORE DELETE ON compliance.licences FOR EACH ROW EXECUTE FUNCTION compliance.refuse_delete()",
            """
            INSERT INTO compliance.licences (id, name, authority, law, note) VALUES
              (gen_random_uuid(), 'Annual return', 'Office of the Registrar of Companies', 'Companies Act, 2019 (Act 992)', 'Filed every year; deadline to confirm'),
              (gen_random_uuid(), 'Tax clearance certificate', 'Ghana Revenue Authority', NULL, 'Usually valid for the calendar year; to confirm'),
              (gen_random_uuid(), 'Environmental permit', 'Environmental Protection Authority', 'Environmental Protection Act, 2025 (Act 1124); LI 2504', 'Term and annual report to confirm'),
              (gen_random_uuid(), 'Cement manufacturing licence', 'Ghana Standards Authority', 'GSA (Manufacture of Cement) Regulations, 2023 (LI 2480)', 'Term and fees to confirm'),
              (gen_random_uuid(), 'Product certification', 'Ghana Standards Authority', 'GS 1118', NULL),
              (gen_random_uuid(), 'Factory registration certificate', 'Department of Factories Inspectorate', 'Factories, Offices and Shops Act, 1970 (Act 328)', 'Renewal date to confirm'),
              (gen_random_uuid(), 'Fire certificate', 'Ghana National Fire Service', 'Act 537; LI 1724 (amended by LI 2249)', 'Renewal reminders also come from the GNFS AFCAS portal'),
              (gen_random_uuid(), 'Data protection registration', 'Data Protection Commission', 'Data Protection Act, 2012 (Act 843)', 'Valid for two years; renew within the three months before expiry'),
              (gen_random_uuid(), 'Business operating permit', 'Ningo-Prampram District Assembly', 'Local Governance Act, 2016 (Act 936)', 'Usually yearly; to confirm'),
              (gen_random_uuid(), 'Employer''s liability insurance', 'National Insurance Commission', 'Insurance Act, 2021 (Act 1061); PNDCL 187', 'Policy renews yearly')
            """,
            """
            CREATE TABLE compliance.requests (
              id             uuid        PRIMARY KEY,
              request_no     text        NOT NULL UNIQUE,
              pillar         text        NOT NULL REFERENCES compliance.pillars (pillar),
              trigger        text        NOT NULL CHECK (trigger IN ('ALERT','PLAN','REQUEST','ISSUE')),
              title          text        NOT NULL CHECK (length(title) BETWEEN 3 AND 200),
              details        text        NOT NULL CHECK (length(details) BETWEEN 5 AND 4000),
              owner_id       text        NOT NULL,
              owner_name     text        NOT NULL,
              approver_id    text        NOT NULL,
              approver_name  text        NOT NULL,
              due_on         date        NOT NULL,
              status         text        NOT NULL DEFAULT 'AWAITING_APPROVAL'
                                         CHECK (status IN ('AWAITING_APPROVAL','RETURNED','IN_PROGRESS','EVIDENCE_NEEDED','COMPLETED','CANCELLED')),
              licence_id     uuid        REFERENCES compliance.licences (id),
              return_reason  text,
              approved_at    timestamptz,
              approval_note  text,
              action_note    text,
              action_at      timestamptz,
              completed_at   timestamptz,
              completed_by   text,
              completed_name text,
              cancel_reason  text,
              cancelled_by   text,
              cancelled_name text,
              cancelled_at   timestamptz,
              created_by     text        NOT NULL,
              created_name   text        NOT NULL,
              created_at     timestamptz NOT NULL DEFAULT now(),
              version        integer     NOT NULL DEFAULT 0,
              updated_at     timestamptz NOT NULL DEFAULT now(),
              CHECK (approver_id <> created_by AND approver_id <> owner_id),
              CHECK (status <> 'RETURNED' OR return_reason IS NOT NULL),
              CHECK (status NOT IN ('IN_PROGRESS','EVIDENCE_NEEDED','COMPLETED') OR approved_at IS NOT NULL),
              CHECK (status NOT IN ('EVIDENCE_NEEDED','COMPLETED') OR (action_note IS NOT NULL AND action_at IS NOT NULL)),
              CHECK (status <> 'COMPLETED' OR (completed_at IS NOT NULL AND completed_by IS NOT NULL)),
              CHECK (status <> 'CANCELLED' OR (cancel_reason IS NOT NULL AND cancelled_at IS NOT NULL))
            )
            """,
            "CREATE INDEX ix_compliance_requests_open ON compliance.requests (status, due_on)",
            "CREATE INDEX ix_compliance_requests_done ON compliance.requests (pillar, completed_at) WHERE status = 'COMPLETED'",
            "CREATE INDEX ix_compliance_requests_approver ON compliance.requests (approver_id, status)",
            "CREATE TRIGGER requests_keep BEFORE DELETE ON compliance.requests FOR EACH ROW EXECUTE FUNCTION compliance.refuse_delete()",
            """
            CREATE TABLE compliance.events (
              id         uuid        PRIMARY KEY,
              request_id uuid        NOT NULL REFERENCES compliance.requests (id),
              step       text        NOT NULL CHECK (step IN ('SUBMITTED','CHANGED','RETURNED','RESUBMITTED','APPROVED','ACTION_DONE','EVIDENCE_FILED',
                                                            'COMPLETED','CANCELLED')),
              note       text,
              actor_id   text        NOT NULL,
              actor_name text        NOT NULL,
              at         timestamptz NOT NULL DEFAULT now()
            )
            """,
            "CREATE INDEX ix_compliance_events_request ON compliance.events (request_id, at)",
            "CREATE TRIGGER events_keep BEFORE DELETE ON compliance.events FOR EACH ROW EXECUTE FUNCTION compliance.refuse_delete()",
            """
            CREATE TABLE compliance.evidence (
              id            uuid        PRIMARY KEY,
              request_id    uuid        NOT NULL REFERENCES compliance.requests (id),
              kind          text        NOT NULL CHECK (kind IN ('MINUTES','PHOTO','RECEIPT','LETTER','REPORT','OTHER')),
              file_name     text        NOT NULL CHECK (length(file_name) BETWEEN 1 AND 120),
              content_type  text        NOT NULL CHECK (content_type IN ('application/pdf','image/jpeg','image/png','image/webp')),
              size_bytes    integer     NOT NULL CHECK (size_bytes BETWEEN 1 AND 5242880),
              sha256        text        NOT NULL,
              data          bytea       NOT NULL,
              uploaded_by   text        NOT NULL,
              uploaded_name text        NOT NULL,
              uploaded_at   timestamptz NOT NULL DEFAULT now()
            )
            """,
            "CREATE INDEX ix_compliance_evidence_request ON compliance.evidence (request_id, uploaded_at)",
            "CREATE TRIGGER evidence_keep BEFORE DELETE ON compliance.evidence FOR EACH ROW EXECUTE FUNCTION compliance.refuse_delete()",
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
