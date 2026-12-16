// Lets HSE delete a law or standard from the legal register: the entry leaves the register and its counts, and who removed it and why is kept.
package db.migration;

import java.sql.Statement;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

public class V80__Hse_standard_removal extends BaseJavaMigration {

    private static final String[] SQL = {
            """
            ALTER TABLE hse.standards
              ADD COLUMN removed_at    timestamptz,
              ADD COLUMN removed_by    text,
              ADD COLUMN removed_name  text,
              ADD COLUMN remove_reason text CHECK (length(remove_reason) BETWEEN 3 AND 500),
              ADD CONSTRAINT standards_removed_check CHECK ((removed_at IS NULL) = (remove_reason IS NULL))
            """,
            "ALTER TABLE hse.standards DROP CONSTRAINT standards_reference_key",
            "CREATE UNIQUE INDEX ux_hse_standards_reference ON hse.standards (lower(reference)) WHERE removed_at IS NULL",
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
