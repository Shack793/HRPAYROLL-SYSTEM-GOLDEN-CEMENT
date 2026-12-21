package com.pms.finance.payables.internal;

import com.pms.finance.approvals.ActionTypes;
import com.pms.finance.approvals.ApprovalHandler;
import com.pms.finance.approvals.ApprovalsApi;
import com.pms.finance.ledger.AccountPurpose;
import com.pms.finance.ledger.JournalRequest;
import com.pms.finance.ledger.LedgerApi;
import com.pms.finance.ledger.PeriodCloseCheck;
import com.pms.finance.payables.PayablesApi;
import com.pms.finance.platform.Amounts;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.FinanceProperties;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.Json;
import com.pms.finance.platform.NumberSeries;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.platform.settings.SettingKey;
import com.pms.finance.platform.settings.SettingsService;
import com.pms.finance.pricing.PricingApi;
import com.pms.finance.pricing.PricingApi.TaxLine;
import com.pms.finance.pricing.PricingApi.TaxResult;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PayablesService implements PayablesApi {

    private final JdbcClient jdbc;
    private final LedgerApi ledger;
    private final PricingApi pricing;
    private final ApprovalsApi approvals;
    private final NumberSeries numbers;
    private final AuditService audit;
    private final SettingsService settings;
    private final FinanceClock clock;
    private final FinanceProperties properties;
    private final Json json;
    private final ApplicationEventPublisher events;

    public PayablesService(JdbcClient jdbc, LedgerApi ledger, PricingApi pricing, ApprovalsApi approvals, NumberSeries numbers,
                           AuditService audit, SettingsService settings, FinanceClock clock, FinanceProperties properties,
                           Json json, ApplicationEventPublisher events) {
        this.jdbc = jdbc;
        this.ledger = ledger;
        this.pricing = pricing;
        this.approvals = approvals;
        this.numbers = numbers;
        this.audit = audit;
        this.settings = settings;
        this.clock = clock;
        this.properties = properties;
        this.json = json;
        this.events = events;
    }

    /* ================================================================ suppliers */

    public List<Map<String, Object>> suppliers(String q) {
        return jdbc.sql("""
                WITH bal AS (SELECT supplier_id, sum(total - paid_total) AS open_txn,
                                    sum(round((total - paid_total) * fx_rate, 2)) AS open_base,
                                    sum(round((total - paid_total) * fx_rate, 2)) FILTER (WHERE due_date < :today) AS overdue_base
                             FROM payables.bills WHERE status IN ('POSTED','PART_PAID') GROUP BY supplier_id)
                SELECT s.*, coalesce(bal.open_base, 0) AS balance, coalesce(bal.overdue_base, 0) AS overdue
                FROM payables.suppliers s LEFT JOIN bal ON bal.supplier_id = s.id
                WHERE (CAST(:q AS text) IS NULL OR s.name ILIKE :q OR s.code ILIKE :q OR coalesce(s.tin,'') ILIKE :q)
                ORDER BY s.name
                """).param("today", clock.today()).param("q", q == null || q.isBlank() ? null : "%" + q.trim() + "%")
                .query().listOfRows();
    }

    public Map<String, Object> supplier(UUID id) {
        return jdbc.sql("SELECT * FROM payables.suppliers WHERE id = :id").param("id", id).query().listOfRows().stream()
                .findFirst().orElseThrow(() -> NotFoundException.of("Supplier", id));
    }

    @Transactional
    public Map<String, Object> saveSupplier(UUID id, SupplierInput in) {
        if (id == null && (in.name() == null || in.name().isBlank())) {
            throw new BusinessRuleException("NAME_REQUIRED", "Enter the supplier's name.");
        }
        UUID key = id != null ? id : Ids.newId();
        Map<String, Object> before = id == null ? null : supplier(id);
        if (id == null) {
            jdbc.sql("""
                    INSERT INTO payables.suppliers (id, code, name, tin, category, currency, terms_days, wht_type, vat_registered,
                        email, phone, address, bank_name, bank_account, momo_number, default_expense_account, resident, status)
                    VALUES (:id, :code, :name, :tin, :cat, :cur, :terms, :wht, :vat, :email, :phone, :addr, :bank, :acct, :momo,
                        :exp, :res, 'ACTIVE')
                    """).param("id", key).param("code", numbers.nextPlain("SUP")).param("name", in.name().trim())
                    .param("tin", in.tin()).param("cat", in.category() == null ? "OTHER" : in.category())
                    .param("cur", in.currency() == null ? "GHS" : in.currency().toUpperCase())
                    .param("terms", in.termsDays() == null ? 30 : in.termsDays())
                    .param("wht", in.whtType() == null ? "GOODS" : in.whtType()).param("vat", Boolean.TRUE.equals(in.vatRegistered()))
                    .param("email", in.email()).param("phone", in.phone()).param("addr", in.address())
                    .param("bank", in.bankName()).param("acct", in.bankAccount()).param("momo", in.momoNumber())
                    .param("exp", in.defaultExpenseAccount()).param("res", in.resident() == null || in.resident()).update();
        } else {
            jdbc.sql("""
                    UPDATE payables.suppliers SET name = coalesce(:name, name), tin = coalesce(:tin, tin),
                      category = coalesce(:cat, category), terms_days = coalesce(:terms, terms_days), wht_type = coalesce(:wht, wht_type),
                      vat_registered = coalesce(:vat, vat_registered), email = coalesce(:email, email), phone = coalesce(:phone, phone),
                      address = coalesce(:addr, address), bank_name = coalesce(:bank, bank_name), bank_account = coalesce(:acct, bank_account),
                      momo_number = coalesce(:momo, momo_number), default_expense_account = coalesce(:exp, default_expense_account),
                      resident = coalesce(:res, resident), status = coalesce(:status, status)
                    WHERE id = :id
                    """).param("name", in.name()).param("tin", in.tin()).param("cat", in.category()).param("terms", in.termsDays())
                    .param("wht", in.whtType()).param("vat", in.vatRegistered()).param("email", in.email()).param("phone", in.phone())
                    .param("addr", in.address()).param("bank", in.bankName()).param("acct", in.bankAccount())
                    .param("momo", in.momoNumber()).param("exp", in.defaultExpenseAccount()).param("res", in.resident())
                    .param("status", in.status()).param("id", key).update();
        }
        Map<String, Object> after = supplier(key);
        audit.record(id == null ? "supplier.created" : "supplier.updated", "supplier", key, before, after);
        return after;
    }

    Optional<Map<String, Object>> supplierByRef(String ref) {
        if (ref == null || ref.isBlank()) {
            return Optional.empty();
        }
        try {
            return jdbc.sql("SELECT * FROM payables.suppliers WHERE id = :id").param("id", UUID.fromString(ref)).query().listOfRows()
                    .stream().findFirst();
        } catch (IllegalArgumentException e) {
            return jdbc.sql("SELECT * FROM payables.suppliers WHERE code = :r OR upper(coalesce(tin,'')) = upper(:r) LIMIT 1")
                    .param("r", ref.trim()).query().listOfRows().stream().findFirst();
        }
    }

    /* ================================================================ goods received */

    @Override
    @Transactional
    public UUID receiveGoods(GoodsReceived g) {
        Optional<UUID> existing = jdbc.sql("SELECT id FROM payables.goods_received WHERE grn_no = :n").param("n", g.grnNo())
                .query(UUID.class).optional();
        if (existing.isPresent()) {
            return existing.get();
        }
        Map<String, Object> s = supplierByRef(g.supplierRef()).orElseThrow(() -> new BusinessRuleException("UNKNOWN_SUPPLIER",
                "Finance has no supplier " + g.supplierRef() + "."));
        UUID supplierId = (UUID) s.get("id");
        String currency = g.currency() == null ? properties.baseCurrency() : g.currency().toUpperCase();
        LocalDate date = g.receivedOn() != null ? g.receivedOn() : clock.today();
        BigDecimal rate = ledger.fxRate(currency, date);
        BigDecimal txnTotal = Amounts.sum(g.lines(), l -> Amounts.extend(l.quantity(), l.unitCost()));
        BigDecimal baseTotal = Amounts.money(txnTotal.multiply(rate));
        String inventory = g.inventory() != null && g.inventory().matches("[0-9]{3,8}") ? g.inventory()
                : "PACKAGING".equalsIgnoreCase(g.inventory()) ? AccountPurpose.INVENTORY_PACKAGING
                : "FINISHED".equalsIgnoreCase(g.inventory()) ? AccountPurpose.INVENTORY_FINISHED : AccountPurpose.INVENTORY_RAW;
        UUID id = Ids.newId();
        // Goods received without a price (weighed in at the weighbridge) are valued by the supplier's bill: nothing to post yet.
        UUID entry = baseTotal.signum() == 0 ? null : ledger.post(JournalRequest.on(date).source("goods_received", id, g.grnNo())
                .memo("Goods received " + g.grnNo() + " · " + s.get("name"))
                .debit(inventory, baseTotal).foreign(currency, txnTotal, rate)
                .credit(AccountPurpose.GRNI, baseTotal).supplier(supplierId).foreign(currency, txnTotal, rate)
                .build()).id();
        jdbc.sql("""
                INSERT INTO payables.goods_received (id, grn_no, po_ref, supplier_id, received_on, currency, fx_rate, txn_total,
                    base_total, inventory_account, lines, posted_entry_id, received_by, ticket_no)
                VALUES (:id, :no, :po, :s, :d, :cur, :rate, :txn, :base, :inv, CAST(:lines AS jsonb), :e, :by, :ticket)
                """).param("id", id).param("no", g.grnNo()).param("po", g.poRef()).param("s", supplierId).param("d", date)
                .param("cur", currency).param("rate", rate).param("txn", txnTotal).param("base", baseTotal).param("inv", inventory)
                .param("lines", json.write(g.lines())).param("e", entry).param("by", CurrentUserProvider.current().clientId())
                .param("ticket", g.ticketNo())
                .update();
        audit.record("goods.received", "goods_received", id, null, Map.of("grnNo", g.grnNo(), "total", baseTotal.toPlainString()));
        return id;
    }

    /**
     * A weighbridge ticket was voided: its goods received note goes too. One already valued is reversed in the books.
     * One already on a bill stays voided and the bill's match says so.
     */
    @Transactional
    public void voidGoods(String grnNo, String reason) {
        Map<String, Object> g = jdbc.sql("SELECT id, posted_entry_id, voided_at FROM payables.goods_received WHERE grn_no = :n FOR UPDATE")
                .param("n", grnNo).query().listOfRows().stream().findFirst().orElse(null);
        if (g == null || g.get("voided_at") != null) {
            return;
        }
        if (g.get("posted_entry_id") != null) {
            ledger.reverse((UUID) g.get("posted_entry_id"), clock.today(), "Goods received " + grnNo + " voided");
        }
        jdbc.sql("UPDATE payables.goods_received SET voided_at = now(), void_reason = :r WHERE id = :id")
                .param("r", reason).param("id", g.get("id")).update();
        audit.record("goods.voided", "goods_received", (UUID) g.get("id"), null, Map.of("grnNo", grnNo, "reason", String.valueOf(reason)));
    }

    public List<Map<String, Object>> goodsReceived(UUID supplierId) {
        return jdbc.sql("""
                SELECT g.id, g.grn_no, g.po_ref, g.supplier_id, s.name AS supplier_name, g.received_on, g.currency, g.txn_total,
                       g.base_total, g.lines::text AS lines, g.ticket_no, g.voided_at, g.void_reason, g.posted_entry_id IS NOT NULL AS valued,
                       EXISTS (SELECT 1 FROM payables.bill_lines bl JOIN payables.bills b ON b.id = bl.bill_id
                               WHERE bl.grn_no = g.grn_no AND b.status NOT IN ('REJECTED','VOID')) AS billed
                FROM payables.goods_received g JOIN payables.suppliers s ON s.id = g.supplier_id
                WHERE (CAST(:s AS uuid) IS NULL OR g.supplier_id = :s) ORDER BY g.created_at DESC, g.id DESC LIMIT 200
                """).param("s", supplierId).query().listOfRows();
    }

    /* ================================================================ bills */

    @Transactional
    public UUID createBill(BillInput in) {
        Map<String, Object> s = supplier(in.supplierId());
        if (in.supplierInvoiceNo() == null || in.supplierInvoiceNo().isBlank()) {
            throw new BusinessRuleException("INVOICE_NO_REQUIRED", "Enter the supplier's invoice number.");
        }
        if (jdbc.sql("SELECT count(*) FROM payables.bills WHERE supplier_id = :s AND supplier_invoice_no = :n AND status <> 'REJECTED'")
                .param("s", in.supplierId()).param("n", in.supplierInvoiceNo().trim()).query(Long.class).single() > 0) {
            throw new BusinessRuleException("DUPLICATE_BILL", "Supplier invoice " + in.supplierInvoiceNo() + " is already recorded.");
        }
        if (in.lines() == null || in.lines().isEmpty()) {
            throw new BusinessRuleException("LINES_REQUIRED", "Add at least one line.");
        }
        String currency = in.currency() != null ? in.currency().toUpperCase() : (String) s.get("currency");
        LocalDate billDate = in.billDate() != null ? in.billDate() : clock.today();
        BigDecimal rate = in.fxRate() != null ? in.fxRate() : ledger.fxRate(currency, billDate);
        UUID id = Ids.newId();
        List<Map<String, Object>> lineRows = new ArrayList<>();
        Map<String, Map<String, Object>> taxes = new LinkedHashMap<>();
        BigDecimal subtotal = Amounts.ZERO;
        BigDecimal taxTotal = Amounts.ZERO;
        int n = 1;
        for (BillLine l : in.lines()) {
            BigDecimal qty = l.quantity() == null ? BigDecimal.ONE : l.quantity();
            BigDecimal net = Amounts.extend(qty, l.unitPrice());
            String account = l.grnNo() != null && !l.grnNo().isBlank() ? grnAccount(l.grnNo().trim())
                    : l.accountCode() != null ? l.accountCode()
                    : s.get("default_expense_account") != null ? (String) s.get("default_expense_account") : AccountPurpose.GENERAL_EXPENSE;
            String taxCode = l.taxCode() != null ? l.taxCode() : Boolean.TRUE.equals(s.get("vat_registered")) ? "STD" : "EXEMPT";
            TaxResult tax = pricing.tax(taxCode, net);
            for (TaxLine t : tax.lines()) {
                if (t.inputAccount() == null) {
                    continue;
                }
                Map<String, Object> agg = taxes.computeIfAbsent(t.component(), k -> new LinkedHashMap<>(Map.of(
                        "component", t.component(), "rate", t.rate(), "amount", Amounts.ZERO, "input", t.inputAccount())));
                agg.put("amount", ((BigDecimal) agg.get("amount")).add(t.amount()));
            }
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("line_no", n++);
            row.put("description", l.description());
            row.put("account", account);
            row.put("grn_no", l.grnNo());
            row.put("sku", l.sku());
            row.put("qty", Amounts.quantity(qty));
            row.put("price", Amounts.unitPrice(l.unitPrice()));
            row.put("net", net);
            row.put("tax_code", taxCode);
            row.put("tax", tax.totalTax());
            lineRows.add(row);
            subtotal = subtotal.add(net);
            taxTotal = taxTotal.add(tax.totalTax());
        }
        BigDecimal whtRate = "EXEMPT".equals(s.get("wht_type")) ? BigDecimal.ZERO
                : Boolean.TRUE.equals(s.get("resident")) ? whtRate((String) s.get("wht_type")) : new BigDecimal("20.00");
        BigDecimal wht = Amounts.percentOf(subtotal, whtRate);
        Match match = match(lineRows, in.poRef());
        CurrentUser u = CurrentUserProvider.current();
        String no = numbers.next("SB", billDate.getYear());
        jdbc.sql("""
                INSERT INTO payables.bills (id, bill_no, supplier_invoice_no, supplier_id, bill_date, due_date, currency, fx_rate,
                    subtotal, tax_total, total, wht_rate, wht_amount, status, match_status, match_notes, po_ref, notes, created_by, created_name)
                VALUES (:id, :no, :sin, :s, :bd, :due, :cur, :rate, :sub, :tax, :total, :whtRate, :wht, 'DRAFT', :ms, :mn, :po, :notes, :by, :name)
                """).param("id", id).param("no", no).param("sin", in.supplierInvoiceNo().trim()).param("s", in.supplierId())
                .param("bd", billDate).param("due", in.dueDate() != null ? in.dueDate() : billDate.plusDays(((Number) s.get("terms_days")).longValue()))
                .param("cur", currency).param("rate", rate).param("sub", subtotal).param("tax", taxTotal)
                .param("total", subtotal.add(taxTotal)).param("whtRate", whtRate).param("wht", wht).param("ms", match.status())
                .param("mn", match.notes()).param("po", in.poRef()).param("notes", in.notes()).param("by", u.id()).param("name", u.label())
                .update();
        for (Map<String, Object> r : lineRows) {
            jdbc.sql("""
                    INSERT INTO payables.bill_lines (id, bill_id, line_no, description, account_code, grn_no, sku, quantity, unit_price,
                        net_amount, tax_code, tax_amount)
                    VALUES (:id, :b, :n, :d, :a, :g, :sku, :q, :p, :net, :tc, :tax)
                    """).param("id", Ids.newId()).param("b", id).param("n", r.get("line_no")).param("d", r.get("description"))
                    .param("a", r.get("account")).param("g", r.get("grn_no")).param("sku", r.get("sku")).param("q", r.get("qty"))
                    .param("p", r.get("price")).param("net", r.get("net")).param("tc", r.get("tax_code")).param("tax", r.get("tax"))
                    .update();
        }
        for (Map<String, Object> t : taxes.values()) {
            jdbc.sql("INSERT INTO payables.bill_taxes (bill_id, component, rate, amount, input_account) VALUES (:b, :c, :r, :a, :i)")
                    .param("b", id).param("c", t.get("component")).param("r", t.get("rate")).param("a", t.get("amount"))
                    .param("i", t.get("input")).update();
        }
        audit.record("bill.created", "bill", id, null, Map.of("billNo", no, "supplierInvoiceNo", in.supplierInvoiceNo(),
                "total", subtotal.add(taxTotal).toPlainString(), "currency", currency, "match", match.status()));
        return id;
    }

    BigDecimal whtRate(String type) {
        return switch (type == null ? "GOODS" : type) {
            case "SERVICES" -> settings.decimal(SettingKey.TAX_WHT_SERVICES_RATE);
            case "WORKS" -> settings.decimal(SettingKey.TAX_WHT_WORKS_RATE);
            case "EXEMPT" -> BigDecimal.ZERO;
            default -> settings.decimal(SettingKey.TAX_WHT_GOODS_RATE);
        };
    }

    record Match(String status, String notes) {
    }

    /**
     * Where a bill line citing a goods received note goes: a note valued when received was put on goods received not
     * invoiced, which the bill clears; one weighed in without a price goes straight into stock at the bill's price.
     */
    private String grnAccount(String grnNo) {
        return jdbc.sql("SELECT inventory_account FROM payables.goods_received WHERE grn_no = :g AND posted_entry_id IS NULL")
                .param("g", grnNo).query(String.class).optional().orElse(AccountPurpose.GRNI);
    }

    /** Three-way match: each line that cites a goods-received note must agree with it on quantity and price (1% tolerance). */
    Match match(List<Map<String, Object>> lines, String poRef) {
        List<String> notes = new ArrayList<>();
        boolean any = false;
        for (Map<String, Object> l : lines) {
            String grn = (String) l.get("grn_no");
            if (grn == null || grn.isBlank()) {
                continue;
            }
            any = true;
            Optional<String> grnLines = jdbc.sql("SELECT lines::text FROM payables.goods_received WHERE grn_no = :g")
                    .param("g", grn).query(String.class).optional();
            if (grnLines.isEmpty()) {
                notes.add(grn + ": goods received note not found");
                continue;
            }
            if (jdbc.sql("SELECT voided_at IS NOT NULL FROM payables.goods_received WHERE grn_no = :g").param("g", grn).query(Boolean.class).single()) {
                notes.add(grn + ": the weighbridge ticket was voided");
                continue;
            }
            String sku = (String) l.get("sku");
            Map<String, Object> received = json.readList(grnLines.get()).stream()
                    .filter(r -> sku == null || sku.equals(r.get("sku"))).findFirst().orElse(null);
            if (received == null) {
                notes.add(grn + ": " + sku + " was not on the goods received note");
                continue;
            }
            BigDecimal qty = new BigDecimal(String.valueOf(received.get("quantity")));
            BigDecimal cost = new BigDecimal(String.valueOf(received.get("unitCost")));
            BigDecimal billQty = (BigDecimal) l.get("qty");
            BigDecimal billPrice = (BigDecimal) l.get("price");
            if (billQty.compareTo(qty) > 0) {
                notes.add(grn + ": billed " + Amounts.quantityText(billQty) + " but received "
                        + Amounts.quantityText(qty));
            }
            if (cost.signum() > 0 && billPrice.subtract(cost).abs().divide(cost, 6, RoundingMode.HALF_UP).compareTo(new BigDecimal("0.01")) > 0) {
                notes.add(grn + ": price " + billPrice.toPlainString() + " differs from the received cost " + cost.toPlainString());
            }
        }
        if (!any) {
            return new Match(poRef != null ? "NO_GRN" : "NOT_REQUIRED", null);
        }
        return notes.isEmpty() ? new Match("MATCHED", null) : new Match("VARIANCE", String.join("; ", notes));
    }

    @Transactional
    public ApprovalsApi.Ticket submitBill(UUID id) {
        Map<String, Object> b = lockBill(id);
        if (!"DRAFT".equals(b.get("status"))) {
            throw new BusinessRuleException("NOT_DRAFT", "Only a draft bill can be submitted.");
        }
        BigDecimal base = Amounts.money(((BigDecimal) b.get("total")).multiply((BigDecimal) b.get("fx_rate")));
        jdbc.sql("UPDATE payables.bills SET status = 'PENDING_APPROVAL' WHERE id = :id").param("id", id).update();
        ApprovalsApi.Ticket t = approvals.submit(ApprovalsApi.Submission.of(ActionTypes.SUPPLIER_BILL, "bill", id,
                b.get("bill_no") + " · " + b.get("supplier_invoice_no"), base,
                "Supplier bill " + b.get("supplier_invoice_no") + " from " + b.get("supplier_name") + " (" + b.get("currency") + " "
                        + b.get("total") + ")" + ("VARIANCE".equals(b.get("match_status")) ? ". Match variance: " + b.get("match_notes") : ""),
                Map.of("billNo", String.valueOf(b.get("bill_no")))));
        jdbc.sql("UPDATE payables.bills SET approval_request_id = :r WHERE id = :id").param("r", t.id()).param("id", id).update();
        return t;
    }

    /** On approval: Dr expense / inventory / GRNI and input taxes, Cr trade payables (all in cedis at the bill's rate). */
    void postBill(ApprovalHandler.Decision d) {
        UUID id = d.subjectId();
        Map<String, Object> b = lockBill(id);
        if (!"PENDING_APPROVAL".equals(b.get("status"))) {
            throw new BusinessRuleException("NOT_PENDING", "This bill is not waiting for approval.");
        }
        postToLedger(id, b, d.decidedBy().label());
    }

    private void postToLedger(UUID id, Map<String, Object> b, String approvedName) {
        BigDecimal rate = (BigDecimal) b.get("fx_rate");
        String currency = (String) b.get("currency");
        UUID supplierId = (UUID) b.get("supplier_id");
        LocalDate date = ((java.sql.Date) b.get("bill_date")).toLocalDate();
        if ("CLOSED".equals(ledger.periodStatus(date))) {
            date = clock.today();
        }
        JournalRequest.Builder j = JournalRequest.on(date).source("bill", id, (String) b.get("bill_no"))
                .memo("Supplier bill " + b.get("bill_no") + " · " + b.get("supplier_name") + " " + b.get("supplier_invoice_no"));
        BigDecimal debits = Amounts.ZERO;
        for (Map<String, Object> r : jdbc.sql("""
                SELECT account_code, sum(net_amount) AS net FROM payables.bill_lines WHERE bill_id = :b GROUP BY account_code
                """).param("b", id).query().listOfRows()) {
            BigDecimal net = (BigDecimal) r.get("net");
            BigDecimal base = Amounts.money(net.multiply(rate));
            j.debit((String) r.get("account_code"), base).supplier(supplierId).foreign(currency, net, rate);
            debits = debits.add(base);
        }
        for (Map<String, Object> t : jdbc.sql("SELECT input_account, amount FROM payables.bill_taxes WHERE bill_id = :b")
                .param("b", id).query().listOfRows()) {
            BigDecimal base = Amounts.money(((BigDecimal) t.get("amount")).multiply(rate));
            j.debit((String) t.get("input_account"), base);
            debits = debits.add(base);
        }
        j.credit(AccountPurpose.PAYABLES, debits).supplier(supplierId).foreign(currency, (BigDecimal) b.get("total"), rate);
        LedgerApi.PostedEntry e = ledger.post(j.build());
        jdbc.sql("UPDATE payables.bills SET status = 'POSTED', posted_entry_id = :e, approved_name = :n, approved_at = now() WHERE id = :id")
                .param("e", e.id()).param("n", approvedName).param("id", id).update();
        audit.record("bill.posted", "bill", id, Map.of("status", b.get("status")), Map.of("status", "POSTED", "entryNo", e.entryNo()));
    }

    void rejectBill(ApprovalHandler.Decision d) {
        jdbc.sql("UPDATE payables.bills SET status = 'REJECTED' WHERE id = :id AND status = 'PENDING_APPROVAL'")
                .param("id", d.subjectId()).update();
    }

    private Map<String, Object> lockBill(UUID id) {
        jdbc.sql("SELECT id FROM payables.bills WHERE id = :id FOR UPDATE").param("id", id).query(UUID.class).optional()
                .orElseThrow(() -> NotFoundException.of("Bill", id));
        return jdbc.sql("""
                SELECT b.*, s.name AS supplier_name FROM payables.bills b JOIN payables.suppliers s ON s.id = b.supplier_id WHERE b.id = :id
                """).param("id", id).query().singleRow();
    }

    /* ================================================================ payment runs */

    @Transactional
    public UUID createRun(RunInput in) {
        LocalDate runDate = in.runDate() != null ? in.runDate() : clock.today();
        List<Map<String, Object>> bills = in.billIds() != null && !in.billIds().isEmpty()
                ? jdbc.sql("SELECT * FROM payables.bills WHERE id IN (:ids) AND status IN ('POSTED','PART_PAID') FOR UPDATE")
                .param("ids", in.billIds()).query().listOfRows()
                : jdbc.sql("SELECT * FROM payables.bills WHERE status IN ('POSTED','PART_PAID') AND due_date <= :d FOR UPDATE")
                .param("d", in.dueBy() != null ? in.dueBy() : runDate).query().listOfRows();
        bills.removeIf(b -> jdbc.sql("""
                SELECT count(*) FROM payables.payment_run_items i JOIN payables.payment_runs r ON r.id = i.run_id
                WHERE i.bill_id = :b AND i.status = 'PENDING' AND r.status NOT IN ('REJECTED','COMPLETED')
                """).param("b", b.get("id")).query(Long.class).single() > 0);
        if (bills.isEmpty()) {
            throw new BusinessRuleException("NOTHING_DUE", "No approved bills are due for payment.");
        }
        UUID id = Ids.newId();
        String no = numbers.next("PR", runDate.getYear());
        CurrentUser u = CurrentUserProvider.current();
        jdbc.sql("""
                INSERT INTO payables.payment_runs (id, run_no, run_date, status, created_by, created_name)
                VALUES (:id, :no, :d, 'DRAFT', :by, :name)
                """).param("id", id).param("no", no).param("d", runDate).param("by", u.id()).param("name", u.label()).update();
        BigDecimal gross = Amounts.ZERO;
        BigDecimal wht = Amounts.ZERO;
        for (Map<String, Object> b : bills) {
            BigDecimal remaining = ((BigDecimal) b.get("total")).subtract((BigDecimal) b.get("paid_total"));
            BigDecimal whtDue = ((BigDecimal) b.get("wht_amount")).subtract((BigDecimal) b.get("wht_withheld"));
            BigDecimal base = Amounts.money(remaining.multiply((BigDecimal) b.get("fx_rate")));
            jdbc.sql("""
                    INSERT INTO payables.payment_run_items (id, run_id, bill_id, supplier_id, currency, amount, wht_amount, net_amount, status)
                    VALUES (:id, :r, :b, :s, :cur, :amt, :wht, :net, 'PENDING')
                    """).param("id", Ids.newId()).param("r", id).param("b", b.get("id")).param("s", b.get("supplier_id"))
                    .param("cur", b.get("currency")).param("amt", remaining).param("wht", whtDue).param("net", remaining.subtract(whtDue))
                    .update();
            gross = gross.add(base);
            wht = wht.add(Amounts.money(whtDue.multiply((BigDecimal) b.get("fx_rate"))));
        }
        jdbc.sql("UPDATE payables.payment_runs SET total = :g, wht_total = :w, net_total = :n WHERE id = :id")
                .param("g", gross).param("w", wht).param("n", gross.subtract(wht)).param("id", id).update();
        audit.record("payment_run.created", "payment_run", id, null, Map.of("runNo", no, "bills", bills.size(), "net", gross.subtract(wht).toPlainString()));
        return id;
    }

    @Transactional
    public ApprovalsApi.Ticket submitRun(UUID id) {
        Map<String, Object> r = jdbc.sql("SELECT * FROM payables.payment_runs WHERE id = :id FOR UPDATE").param("id", id)
                .query().listOfRows().stream().findFirst().orElseThrow(() -> NotFoundException.of("Payment run", id));
        if (!"DRAFT".equals(r.get("status"))) {
            throw new BusinessRuleException("NOT_DRAFT", "Only a draft payment run can be submitted.");
        }
        jdbc.sql("UPDATE payables.payment_runs SET status = 'PENDING_APPROVAL' WHERE id = :id").param("id", id).update();
        ApprovalsApi.Ticket t = approvals.submit(ApprovalsApi.Submission.of(ActionTypes.PAYMENT_RUN, "payment_run", id,
                (String) r.get("run_no"), (BigDecimal) r.get("net_total"),
                "Pay suppliers: run " + r.get("run_no") + ", GHS " + r.get("net_total") + " net of GHS " + r.get("wht_total") + " withholding tax",
                Map.of("runNo", String.valueOf(r.get("run_no")))));
        jdbc.sql("UPDATE payables.payment_runs SET approval_request_id = :a WHERE id = :id").param("a", t.id()).param("id", id).update();
        return t;
    }

    void approveRun(ApprovalHandler.Decision d) {
        UUID id = d.subjectId();
        jdbc.sql("UPDATE payables.payment_runs SET status = 'APPROVED', approved_name = :n, approved_at = now() WHERE id = :id AND status = 'PENDING_APPROVAL'")
                .param("n", d.decidedBy().label()).param("id", id).update();
        String runNo = jdbc.sql("SELECT run_no FROM payables.payment_runs WHERE id = :id").param("id", id).query(String.class).single();
        for (Map<String, Object> i : jdbc.sql("""
                SELECT i.id, i.supplier_id, s.name, s.bank_name, s.bank_account, s.momo_number, b.bill_no, b.supplier_invoice_no,
                       i.currency, i.net_amount
                FROM payables.payment_run_items i JOIN payables.suppliers s ON s.id = i.supplier_id JOIN payables.bills b ON b.id = i.bill_id
                WHERE i.run_id = :r
                """).param("r", id).query().listOfRows()) {
            events.publishEvent(new PayoutRequested(Ids.newId(), (UUID) i.get("id"), runNo, (UUID) i.get("supplier_id"),
                    (String) i.get("name"), (String) i.get("bill_no"), (String) i.get("supplier_invoice_no"), (String) i.get("currency"),
                    (BigDecimal) i.get("net_amount"), (String) i.get("bank_name"), (String) i.get("bank_account"),
                    (String) i.get("momo_number"), clock.now()));
        }
        audit.record("payment_run.approved", "payment_run", id, Map.of("status", "PENDING_APPROVAL"), Map.of("status", "APPROVED"));
    }

    void rejectRun(ApprovalHandler.Decision d) {
        jdbc.sql("UPDATE payables.payment_runs SET status = 'REJECTED' WHERE id = :id AND status = 'PENDING_APPROVAL'")
                .param("id", d.subjectId()).update();
    }

    /**
     * A payment made: Dr trade payables (at the bill's rate), Cr bank (net, at today's rate), Cr WHT payable,
     * and the exchange difference to FX gains or losses.
     */
    @Override
    @Transactional
    public void confirmPayout(UUID itemId, String payoutRef, OffsetDateTime paidAt) {
        Map<String, Object> i = jdbc.sql("""
                SELECT i.*, b.fx_rate AS bill_rate, b.bill_no, b.total AS bill_total, b.paid_total, b.wht_withheld, r.status AS run_status,
                       r.run_no, s.name AS supplier_name
                FROM payables.payment_run_items i JOIN payables.bills b ON b.id = i.bill_id
                JOIN payables.payment_runs r ON r.id = i.run_id JOIN payables.suppliers s ON s.id = i.supplier_id
                WHERE i.id = :id FOR UPDATE OF i
                """).param("id", itemId).query().listOfRows().stream().findFirst()
                .orElseThrow(() -> NotFoundException.of("Payment run item", itemId));
        if ("PAID".equals(i.get("status"))) {
            return;
        }
        if (!List.of("APPROVED", "PROCESSING").contains(i.get("run_status"))) {
            throw new BusinessRuleException("RUN_NOT_APPROVED", "The payment run has not been approved.");
        }
        LocalDate date = paidAt != null ? paidAt.atZoneSameInstant(clock.zone()).toLocalDate() : clock.today();
        String currency = (String) i.get("currency");
        BigDecimal payRate = ledger.fxRate(currency, date);
        BigDecimal billRate = (BigDecimal) i.get("bill_rate");
        BigDecimal amount = (BigDecimal) i.get("amount");
        BigDecimal wht = (BigDecimal) i.get("wht_amount");
        BigDecimal net = (BigDecimal) i.get("net_amount");
        BigDecimal apBase = Amounts.money(amount.multiply(billRate));
        BigDecimal bankBase = Amounts.money(net.multiply(payRate));
        BigDecimal whtBase = Amounts.money(wht.multiply(payRate));
        BigDecimal diff = apBase.subtract(bankBase).subtract(whtBase);
        UUID supplierId = (UUID) i.get("supplier_id");
        JournalRequest.Builder j = JournalRequest.on(date).source("supplier_payment", itemId, (String) i.get("bill_no"))
                .memo("Payment " + i.get("run_no") + " · " + i.get("supplier_name") + " · " + i.get("bill_no") + (payoutRef != null ? " · " + payoutRef : ""))
                .debit(AccountPurpose.PAYABLES, apBase).supplier(supplierId).foreign(currency, amount, billRate)
                .credit(properties.baseCurrency().equals(currency) ? AccountPurpose.BANK : AccountPurpose.BANK_USD, bankBase).foreign(currency, net, payRate)
                .credit(AccountPurpose.WHT_PAYABLE, whtBase).supplier(supplierId);
        if (diff.signum() > 0) {
            j.credit(AccountPurpose.FX_GAIN, diff);
        } else if (diff.signum() < 0) {
            j.debit(AccountPurpose.FX_LOSS, diff.negate());
        }
        LedgerApi.PostedEntry e = ledger.post(j.build());
        jdbc.sql("UPDATE payables.payment_run_items SET status = 'PAID', payout_ref = :ref, paid_at = :at, paid_entry_id = :e WHERE id = :id")
                .param("ref", payoutRef).param("at", paidAt != null ? paidAt : clock.now()).param("e", e.id()).param("id", itemId).update();
        BigDecimal newPaid = ((BigDecimal) i.get("paid_total")).add(amount);
        jdbc.sql("""
                UPDATE payables.bills SET paid_total = :p, wht_withheld = wht_withheld + :w,
                  status = CASE WHEN :p >= total THEN 'PAID' ELSE 'PART_PAID' END WHERE id = :b
                """).param("p", newPaid).param("w", wht).param("b", i.get("bill_id")).update();
        jdbc.sql("""
                UPDATE payables.payment_runs r SET status = CASE WHEN NOT EXISTS (SELECT 1 FROM payables.payment_run_items x
                    WHERE x.run_id = r.id AND x.status <> 'PAID') THEN 'COMPLETED' ELSE 'PROCESSING' END WHERE r.id = :r
                """).param("r", i.get("run_id")).update();
        audit.record("supplier.paid", "bill", i.get("bill_id"), null, Map.of("runNo", String.valueOf(i.get("run_no")),
                "net", net.toPlainString(), "wht", wht.toPlainString(), "entryNo", e.entryNo()));
    }

    /* ================================================================ revaluation */

    /** Restates open foreign-currency bills at the rate on {@code asAt}; the adjustment reverses the next day. */
    @Transactional
    public Map<String, Object> revalue(LocalDate asAt) {
        List<Map<String, Object>> bills = jdbc.sql("""
                SELECT id, bill_no, supplier_id, currency, fx_rate, total - paid_total AS open FROM payables.bills
                WHERE status IN ('POSTED','PART_PAID') AND currency <> :base AND total - paid_total > 0
                """).param("base", properties.baseCurrency()).query().listOfRows();
        BigDecimal net = Amounts.ZERO;
        JournalRequest.Builder j = JournalRequest.on(asAt).source("fx_revaluation", null, "REVAL-" + asAt).memo("Revaluation of foreign-currency payables at " + asAt);
        int count = 0;
        for (Map<String, Object> b : bills) {
            BigDecimal open = (BigDecimal) b.get("open");
            BigDecimal carried = Amounts.money(open.multiply((BigDecimal) b.get("fx_rate")));
            BigDecimal current = Amounts.money(open.multiply(ledger.fxRate((String) b.get("currency"), asAt)));
            BigDecimal diff = current.subtract(carried);
            if (diff.signum() == 0) {
                continue;
            }
            j.signed(AccountPurpose.PAYABLES, diff.negate()).supplier((UUID) b.get("supplier_id")).lineMemo((String) b.get("bill_no"));
            net = net.add(diff);
            count++;
        }
        if (count == 0) {
            return Map.of("bills", 0, "adjustment", Amounts.ZERO);
        }
        if (net.signum() > 0) {
            j.debit(AccountPurpose.FX_LOSS, net);
        } else {
            j.credit(AccountPurpose.FX_GAIN, net.negate());
        }
        LedgerApi.PostedEntry e = ledger.post(j.build());
        LedgerApi.PostedEntry rev = ledger.reverse(e.id(), asAt.plusDays(1), "Reversal of revaluation at " + asAt);
        audit.record("payables.revalued", "fx_revaluation", e.id(), null, Map.of("asAt", asAt.toString(), "bills", count,
                "adjustment", net.toPlainString(), "entryNo", e.entryNo(), "reversalNo", rev.entryNo()));
        return Map.of("bills", count, "adjustment", net, "entryNo", e.entryNo(), "reversalNo", rev.entryNo());
    }

    /* ================================================================ reads */

    public List<Map<String, Object>> bills(String status, UUID supplierId, Boolean due) {
        return jdbc.sql("""
                SELECT b.id, b.bill_no, b.supplier_invoice_no, b.supplier_id, s.name AS supplier_name, b.bill_date, b.due_date,
                       b.currency, b.fx_rate, b.subtotal, b.tax_total, b.total, b.wht_amount, b.paid_total, b.total - b.paid_total AS balance,
                       round(b.total * b.fx_rate, 2) AS base_total, b.status, b.match_status, b.match_notes, b.po_ref,
                       b.approval_request_id, b.created_name, b.created_at,
                       CASE WHEN b.status IN ('POSTED','PART_PAID') AND b.due_date < :today THEN :today - b.due_date ELSE 0 END AS days_overdue
                FROM payables.bills b JOIN payables.suppliers s ON s.id = b.supplier_id
                WHERE (CAST(:st AS text) IS NULL OR b.status = :st) AND (CAST(:s AS uuid) IS NULL OR b.supplier_id = :s)
                  AND (NOT :due OR (b.status IN ('POSTED','PART_PAID') AND b.due_date <= :today + 7))
                ORDER BY b.created_at DESC, b.id DESC LIMIT 300
                """).param("today", clock.today()).param("st", status).param("s", supplierId)
                .param("due", Boolean.TRUE.equals(due)).query().listOfRows();
    }

    public Map<String, Object> bill(UUID id) {
        Map<String, Object> out = new LinkedHashMap<>(lockFree(id));
        out.put("lines", jdbc.sql("SELECT * FROM payables.bill_lines WHERE bill_id = :id ORDER BY line_no").param("id", id).query().listOfRows());
        out.put("taxes", jdbc.sql("SELECT * FROM payables.bill_taxes WHERE bill_id = :id").param("id", id).query().listOfRows());
        out.put("payments", jdbc.sql("""
                SELECT i.id, r.run_no, i.amount, i.wht_amount, i.net_amount, i.status, i.payout_ref, i.paid_at
                FROM payables.payment_run_items i JOIN payables.payment_runs r ON r.id = i.run_id WHERE i.bill_id = :id ORDER BY r.created_at DESC, r.id DESC
                """).param("id", id).query().listOfRows());
        return out;
    }

    private Map<String, Object> lockFree(UUID id) {
        return jdbc.sql("SELECT b.*, s.name AS supplier_name FROM payables.bills b JOIN payables.suppliers s ON s.id = b.supplier_id WHERE b.id = :id")
                .param("id", id).query().listOfRows().stream().findFirst().orElseThrow(() -> NotFoundException.of("Bill", id));
    }

    public List<Map<String, Object>> runs() {
        return jdbc.sql("""
                SELECT r.*, (SELECT count(*) FROM payables.payment_run_items i WHERE i.run_id = r.id) AS items,
                       (SELECT count(*) FROM payables.payment_run_items i WHERE i.run_id = r.id AND i.status = 'PAID') AS paid_items
                FROM payables.payment_runs r ORDER BY r.created_at DESC, r.id DESC LIMIT 100
                """).query().listOfRows();
    }

    public Map<String, Object> run(UUID id) {
        Map<String, Object> r = jdbc.sql("SELECT * FROM payables.payment_runs WHERE id = :id").param("id", id).query().listOfRows()
                .stream().findFirst().orElseThrow(() -> NotFoundException.of("Payment run", id));
        Map<String, Object> out = new LinkedHashMap<>(r);
        out.put("items", jdbc.sql("""
                SELECT i.*, s.name AS supplier_name, b.bill_no, b.supplier_invoice_no, b.due_date
                FROM payables.payment_run_items i JOIN payables.suppliers s ON s.id = i.supplier_id JOIN payables.bills b ON b.id = i.bill_id
                WHERE i.run_id = :id ORDER BY s.name
                """).param("id", id).query().listOfRows());
        return out;
    }

    /* ================================================================ types and handlers */

    @Override
    @Transactional
    public UUID addOperationsSupplier(SupplierProfile p) {
        if (!SUPPLIER_CATEGORIES.contains(p.category())) {
            throw new BusinessRuleException("BAD_CATEGORY", "Choose the supplier's category.");
        }
        Map<String, Object> created = saveSupplier(null, new SupplierInput(p.name(), p.tin(), p.category(), null, null, null, null, p.email(), p.phone(),
                p.address(), null, null, null, null, null, null));
        return (UUID) created.get("id");
    }

    @Override
    @Transactional
    public void updateSupplierProfile(UUID supplierId, SupplierProfile p) {
        if (!SUPPLIER_CATEGORIES.contains(String.valueOf(supplier(supplierId).get("category"))) || !SUPPLIER_CATEGORIES.contains(p.category())) {
            throw new BusinessRuleException("BAD_CATEGORY", "Choose the supplier's category.");
        }
        saveSupplier(supplierId, new SupplierInput(p.name(), p.tin(), p.category(), null, null, null, null, p.email(), p.phone(), p.address(), null, null,
                null, null, null, null));
    }

    @Override
    @Transactional
    public void setSupplierStatus(UUID supplierId, String status) {
        supplier(supplierId);
        saveSupplier(supplierId, new SupplierInput(null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, status));
    }

    @Override
    @Transactional
    public PurchaseBill billPurchase(PurchaseInvoice in) {
        UUID id = createBill(new BillInput(in.supplierId(), in.supplierInvoiceNo(), in.invoiceDate(), in.dueDate(), in.currency(), in.fxRate(),
                in.poRef(), in.matchNote(), in.lines().stream().map(l -> new BillLine(l.description(), l.accountCode(), l.grnNo(), null,
                        l.quantity(), l.unitPrice(), null)).toList()));
        jdbc.sql("UPDATE payables.bills SET match_status = 'MATCHED', match_notes = :n WHERE id = :id AND match_status IN ('NO_GRN', 'NOT_REQUIRED')")
                .param("n", in.matchNote()).param("id", id).update();
        Map<String, Object> draft = lockBill(id);
        if (!"DRAFT".equals(draft.get("status"))) {
            throw new BusinessRuleException("NOT_DRAFT", "Only a draft bill can be posted.");
        }
        postToLedger(id, draft, CurrentUserProvider.current().label());
        Map<String, Object> b = jdbc.sql("SELECT bill_no, status, match_status, total FROM payables.bills WHERE id = :id").param("id", id).query()
                .singleRow();
        return new PurchaseBill(id, (String) b.get("bill_no"), (String) b.get("status"), (String) b.get("match_status"), (BigDecimal) b.get("total"));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<BillState> billState(UUID billId) {
        return jdbc.sql("SELECT id, bill_no, status, currency, total, paid_total, due_date FROM payables.bills WHERE id = :id").param("id", billId)
                .query((rs, i) -> new BillState(rs.getObject("id", UUID.class), rs.getString("bill_no"), rs.getString("status"),
                        rs.getString("currency"), rs.getBigDecimal("total"), rs.getBigDecimal("paid_total"), rs.getObject("due_date", LocalDate.class)))
                .optional();
    }

    public record SupplierInput(String name, String tin, String category, String currency, Integer termsDays, String whtType,
                                Boolean vatRegistered, String email, String phone, String address, String bankName,
                                String bankAccount, String momoNumber, String defaultExpenseAccount, Boolean resident,
                                String status) {
    }

    public record BillLine(String description, String accountCode, String grnNo, String sku, BigDecimal quantity,
                           BigDecimal unitPrice, String taxCode) {
    }

    public record BillInput(UUID supplierId, String supplierInvoiceNo, LocalDate billDate, LocalDate dueDate, String currency,
                            BigDecimal fxRate, String poRef, String notes, List<BillLine> lines) {
    }

    public record RunInput(LocalDate runDate, LocalDate dueBy, List<UUID> billIds) {
    }

    @Component
    static class BillApproval implements ApprovalHandler {
        private final PayablesService s;

        BillApproval(PayablesService s) {
            this.s = s;
        }

        @Override
        public String actionType() {
            return ActionTypes.SUPPLIER_BILL;
        }

        @Override
        public void approved(Decision d) {
            s.postBill(d);
        }

        @Override
        public void rejected(Decision d) {
            s.rejectBill(d);
        }
    }

    @Component
    static class RunApproval implements ApprovalHandler {
        private final PayablesService s;

        RunApproval(PayablesService s) {
            this.s = s;
        }

        @Override
        public String actionType() {
            return ActionTypes.PAYMENT_RUN;
        }

        @Override
        public void approved(Decision d) {
            s.approveRun(d);
        }

        @Override
        public void rejected(Decision d) {
            s.rejectRun(d);
        }
    }

    @Component
    static class PayablesCloseCheck implements PeriodCloseCheck {
        private final JdbcClient jdbc;

        PayablesCloseCheck(JdbcClient jdbc) {
            this.jdbc = jdbc;
        }

        @Override
        public List<Issue> check(String period, LocalDate from, LocalDate to) {
            long n = jdbc.sql("SELECT count(*) FROM payables.bills WHERE status IN ('DRAFT','PENDING_APPROVAL') AND bill_date BETWEEN :f AND :t")
                    .param("f", from).param("t", to).query(Long.class).single();
            return n == 0 ? List.of() : List.of(new Issue("Payables", "UNPOSTED_BILLS",
                    n + " supplier bill(s) dated in the month are not approved yet", n, true, "/finance/payables/bills"));
        }
    }
}
