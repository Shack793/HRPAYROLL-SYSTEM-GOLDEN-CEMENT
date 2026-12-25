// Permits to work: the method statement's step-by-step procedure, and whether our staff or an external contractor does the work.
package db.migration;

import java.sql.Statement;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

public class V116__Hse_permit_steps_and_scope extends BaseJavaMigration {

    private static final String[] SQL = {
            "ALTER TABLE hse.permits ADD COLUMN steps text[] NOT NULL DEFAULT '{}' CHECK (cardinality(steps) <= 30)",
            "ALTER TABLE hse.permits ADD COLUMN scope text NOT NULL DEFAULT 'OUR_STAFF' CHECK (scope IN ('OUR_STAFF','EXTERNAL'))",
            "ALTER TABLE hse.permits ADD COLUMN contractor text CHECK (contractor IS NULL OR length(contractor) BETWEEN 2 AND 160)",
            "ALTER TABLE hse.permits ADD CONSTRAINT permits_scope_contractor_check CHECK ((scope = 'EXTERNAL') = (contractor IS NOT NULL))",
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
