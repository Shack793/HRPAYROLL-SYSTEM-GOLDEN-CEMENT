// Paper sacks become 32.5R and 42.5R paper bags, stock adjustments and count differences wait for finance and the general manager, and raw material is dumped through an approved request.
package db.migration;

import java.sql.Statement;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

public class V104__Paper_bags_stock_approvals_and_dumping extends BaseJavaMigration {

    private static final String[] SQL = {
            """
            UPDATE inventory.items SET code = 'PAPER-BAG-32.5R', name = 'Paper bag, 32.5R', updated_at = now()
            WHERE code = 'SACK-50KG' AND NOT EXISTS (SELECT 1 FROM inventory.items WHERE code = 'PAPER-BAG-32.5R')
            """,
            """
            INSERT INTO inventory.items (id, code, name, kind, uom, reorder_level)
            SELECT gen_random_uuid(), c.code, c.name, 'PACKAGING', 'PIECE', (SELECT reorder_level FROM inventory.items WHERE code = 'PAPER-BAG-32.5R')
            FROM (VALUES ('PAPER-BAG-32.5R', 'Paper bag, 32.5R'), ('PAPER-BAG-42.5R', 'Paper bag, 42.5R')) AS c (code, name)
            WHERE NOT EXISTS (SELECT 1 FROM inventory.items i WHERE i.code = c.code)
            """,
            """
            INSERT INTO inventory.planning_items (item_id, lead_time_days, order_multiple, cover_days)
            SELECT i.id, coalesce(p.lead_time_days, 14), p.order_multiple, p.cover_days
            FROM inventory.items i
            LEFT JOIN inventory.planning_items p ON p.item_id = (SELECT id FROM inventory.items WHERE code = 'PAPER-BAG-32.5R')
            WHERE i.code IN ('PAPER-BAG-32.5R', 'PAPER-BAG-42.5R') AND NOT EXISTS (SELECT 1 FROM inventory.planning_items x WHERE x.item_id = i.id)
            """,
            """
            DO $$
            DECLARE
              b record;
              fresh uuid;
              bag32 uuid := (SELECT id FROM inventory.items WHERE code = 'PAPER-BAG-32.5R');
              bag42 uuid := (SELECT id FROM inventory.items WHERE code = 'PAPER-BAG-42.5R');
            BEGIN
              FOR b IN
                SELECT q.id, q.product_sku, q.version FROM production.boqs q
                JOIN inventory.items i ON i.sku = q.product_sku
                WHERE q.status = 'ACTIVE' AND (i.name ILIKE '%42.5R%' OR i.sku ILIKE '%42.5R%')
                  AND EXISTS (SELECT 1 FROM production.boq_lines l WHERE l.boq_id = q.id AND l.item_id = bag32)
              LOOP
                fresh := gen_random_uuid();
                INSERT INTO production.boqs (id, product_sku, version, status, note, created_by, created_name)
                VALUES (fresh, b.product_sku, (SELECT max(version) + 1 FROM production.boqs WHERE product_sku = b.product_sku), 'DRAFT',
                        'Packed in 42.5R paper bags: paper sacks are now 32.5R and 42.5R paper bags', 'system:paper-bags', 'System');
                INSERT INTO production.boq_lines (boq_id, item_id, qty_per_tonne, allowance_pct)
                SELECT fresh, CASE WHEN item_id = bag32 THEN bag42 ELSE item_id END, qty_per_tonne, allowance_pct
                FROM production.boq_lines WHERE boq_id = b.id;
                UPDATE production.boqs SET status = 'RETIRED', retired_at = now() WHERE id = b.id;
                UPDATE production.boqs SET status = 'ACTIVE', submitted_at = now(), decided_by = 'system:migration', decided_name = 'System',
                    decided_at = now(), decision_note = 'Version ' || b.version || ' with the 42.5R paper bag in place of the 32.5R one'
                WHERE id = fresh;
              END LOOP;
            END $$
            """,
            "ALTER TABLE inventory.adjustments ADD COLUMN approval_id uuid",
            "ALTER TABLE inventory.counts ADD COLUMN approval_id uuid",
            """
            INSERT INTO approvals.policies (id, action_type, min_amount, max_amount, required_role, require_step_up, description, active,
                approvals_required, co_signer_role)
            VALUES (gen_random_uuid(), 'STOCK_ADJUSTMENT', 0, NULL, 'finance_supervisor', false,
                    'Stock adjustments: finance and the general manager both sign', true, 2, 'general_manager'),
                   (gen_random_uuid(), 'STOCK_COUNT', 0, NULL, 'finance_supervisor', false,
                    'Stock count differences: finance and the general manager both sign', true, 2, 'general_manager'),
                   (gen_random_uuid(), 'RAW_MATERIAL_DUMPING', 0, NULL, 'finance_supervisor', false,
                    'Raw material thrown away: finance and the general manager both sign', true, 2, 'general_manager')
            """,
            "ALTER TABLE inventory.movements DROP CONSTRAINT movements_kind_check",
            """
            ALTER TABLE inventory.movements ADD CONSTRAINT movements_kind_check CHECK (kind IN ('OPENING','RECEIPT','CORRECTION','ISSUE','RETURN',
                'CONSUMPTION','LOSS','OUTPUT','DISPATCH','ADJUSTMENT','COUNT','SALES_RETURN','DISPOSAL'))
            """,
            "ALTER TABLE inventory.movements DROP CONSTRAINT movements_check",
            """
            ALTER TABLE inventory.movements ADD CONSTRAINT movements_check CHECK (CASE kind
                WHEN 'RECEIPT' THEN quantity > 0 AND location IN ('RAW_MATERIALS','STORES')
                WHEN 'CORRECTION' THEN location = 'RAW_MATERIALS'
                WHEN 'ISSUE' THEN (quantity < 0 AND location IN ('RAW_MATERIALS','STORES')) OR (quantity > 0 AND location = 'PRODUCTION')
                WHEN 'RETURN' THEN (quantity < 0 AND location = 'PRODUCTION') OR (quantity > 0 AND location = 'RAW_MATERIALS')
                WHEN 'CONSUMPTION' THEN quantity < 0 AND location = 'PRODUCTION'
                WHEN 'LOSS' THEN quantity < 0 AND location = 'PRODUCTION'
                WHEN 'OUTPUT' THEN quantity > 0 AND location = 'FINISHED_GOODS'
                WHEN 'DISPATCH' THEN quantity < 0 AND location = 'FINISHED_GOODS'
                WHEN 'SALES_RETURN' THEN quantity > 0 AND location = 'FINISHED_GOODS'
                WHEN 'DISPOSAL' THEN quantity < 0 AND location = 'RAW_MATERIALS'
                ELSE true END)
            """,
            """
            CREATE TABLE inventory.disposals (
              id              uuid          PRIMARY KEY,
              disposal_no     text          NOT NULL UNIQUE,
              item_id         uuid          NOT NULL REFERENCES inventory.items (id),
              quantity        numeric(19,3) NOT NULL CHECK (quantity > 0 AND quantity <= 100000),
              reason          text          NOT NULL CHECK (reason IN ('CONTAMINATED','WET','OFF_SPEC','SWEEPINGS','OTHER')),
              note            text          NOT NULL CHECK (length(note) BETWEEN 3 AND 500),
              dump_site       text          NOT NULL CHECK (length(dump_site) BETWEEN 2 AND 200),
              wanted_on       date          NOT NULL,
              status          text          NOT NULL DEFAULT 'PENDING'
                                            CHECK (status IN ('PENDING','APPROVED','BOOKED','DUMPED','REJECTED','CANCELLED')),
              approval_id     uuid,
              appointment_id  uuid,
              appointment_no  text,
              requested_by    text          NOT NULL,
              requested_name  text          NOT NULL,
              requested_at    timestamptz   NOT NULL DEFAULT now(),
              decided_by      text,
              decided_name    text,
              decided_at      timestamptz,
              decision_note   text,
              dumped_at       timestamptz,
              cancelled_by    text,
              cancelled_name  text,
              cancelled_at    timestamptz,
              cancel_reason   text,
              CHECK (status IN ('PENDING','CANCELLED') OR (decided_by IS NOT NULL AND decided_at IS NOT NULL)),
              CHECK (decided_by IS NULL OR decided_by <> requested_by),
              CHECK (status NOT IN ('BOOKED','DUMPED') OR appointment_id IS NOT NULL),
              CHECK (status <> 'DUMPED' OR dumped_at IS NOT NULL),
              CHECK (status <> 'CANCELLED' OR (cancelled_at IS NOT NULL AND cancel_reason IS NOT NULL))
            )
            """,
            "CREATE INDEX ix_disposals_requested ON inventory.disposals (requested_at DESC)",
            "CREATE UNIQUE INDEX ux_disposals_appointment ON inventory.disposals (appointment_id) WHERE appointment_id IS NOT NULL",
            """
            CREATE FUNCTION inventory.keep_disposal() RETURNS trigger LANGUAGE plpgsql AS $$
            BEGIN
              RAISE EXCEPTION 'Dumping requests are never deleted' USING ERRCODE = 'P0001';
            END $$
            """,
            "CREATE TRIGGER disposals_keep BEFORE DELETE ON inventory.disposals FOR EACH ROW EXECUTE FUNCTION inventory.keep_disposal()",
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
