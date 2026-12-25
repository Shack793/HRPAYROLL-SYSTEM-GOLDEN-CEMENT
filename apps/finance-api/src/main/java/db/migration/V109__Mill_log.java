// The cement mill log: the control room enters the DCS readings once an hour (mix, feeds, temperatures, drive, fineness, output and remarks).
package db.migration;

import java.sql.Statement;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

public class V109__Mill_log extends BaseJavaMigration {

    private static final String[] SQL = {
            """
            CREATE TABLE production.mill_logs (
              id                    uuid          PRIMARY KEY,
              log_date              date          NOT NULL,
              hour                  smallint      NOT NULL CHECK (hour BETWEEN 0 AND 23),
              item_id               uuid          NOT NULL REFERENCES inventory.items (id),
              product               text          NOT NULL,
              clinker_pct           numeric(5,2)  NOT NULL CHECK (clinker_pct BETWEEN 0 AND 100),
              gypsum_pct            numeric(5,2)  NOT NULL CHECK (gypsum_pct BETWEEN 0 AND 100),
              limestone_pct         numeric(5,2)  NOT NULL CHECK (limestone_pct BETWEEN 0 AND 100),
              additive_pct          numeric(5,2)  NOT NULL CHECK (additive_pct BETWEEN 0 AND 100),
              clinker_feed          numeric(7,2)  NOT NULL CHECK (clinker_feed BETWEEN 0 AND 1000),
              gypsum_feed           numeric(7,2)  NOT NULL CHECK (gypsum_feed BETWEEN 0 AND 1000),
              limestone_feed        numeric(7,2)  NOT NULL CHECK (limestone_feed BETWEEN 0 AND 1000),
              additive_feed         numeric(7,2)  NOT NULL CHECK (additive_feed BETWEEN 0 AND 1000),
              total_feed            numeric(8,2)  NOT NULL CHECK (total_feed BETWEEN 0 AND 4000),
              inlet_temp            numeric(5,1)  NOT NULL CHECK (inlet_temp BETWEEN 0 AND 400),
              outlet_temp           numeric(5,1)  NOT NULL CHECK (outlet_temp BETWEEN 0 AND 400),
              outlet_bearing_temp   numeric(5,1)  NOT NULL CHECK (outlet_bearing_temp BETWEEN 0 AND 200),
              de_bearing_temp       numeric(5,1)  NOT NULL CHECK (de_bearing_temp BETWEEN 0 AND 200),
              nde_bearing_temp      numeric(5,1)  NOT NULL CHECK (nde_bearing_temp BETWEEN 0 AND 200),
              separator_rpm         numeric(7,1)  NOT NULL CHECK (separator_rpm BETWEEN 0 AND 5000),
              vibration             numeric(6,2)  NOT NULL CHECK (vibration BETWEEN 0 AND 100),
              motor_current         numeric(7,1)  NOT NULL CHECK (motor_current BETWEEN 0 AND 10000),
              power_kw              numeric(8,1)  NOT NULL CHECK (power_kw BETWEEN 0 AND 50000),
              diff_pressure         numeric(7,1)  NOT NULL CHECK (diff_pressure BETWEEN 0 AND 1000),
              airflow               numeric(9,0)  NOT NULL CHECK (airflow BETWEEN 0 AND 2000000),
              blaine                numeric(6,0)  NOT NULL CHECK (blaine BETWEEN 0 AND 10000),
              residue_45            numeric(5,2)  NOT NULL CHECK (residue_45 BETWEEN 0 AND 100),
              cement_temp           numeric(5,1)  NOT NULL CHECK (cement_temp BETWEEN 0 AND 300),
              mill_output           numeric(7,2)  NOT NULL CHECK (mill_output BETWEEN 0 AND 1000),
              reject_rate           numeric(7,2)  NOT NULL CHECK (reject_rate BETWEEN 0 AND 4000),
              bag_filter_dp         numeric(6,1)  NOT NULL CHECK (bag_filter_dp BETWEEN 0 AND 500),
              observations          text,
              operator_initials     text          NOT NULL CHECK (char_length(operator_initials) BETWEEN 1 AND 6),
              supervisor_initials   text          CHECK (supervisor_initials IS NULL OR char_length(supervisor_initials) BETWEEN 1 AND 6),
              entered_by            text          NOT NULL,
              entered_name          text          NOT NULL,
              entered_at            timestamptz   NOT NULL DEFAULT now(),
              corrected_by          text,
              corrected_name        text,
              corrected_at          timestamptz,
              correction_reason     text,
              UNIQUE (log_date, hour),
              CHECK (corrected_at IS NULL OR correction_reason IS NOT NULL)
            )
            """,
            """
            CREATE OR REPLACE FUNCTION production.mill_log_keep() RETURNS trigger LANGUAGE plpgsql AS $$
            BEGIN
              RAISE EXCEPTION 'Mill log entries are never deleted' USING ERRCODE = 'P0001';
            END $$
            """,
            "CREATE TRIGGER mill_logs_keep BEFORE DELETE ON production.mill_logs FOR EACH ROW EXECUTE FUNCTION production.mill_log_keep()",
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
