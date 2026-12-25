// Photos of loaded cement trucks: the warehouse takes one when it marks a truck loaded, and every photo is kept.
package db.migration;

import java.sql.Statement;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

public class V114__Loaded_truck_photos extends BaseJavaMigration {

    private static final String[] SQL = {
            """
            CREATE TABLE inventory.loading_photos (
              id            uuid          PRIMARY KEY,
              slip_id       uuid          NOT NULL REFERENCES sales.loading_slips (id),
              content_type  text          NOT NULL CHECK (content_type IN ('image/jpeg','image/png','image/webp')),
              bytes         bytea         NOT NULL CHECK (octet_length(bytes) BETWEEN 1 AND 3145728),
              taken_by      text          NOT NULL,
              taken_name    text          NOT NULL,
              taken_at      timestamptz   NOT NULL DEFAULT now()
            )
            """,
            "CREATE INDEX ix_loading_photos_slip ON inventory.loading_photos (slip_id, taken_at DESC)",
            """
            CREATE FUNCTION inventory.keep_loading_photo() RETURNS trigger LANGUAGE plpgsql AS $$
            BEGIN
              RAISE EXCEPTION 'Photos of loaded trucks are never changed or deleted' USING ERRCODE = 'P0001';
            END $$
            """,
            "CREATE TRIGGER loading_photos_keep BEFORE UPDATE OR DELETE ON inventory.loading_photos FOR EACH ROW EXECUTE FUNCTION inventory.keep_loading_photo()",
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
