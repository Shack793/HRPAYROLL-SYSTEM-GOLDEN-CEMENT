// Environment: groundwater readings against limits HSE sets (pH with a range), the spillage register, and waste loads booked, weighed in empty and out loaded.
package db.migration;

import java.sql.Statement;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

public class V122__Hse_groundwater_spills_and_waste extends BaseJavaMigration {

    private static final String[] SQL = {
            "ALTER TABLE hse.env_limits DROP CONSTRAINT env_limits_parameter_check",
            """
            ALTER TABLE hse.env_limits ADD CONSTRAINT env_limits_parameter_check CHECK (parameter IN ('PM10','PM2_5','STACK_DUST','NOISE_DAY','NOISE_NIGHT',
              'WORKPLACE_NOISE','WORKPLACE_DUST','GW_PH','GW_CONDUCTIVITY','GW_TDS','GW_TURBIDITY','GW_NITRATE','GW_HARDNESS'))
            """,
            "ALTER TABLE hse.env_limits ADD COLUMN limit_min numeric(14,3) CHECK (limit_min IS NULL OR limit_min >= 0)",
            "ALTER TABLE hse.env_limits ADD CONSTRAINT env_limits_range_check CHECK (limit_min IS NULL OR limit_value IS NULL OR limit_min < limit_value)",
            "ALTER TABLE hse.env_limits ADD COLUMN medium text NOT NULL DEFAULT 'AIR' CHECK (medium IN ('AIR','NOISE','WORKPLACE','GROUNDWATER'))",
            "UPDATE hse.env_limits SET medium = 'NOISE' WHERE parameter IN ('NOISE_DAY','NOISE_NIGHT','WORKPLACE_NOISE')",
            "UPDATE hse.env_limits SET medium = 'WORKPLACE' WHERE parameter = 'WORKPLACE_DUST'",
            """
            INSERT INTO hse.env_limits (parameter, label, unit, limit_value, basis, position, medium) VALUES
              ('GW_PH', 'Groundwater pH', 'pH', NULL, 'Set by the HSE manager', 8, 'GROUNDWATER'),
              ('GW_CONDUCTIVITY', 'Groundwater conductivity', 'µS/cm', NULL, 'Set by the HSE manager', 9, 'GROUNDWATER'),
              ('GW_TDS', 'Groundwater total dissolved solids', 'mg/L', NULL, 'Set by the HSE manager', 10, 'GROUNDWATER'),
              ('GW_TURBIDITY', 'Groundwater turbidity', 'NTU', NULL, 'Set by the HSE manager', 11, 'GROUNDWATER'),
              ('GW_NITRATE', 'Groundwater nitrate', 'mg/L', NULL, 'Set by the HSE manager', 12, 'GROUNDWATER'),
              ('GW_HARDNESS', 'Groundwater hardness (as CaCO3)', 'mg/L', NULL, 'Set by the HSE manager', 13, 'GROUNDWATER')
            """,
            "ALTER TABLE hse.env_readings ADD COLUMN limit_min numeric(14,3)",
            "ALTER TABLE hse.env_readings DROP COLUMN exceeded",
            """
            ALTER TABLE hse.env_readings ADD COLUMN exceeded boolean GENERATED ALWAYS AS
              ((limit_value IS NOT NULL AND value > limit_value) OR (limit_min IS NOT NULL AND value < limit_min)) STORED
            """,
            """
            CREATE TABLE hse.spills (
              id              uuid           PRIMARY KEY,
              spill_no        text           NOT NULL UNIQUE,
              occurred_at     timestamptz    NOT NULL,
              location        text           NOT NULL CHECK (length(location) BETWEEN 2 AND 120),
              substance       text           NOT NULL CHECK (substance IN ('CEMENT','CLINKER','DIESEL','OIL','CHEMICAL','WASTE_WATER','OTHER')),
              quantity        numeric(12,3)  CHECK (quantity IS NULL OR quantity > 0),
              unit            text           CHECK (unit IS NULL OR unit IN ('KG','TONNE','LITRE')),
              cause           text           CHECK (cause IS NULL OR length(cause) <= 1000),
              cleanup         text           NOT NULL CHECK (length(cleanup) BETWEEN 2 AND 1000),
              reached_water   boolean        NOT NULL DEFAULT false,
              reported_to_epa boolean        NOT NULL DEFAULT false,
              recorded_by     text           NOT NULL,
              recorded_name   text           NOT NULL,
              recorded_at     timestamptz    NOT NULL DEFAULT now(),
              CHECK ((quantity IS NULL) = (unit IS NULL))
            )
            """,
            "CREATE INDEX ix_spills_occurred ON hse.spills (occurred_at DESC)",
            """
            CREATE TABLE hse.waste_loads (
              id                uuid           PRIMARY KEY,
              load_no           text           NOT NULL UNIQUE,
              waste_type        text           NOT NULL CHECK (waste_type IN ('INDUSTRIAL','OFFICE')),
              description       text           NOT NULL CHECK (length(description) BETWEEN 2 AND 300),
              on_date           date           NOT NULL,
              truck_owner       text           NOT NULL CHECK (truck_owner IN ('COMPANY','CONTRACTOR')),
              vehicle_id        uuid           REFERENCES fleet.vehicles (id),
              vehicle_reg       text           NOT NULL CHECK (length(vehicle_reg) BETWEEN 2 AND 20),
              contractor        text           CHECK (contractor IS NULL OR length(contractor) BETWEEN 2 AND 160),
              driver_name       text           CHECK (driver_name IS NULL OR length(driver_name) <= 120),
              destination       text           NOT NULL CHECK (length(destination) BETWEEN 2 AND 160),
              status            text           NOT NULL CHECK (status IN ('BOOKED','WEIGHED_IN','DONE','RECORDED','CANCELLED')),
              tare_kg           numeric(12,1)  CHECK (tare_kg IS NULL OR tare_kg > 0),
              gross_kg          numeric(12,1)  CHECK (gross_kg IS NULL OR gross_kg > 0),
              net_kg            numeric(12,1)  CHECK (net_kg IS NULL OR net_kg > 0),
              weighed_in_at     timestamptz,
              weighed_in_name   text,
              weighed_out_at    timestamptz,
              weighed_out_name  text,
              note              text           CHECK (note IS NULL OR length(note) <= 500),
              booked_by         text           NOT NULL,
              booked_name       text           NOT NULL,
              booked_at         timestamptz    NOT NULL DEFAULT now(),
              cancel_reason     text           CHECK (cancel_reason IS NULL OR length(cancel_reason) <= 300),
              CHECK ((truck_owner = 'COMPANY') = (vehicle_id IS NOT NULL)),
              CHECK ((truck_owner = 'CONTRACTOR') = (contractor IS NOT NULL)),
              CHECK (status NOT IN ('DONE','RECORDED') OR net_kg IS NOT NULL),
              CHECK (gross_kg IS NULL OR tare_kg IS NULL OR gross_kg > tare_kg)
            )
            """,
            "CREATE INDEX ix_waste_loads_date ON hse.waste_loads (on_date DESC)",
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
