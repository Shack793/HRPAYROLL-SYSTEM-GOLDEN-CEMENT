package db.migration;

import java.sql.Statement;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

/**
 * Production: the bill of quantities (BOQ) for each cement product, per tonne made, and production
 * orders planned from confirmed sales orders. Each order tracks, per material, what the warehouse
 * issued, what the output consumed at the BOQ rate, what came back unused and what was written off.
 * A BOQ is fixed once submitted; only one version per product is active.
 */
public class V34__Plant_production extends BaseJavaMigration {

    private static final String[] SQL = {
            "CREATE SCHEMA IF NOT EXISTS production",
            """
            CREATE TABLE production.boqs (
              id            uuid        PRIMARY KEY,
              product_sku   text        NOT NULL,
              version       int         NOT NULL CHECK (version > 0),
              status        text        NOT NULL DEFAULT 'DRAFT' CHECK (status IN ('DRAFT','SUBMITTED','ACTIVE','RETIRED','REJECTED')),
              note          text,
              created_by    text        NOT NULL,
              created_name  text        NOT NULL,
              created_at    timestamptz NOT NULL DEFAULT now(),
              submitted_at  timestamptz,
              decided_by    text,
              decided_name  text,
              decided_at    timestamptz,
              decision_note text,
              retired_at    timestamptz,
              UNIQUE (product_sku, version),
              CHECK (status IN ('DRAFT','SUBMITTED') OR (decided_by IS NOT NULL AND decided_at IS NOT NULL)),
              CHECK (decided_by IS NULL OR decided_by <> created_by)
            )
            """,
            "CREATE UNIQUE INDEX ux_boqs_active ON production.boqs (product_sku) WHERE status = 'ACTIVE'",
            """
            CREATE TABLE production.boq_lines (
              boq_id        uuid          NOT NULL REFERENCES production.boqs (id),
              item_id       uuid          NOT NULL REFERENCES inventory.items (id),
              qty_per_tonne numeric(12,6) NOT NULL CHECK (qty_per_tonne > 0 AND qty_per_tonne <= 100),
              allowance_pct numeric(5,2)  NOT NULL DEFAULT 0 CHECK (allowance_pct >= 0 AND allowance_pct <= 20),
              PRIMARY KEY (boq_id, item_id)
            )
            """,
            """
            CREATE FUNCTION production.lock_boq_lines() RETURNS trigger LANGUAGE plpgsql AS $$
            DECLARE st text;
            BEGIN
              SELECT status INTO st FROM production.boqs WHERE id = coalesce(NEW.boq_id, OLD.boq_id);
              IF st <> 'DRAFT' THEN
                RAISE EXCEPTION 'A bill of quantities is fixed once submitted; start a new version' USING ERRCODE = 'P0001';
              END IF;
              RETURN coalesce(NEW, OLD);
            END $$
            """,
            "CREATE TRIGGER boq_lines_lock BEFORE INSERT OR UPDATE OR DELETE ON production.boq_lines FOR EACH ROW EXECUTE FUNCTION production.lock_boq_lines()",
            """
            CREATE FUNCTION production.guard_boq() RETURNS trigger LANGUAGE plpgsql AS $$
            BEGIN
              IF TG_OP = 'DELETE' AND OLD.status <> 'DRAFT' THEN
                RAISE EXCEPTION 'Only a draft bill of quantities can be removed' USING ERRCODE = 'P0001';
              END IF;
              IF TG_OP = 'UPDATE' AND (NEW.product_sku IS DISTINCT FROM OLD.product_sku OR NEW.version IS DISTINCT FROM OLD.version
                                        OR OLD.status IN ('RETIRED','REJECTED')) THEN
                RAISE EXCEPTION 'This bill of quantities cannot be changed' USING ERRCODE = 'P0001';
              END IF;
              RETURN coalesce(NEW, OLD);
            END $$
            """,
            "CREATE TRIGGER boqs_guard BEFORE UPDATE OR DELETE ON production.boqs FOR EACH ROW EXECUTE FUNCTION production.guard_boq()",
            """
            CREATE TABLE production.orders (
              id                uuid          PRIMARY KEY,
              prod_no           text          NOT NULL UNIQUE,
              product_sku       text          NOT NULL,
              item_id           uuid          NOT NULL REFERENCES inventory.items (id),
              boq_id            uuid          NOT NULL REFERENCES production.boqs (id),
              planned_tonnes    numeric(12,3) NOT NULL CHECK (planned_tonnes > 0 AND planned_tonnes <= 5000),
              planned_for       date          NOT NULL,
              status            text          NOT NULL DEFAULT 'PLANNED'
                                              CHECK (status IN ('PLANNED','IN_PROGRESS','COMPLETED','CLOSING','CLOSED','CANCELLED')),
              output_qty        numeric(19,3) NOT NULL DEFAULT 0 CHECK (output_qty >= 0),
              output_tonnes     numeric(12,3) NOT NULL DEFAULT 0 CHECK (output_tonnes >= 0),
              note              text,
              loss_note         text,
              loss_requested_by text,
              loss_decided_by   text,
              loss_decided_name text,
              loss_decided_at   timestamptz,
              cancel_reason     text,
              created_by        text          NOT NULL,
              created_name      text          NOT NULL,
              created_at        timestamptz   NOT NULL DEFAULT now(),
              updated_at        timestamptz   NOT NULL DEFAULT now(),
              completed_at      timestamptz,
              closed_at         timestamptz,
              version           int           NOT NULL DEFAULT 0,
              CHECK (status <> 'CANCELLED' OR cancel_reason IS NOT NULL),
              CHECK (status <> 'CLOSING' OR (loss_note IS NOT NULL AND loss_requested_by IS NOT NULL)),
              CHECK (loss_decided_by IS NULL OR loss_decided_by <> loss_requested_by)
            )
            """,
            "CREATE INDEX ix_production_orders_status ON production.orders (status, planned_for)",
            """
            CREATE TABLE production.order_demands (
              order_id       uuid          NOT NULL REFERENCES production.orders (id),
              sales_order_id uuid          NOT NULL,
              sales_order_no text          NOT NULL,
              customer_name  text          NOT NULL,
              tonnes         numeric(12,3) NOT NULL CHECK (tonnes > 0),
              PRIMARY KEY (order_id, sales_order_id)
            )
            """,
            "CREATE INDEX ix_order_demands_sales ON production.order_demands (sales_order_id)",
            """
            CREATE TABLE production.order_materials (
              order_id      uuid          NOT NULL REFERENCES production.orders (id),
              item_id       uuid          NOT NULL REFERENCES inventory.items (id),
              qty_per_tonne numeric(12,6) NOT NULL,
              allowance_pct numeric(5,2)  NOT NULL,
              issued        numeric(19,3) NOT NULL DEFAULT 0,
              consumed      numeric(19,3) NOT NULL DEFAULT 0,
              returned      numeric(19,3) NOT NULL DEFAULT 0,
              lost          numeric(19,3) NOT NULL DEFAULT 0,
              PRIMARY KEY (order_id, item_id),
              CHECK (issued >= 0 AND consumed >= 0 AND returned >= 0 AND lost >= 0),
              CHECK (consumed + returned + lost <= issued)
            )
            """,
            """
            CREATE TABLE production.transactions (
              id          uuid          PRIMARY KEY,
              order_id    uuid          NOT NULL REFERENCES production.orders (id),
              kind        text          NOT NULL CHECK (kind IN ('ISSUE','RETURN','OUTPUT','LOSS')),
              occurred_at timestamptz   NOT NULL,
              quantity    numeric(19,3),
              tonnes      numeric(12,3),
              lines       jsonb         NOT NULL DEFAULT '[]',
              note        text,
              actor_id    text          NOT NULL,
              actor_name  text          NOT NULL,
              recorded_at timestamptz   NOT NULL DEFAULT now()
            )
            """,
            "CREATE INDEX ix_production_tx_order ON production.transactions (order_id, recorded_at)",
            """
            CREATE FUNCTION production.refuse_change() RETURNS trigger LANGUAGE plpgsql AS $$
            BEGIN
              RAISE EXCEPTION 'Production records are never changed or deleted' USING ERRCODE = 'P0001';
            END $$
            """,
            "CREATE TRIGGER transactions_keep BEFORE UPDATE OR DELETE ON production.transactions FOR EACH ROW EXECUTE FUNCTION production.refuse_change()",
            "CREATE TRIGGER orders_keep BEFORE DELETE ON production.orders FOR EACH ROW EXECUTE FUNCTION production.refuse_change()",
            "CREATE TRIGGER demands_keep BEFORE UPDATE OR DELETE ON production.order_demands FOR EACH ROW EXECUTE FUNCTION production.refuse_change()",
            "CREATE TRIGGER materials_keep BEFORE DELETE ON production.order_materials FOR EACH ROW EXECUTE FUNCTION production.refuse_change()",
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
