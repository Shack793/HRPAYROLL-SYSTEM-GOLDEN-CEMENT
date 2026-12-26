package com.pms.finance.billing.internal;

import com.pms.finance.billing.BillableEvent;
import com.pms.finance.billing.BillingApi;
import com.pms.finance.billing.BillingEvents;
import com.pms.finance.customers.CustomersApi;
import com.pms.finance.customers.CustomersApi.CustomerView;
import com.pms.finance.ledger.AccountPurpose;
import com.pms.finance.ledger.JournalRequest;
import com.pms.finance.ledger.LedgerApi;
import com.pms.finance.platform.Amounts;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.FinanceProperties;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.NumberSeries;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.platform.settings.SettingKey;
import com.pms.finance.platform.settings.SettingsService;
import com.pms.finance.pricing.PricingApi;
import com.pms.finance.pricing.PricingApi.Quote;
import com.pms.finance.pricing.PricingApi.TaxLine;
import com.pms.finance.pricing.PricingApi.TaxResult;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Invoice lifecycle: drafts, issuing (number, lock, post), discarding, settlement, voiding, debit
 * notes and pro-formas. The posting on issue is
 * <pre>
 *   Dr Trade receivables (total, per customer)
 *     Cr Cement sales / Haulage income (net, per revenue account)
 *     Cr NHIL, GETFund, VAT output (per tax component)
 * </pre>
 */
@Service
public class InvoiceService implements BillingApi {

    private final JdbcClient jdbc;
    private final LedgerApi ledger;
    private final PricingApi pricing;
    private final CustomersApi customers;
    private final NumberSeries numbers;
    private final AuditService audit;
    private final FinanceClock clock;
    private final SettingsService settings;
    private final FinanceProperties properties;
    private final ApplicationEventPublisher events;
    private final BillingIntake intake;

    public InvoiceService(JdbcClient jdbc, LedgerApi ledger, PricingApi pricing, CustomersApi customers,
                          NumberSeries numbers, AuditService audit, FinanceClock clock, SettingsService settings,
                          FinanceProperties properties, ApplicationEventPublisher events, BillingIntake intake) {
        this.jdbc = jdbc;
        this.ledger = ledger;
        this.pricing = pricing;
        this.customers = customers;
        this.numbers = numbers;
        this.audit = audit;
        this.clock = clock;
        this.settings = settings;
        this.properties = properties;
        this.events = events;
        this.intake = intake;
    }

    /* ================================================================ drafts */

    /** A priced line ready to go on a draft. */
    record PricedLine(UUID itemId, String sku, String description, BigDecimal quantity, String uom, BigDecimal tonnes,
                      BigDecimal unitPrice, BigDecimal net, String taxCode, TaxResult tax, String revenueAccount,
                      String sourceRef, String orderRef, LocalDate deliveryDate) {
    }

    /** Prices one unbilled item. Throws BusinessRuleException (NO_PRICE, UNKNOWN_PRODUCT) when it cannot. */
    PricedLine price(BillingIntake.ItemRow item) {
        PricingApi.Product product = pricing.product(item.sku()).orElseThrow(() -> new BusinessRuleException(
                "UNKNOWN_PRODUCT", "Product " + item.sku() + " is not known to finance."));
        Quote q;
        if (item.unitPriceOverride() != null) {
            q = new Quote(item.sku(), item.uom(), item.quantity(), Amounts.unitPrice(item.unitPriceOverride()),
                    Amounts.extend(item.quantity(), item.unitPriceOverride()),
                    customers.get(item.customerId()).taxCodeFor(product.taxCode()), null, "ORDER PRICE",
                    product.revenuePurpose(), product.name());
        } else {
            q = pricing.quote(item.customerId(), item.sku(), item.uom(), item.quantity(), item.deliveryDate());
        }
        TaxResult tax = pricing.tax(q.taxCode(), q.net());
        String description = (item.description() != null && !item.description().isBlank() ? item.description() : product.name())
                + " · " + item.sourceRef();
        return new PricedLine(item.id(), item.sku(), description, item.quantity(), item.uom(), item.tonnes(),
                q.unitPrice(), q.net(), q.taxCode(), tax, q.revenueAccount(), item.sourceRef(), item.orderRef(),
                item.deliveryDate());
    }

    /** Writes a draft invoice for priced lines and marks their items as drafted. Returns the invoice id. */
    @Transactional(propagation = Propagation.MANDATORY)
    UUID createDraft(CustomerView customer, String kind, String policy, String groupKey, String orderRef,
                     LocalDate billDate, List<PricedLine> lines, UUID runId, String notes) {
        if (customer.pending()) {
            throw new BusinessRuleException("CUSTOMER_PENDING", customer.name()
                    + " is waiting for approval: they can be invoiced once the finance manager approves the account.");
        }
        UUID id = Ids.newId();
        CurrentUser user = CurrentUserProvider.current();
        BigDecimal subtotal = Amounts.sum(lines, PricedLine::net);
        BigDecimal tax = Amounts.sum(lines, l -> l.tax().totalTax());
        jdbc.sql("""
                INSERT INTO billing.invoices (id, kind, customer_id, billing_policy, group_key, order_ref, bill_date, currency,
                    subtotal, tax_total, total, status, billing_run_id, notes, created_by, created_name)
                VALUES (:id, :kind, :cust, :policy, :key, :order, :billDate, :cur, :sub, :tax, :total, 'DRAFT', :run, :notes, :by, :byName)
                """)
                .param("id", id).param("kind", kind).param("cust", customer.id()).param("policy", policy)
                .param("key", groupKey).param("order", orderRef).param("billDate", billDate)
                .param("cur", properties.baseCurrency()).param("sub", subtotal).param("tax", tax)
                .param("total", subtotal.add(tax)).param("run", runId).param("notes", notes)
                .param("by", user.id()).param("byName", user.label())
                .update();
        int n = 1;
        Map<String, TaxAgg> taxes = new LinkedHashMap<>();
        for (PricedLine l : lines) {
            jdbc.sql("""
                    INSERT INTO billing.invoice_lines (id, invoice_id, line_no, billable_item_id, active_item_id, sku, description,
                        quantity, uom, tonnes, unit_price, net_amount, tax_code, tax_amount, line_total, revenue_account,
                        source_ref, order_ref, delivery_date)
                    VALUES (:id, :inv, :n, :item, :item, :sku, :desc, :qty, :uom, :t, :price, :net, :tc, :tax, :total, :rev,
                        :src, :order, :dd)
                    """)
                    .param("id", Ids.newId()).param("inv", id).param("n", n++).param("item", l.itemId())
                    .param("sku", l.sku()).param("desc", l.description()).param("qty", l.quantity()).param("uom", l.uom())
                    .param("t", l.tonnes()).param("price", l.unitPrice()).param("net", l.net()).param("tc", l.taxCode())
                    .param("tax", l.tax().totalTax()).param("total", l.net().add(l.tax().totalTax()))
                    .param("rev", l.revenueAccount()).param("src", l.sourceRef()).param("order", l.orderRef())
                    .param("dd", l.deliveryDate())
                    .update();
            for (TaxLine t : l.tax().lines()) {
                taxes.computeIfAbsent(t.component(), c -> new TaxAgg(t.component(), t.rate(), t.outputAccount()))
                        .add(t.base(), t.amount());
            }
            if (l.itemId() != null) {
                jdbc.sql("UPDATE billing.billable_items SET status = 'ON_DRAFT', invoice_id = :inv, price_error = NULL WHERE id = :id")
                        .param("inv", id).param("id", l.itemId()).update();
            }
        }
        for (TaxAgg t : taxes.values()) {
            jdbc.sql("""
                    INSERT INTO billing.invoice_taxes (invoice_id, component, rate, base, amount, output_account)
                    VALUES (:inv, :c, :r, :b, :a, :acct)
                    """).param("inv", id).param("c", t.component).param("r", t.rate).param("b", t.base)
                    .param("a", t.amount).param("acct", t.account).update();
        }
        audit.record("invoice.draft_created", "invoice", id, null,
                Map.of("customer", customer.code(), "kind", kind, "lines", lines.size(), "total", subtotal.add(tax).toPlainString()));
        return id;
    }

    static final class TaxAgg {
        final String component;
        final BigDecimal rate;
        final String account;
        BigDecimal base = Amounts.ZERO;
        BigDecimal amount = Amounts.ZERO;

        TaxAgg(String component, BigDecimal rate, String account) {
            this.component = component;
            this.rate = rate;
            this.account = account;
        }

        void add(BigDecimal b, BigDecimal a) {
            base = base.add(b);
            amount = amount.add(a);
        }
    }

    /* ================================================================ issue */

    @Transactional
    public Issued issue(UUID invoiceId) {
        Header h = lockHeader(invoiceId);
        if (!"DRAFT".equals(h.status())) {
            throw new BusinessRuleException("NOT_DRAFT", "Only a draft can be issued; this one is " + h.status().toLowerCase() + ".");
        }
        if (!"INVOICE".equals(h.kind()) && !"DEBIT_NOTE".equals(h.kind())) {
            throw new BusinessRuleException("NOT_ISSUABLE", "A pro-forma is not issued; it is already numbered.");
        }
        CustomerView customer = customers.get(h.customerId());
        if (!customer.active()) {
            throw new BusinessRuleException("CUSTOMER_NOT_ACTIVE", customer.name() + " is " + customer.status().toLowerCase() + ".");
        }
        if (h.total().signum() <= 0) {
            throw new BusinessRuleException("ZERO_INVOICE", "This draft comes to zero. Check the prices before issuing it.");
        }
        LocalDate today = clock.today();
        // GCGL-INV-2026-000001: Golden Cement Ghana Ltd's invoices and debit notes, counted on in the same series as before.
        String no = NumberSeries.COMPANY_PREFIX + numbers.next("INVOICE".equals(h.kind()) ? "INV" : "DN", today.getYear());
        LocalDate due = today.plusDays(customer.termsDays());
        String token = Ids.newToken();
        boolean evat = settings.flag(SettingKey.EVAT_ENABLED) || properties.evat().enabled();

        // post first, so an unbalanced or closed-period posting stops the issue before anything changes
        List<Map<String, Object>> revenue = jdbc.sql("""
                SELECT revenue_account, sum(net_amount) AS net FROM billing.invoice_lines WHERE invoice_id = :id
                GROUP BY revenue_account ORDER BY revenue_account
                """).param("id", invoiceId).query().listOfRows();
        List<Map<String, Object>> taxes = jdbc.sql("""
                SELECT output_account, sum(amount) AS amount FROM billing.invoice_taxes WHERE invoice_id = :id
                GROUP BY output_account ORDER BY output_account
                """).param("id", invoiceId).query().listOfRows();
        JournalRequest.Builder journal = JournalRequest.on(today).source("invoice", invoiceId, no)
                .memo(("DEBIT_NOTE".equals(h.kind()) ? "Debit note " : "Invoice ") + no + " · " + customer.name())
                .debit(AccountPurpose.RECEIVABLES, h.total()).customer(customer.id());
        for (Map<String, Object> r : revenue) {
            journal.credit((String) r.get("revenue_account"), (BigDecimal) r.get("net")).customer(customer.id());
        }
        for (Map<String, Object> t : taxes) {
            journal.credit((String) t.get("output_account"), (BigDecimal) t.get("amount"));
        }
        LedgerApi.PostedEntry entry = ledger.post(journal.build());

        CurrentUser user = CurrentUserProvider.current();
        jdbc.sql("""
                UPDATE billing.invoices SET invoice_no = :no, invoice_date = :today, due_date = :due, status = 'ISSUED',
                  verify_token = :token, evat_status = :evat, posted_entry_id = :entry, issued_by = :by, issued_name = :byName,
                  issued_at = :issuedAt, version = version + 1
                WHERE id = :id
                """)
                .param("no", no).param("today", today).param("due", due).param("token", token)
                .param("evat", evat ? "PENDING" : "NOT_REQUIRED").param("entry", entry.id())
                .param("by", user.id()).param("byName", user.label()).param("issuedAt", clock.now()).param("id", invoiceId)
                .update();
        jdbc.sql("""
                UPDATE billing.billable_items SET status = 'INVOICED'
                WHERE id IN (SELECT active_item_id FROM billing.invoice_lines WHERE invoice_id = :id AND active_item_id IS NOT NULL)
                """).param("id", invoiceId).update();
        audit.record("invoice.issued", "invoice", invoiceId, Map.of("status", "DRAFT"),
                Map.of("status", "ISSUED", "invoiceNo", no, "total", h.total().toPlainString(), "entryNo", entry.entryNo()));

        List<BillingEvents.InvoiceIssued.InvoicedLine> lines = jdbc.sql("""
                SELECT sku, quantity, uom, coalesce(tonnes, 0) AS tonnes, net_amount AS net, revenue_account
                FROM billing.invoice_lines WHERE invoice_id = :id ORDER BY line_no
                """).param("id", invoiceId).query(BillingEvents.InvoiceIssued.InvoicedLine.class).list();
        BigDecimal tonnes = lines.stream().map(BillingEvents.InvoiceIssued.InvoicedLine::tonnes).reduce(BigDecimal.ZERO, BigDecimal::add);
        events.publishEvent(new BillingEvents.InvoiceIssued(Ids.newId(), invoiceId, no, h.kind(), customer.id(),
                customer.accountType(), today, due, h.subtotal(), h.taxTotal(), h.total(), tonnes, lines, clock.now()));
        return new Issued(invoiceId, no, h.total(), entry.entryNo());
    }

    /** Issues several drafts, each on its own: one failure does not stop the others. */
    public List<IssueOutcome> issueMany(List<UUID> ids, org.springframework.transaction.support.TransactionTemplate tx) {
        List<IssueOutcome> out = new ArrayList<>();
        for (UUID id : ids) {
            try {
                Issued issued = tx.execute(s -> issue(id));
                out.add(new IssueOutcome(id, true, issued.invoiceNo(), null));
            } catch (RuntimeException e) {
                out.add(new IssueOutcome(id, false, null, e.getMessage()));
            }
        }
        return out;
    }

    @Transactional
    public void discard(UUID invoiceId, String reason) {
        Header h = lockHeader(invoiceId);
        if (!"DRAFT".equals(h.status())) {
            throw new BusinessRuleException("NOT_DRAFT", "Only a draft can be discarded.");
        }
        if (reason == null || reason.trim().length() < 3) {
            throw new BusinessRuleException("REASON_REQUIRED", "Say why the draft is discarded.");
        }
        freeItems(invoiceId);
        jdbc.sql("UPDATE billing.invoices SET status = 'DISCARDED', notes = :r, version = version + 1 WHERE id = :id")
                .param("r", reason).param("id", invoiceId).update();
        audit.record("invoice.discarded", "invoice", invoiceId, Map.of("status", "DRAFT"),
                Map.of("status", "DISCARDED", "reason", reason));
    }

    private void freeItems(UUID invoiceId) {
        jdbc.sql("""
                UPDATE billing.billable_items SET status = 'UNBILLED', invoice_id = NULL
                WHERE id IN (SELECT active_item_id FROM billing.invoice_lines WHERE invoice_id = :id AND active_item_id IS NOT NULL)
                """).param("id", invoiceId).update();
        jdbc.sql("UPDATE billing.invoice_lines SET active_item_id = NULL WHERE invoice_id = :id").param("id", invoiceId).update();
    }

    /* ================================================================ BillingApi */

    @Override
    public IntakeResult ingest(BillableEvent event) {
        return intake.ingest(event, this);
    }

    /** Finance invoices a dispatched truck that is waiting at the gate for its invoice; the gate does too as it lets it out. */
    @Override
    public IntakeResult invoiceDispatch(String slipNo) {
        return intake.invoiceDispatch(slipNo, this);
    }

    @Override
    public InvoiceBalance balance(UUID invoiceId) {
        return jdbc.sql(BALANCE + " WHERE id = :id").param("id", invoiceId).query(InvoiceBalance.class).optional()
                .orElseThrow(() -> NotFoundException.of("Invoice", invoiceId));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public InvoiceBalance lockForSettlement(UUID invoiceId) {
        jdbc.sql("SELECT id FROM billing.invoices WHERE id = :id FOR UPDATE").param("id", invoiceId).query(UUID.class)
                .optional().orElseThrow(() -> NotFoundException.of("Invoice", invoiceId));
        return balance(invoiceId);
    }

    @Override
    public List<InvoiceBalance> openInvoices(UUID customerId, boolean lock) {
        return jdbc.sql(BALANCE + "\n" + """
                 WHERE customer_id = :c AND status IN ('ISSUED','PART_PAID') AND kind IN ('INVOICE','DEBIT_NOTE')
                   AND total - paid_total - credited_total - written_off_total > 0
                 ORDER BY invoice_date, invoice_no""" + (lock ? " FOR UPDATE" : ""))
                .param("c", customerId).query(InvoiceBalance.class).list();
    }

    @Override
    public List<InvoiceBalance> invoicesForOrder(String orderRef) {
        return jdbc.sql(BALANCE + "\n WHERE order_ref = :o AND kind IN ('INVOICE','DEBIT_NOTE') ORDER BY coalesce(issued_at,created_at) DESC, id DESC")
                .param("o", orderRef).query(InvoiceBalance.class).list();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void settle(UUID invoiceId, BigDecimal paid, BigDecimal credited, BigDecimal writtenOff) {
        InvoiceBalance b = lockForSettlement(invoiceId);
        if (!List.of("ISSUED", "PART_PAID", "PAID", "CREDITED", "WRITTEN_OFF").contains(b.status())) {
            throw new BusinessRuleException("NOT_SETTLEABLE", "Invoice " + b.invoiceNo() + " is " + b.status().toLowerCase() + ".");
        }
        BigDecimal newPaid = b.paidTotal().add(Amounts.nz(paid));
        BigDecimal newCredited = b.creditedTotal().add(Amounts.nz(credited));
        BigDecimal newWrittenOff = b.writtenOffTotal().add(Amounts.nz(writtenOff));
        BigDecimal balance = b.total().subtract(newPaid).subtract(newCredited).subtract(newWrittenOff);
        if (balance.signum() < 0 || newPaid.signum() < 0 || newCredited.signum() < 0 || newWrittenOff.signum() < 0) {
            throw new BusinessRuleException("OVER_SETTLED",
                    "That is more than the " + Amounts.moneyText(b.balance()) + " still owed on " + b.invoiceNo() + ".");
        }
        String status = statusFor(b.total(), newPaid, newCredited, newWrittenOff);
        jdbc.sql("""
                UPDATE billing.invoices SET paid_total = :p, credited_total = :c, written_off_total = :w, status = :s,
                  version = version + 1 WHERE id = :id
                """).param("p", newPaid).param("c", newCredited).param("w", newWrittenOff).param("s", status)
                .param("id", invoiceId).update();
        if (!status.equals(b.status()) && List.of("PAID", "CREDITED", "WRITTEN_OFF").contains(status)) {
            events.publishEvent(new BillingEvents.InvoiceSettled(Ids.newId(), invoiceId, b.invoiceNo(), b.customerId(),
                    status, clock.now()));
        }
    }

    static String statusFor(BigDecimal total, BigDecimal paid, BigDecimal credited, BigDecimal writtenOff) {
        BigDecimal balance = total.subtract(paid).subtract(credited).subtract(writtenOff);
        if (balance.signum() > 0) {
            return paid.signum() > 0 || credited.signum() > 0 || writtenOff.signum() > 0 ? "PART_PAID" : "ISSUED";
        }
        if (paid.signum() > 0) {
            return "PAID";
        }
        return credited.signum() > 0 ? "CREDITED" : "WRITTEN_OFF";
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void voidInvoice(UUID invoiceId, String reason) {
        InvoiceBalance b = lockForSettlement(invoiceId);
        if (b.paidTotal().signum() > 0) {
            throw new BusinessRuleException("HAS_PAYMENTS", "A paid or part-paid invoice cannot be voided.");
        }
        freeItems(invoiceId);
        jdbc.sql("UPDATE billing.invoices SET status = 'VOID', notes = :r, version = version + 1 WHERE id = :id")
                .param("r", reason).param("id", invoiceId).update();
        audit.record("invoice.voided", "invoice", invoiceId, Map.of("status", b.status()), Map.of("status", "VOID", "reason", reason));
        events.publishEvent(new BillingEvents.InvoiceVoided(Ids.newId(), invoiceId, b.invoiceNo(), b.customerId(), reason, clock.now()));
    }

    @Override
    public InvoiceSnapshot snapshot(UUID invoiceId) {
        InvoiceBalance header = balance(invoiceId);
        Map<String, Object> extra = jdbc.sql("SELECT order_ref, notes FROM billing.invoices WHERE id = :id")
                .param("id", invoiceId).query().singleRow();
        List<TaxPart> taxes = jdbc.sql("""
                SELECT component, rate, base, amount, output_account FROM billing.invoice_taxes WHERE invoice_id = :id
                ORDER BY CASE component WHEN 'NHIL' THEN 1 WHEN 'GETFund' THEN 2 WHEN 'COVID-19' THEN 3 ELSE 4 END
                """).param("id", invoiceId).query(TaxPart.class).list();
        List<LinePart> lines = jdbc.sql("""
                SELECT sku, description, quantity, uom, tonnes, unit_price, net_amount AS net, tax_amount AS tax,
                       revenue_account, source_ref
                FROM billing.invoice_lines WHERE invoice_id = :id ORDER BY line_no
                """).param("id", invoiceId).query(LinePart.class).list();
        return new InvoiceSnapshot(header, (String) extra.get("order_ref"), (String) extra.get("notes"), taxes, lines);
    }

    @Override
    public Exposure exposure(UUID customerId, LocalDate today) {
        Map<String, Object> r = jdbc.sql("""
                SELECT coalesce(sum(total - paid_total - credited_total - written_off_total), 0) AS open_balance,
                       coalesce(sum(total - paid_total - credited_total - written_off_total) FILTER (WHERE due_date < :today), 0) AS overdue,
                       coalesce(max(:today - due_date) FILTER (WHERE due_date < :today), 0) AS oldest,
                       count(*) AS n
                FROM billing.invoices
                WHERE customer_id = :c AND status IN ('ISSUED','PART_PAID') AND kind IN ('INVOICE','DEBIT_NOTE')
                """).param("c", customerId).param("today", today).query().singleRow();
        BigDecimal unbilled = jdbc.sql("""
                SELECT coalesce(sum(estimated_total), 0) FROM billing.billable_items
                WHERE customer_id = :c AND status IN ('UNBILLED','ON_DRAFT')
                """).param("c", customerId).query(BigDecimal.class).single();
        return new Exposure(Amounts.money((BigDecimal) r.get("open_balance")), Amounts.money((BigDecimal) r.get("overdue")),
                ((Number) r.get("oldest")).intValue(), ((Number) r.get("n")).longValue(), Amounts.money(unbilled));
    }

    /* ================================================================ debit notes and pro-formas */

    @Transactional
    public UUID createDebitNote(DebitNoteInput in) {
        CustomerView customer = customers.get(in.customerId());
        if (in.reason() == null || in.reason().trim().length() < 5) {
            throw new BusinessRuleException("REASON_REQUIRED", "Give the reason for the debit note.");
        }
        if (in.relatedInvoiceId() != null) {
            InvoiceBalance related = balance(in.relatedInvoiceId());
            if (!related.customerId().equals(customer.id())) {
                throw new BusinessRuleException("WRONG_CUSTOMER", "That invoice belongs to another customer.");
            }
        }
        List<PricedLine> lines = manualLines(customer, in.lines());
        UUID id = createDraft(customer, "DEBIT_NOTE", "MANUAL", null, null, clock.today(), lines, null, in.reason());
        jdbc.sql("UPDATE billing.invoices SET related_invoice_id = :r WHERE id = :id").param("r", in.relatedInvoiceId())
                .param("id", id).update();
        return id;
    }

    @Transactional
    public UUID createProforma(ProformaInput in) {
        CustomerView customer = customers.get(in.customerId());
        LocalDate today = clock.today();
        List<PricedLine> lines = new ArrayList<>();
        for (ProformaLine l : in.lines()) {
            PricingApi.Product p = pricing.product(l.sku()).orElseThrow(() -> new BusinessRuleException("UNKNOWN_PRODUCT",
                    "Unknown product " + l.sku()));
            Quote q = l.unitPrice() != null
                    ? new Quote(l.sku(), l.uom(), l.quantity(), Amounts.unitPrice(l.unitPrice()),
                    Amounts.extend(l.quantity(), l.unitPrice()), customer.taxCodeFor(p.taxCode()), null, "AGREED", p.revenuePurpose(), p.name())
                    : pricing.quote(customer.id(), l.sku(), l.uom(), l.quantity(), today);
            TaxResult tax = pricing.tax(q.taxCode(), q.net());
            lines.add(new PricedLine(null, l.sku(), p.name(), Amounts.quantity(l.quantity()), l.uom(),
                    pricing.tonnes(l.sku(), l.quantity(), l.uom()), q.unitPrice(), q.net(), q.taxCode(), tax,
                    q.revenueAccount(), null, null, today));
        }
        if (lines.isEmpty()) {
            throw new BusinessRuleException("LINES_REQUIRED", "Add at least one product.");
        }
        UUID id = createDraft(customer, "PROFORMA", "MANUAL", null, null, today, lines, null, in.notes());
        String no = numbers.next("PF", today.getYear());
        jdbc.sql("""
                UPDATE billing.invoices SET invoice_no = :no, invoice_date = :today, valid_until = :until, status = 'OPEN',
                  verify_token = :token, evat_status = 'NOT_REQUIRED', issued_at = :at WHERE id = :id
                """).param("no", no).param("today", today)
                .param("until", in.validUntil() != null ? in.validUntil() : today.plusDays(14))
                .param("token", Ids.newToken()).param("at", clock.now()).param("id", id).update();
        audit.record("proforma.created", "invoice", id, null, Map.of("proformaNo", no));
        events.publishEvent(new BillingEvents.ProformaCreated(id, no, customer.id()));
        return id;
    }

    @Transactional
    public void cancelProforma(UUID id) {
        Header h = lockHeader(id);
        if (!"PROFORMA".equals(h.kind()) || !"OPEN".equals(h.status())) {
            throw new BusinessRuleException("NOT_OPEN_PROFORMA", "Only an open pro-forma can be cancelled.");
        }
        jdbc.sql("UPDATE billing.invoices SET status = 'CANCELLED' WHERE id = :id").param("id", id).update();
        audit.record("proforma.cancelled", "invoice", id, Map.of("status", "OPEN"), Map.of("status", "CANCELLED"));
    }

    private List<PricedLine> manualLines(CustomerView customer, List<DebitNoteLine> in) {
        if (in == null || in.isEmpty()) {
            throw new BusinessRuleException("LINES_REQUIRED", "Add at least one line.");
        }
        List<PricedLine> lines = new ArrayList<>();
        for (DebitNoteLine l : in) {
            BigDecimal qty = l.quantity() == null ? BigDecimal.ONE : l.quantity();
            if (l.unitPrice() == null || l.unitPrice().signum() <= 0) {
                throw new BusinessRuleException("BAD_PRICE", "Every line needs an amount above zero.");
            }
            String revenue = AccountPurpose.OTHER_INCOME;
            String taxCode = l.taxCode() != null ? l.taxCode() : settings.text(SettingKey.TAX_DEFAULT_CODE);
            if (l.sku() != null && !l.sku().isBlank()) {
                PricingApi.Product p = pricing.product(l.sku()).orElseThrow(() -> new BusinessRuleException(
                        "UNKNOWN_PRODUCT", "Unknown product " + l.sku()));
                revenue = p.revenuePurpose();
                taxCode = l.taxCode() != null ? l.taxCode() : p.taxCode();
            }
            taxCode = customer.taxCodeFor(taxCode);
            BigDecimal net = Amounts.extend(qty, l.unitPrice());
            lines.add(new PricedLine(null, l.sku(), l.description(), Amounts.quantity(qty), l.uom() == null ? "EACH" : l.uom(),
                    null, Amounts.unitPrice(l.unitPrice()), net, taxCode, pricing.tax(taxCode, net), revenue, null,
                    null, clock.today()));
        }
        return lines;
    }

    /* ================================================================ helpers */

    Header lockHeader(UUID id) {
        return jdbc.sql("""
                SELECT id, kind, status, customer_id, subtotal, tax_total, total, invoice_no FROM billing.invoices
                WHERE id = :id FOR UPDATE
                """).param("id", id).query(Header.class).optional().orElseThrow(() -> NotFoundException.of("Invoice", id));
    }

    static final String BALANCE = """
            SELECT id, invoice_no, kind, customer_id, invoice_date, due_date, subtotal, tax_total, total, paid_total,
                   credited_total, written_off_total, total - paid_total - credited_total - written_off_total AS balance, status,
                   document_id
            FROM billing.invoices""";

    record Header(UUID id, String kind, String status, UUID customerId, BigDecimal subtotal, BigDecimal taxTotal,
                  BigDecimal total, String invoiceNo) {
    }

    public record Issued(UUID invoiceId, String invoiceNo, BigDecimal total, String entryNo) {
    }

    public record IssueOutcome(UUID invoiceId, boolean issued, String invoiceNo, String error) {
    }

    public record DebitNoteLine(String sku, String description, BigDecimal quantity, String uom, BigDecimal unitPrice,
                             String taxCode) {
    }

    public record DebitNoteInput(UUID customerId, UUID relatedInvoiceId, String reason, List<DebitNoteLine> lines) {
    }

    public record ProformaLine(String sku, BigDecimal quantity, String uom, BigDecimal unitPrice) {
    }

    public record ProformaInput(UUID customerId, LocalDate validUntil, String notes, List<ProformaLine> lines) {
    }
}
