// Procurement: an invoice that fails the match is kept on hold with its reasons, makes no bill, and can be checked again or rejected.
package db.migration;

import java.sql.Statement;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

public class V89__Procurement_invoice_holds extends BaseJavaMigration {

    private static final String[] SQL = {
            "ALTER TABLE procurement.invoices ALTER COLUMN bill_id DROP NOT NULL",
            "ALTER TABLE procurement.invoices ALTER COLUMN bill_no DROP NOT NULL",
            """
            ALTER TABLE procurement.invoices
              ADD COLUMN status         text        NOT NULL DEFAULT 'RECORDED',
              ADD COLUMN hold_reasons   text,
              ADD COLUMN rejected_by    text,
              ADD COLUMN rejected_name  text,
              ADD COLUMN rejected_at    timestamptz,
              ADD COLUMN reject_reason  text
            """,
            "ALTER TABLE procurement.invoices ADD CONSTRAINT invoices_status_check CHECK (status IN ('RECORDED','ON_HOLD','REJECTED'))",
            "ALTER TABLE procurement.invoices ADD CONSTRAINT invoices_hold_reasons_check CHECK (length(hold_reasons) <= 2000)",
            "ALTER TABLE procurement.invoices ADD CONSTRAINT invoices_reject_reason_check CHECK (length(reject_reason) <= 500)",
            "ALTER TABLE procurement.invoices ADD CONSTRAINT invoices_bill_check CHECK ((status = 'RECORDED') = (bill_id IS NOT NULL AND bill_no IS NOT NULL))",
            "ALTER TABLE procurement.invoices ADD CONSTRAINT invoices_hold_check CHECK (status <> 'ON_HOLD' OR hold_reasons IS NOT NULL)",
            "ALTER TABLE procurement.invoices ADD CONSTRAINT invoices_rejected_check CHECK (status <> 'REJECTED' OR (reject_reason IS NOT NULL AND rejected_by IS NOT NULL AND rejected_at IS NOT NULL))",
            "DROP INDEX procurement.ux_procurement_invoices_supplier_no",
            "CREATE UNIQUE INDEX ux_procurement_invoices_supplier_no ON procurement.invoices (supplier_id, lower(invoice_no)) WHERE status <> 'REJECTED'",
            "CREATE INDEX ix_procurement_invoices_status ON procurement.invoices (status, created_at)",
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
