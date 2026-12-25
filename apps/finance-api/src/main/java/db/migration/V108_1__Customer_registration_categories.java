// Registration: an application says what kind of customer it is (reseller, contractor, institution or factory), its trade name and tax class; institutions send an authority letter.
package db.migration;

import java.sql.Statement;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

public class V108_1__Customer_registration_categories extends BaseJavaMigration {

    private static final String[] SQL = {
            """
            ALTER TABLE sales.applications
              ADD COLUMN category   text,
              ADD COLUMN trade_name text,
              ADD COLUMN tax_class  text NOT NULL DEFAULT 'STANDARD'
            """,
            """
            UPDATE sales.applications SET category = CASE segment
                WHEN 'CONTRACTOR'  THEN 'CONSTRUCTION'
                WHEN 'INSTITUTION' THEN 'GOVERNMENT'
                WHEN 'RETAILER'    THEN 'RETAILER'
                ELSE 'DISTRIBUTOR' END
            """,
            """
            ALTER TABLE sales.applications
              ALTER COLUMN category SET DEFAULT 'DISTRIBUTOR',
              ALTER COLUMN category SET NOT NULL,
              ADD CONSTRAINT applications_category_check CHECK (category IN
                ('DISTRIBUTOR','WHOLESALER','RETAILER','CONSTRUCTION','REAL_ESTATE','FACTORY','NGO','GOVERNMENT')),
              ADD CONSTRAINT applications_tax_class_check CHECK (tax_class IN ('STANDARD','EXEMPT','ZERO_RATED'))
            """,
            "ALTER TABLE sales.application_files DROP CONSTRAINT IF EXISTS application_files_kind_check",
            """
            ALTER TABLE sales.application_files ADD CONSTRAINT application_files_kind_check
              CHECK (kind IN ('REGISTRATION','TIN','GHANA_CARD','AUTHORITY_LETTER','OTHER'))
            """,
            "ALTER TABLE sales.registration_files DROP CONSTRAINT IF EXISTS registration_files_kind_check",
            """
            ALTER TABLE sales.registration_files ADD CONSTRAINT registration_files_kind_check
              CHECK (kind IN ('REGISTRATION','TIN','GHANA_CARD','AUTHORITY_LETTER','OTHER'))
            """,
            "CREATE INDEX ix_sales_applications_tin ON sales.applications (upper(tin)) WHERE status IN ('DRAFT','SUBMITTED')",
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
