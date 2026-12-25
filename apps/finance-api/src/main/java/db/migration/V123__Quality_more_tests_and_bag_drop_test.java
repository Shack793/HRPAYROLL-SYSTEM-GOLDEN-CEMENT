// Lab: clinker and cement oxides (SiO2, Fe2O3, Al2O3, CaO), limestone sieve and methylene blue, 1-day strength and final setting time; the bag drop test.
package db.migration;

import java.sql.Statement;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

public class V123__Quality_more_tests_and_bag_drop_test extends BaseJavaMigration {

    private static final String PARAMETERS = "'BLAINE','RESIDUE_45','SO3','MILL_TEMP','LOI','IR','CHLORIDE','FREE_LIME','MGO','STRENGTH_2D','STRENGTH_7D',"
            + "'STRENGTH_28D','INITIAL_SET','SOUNDNESS','MOISTURE','CACO3','SIO2','FE2O3','AL2O3','CAO','SIEVE','METHYLENE_BLUE','STRENGTH_1D','FINAL_SET'";

    private static final String[] SQL = {
            "ALTER TABLE quality.specs DROP CONSTRAINT specs_parameter_check",
            "ALTER TABLE quality.specs ADD CONSTRAINT specs_parameter_check CHECK (parameter IN (" + PARAMETERS + "))",
            "ALTER TABLE quality.results DROP CONSTRAINT results_parameter_check",
            "ALTER TABLE quality.results ADD CONSTRAINT results_parameter_check CHECK (parameter IN (" + PARAMETERS + "))",
            "ALTER TABLE quality.bag_checks ADD COLUMN drop_test text CHECK (drop_test IN ('PASS','FAIL'))",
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
