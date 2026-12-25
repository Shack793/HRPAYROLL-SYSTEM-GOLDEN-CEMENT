// CA&C pillars the head of corporate affairs keeps: any name, a description, its weight and default approver, retired rather than deleted.
package db.migration;

import java.sql.Statement;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

public class V124__Compliance_pillars_editable extends BaseJavaMigration {

    private static final String[] SQL = {
            "ALTER TABLE compliance.pillars DROP CONSTRAINT pillars_pillar_check",
            "ALTER TABLE compliance.pillars ADD CONSTRAINT pillars_pillar_check CHECK (pillar ~ '^[A-Z][A-Z0-9_]{1,39}$')",
            "ALTER TABLE compliance.pillars ADD CONSTRAINT pillars_label_check CHECK (length(label) BETWEEN 2 AND 80)",
            "ALTER TABLE compliance.pillars ADD COLUMN description text CHECK (description IS NULL OR length(description) <= 500)",
            "ALTER TABLE compliance.pillars ADD COLUMN active boolean NOT NULL DEFAULT true",
            "CREATE UNIQUE INDEX ux_compliance_pillars_label ON compliance.pillars (lower(label))",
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
