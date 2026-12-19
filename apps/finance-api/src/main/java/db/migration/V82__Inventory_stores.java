// Stores for spares: a SPARE item kind with more units and a critical flag, a STORES place, receipts and issues there.
package db.migration;

import java.sql.Statement;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

public class V82__Inventory_stores extends BaseJavaMigration {

    private static final String[] SQL = {
            "ALTER TABLE inventory.items DROP CONSTRAINT items_kind_check",
            "ALTER TABLE inventory.items DROP CONSTRAINT items_uom_check",
            "ALTER TABLE inventory.items ADD CONSTRAINT items_kind_check CHECK (kind IN ('RAW_MATERIAL','PACKAGING','FINISHED_GOOD','SPARE'))",
            "ALTER TABLE inventory.items ADD CONSTRAINT items_uom_check CHECK (uom IN ('TONNE','BAG','PIECE','SET','LITRE','KG','METRE'))",
            "ALTER TABLE inventory.items ADD CONSTRAINT items_spare_uom_check CHECK (kind <> 'SPARE' OR uom IN ('PIECE','SET','LITRE','KG','METRE'))",
            "ALTER TABLE inventory.items ADD CONSTRAINT items_other_uom_check CHECK (kind = 'SPARE' OR uom IN ('TONNE','BAG','PIECE'))",
            "ALTER TABLE inventory.items ADD COLUMN critical boolean NOT NULL DEFAULT false",
            "ALTER TABLE inventory.items ADD CONSTRAINT items_critical_spare_check CHECK (NOT critical OR kind = 'SPARE')",
            "ALTER TABLE inventory.balances DROP CONSTRAINT balances_location_check",
            "ALTER TABLE inventory.balances ADD CONSTRAINT balances_location_check CHECK (location IN ('RAW_MATERIALS','PRODUCTION','FINISHED_GOODS','STORES'))",
            "ALTER TABLE inventory.movements DROP CONSTRAINT movements_location_check",
            "ALTER TABLE inventory.movements ADD CONSTRAINT movements_location_check CHECK (location IN ('RAW_MATERIALS','PRODUCTION','FINISHED_GOODS','STORES'))",
            "ALTER TABLE inventory.movements DROP CONSTRAINT movements_check",
            """
            ALTER TABLE inventory.movements ADD CONSTRAINT movements_check CHECK (CASE kind
              WHEN 'RECEIPT'     THEN quantity > 0 AND location IN ('RAW_MATERIALS','STORES')
              WHEN 'CORRECTION'  THEN location = 'RAW_MATERIALS'
              WHEN 'ISSUE'       THEN (quantity < 0 AND location IN ('RAW_MATERIALS','STORES')) OR (quantity > 0 AND location = 'PRODUCTION')
              WHEN 'RETURN'      THEN (quantity < 0 AND location = 'PRODUCTION') OR (quantity > 0 AND location = 'RAW_MATERIALS')
              WHEN 'CONSUMPTION' THEN quantity < 0 AND location = 'PRODUCTION'
              WHEN 'LOSS'        THEN quantity < 0 AND location = 'PRODUCTION'
              WHEN 'OUTPUT'      THEN quantity > 0 AND location = 'FINISHED_GOODS'
              WHEN 'DISPATCH'    THEN quantity < 0 AND location = 'FINISHED_GOODS'
              ELSE true END)
            """,
            """
            CREATE OR REPLACE FUNCTION inventory.apply_movement() RETURNS trigger LANGUAGE plpgsql AS $$
            DECLARE it inventory.items; bal numeric(19,3); place text := lower(replace(NEW.location, '_', ' '));
            BEGIN
              SELECT * INTO it FROM inventory.items WHERE id = NEW.item_id;
              IF (it.kind = 'FINISHED_GOOD') <> (NEW.location = 'FINISHED_GOODS') OR (it.kind = 'SPARE') <> (NEW.location = 'STORES') THEN
                RAISE EXCEPTION '% is not kept in %', it.name, place USING ERRCODE = 'P0001';
              END IF;
              INSERT INTO inventory.balances AS b (item_id, location, quantity) VALUES (NEW.item_id, NEW.location, NEW.quantity)
                ON CONFLICT (item_id, location) DO UPDATE SET quantity = b.quantity + EXCLUDED.quantity, updated_at = now()
                RETURNING b.quantity INTO bal;
              IF bal < 0 AND NEW.kind <> 'DISPATCH' THEN
                RAISE EXCEPTION 'Not enough % in %: % % short', it.name, place, trim_scale(-bal), lower(it.uom) USING ERRCODE = 'P0001';
              END IF;
              NEW.balance_after := bal;
              RETURN NEW;
            END $$
            """,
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
