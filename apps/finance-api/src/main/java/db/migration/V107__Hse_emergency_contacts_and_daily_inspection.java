// Emergency contacts everyone sees when reporting (the services near Tsopoli, and the plant people the HSE team adds), and the HSE plan's daily site inspection checklist.
package db.migration;

import java.sql.Statement;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

public class V107__Hse_emergency_contacts_and_daily_inspection extends BaseJavaMigration {

    private static final String[] SQL = {
            """
            CREATE TABLE hse.contacts (
              id          uuid          PRIMARY KEY,
              service     boolean       NOT NULL,
              role        text          NOT NULL CHECK (length(role) BETWEEN 2 AND 120),
              person      text          CHECK (person IS NULL OR length(person) BETWEEN 2 AND 120),
              phone       text          NOT NULL CHECK (phone ~ '^\\+?[0-9 ]{3,20}$'),
              email       text          CHECK (email IS NULL OR length(email) BETWEEN 5 AND 160),
              position    smallint      NOT NULL DEFAULT 0 CHECK (position BETWEEN 0 AND 999),
              updated_by  text          NOT NULL,
              updated_name text         NOT NULL,
              updated_at  timestamptz   NOT NULL DEFAULT now()
            )
            """,
            """
            INSERT INTO hse.contacts (id, service, role, phone, position, updated_by, updated_name) VALUES
              (gen_random_uuid(), true, 'Ghana National Fire Service, Devtraco', '112', 1, 'system:migration', 'System'),
              (gen_random_uuid(), true, 'National Ambulance Service, Sege', '112', 2, 'system:migration', 'System'),
              (gen_random_uuid(), true, 'Ghana Police Service, Tsopoli', '112', 3, 'system:migration', 'System')
            """,
            "ALTER TABLE hse.inspections DROP CONSTRAINT inspections_kind_check",
            """
            ALTER TABLE hse.inspections ADD CONSTRAINT inspections_kind_check CHECK (kind IN ('DAILY_SITE','HOUSEKEEPING','PPE','FIRE_EQUIPMENT',
                'ELECTRICAL','MOBILE_EQUIPMENT','DUST_CONTROL','FIRST_AID','WORK_AT_HEIGHT','GENERAL','LABORATORY','CONTRACTOR_WORK'))
            """,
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
