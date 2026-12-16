// Laboratory and quality control: specifications, samples and results, bag weight checks, silo release and mill feedback.
package db.migration;

import java.sql.Statement;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

public class V74__Quality extends BaseJavaMigration {

    private static final String PARAMETERS = "'BLAINE','RESIDUE_45','SO3','MILL_TEMP','LOI','IR','CHLORIDE','FREE_LIME','MGO','STRENGTH_2D','STRENGTH_7D',"
            + "'STRENGTH_28D','INITIAL_SET','SOUNDNESS','MOISTURE','CACO3'";

    private static final String[] SQL = {
            "CREATE SCHEMA IF NOT EXISTS quality",
            """
            CREATE FUNCTION quality.refuse_delete() RETURNS trigger LANGUAGE plpgsql AS $$
            BEGIN
              RAISE EXCEPTION '% records are never deleted', replace(TG_TABLE_NAME, '_', ' ') USING ERRCODE = 'P0001';
            END $$
            """,
            """
            CREATE TABLE quality.specs (
              id           uuid          PRIMARY KEY,
              subject      text          NOT NULL CHECK (length(subject) BETWEEN 2 AND 80),
              subject_kind text          NOT NULL CHECK (subject_kind IN ('PRODUCT','MATERIAL')),
              parameter    text          NOT NULL CHECK (parameter IN (%s)),
              stages       text[]        NOT NULL CHECK (cardinality(stages) >= 1 AND stages <@ ARRAY['RAW_MATERIAL','MILL','SILO','DISPATCH']::text[]),
              min_value    numeric(10,3),
              max_value    numeric(10,3),
              basis        text          NOT NULL CHECK (length(basis) BETWEEN 2 AND 300),
              active       boolean       NOT NULL DEFAULT true,
              updated_by   text,
              updated_name text,
              updated_at   timestamptz   NOT NULL DEFAULT now(),
              version      integer       NOT NULL DEFAULT 0,
              UNIQUE (subject, parameter),
              CHECK (min_value IS NOT NULL OR max_value IS NOT NULL),
              CHECK (min_value IS NULL OR max_value IS NULL OR min_value <= max_value),
              CHECK (subject_kind = 'MATERIAL' OR NOT ('RAW_MATERIAL' = ANY (stages))),
              CHECK (subject_kind = 'PRODUCT' OR stages = ARRAY['RAW_MATERIAL']::text[])
            )
            """.formatted(PARAMETERS),
            "CREATE TRIGGER specs_keep BEFORE DELETE ON quality.specs FOR EACH ROW EXECUTE FUNCTION quality.refuse_delete()",
            """
            INSERT INTO quality.specs (id, subject, subject_kind, parameter, stages, min_value, max_value, basis) VALUES
              (gen_random_uuid(), 'CEM II/B-L 32.5R', 'PRODUCT', 'STRENGTH_2D', ARRAY['SILO','DISPATCH'], 10.0, NULL, 'EN 197-1 / GS 1118, class 32.5R'),
              (gen_random_uuid(), 'CEM II/B-L 32.5R', 'PRODUCT', 'STRENGTH_28D', ARRAY['SILO','DISPATCH'], 32.5, 52.5, 'EN 197-1 / GS 1118, class 32.5R'),
              (gen_random_uuid(), 'CEM II/B-L 32.5R', 'PRODUCT', 'INITIAL_SET', ARRAY['SILO','DISPATCH'], 75, NULL, 'EN 197-1 / GS 1118, class 32.5R'),
              (gen_random_uuid(), 'CEM II/B-L 32.5R', 'PRODUCT', 'SOUNDNESS', ARRAY['SILO','DISPATCH'], NULL, 10, 'EN 197-1 / GS 1118'),
              (gen_random_uuid(), 'CEM II/B-L 32.5R', 'PRODUCT', 'SO3', ARRAY['MILL','SILO','DISPATCH'], NULL, 3.5, 'EN 197-1 / GS 1118, class 32.5R'),
              (gen_random_uuid(), 'CEM II/B-L 32.5R', 'PRODUCT', 'CHLORIDE', ARRAY['SILO','DISPATCH'], NULL, 0.10, 'EN 197-1 / GS 1118'),
              (gen_random_uuid(), 'CEM II/B-L 32.5R', 'PRODUCT', 'BLAINE', ARRAY['MILL','SILO'], 3000, 3600, 'Plant target, to confirm with plant trials'),
              (gen_random_uuid(), 'CEM II/B-L 32.5R', 'PRODUCT', 'RESIDUE_45', ARRAY['MILL'], NULL, 20, 'Plant target, to confirm with plant trials'),
              (gen_random_uuid(), 'CEM II/B-L 32.5R', 'PRODUCT', 'MILL_TEMP', ARRAY['MILL'], NULL, 115, 'Plant target: gypsum starts to dehydrate above about 115 to 120 °C (to confirm)'),
              (gen_random_uuid(), 'CEM II/A-L 42.5R', 'PRODUCT', 'STRENGTH_2D', ARRAY['SILO','DISPATCH'], 20.0, NULL, 'EN 197-1 / GS 1118, class 42.5R'),
              (gen_random_uuid(), 'CEM II/A-L 42.5R', 'PRODUCT', 'STRENGTH_28D', ARRAY['SILO','DISPATCH'], 42.5, 62.5, 'EN 197-1 / GS 1118, class 42.5R'),
              (gen_random_uuid(), 'CEM II/A-L 42.5R', 'PRODUCT', 'INITIAL_SET', ARRAY['SILO','DISPATCH'], 60, NULL, 'EN 197-1 / GS 1118, class 42.5R'),
              (gen_random_uuid(), 'CEM II/A-L 42.5R', 'PRODUCT', 'SOUNDNESS', ARRAY['SILO','DISPATCH'], NULL, 10, 'EN 197-1 / GS 1118'),
              (gen_random_uuid(), 'CEM II/A-L 42.5R', 'PRODUCT', 'SO3', ARRAY['MILL','SILO','DISPATCH'], NULL, 4.0, 'EN 197-1 / GS 1118, class 42.5R'),
              (gen_random_uuid(), 'CEM II/A-L 42.5R', 'PRODUCT', 'CHLORIDE', ARRAY['SILO','DISPATCH'], NULL, 0.10, 'EN 197-1 / GS 1118'),
              (gen_random_uuid(), 'CEM II/A-L 42.5R', 'PRODUCT', 'BLAINE', ARRAY['MILL','SILO'], 3500, 4200, 'Plant target, to confirm with plant trials'),
              (gen_random_uuid(), 'CEM II/A-L 42.5R', 'PRODUCT', 'RESIDUE_45', ARRAY['MILL'], NULL, 12, 'Plant target, to confirm with plant trials'),
              (gen_random_uuid(), 'CEM II/A-L 42.5R', 'PRODUCT', 'MILL_TEMP', ARRAY['MILL'], NULL, 115, 'Plant target: gypsum starts to dehydrate above about 115 to 120 °C (to confirm)'),
              (gen_random_uuid(), 'CEM I 52.5N', 'PRODUCT', 'STRENGTH_2D', ARRAY['SILO','DISPATCH'], 20.0, NULL, 'EN 197-1 / GS 1118, class 52.5N'),
              (gen_random_uuid(), 'CEM I 52.5N', 'PRODUCT', 'STRENGTH_28D', ARRAY['SILO','DISPATCH'], 52.5, NULL, 'EN 197-1 / GS 1118, class 52.5N'),
              (gen_random_uuid(), 'CEM I 52.5N', 'PRODUCT', 'INITIAL_SET', ARRAY['SILO','DISPATCH'], 45, NULL, 'EN 197-1 / GS 1118, class 52.5N'),
              (gen_random_uuid(), 'CEM I 52.5N', 'PRODUCT', 'SOUNDNESS', ARRAY['SILO','DISPATCH'], NULL, 10, 'EN 197-1 / GS 1118'),
              (gen_random_uuid(), 'CEM I 52.5N', 'PRODUCT', 'SO3', ARRAY['MILL','SILO','DISPATCH'], NULL, 4.0, 'EN 197-1 / GS 1118, class 52.5N'),
              (gen_random_uuid(), 'CEM I 52.5N', 'PRODUCT', 'CHLORIDE', ARRAY['SILO','DISPATCH'], NULL, 0.10, 'EN 197-1 / GS 1118'),
              (gen_random_uuid(), 'CEM I 52.5N', 'PRODUCT', 'LOI', ARRAY['SILO','DISPATCH'], NULL, 5.0, 'EN 197-1 / GS 1118, CEM I'),
              (gen_random_uuid(), 'CEM I 52.5N', 'PRODUCT', 'IR', ARRAY['SILO','DISPATCH'], NULL, 5.0, 'EN 197-1 / GS 1118, CEM I'),
              (gen_random_uuid(), 'CEM I 52.5N', 'PRODUCT', 'MILL_TEMP', ARRAY['MILL'], NULL, 115, 'Plant target: gypsum starts to dehydrate above about 115 to 120 °C (to confirm)'),
              (gen_random_uuid(), 'Clinker', 'MATERIAL', 'FREE_LIME', ARRAY['RAW_MATERIAL'], NULL, 2.0, 'Supply contract or plant limit, to confirm'),
              (gen_random_uuid(), 'Clinker', 'MATERIAL', 'MGO', ARRAY['RAW_MATERIAL'], NULL, 5.0, 'EN 197-1, Portland cement clinker'),
              (gen_random_uuid(), 'Clinker', 'MATERIAL', 'LOI', ARRAY['RAW_MATERIAL'], NULL, 1.5, 'Supply contract or plant limit, to confirm'),
              (gen_random_uuid(), 'Gypsum', 'MATERIAL', 'SO3', ARRAY['RAW_MATERIAL'], 35, NULL, 'Supply contract or plant limit, to confirm'),
              (gen_random_uuid(), 'Gypsum', 'MATERIAL', 'MOISTURE', ARRAY['RAW_MATERIAL'], NULL, 8, 'Supply contract or plant limit, to confirm'),
              (gen_random_uuid(), 'Limestone', 'MATERIAL', 'CACO3', ARRAY['RAW_MATERIAL'], 75, NULL, 'EN 197-1, limestone for CEM II/L'),
              (gen_random_uuid(), 'Limestone', 'MATERIAL', 'MOISTURE', ARRAY['RAW_MATERIAL'], NULL, 8, 'Supply contract or plant limit, to confirm')
            """,
            """
            CREATE TABLE quality.settings (
              id               integer       PRIMARY KEY CHECK (id = 1),
              bag_nominal_kg   numeric(6,2)  NOT NULL CHECK (bag_nominal_kg > 0 AND bag_nominal_kg <= 100),
              bag_tolerance_kg numeric(6,3)  NOT NULL CHECK (bag_tolerance_kg > 0 AND bag_tolerance_kg < 10),
              bag_basis        text          NOT NULL,
              retain_days      integer       NOT NULL CHECK (retain_days BETWEEN 1 AND 3650),
              retain_basis     text          NOT NULL,
              updated_by       text,
              updated_name     text,
              updated_at       timestamptz   NOT NULL DEFAULT now()
            )
            """,
            """
            INSERT INTO quality.settings (id, bag_nominal_kg, bag_tolerance_kg, bag_basis, retain_days, retain_basis)
            VALUES (1, 50, 0.5, 'OIML R 87: 1 % of 50 kg; the Ghana Standards Authority value is to confirm', 100,
                    'EN 197-2 guidance of about 100 days; to confirm with the certification body')
            """,
            """
            CREATE TABLE quality.samples (
              id             uuid        PRIMARY KEY,
              sample_no      text        NOT NULL UNIQUE,
              stage          text        NOT NULL CHECK (stage IN ('RAW_MATERIAL','MILL','SILO','DISPATCH')),
              subject        text        NOT NULL CHECK (length(subject) BETWEEN 2 AND 80),
              point          text        CHECK (length(point) <= 120),
              dispatch_kind  text        CHECK (dispatch_kind IN ('BAG','BULK')),
              ticket_id      uuid,
              ticket_no      text,
              vehicle_reg    text,
              supplier_name  text,
              seal_no        text        CHECK (length(seal_no) <= 40),
              sampled_at     timestamptz NOT NULL,
              note           text        CHECK (length(note) <= 500),
              status         text        NOT NULL DEFAULT 'TESTING' CHECK (status IN ('TESTING','COMPLETE','CANCELLED')),
              complete_note  text,
              decision       text        CHECK (decision IN ('ACCEPTED','REJECTED')),
              decision_note  text,
              decided_by     text,
              decided_name   text,
              decided_at     timestamptz,
              retain_until   date,
              cancel_reason  text,
              cancelled_by   text,
              cancelled_name text,
              cancelled_at   timestamptz,
              created_by     text        NOT NULL,
              created_name   text        NOT NULL,
              created_at     timestamptz NOT NULL DEFAULT now(),
              version        integer     NOT NULL DEFAULT 0,
              updated_at     timestamptz NOT NULL DEFAULT now(),
              CHECK (stage = 'DISPATCH' OR dispatch_kind IS NULL),
              CHECK (stage <> 'DISPATCH' OR dispatch_kind IS NOT NULL),
              CHECK (decision IS NULL OR stage = 'RAW_MATERIAL'),
              CHECK (decision IS NULL OR (decided_by IS NOT NULL AND decided_at IS NOT NULL)),
              CHECK (decision IS DISTINCT FROM 'REJECTED' OR decision_note IS NOT NULL),
              CHECK (status <> 'CANCELLED' OR (cancel_reason IS NOT NULL AND cancelled_at IS NOT NULL))
            )
            """,
            "CREATE INDEX ix_quality_samples_open ON quality.samples (status, sampled_at DESC)",
            "CREATE INDEX ix_quality_samples_stage ON quality.samples (stage, sampled_at DESC)",
            "CREATE UNIQUE INDEX ux_quality_samples_ticket ON quality.samples (ticket_id) WHERE ticket_id IS NOT NULL AND status <> 'CANCELLED' AND stage = 'RAW_MATERIAL'",
            "CREATE TRIGGER samples_keep BEFORE DELETE ON quality.samples FOR EACH ROW EXECUTE FUNCTION quality.refuse_delete()",
            """
            CREATE TABLE quality.results (
              id              uuid          PRIMARY KEY,
              sample_id       uuid          NOT NULL REFERENCES quality.samples (id),
              parameter       text          NOT NULL CHECK (parameter IN (%s)),
              value           numeric(10,3) NOT NULL CHECK (value >= 0 AND value < 10000000),
              min_value       numeric(10,3),
              max_value       numeric(10,3),
              in_spec         boolean,
              tested_at       timestamptz   NOT NULL,
              tested_by       text          NOT NULL,
              tested_name     text          NOT NULL,
              corrections     integer       NOT NULL DEFAULT 0,
              correction_note text,
              UNIQUE (sample_id, parameter),
              CHECK (corrections = 0 OR correction_note IS NOT NULL)
            )
            """.formatted(PARAMETERS),
            "CREATE INDEX ix_quality_results_tested ON quality.results (tested_at DESC)",
            "CREATE TRIGGER results_keep BEFORE DELETE ON quality.results FOR EACH ROW EXECUTE FUNCTION quality.refuse_delete()",
            """
            CREATE TABLE quality.feedback (
              id                uuid          PRIMARY KEY,
              sample_id         uuid          NOT NULL REFERENCES quality.samples (id),
              result_id         uuid          NOT NULL REFERENCES quality.results (id),
              point             text,
              parameter         text          NOT NULL,
              value             numeric(10,3) NOT NULL,
              min_value         numeric(10,3),
              max_value         numeric(10,3),
              message           text          NOT NULL,
              status            text          NOT NULL DEFAULT 'OPEN' CHECK (status IN ('OPEN','ACKNOWLEDGED','WITHDRAWN')),
              created_at        timestamptz   NOT NULL DEFAULT now(),
              acknowledged_by   text,
              acknowledged_name text,
              acknowledged_at   timestamptz,
              action_note       text,
              CHECK (status <> 'ACKNOWLEDGED' OR (acknowledged_at IS NOT NULL AND action_note IS NOT NULL))
            )
            """,
            "CREATE UNIQUE INDEX ux_quality_feedback_open ON quality.feedback (result_id) WHERE status = 'OPEN'",
            "CREATE TRIGGER feedback_keep BEFORE DELETE ON quality.feedback FOR EACH ROW EXECUTE FUNCTION quality.refuse_delete()",
            """
            CREATE TABLE quality.bag_checks (
              id               uuid          PRIMARY KEY,
              check_no         text          NOT NULL UNIQUE,
              packer           text          NOT NULL CHECK (length(packer) BETWEEN 1 AND 60),
              spout            text          CHECK (length(spout) <= 20),
              subject          text          NOT NULL CHECK (length(subject) BETWEEN 2 AND 80),
              checked_at       timestamptz   NOT NULL,
              weights          numeric(6,2)[] NOT NULL CHECK (cardinality(weights) BETWEEN 1 AND 50),
              bags             integer       NOT NULL,
              mean_kg          numeric(7,3)  NOT NULL,
              min_kg           numeric(6,2)  NOT NULL,
              max_kg           numeric(6,2)  NOT NULL,
              sd_kg            numeric(7,3),
              nominal_kg       numeric(6,2)  NOT NULL,
              tolerance_kg     numeric(6,3)  NOT NULL,
              under_tolerance  integer       NOT NULL,
              passed           boolean       NOT NULL,
              note             text          CHECK (length(note) <= 500),
              checked_by       text          NOT NULL,
              checked_name     text          NOT NULL,
              created_at       timestamptz   NOT NULL DEFAULT now(),
              CHECK (bags = cardinality(weights))
            )
            """,
            "CREATE INDEX ix_quality_bags_at ON quality.bag_checks (checked_at DESC)",
            "CREATE TRIGGER bag_checks_keep BEFORE DELETE ON quality.bag_checks FOR EACH ROW EXECUTE FUNCTION quality.refuse_delete()",
            """
            CREATE TABLE quality.releases (
              id           uuid        PRIMARY KEY,
              silo         text        NOT NULL CHECK (length(silo) BETWEEN 1 AND 60),
              subject      text        NOT NULL CHECK (length(subject) BETWEEN 2 AND 80),
              decision     text        NOT NULL CHECK (decision IN ('RELEASED','HELD')),
              sample_id    uuid        REFERENCES quality.samples (id),
              note         text        CHECK (length(note) <= 500),
              decided_by   text        NOT NULL,
              decided_name text        NOT NULL,
              decided_at   timestamptz NOT NULL DEFAULT now(),
              CHECK (decision <> 'RELEASED' OR sample_id IS NOT NULL),
              CHECK (decision <> 'HELD' OR note IS NOT NULL)
            )
            """,
            "CREATE INDEX ix_quality_releases_silo ON quality.releases (lower(silo), decided_at DESC)",
            "CREATE TRIGGER releases_keep BEFORE DELETE ON quality.releases FOR EACH ROW EXECUTE FUNCTION quality.refuse_delete()",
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
