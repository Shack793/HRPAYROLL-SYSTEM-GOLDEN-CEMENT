// Correspondence: separate recipient organisation, address and attention fields for outgoing letters.
package db.migration;

import java.sql.Statement;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

public class V128__CorrespondenceRecipients extends BaseJavaMigration {

    private static final String[] SQL = {
            "ALTER TABLE correspondence.letters ADD COLUMN recipient_organisation text CHECK (recipient_organisation IS NULL OR length(recipient_organisation) <= 200)",
            "ALTER TABLE correspondence.letters ADD COLUMN recipient_address text CHECK (recipient_address IS NULL OR length(recipient_address) <= 500)",
            "ALTER TABLE correspondence.letters ADD COLUMN attention text CHECK (attention IS NULL OR length(attention) <= 200)",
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
