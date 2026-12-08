package db.migration;

import java.sql.Statement;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

/**
 * Warehouse stock: raw materials and packaging in, finished cement out. Stock moves only through the
 * append-only ledger ({@code movements}); a trigger keeps {@code balances} in step in the same
 * transaction and refuses to take raw materials or packaging below zero. Only a dispatch (a truck that
 * already left the weighbridge) may take finished goods below zero, which then shows output that was
 * never recorded. Adjustments and counts need a second person.
 */
public class V32__Plant_inventory extends BaseJavaMigration {

    private static final String LOCATIONS = "('RAW_MATERIALS','PRODUCTION','FINISHED_GOODS')";

    private static final String[] SQL = {
            "CREATE SCHEMA IF NOT EXISTS inventory",
            """
            CREATE FUNCTION inventory.refuse_change() RETURNS trigger LANGUAGE plpgsql AS $$
            BEGIN
              RAISE EXCEPTION 'Stock movements are never changed or deleted; post a correction instead' USING ERRCODE = 'P0001';
            END $$
            """,
            """
            CREATE TABLE inventory.items (
              id            uuid          PRIMARY KEY,
              code          text          NOT NULL UNIQUE CHECK (code ~ '^[A-Z0-9][A-Z0-9.-]{1,39}$'),
              name          text          NOT NULL CHECK (length(name) BETWEEN 2 AND 120),
              kind          text          NOT NULL CHECK (kind IN ('RAW_MATERIAL','PACKAGING','FINISHED_GOOD')),
              uom           text          NOT NULL CHECK (uom IN ('TONNE','BAG','PIECE')),
              sku           text          UNIQUE,
              kg_per_unit   numeric(12,3) CHECK (kg_per_unit > 0),
              reorder_level numeric(19,3) CHECK (reorder_level >= 0),
              active        boolean       NOT NULL DEFAULT true,
              created_at    timestamptz   NOT NULL DEFAULT now(),
              updated_at    timestamptz   NOT NULL DEFAULT now(),
              CHECK ((kind = 'FINISHED_GOOD') = (sku IS NOT NULL)),
              CHECK (kind <> 'RAW_MATERIAL' OR uom = 'TONNE'),
              CHECK (kind <> 'PACKAGING' OR uom = 'PIECE'),
              CHECK (kind <> 'FINISHED_GOOD' OR uom IN ('BAG','TONNE')),
              CHECK (uom <> 'BAG' OR kg_per_unit IS NOT NULL)
            )
            """,
            """
            CREATE TABLE inventory.balances (
              item_id    uuid          NOT NULL REFERENCES inventory.items (id),
              location   text          NOT NULL CHECK (location IN %s),
              quantity   numeric(19,3) NOT NULL DEFAULT 0,
              updated_at timestamptz   NOT NULL DEFAULT now(),
              PRIMARY KEY (item_id, location)
            )
            """.formatted(LOCATIONS),
            """
            CREATE TABLE inventory.movements (
              id            bigserial     PRIMARY KEY,
              occurred_at   timestamptz   NOT NULL,
              recorded_at   timestamptz   NOT NULL DEFAULT now(),
              item_id       uuid          NOT NULL REFERENCES inventory.items (id),
              location      text          NOT NULL CHECK (location IN %s),
              kind          text          NOT NULL CHECK (kind IN ('OPENING','RECEIPT','CORRECTION','ISSUE','RETURN','CONSUMPTION',
                                                                     'LOSS','OUTPUT','DISPATCH','ADJUSTMENT','COUNT')),
              quantity      numeric(19,3) NOT NULL CHECK (quantity <> 0),
              balance_after numeric(19,3) NOT NULL,
              source_type   text          NOT NULL,
              source_id     uuid          NOT NULL,
              source_ref    text,
              note          text,
              actor_id      text          NOT NULL,
              actor_name    text          NOT NULL,
              UNIQUE (source_type, source_id, kind, item_id, location),
              CHECK (CASE kind
                WHEN 'RECEIPT'     THEN quantity > 0 AND location = 'RAW_MATERIALS'
                WHEN 'CORRECTION'  THEN location = 'RAW_MATERIALS'
                WHEN 'ISSUE'       THEN (quantity < 0 AND location = 'RAW_MATERIALS') OR (quantity > 0 AND location = 'PRODUCTION')
                WHEN 'RETURN'      THEN (quantity < 0 AND location = 'PRODUCTION') OR (quantity > 0 AND location = 'RAW_MATERIALS')
                WHEN 'CONSUMPTION' THEN quantity < 0 AND location = 'PRODUCTION'
                WHEN 'LOSS'        THEN quantity < 0 AND location = 'PRODUCTION'
                WHEN 'OUTPUT'      THEN quantity > 0 AND location = 'FINISHED_GOODS'
                WHEN 'DISPATCH'    THEN quantity < 0 AND location = 'FINISHED_GOODS'
                ELSE true END)
            )
            """.formatted(LOCATIONS),
            "CREATE INDEX ix_movements_item ON inventory.movements (item_id, location, id DESC)",
            "CREATE INDEX ix_movements_occurred ON inventory.movements (occurred_at DESC)",
            """
            CREATE FUNCTION inventory.apply_movement() RETURNS trigger LANGUAGE plpgsql AS $$
            DECLARE it inventory.items; bal numeric(19,3); place text := lower(replace(NEW.location, '_', ' '));
            BEGIN
              SELECT * INTO it FROM inventory.items WHERE id = NEW.item_id;
              IF (it.kind = 'FINISHED_GOOD') <> (NEW.location = 'FINISHED_GOODS') THEN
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
            """
            CREATE FUNCTION inventory.guard_balance() RETURNS trigger LANGUAGE plpgsql AS $$
            BEGIN
              IF pg_trigger_depth() < 2 THEN
                RAISE EXCEPTION 'Stock balances change only through stock movements' USING ERRCODE = 'P0001';
              END IF;
              RETURN CASE WHEN TG_OP = 'DELETE' THEN OLD ELSE NEW END;
            END $$
            """,
            "CREATE TRIGGER movements_apply BEFORE INSERT ON inventory.movements FOR EACH ROW EXECUTE FUNCTION inventory.apply_movement()",
            "CREATE TRIGGER movements_keep BEFORE UPDATE OR DELETE ON inventory.movements FOR EACH ROW EXECUTE FUNCTION inventory.refuse_change()",
            "CREATE TRIGGER movements_no_truncate BEFORE TRUNCATE ON inventory.movements EXECUTE FUNCTION inventory.refuse_change()",
            "CREATE TRIGGER balances_guard BEFORE INSERT OR UPDATE OR DELETE ON inventory.balances FOR EACH ROW EXECUTE FUNCTION inventory.guard_balance()",
            """
            CREATE TABLE inventory.adjustments (
              id             uuid          PRIMARY KEY,
              adj_no         text          NOT NULL UNIQUE,
              item_id        uuid          NOT NULL REFERENCES inventory.items (id),
              location       text          NOT NULL CHECK (location IN %s),
              quantity       numeric(19,3) NOT NULL CHECK (quantity <> 0),
              reason         text          NOT NULL CHECK (reason IN ('OPENING','SPILLAGE','MOISTURE','DAMAGE','FOUND','OTHER')),
              note           text          NOT NULL CHECK (length(note) BETWEEN 3 AND 500),
              status         text          NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING','APPROVED','REJECTED')),
              requested_by   text          NOT NULL,
              requested_name text          NOT NULL,
              requested_at   timestamptz   NOT NULL DEFAULT now(),
              decided_by     text,
              decided_name   text,
              decided_at     timestamptz,
              decision_note  text,
              CHECK (status = 'PENDING' OR (decided_by IS NOT NULL AND decided_at IS NOT NULL)),
              CHECK (decided_by IS NULL OR decided_by <> requested_by)
            )
            """.formatted(LOCATIONS),
            """
            CREATE TABLE inventory.counts (
              id            uuid        PRIMARY KEY,
              count_no      text        NOT NULL UNIQUE,
              location      text        NOT NULL CHECK (location IN %s),
              status        text        NOT NULL DEFAULT 'SUBMITTED' CHECK (status IN ('SUBMITTED','APPROVED','REJECTED')),
              note          text,
              counted_by    text        NOT NULL,
              counted_name  text        NOT NULL,
              counted_at    timestamptz NOT NULL DEFAULT now(),
              decided_by    text,
              decided_name  text,
              decided_at    timestamptz,
              decision_note text,
              CHECK (status = 'SUBMITTED' OR (decided_by IS NOT NULL AND decided_at IS NOT NULL)),
              CHECK (decided_by IS NULL OR decided_by <> counted_by)
            )
            """.formatted(LOCATIONS),
            """
            CREATE TABLE inventory.count_lines (
              count_id    uuid          NOT NULL REFERENCES inventory.counts (id),
              item_id     uuid          NOT NULL REFERENCES inventory.items (id),
              system_qty  numeric(19,3) NOT NULL,
              counted_qty numeric(19,3) NOT NULL CHECK (counted_qty >= 0),
              PRIMARY KEY (count_id, item_id)
            )
            """,
            // A decided adjustment or count is final.
            """
            CREATE FUNCTION inventory.lock_decided() RETURNS trigger LANGUAGE plpgsql AS $$
            BEGIN
              IF TG_OP = 'DELETE' OR OLD.status IN ('APPROVED','REJECTED') THEN
                RAISE EXCEPTION 'A decided % cannot be changed', replace(rtrim(TG_TABLE_NAME, 's'), '_', ' ') USING ERRCODE = 'P0001';
              END IF;
              RETURN NEW;
            END $$
            """,
            "CREATE TRIGGER adjustments_lock BEFORE UPDATE OR DELETE ON inventory.adjustments FOR EACH ROW EXECUTE FUNCTION inventory.lock_decided()",
            "CREATE TRIGGER counts_lock BEFORE UPDATE OR DELETE ON inventory.counts FOR EACH ROW EXECUTE FUNCTION inventory.lock_decided()",
            """
            CREATE FUNCTION inventory.lock_count_lines() RETURNS trigger LANGUAGE plpgsql AS $$
            BEGIN
              RAISE EXCEPTION 'A submitted count cannot be changed; count again' USING ERRCODE = 'P0001';
            END $$
            """,
            "CREATE TRIGGER count_lines_lock BEFORE UPDATE OR DELETE ON inventory.count_lines FOR EACH ROW EXECUTE FUNCTION inventory.lock_count_lines()",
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
