// Procurement: requisitions, quote requests, purchase orders, receipts, supplier invoices, files, settings and budgets.
package db.migration;

import java.sql.Statement;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

public class V83__Procurement extends BaseJavaMigration {

    private static final String DEPARTMENTS = "'PRODUCTION','MAINTENANCE','QUALITY','WAREHOUSE','WEIGHBRIDGE','FLEET','HSE','SALES','FINANCE','ADMIN','CORPORATE','MANAGEMENT'";
    private static final String CATEGORIES = "'RAW_MATERIALS','PACKAGING','FUEL','SPARES','CONSUMABLES','SERVICES','LOGISTICS','CAPEX'";
    private static final String UNITS = "'TONNE','BAG','PIECE','SET','LITRE','KG','METRE','BOX','DRUM','LOT','JOB'";

    private static final String[] SQL = {
            "CREATE SCHEMA IF NOT EXISTS procurement",
            """
            CREATE FUNCTION procurement.refuse_delete() RETURNS trigger LANGUAGE plpgsql AS $$
            BEGIN
              RAISE EXCEPTION '% records are never deleted', replace(TG_TABLE_NAME, '_', ' ') USING ERRCODE = 'P0001';
            END $$
            """,
            """
            CREATE FUNCTION procurement.refuse_line_delete() RETURNS trigger LANGUAGE plpgsql AS $$
            BEGIN
              IF NOT EXISTS (SELECT 1 FROM procurement.requisitions WHERE id = OLD.requisition_id AND status = 'RETURNED') THEN
                RAISE EXCEPTION 'requisition lines are never deleted' USING ERRCODE = 'P0001';
              END IF;
              RETURN OLD;
            END $$
            """,
            """
            CREATE TABLE procurement.settings (
              id                   integer       PRIMARY KEY CHECK (id = 1),
              small_purchase_limit numeric(19,2) NOT NULL DEFAULT 5000 CHECK (small_purchase_limit BETWEEN 0 AND 10000000),
              quotes_required      integer       NOT NULL DEFAULT 3 CHECK (quotes_required BETWEEN 1 AND 10),
              po_tolerance_pct     numeric(5,2)  NOT NULL DEFAULT 10 CHECK (po_tolerance_pct BETWEEN 0 AND 100),
              price_tolerance_pct  numeric(5,2)  NOT NULL DEFAULT 2 CHECK (price_tolerance_pct BETWEEN 0 AND 20),
              updated_by           text,
              updated_name         text,
              updated_at           timestamptz   NOT NULL DEFAULT now()
            )
            """,
            "INSERT INTO procurement.settings (id) VALUES (1)",
            "CREATE TRIGGER settings_keep BEFORE DELETE ON procurement.settings FOR EACH ROW EXECUTE FUNCTION procurement.refuse_delete()",
            """
            CREATE TABLE procurement.budgets (
              department   text          NOT NULL CHECK (department IN (%s)),
              year         integer       NOT NULL CHECK (year BETWEEN 2020 AND 2100),
              amount       numeric(19,2) NOT NULL CHECK (amount BETWEEN 0 AND 100000000000),
              updated_by   text          NOT NULL,
              updated_name text          NOT NULL,
              updated_at   timestamptz   NOT NULL DEFAULT now(),
              PRIMARY KEY (department, year)
            )
            """.formatted(DEPARTMENTS),
            "CREATE TRIGGER budgets_keep BEFORE DELETE ON procurement.budgets FOR EACH ROW EXECUTE FUNCTION procurement.refuse_delete()",
            """
            CREATE TABLE procurement.category_accounts (
              category      text PRIMARY KEY CHECK (category IN (%s)),
              supplier_cat  text NOT NULL CHECK (supplier_cat IN ('RAW_MATERIAL','ENERGY','PACKAGING','SERVICES','LOGISTICS','SPARES','OTHER')),
              account_code  text CHECK (account_code ~ '^[0-9]{3,8}$'),
              updated_by    text,
              updated_name  text,
              updated_at    timestamptz NOT NULL DEFAULT now()
            )
            """.formatted(CATEGORIES),
            "CREATE TRIGGER category_accounts_keep BEFORE DELETE ON procurement.category_accounts FOR EACH ROW EXECUTE FUNCTION procurement.refuse_delete()",
            """
            INSERT INTO procurement.category_accounts (category, supplier_cat, account_code) VALUES
              ('RAW_MATERIALS','RAW_MATERIAL',NULL), ('PACKAGING','PACKAGING',NULL), ('FUEL','ENERGY','5200'), ('SPARES','SPARES','5500'),
              ('CONSUMABLES','OTHER','6300'), ('SERVICES','SERVICES','6300'), ('LOGISTICS','LOGISTICS','6400'), ('CAPEX','OTHER','6300')
            """,
            """
            CREATE TABLE procurement.requisitions (
              id              uuid          PRIMARY KEY,
              req_no          text          NOT NULL UNIQUE,
              department      text          NOT NULL CHECK (department IN (%s)),
              category        text          NOT NULL CHECK (category IN (%s)),
              title           text          NOT NULL CHECK (length(title) BETWEEN 3 AND 200),
              reason          text          NOT NULL CHECK (length(reason) BETWEEN 5 AND 1000),
              needed_by       date          NOT NULL,
              urgency         text          NOT NULL CHECK (urgency IN ('NORMAL','URGENT')),
              source_type     text          NOT NULL DEFAULT 'OTHER' CHECK (source_type IN ('STOCK_PLAN','REORDER','BREAKDOWN','OTHER')),
              source_ref      text          CHECK (length(source_ref) <= 60),
              estimated_total numeric(19,2) NOT NULL CHECK (estimated_total >= 0),
              status          text          NOT NULL DEFAULT 'SUBMITTED' CHECK (status IN ('SUBMITTED','RETURNED','APPROVED','ORDERED','DONE','REJECTED','CANCELLED')),
              requester_id    text          NOT NULL,
              requester_name  text          NOT NULL,
              requester_email text,
              decided_by      text,
              decided_name    text,
              decided_at      timestamptz,
              decision_note   text          CHECK (length(decision_note) <= 1000),
              cancel_reason   text          CHECK (length(cancel_reason) <= 500),
              cancelled_by    text,
              cancelled_name  text,
              cancelled_at    timestamptz,
              created_at      timestamptz   NOT NULL DEFAULT now(),
              version         integer       NOT NULL DEFAULT 0,
              updated_at      timestamptz   NOT NULL DEFAULT now(),
              CHECK (status <> 'CANCELLED' OR cancelled_at IS NOT NULL),
              CHECK (status NOT IN ('REJECTED','RETURNED') OR decision_note IS NOT NULL)
            )
            """.formatted(DEPARTMENTS, CATEGORIES),
            "CREATE INDEX ix_procurement_requisitions_status ON procurement.requisitions (status, created_at DESC)",
            "CREATE INDEX ix_procurement_requisitions_requester ON procurement.requisitions (requester_id, created_at DESC)",
            "CREATE TRIGGER requisitions_keep BEFORE DELETE ON procurement.requisitions FOR EACH ROW EXECUTE FUNCTION procurement.refuse_delete()",
            """
            CREATE TABLE procurement.requisition_lines (
              id             uuid          PRIMARY KEY,
              requisition_id uuid          NOT NULL REFERENCES procurement.requisitions (id),
              line_no        integer       NOT NULL CHECK (line_no BETWEEN 1 AND 30),
              description    text          NOT NULL CHECK (length(description) BETWEEN 2 AND 200),
              quantity       numeric(19,3) NOT NULL CHECK (quantity > 0),
              unit           text          NOT NULL CHECK (unit IN (%s)),
              est_unit_price numeric(19,2) NOT NULL CHECK (est_unit_price > 0),
              item_id        uuid          REFERENCES inventory.items (id),
              UNIQUE (requisition_id, line_no)
            )
            """.formatted(UNITS),
            "CREATE TRIGGER requisition_lines_keep BEFORE DELETE ON procurement.requisition_lines FOR EACH ROW EXECUTE FUNCTION procurement.refuse_line_delete()",
            """
            CREATE TABLE procurement.quote_requests (
              id               uuid        PRIMARY KEY,
              rfq_no           text        NOT NULL UNIQUE,
              requisition_id   uuid        NOT NULL REFERENCES procurement.requisitions (id),
              closes_on        date        NOT NULL,
              note             text        CHECK (length(note) <= 500),
              status           text        NOT NULL DEFAULT 'OPEN' CHECK (status IN ('OPEN','AWARDED','CANCELLED')),
              awarded_supplier uuid        REFERENCES payables.suppliers (id),
              award_reason     text        CHECK (length(award_reason) <= 500),
              decided_by       text,
              decided_name     text,
              decided_at       timestamptz,
              cancel_reason    text        CHECK (length(cancel_reason) <= 500),
              created_by       text        NOT NULL,
              created_name     text        NOT NULL,
              created_at       timestamptz NOT NULL DEFAULT now(),
              version          integer     NOT NULL DEFAULT 0,
              updated_at       timestamptz NOT NULL DEFAULT now(),
              CHECK (status <> 'AWARDED' OR awarded_supplier IS NOT NULL),
              CHECK (status <> 'CANCELLED' OR cancel_reason IS NOT NULL)
            )
            """,
            "CREATE UNIQUE INDEX ux_procurement_quote_requests_open ON procurement.quote_requests (requisition_id) WHERE status = 'OPEN'",
            "CREATE TRIGGER quote_requests_keep BEFORE DELETE ON procurement.quote_requests FOR EACH ROW EXECUTE FUNCTION procurement.refuse_delete()",
            """
            CREATE TABLE procurement.quotes (
              id               uuid          PRIMARY KEY,
              quote_request_id uuid          NOT NULL REFERENCES procurement.quote_requests (id),
              supplier_id      uuid          NOT NULL REFERENCES payables.suppliers (id),
              status           text          NOT NULL DEFAULT 'REQUESTED' CHECK (status IN ('REQUESTED','RECEIVED','DECLINED')),
              currency         text          CHECK (currency IN ('GHS','USD','EUR')),
              total            numeric(19,2) CHECK (total >= 0),
              delivery_days    integer       CHECK (delivery_days BETWEEN 0 AND 365),
              payment_terms    text          CHECK (length(payment_terms) <= 120),
              valid_until      date,
              note             text          CHECK (length(note) <= 500),
              recorded_by      text,
              recorded_name    text,
              recorded_at      timestamptz,
              created_at       timestamptz   NOT NULL DEFAULT now(),
              UNIQUE (quote_request_id, supplier_id),
              CHECK (status <> 'RECEIVED' OR (currency IS NOT NULL AND total IS NOT NULL AND delivery_days IS NOT NULL))
            )
            """,
            "CREATE TRIGGER quotes_keep BEFORE DELETE ON procurement.quotes FOR EACH ROW EXECUTE FUNCTION procurement.refuse_delete()",
            """
            CREATE TABLE procurement.quote_lines (
              quote_id            uuid          NOT NULL REFERENCES procurement.quotes (id),
              requisition_line_id uuid          NOT NULL REFERENCES procurement.requisition_lines (id),
              unit_price          numeric(19,4) NOT NULL CHECK (unit_price > 0),
              PRIMARY KEY (quote_id, requisition_line_id)
            )
            """,
            "CREATE TRIGGER quote_lines_keep BEFORE DELETE ON procurement.quote_lines FOR EACH ROW EXECUTE FUNCTION procurement.refuse_delete()",
            """
            CREATE TABLE procurement.orders (
              id                uuid          PRIMARY KEY,
              po_no             text          NOT NULL UNIQUE,
              requisition_id    uuid          NOT NULL REFERENCES procurement.requisitions (id),
              quote_id          uuid          REFERENCES procurement.quotes (id),
              supplier_id       uuid          NOT NULL REFERENCES payables.suppliers (id),
              status            text          NOT NULL CHECK (status IN ('AWAITING_APPROVAL','APPROVED','ISSUED','PART_RECEIVED','RECEIVED','CLOSED','REJECTED','CANCELLED')),
              currency          text          NOT NULL CHECK (currency IN ('GHS','USD','EUR')),
              fx_rate           numeric(18,8) NOT NULL CHECK (fx_rate > 0),
              subtotal          numeric(19,2) NOT NULL CHECK (subtotal >= 0),
              vat_rate          numeric(5,2)  NOT NULL CHECK (vat_rate IN (0, 20)),
              vat_amount        numeric(19,2) NOT NULL CHECK (vat_amount >= 0),
              total             numeric(19,2) NOT NULL CHECK (total >= 0),
              subtotal_ghs      numeric(19,2) NOT NULL CHECK (subtotal_ghs >= 0),
              total_ghs         numeric(19,2) NOT NULL CHECK (total_ghs >= 0),
              estimate_ghs      numeric(19,2) NOT NULL CHECK (estimate_ghs >= 0),
              delivery_site     text          NOT NULL CHECK (length(delivery_site) BETWEEN 2 AND 160),
              deliver_by        date          NOT NULL,
              incoterm          text          CHECK (incoterm IN ('EXW','FCA','FOB','CFR','CIF','DAP','DDP')),
              payment_terms_days integer      NOT NULL CHECK (payment_terms_days BETWEEN 0 AND 365),
              advance_pct       numeric(5,2)  NOT NULL DEFAULT 0 CHECK (advance_pct BETWEEN 0 AND 100),
              terms             text          CHECK (length(terms) <= 2000),
              direct_reason     text          CHECK (length(direct_reason) <= 500),
              award_reason      text          CHECK (length(award_reason) <= 500),
              created_by        text          NOT NULL,
              created_name      text          NOT NULL,
              created_at        timestamptz   NOT NULL DEFAULT now(),
              decided_by        text,
              decided_name      text,
              decided_at        timestamptz,
              decision_note     text          CHECK (length(decision_note) <= 500),
              issued_by         text,
              issued_name       text,
              issued_at         timestamptz,
              cancel_reason     text          CHECK (length(cancel_reason) <= 500),
              cancelled_by      text,
              cancelled_name    text,
              cancelled_at      timestamptz,
              close_reason      text          CHECK (length(close_reason) <= 500),
              closed_by         text,
              closed_name       text,
              closed_at         timestamptz,
              version           integer       NOT NULL DEFAULT 0,
              updated_at        timestamptz   NOT NULL DEFAULT now(),
              CHECK (status <> 'REJECTED' OR decision_note IS NOT NULL),
              CHECK (status <> 'CANCELLED' OR cancel_reason IS NOT NULL),
              CHECK (status <> 'CLOSED' OR close_reason IS NOT NULL),
              CHECK (status NOT IN ('ISSUED','PART_RECEIVED','RECEIVED') OR issued_at IS NOT NULL)
            )
            """,
            "CREATE INDEX ix_procurement_orders_status ON procurement.orders (status, deliver_by)",
            "CREATE INDEX ix_procurement_orders_supplier ON procurement.orders (supplier_id, status)",
            "CREATE INDEX ix_procurement_orders_requisition ON procurement.orders (requisition_id)",
            "CREATE TRIGGER orders_keep BEFORE DELETE ON procurement.orders FOR EACH ROW EXECUTE FUNCTION procurement.refuse_delete()",
            """
            CREATE TABLE procurement.order_lines (
              id                  uuid          PRIMARY KEY,
              order_id            uuid          NOT NULL REFERENCES procurement.orders (id),
              line_no             integer       NOT NULL CHECK (line_no BETWEEN 1 AND 30),
              requisition_line_id uuid          NOT NULL REFERENCES procurement.requisition_lines (id),
              description         text          NOT NULL CHECK (length(description) BETWEEN 2 AND 200),
              quantity            numeric(19,3) NOT NULL CHECK (quantity > 0),
              unit                text          NOT NULL CHECK (unit IN (%s)),
              unit_price          numeric(19,4) NOT NULL CHECK (unit_price > 0),
              net                 numeric(19,2) NOT NULL CHECK (net >= 0),
              item_id             uuid          REFERENCES inventory.items (id),
              receive_method      text          NOT NULL CHECK (receive_method IN ('WEIGHBRIDGE','STORE','SERVICE')),
              UNIQUE (order_id, line_no)
            )
            """.formatted(UNITS),
            "CREATE TRIGGER order_lines_keep BEFORE DELETE ON procurement.order_lines FOR EACH ROW EXECUTE FUNCTION procurement.refuse_delete()",
            """
            CREATE TABLE procurement.invoices (
              id             uuid          PRIMARY KEY,
              order_id       uuid          NOT NULL REFERENCES procurement.orders (id),
              supplier_id    uuid          NOT NULL REFERENCES payables.suppliers (id),
              invoice_no     text          NOT NULL CHECK (length(invoice_no) BETWEEN 1 AND 60),
              invoice_date   date          NOT NULL,
              printed_total  numeric(19,2) NOT NULL CHECK (printed_total > 0),
              net_total      numeric(19,2) NOT NULL CHECK (net_total >= 0),
              vat_total      numeric(19,2) NOT NULL CHECK (vat_total >= 0),
              computed_total numeric(19,2) NOT NULL CHECK (computed_total >= 0),
              bill_id        uuid          NOT NULL,
              bill_no        text          NOT NULL,
              match_note     text          NOT NULL,
              created_by     text          NOT NULL,
              created_name   text          NOT NULL,
              created_at     timestamptz   NOT NULL DEFAULT now()
            )
            """,
            "CREATE UNIQUE INDEX ux_procurement_invoices_supplier_no ON procurement.invoices (supplier_id, lower(invoice_no))",
            "CREATE TRIGGER invoices_keep BEFORE DELETE ON procurement.invoices FOR EACH ROW EXECUTE FUNCTION procurement.refuse_delete()",
            """
            CREATE TABLE procurement.invoice_lines (
              invoice_id    uuid          NOT NULL REFERENCES procurement.invoices (id),
              order_line_id uuid          NOT NULL REFERENCES procurement.order_lines (id),
              quantity      numeric(19,3) NOT NULL CHECK (quantity > 0),
              unit_price    numeric(19,4) NOT NULL CHECK (unit_price > 0),
              PRIMARY KEY (invoice_id, order_line_id)
            )
            """,
            "CREATE TRIGGER invoice_lines_keep BEFORE DELETE ON procurement.invoice_lines FOR EACH ROW EXECUTE FUNCTION procurement.refuse_delete()",
            """
            CREATE TABLE procurement.receipts (
              id            uuid        PRIMARY KEY,
              grn_no        text        NOT NULL UNIQUE,
              order_id      uuid        NOT NULL REFERENCES procurement.orders (id),
              kind          text        NOT NULL CHECK (kind IN ('STORE','SERVICE','WEIGHBRIDGE')),
              ticket_id     uuid        UNIQUE,
              ticket_no     text,
              delivery_note text        CHECK (length(delivery_note) <= 60),
              received_on   date        NOT NULL,
              note          text        CHECK (length(note) <= 500),
              voided_at     timestamptz,
              void_reason   text        CHECK (length(void_reason) <= 300),
              created_by    text        NOT NULL,
              created_name  text        NOT NULL,
              created_at    timestamptz NOT NULL DEFAULT now(),
              CHECK ((kind = 'WEIGHBRIDGE') = (ticket_id IS NOT NULL)),
              CHECK (kind <> 'STORE' OR delivery_note IS NOT NULL)
            )
            """,
            "CREATE INDEX ix_procurement_receipts_order ON procurement.receipts (order_id, received_on)",
            "CREATE TRIGGER receipts_keep BEFORE DELETE ON procurement.receipts FOR EACH ROW EXECUTE FUNCTION procurement.refuse_delete()",
            """
            CREATE TABLE procurement.receipt_lines (
              id            uuid          PRIMARY KEY,
              receipt_id    uuid          NOT NULL REFERENCES procurement.receipts (id),
              order_line_id uuid          NOT NULL REFERENCES procurement.order_lines (id),
              received      numeric(19,3) NOT NULL CHECK (received >= 0),
              rejected      numeric(19,3) NOT NULL DEFAULT 0 CHECK (rejected >= 0),
              reject_reason text          CHECK (length(reject_reason) <= 300),
              invoice_id    uuid          REFERENCES procurement.invoices (id),
              CHECK (rejected <= received),
              CHECK (rejected = 0 OR reject_reason IS NOT NULL),
              UNIQUE (receipt_id, order_line_id)
            )
            """,
            "CREATE INDEX ix_procurement_receipt_lines_order_line ON procurement.receipt_lines (order_line_id)",
            "CREATE TRIGGER receipt_lines_keep BEFORE DELETE ON procurement.receipt_lines FOR EACH ROW EXECUTE FUNCTION procurement.refuse_delete()",
            """
            CREATE TABLE procurement.supplier_profiles (
              supplier_id    uuid        PRIMARY KEY REFERENCES payables.suppliers (id),
              contact_person text        CHECK (length(contact_person) <= 120),
              notes          text        CHECK (length(notes) <= 1000),
              updated_by     text        NOT NULL,
              updated_name   text        NOT NULL,
              updated_at     timestamptz NOT NULL DEFAULT now()
            )
            """,
            "CREATE TRIGGER supplier_profiles_keep BEFORE DELETE ON procurement.supplier_profiles FOR EACH ROW EXECUTE FUNCTION procurement.refuse_delete()",
            """
            CREATE TABLE procurement.files (
              id           uuid        PRIMARY KEY,
              subject_type text        NOT NULL CHECK (subject_type IN ('REQUISITION','QUOTE','ORDER','RECEIPT','INVOICE','SUPPLIER')),
              subject_id   uuid        NOT NULL,
              kind         text        NOT NULL DEFAULT 'OTHER' CHECK (kind IN ('REGISTRATION','TIN','VAT','CONTRACT','INSURANCE','OTHER')),
              file_name    text        NOT NULL CHECK (length(file_name) BETWEEN 1 AND 120),
              content_type text        NOT NULL CHECK (content_type IN ('application/pdf','image/jpeg','image/png','image/webp')),
              size_bytes   integer     NOT NULL CHECK (size_bytes BETWEEN 1 AND 5242880),
              sha256       text        NOT NULL,
              data         bytea       NOT NULL,
              expires_on   date,
              uploaded_by  text        NOT NULL,
              uploaded_name text       NOT NULL,
              uploaded_at  timestamptz NOT NULL DEFAULT now(),
              CHECK (expires_on IS NULL OR subject_type = 'SUPPLIER'),
              CHECK (kind = 'OTHER' OR subject_type = 'SUPPLIER')
            )
            """,
            "CREATE INDEX ix_procurement_files_subject ON procurement.files (subject_id, uploaded_at)",
            "CREATE TRIGGER files_keep BEFORE DELETE ON procurement.files FOR EACH ROW EXECUTE FUNCTION procurement.refuse_delete()",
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
