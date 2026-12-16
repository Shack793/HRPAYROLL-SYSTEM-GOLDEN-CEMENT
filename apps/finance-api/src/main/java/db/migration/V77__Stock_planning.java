// Stock planning: forecast settings, each material's lead time, order size and cover target, and the daily forecasts kept to measure accuracy.
package db.migration;

import java.sql.Statement;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

public class V77__Stock_planning extends BaseJavaMigration {

    private static final String[] SQL = {
            """
            CREATE TABLE inventory.planning_settings (
              id                integer      PRIMARY KEY CHECK (id = 1),
              service_level_pct numeric(4,1) NOT NULL CHECK (service_level_pct BETWEEN 50 AND 99.9),
              history_days      integer      NOT NULL CHECK (history_days BETWEEN 28 AND 365),
              review_days       integer      NOT NULL CHECK (review_days BETWEEN 1 AND 30),
              updated_by        text,
              updated_name      text,
              updated_at        timestamptz  NOT NULL DEFAULT now()
            )
            """,
            "INSERT INTO inventory.planning_settings (id, service_level_pct, history_days, review_days) VALUES (1, 95, 91, 7)",
            """
            CREATE TABLE inventory.planning_items (
              item_id        uuid          PRIMARY KEY REFERENCES inventory.items (id),
              lead_time_days integer       CHECK (lead_time_days BETWEEN 1 AND 365),
              order_multiple numeric(19,3) CHECK (order_multiple > 0),
              cover_days     integer       CHECK (cover_days BETWEEN 0 AND 60),
              updated_by     text,
              updated_name   text,
              updated_at     timestamptz   NOT NULL DEFAULT now()
            )
            """,
            """
            INSERT INTO inventory.planning_items (item_id, lead_time_days, cover_days)
            SELECT id,
                   CASE WHEN kind = 'FINISHED_GOOD' THEN NULL WHEN code = 'CLINKER' THEN 30 WHEN code = 'GYPSUM' THEN 14
                        WHEN code = 'LIMESTONE' THEN 7 ELSE 14 END,
                   CASE WHEN kind = 'FINISHED_GOOD' THEN 7 END
            FROM inventory.items
            """,
            """
            CREATE TABLE inventory.forecast_snapshots (
              made_on    date          NOT NULL,
              item_id    uuid          NOT NULL REFERENCES inventory.items (id),
              days       integer       NOT NULL CHECK (days BETWEEN 1 AND 90),
              tonnes     numeric(14,3) NOT NULL CHECK (tonnes >= 0),
              method     text          NOT NULL CHECK (length(method) BETWEEN 2 AND 40),
              created_at timestamptz   NOT NULL DEFAULT now(),
              PRIMARY KEY (made_on, item_id, days)
            )
            """,
            """
            CREATE FUNCTION inventory.keep_forecast() RETURNS trigger LANGUAGE plpgsql AS $$
            BEGIN
              RAISE EXCEPTION 'Forecasts are kept as they were made, so their accuracy can be measured' USING ERRCODE = 'P0001';
            END $$
            """,
            "CREATE TRIGGER forecast_snapshots_keep BEFORE UPDATE OR DELETE ON inventory.forecast_snapshots FOR EACH ROW EXECUTE FUNCTION inventory.keep_forecast()",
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
