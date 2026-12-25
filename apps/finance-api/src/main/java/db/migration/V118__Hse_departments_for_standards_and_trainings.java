// The departments a law, standard or training applies to (none listed: all departments), so each department sees its own.
package db.migration;

import java.sql.Statement;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

public class V118__Hse_departments_for_standards_and_trainings extends BaseJavaMigration {

    private static final String DEPARTMENTS = "ARRAY['PRODUCTION','LABORATORY','MAINTENANCE','WAREHOUSE','WEIGHBRIDGE_GATE','FLEET','OFFICES']::text[]";

    private static final String[] SQL = {
            "ALTER TABLE hse.standards ADD COLUMN departments text[] NOT NULL DEFAULT '{}' CHECK (departments <@ " + DEPARTMENTS + ")",
            "ALTER TABLE hse.trainings ADD COLUMN departments text[] NOT NULL DEFAULT '{}' CHECK (departments <@ " + DEPARTMENTS + ")",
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
