// Who an incident happened to: an employee, a client, a visitor, a contractor or someone else, with the contact details HSE needs to reach them.
package db.migration;

import java.sql.Statement;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

public class V120__Hse_incident_person_details extends BaseJavaMigration {

    private static final String[] SQL = {
            "ALTER TABLE hse.incidents DROP CONSTRAINT incidents_person_type_check",
            "ALTER TABLE hse.incidents ADD CONSTRAINT incidents_person_type_check CHECK (person_type IN ('EMPLOYEE','CLIENT','VISITOR','CONTRACTOR','OTHER','THIRD_PARTY'))",
            "ALTER TABLE hse.incidents ADD COLUMN person_ref text CHECK (person_ref IS NULL OR length(person_ref) <= 64)",
            "ALTER TABLE hse.incidents ADD COLUMN person_phone text CHECK (person_phone IS NULL OR length(person_phone) <= 40)",
            "ALTER TABLE hse.incidents ADD COLUMN person_email text CHECK (person_email IS NULL OR length(person_email) <= 160)",
            "ALTER TABLE hse.incidents ADD COLUMN person_company text CHECK (person_company IS NULL OR length(person_company) <= 160)",
            "ALTER TABLE hse.incidents ADD COLUMN person_department text CHECK (person_department IS NULL OR length(person_department) <= 120)",
            "ALTER TABLE hse.incidents ADD COLUMN person_emergency text CHECK (person_emergency IS NULL OR length(person_emergency) <= 200)",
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
