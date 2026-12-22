package com.pms.finance.receivables.internal;

import com.pms.finance.approvals.ActionTypes;
import com.pms.finance.approvals.ApprovalHandler;
import com.pms.finance.approvals.ApprovalsApi;
import com.pms.finance.billing.BillingApi;
import com.pms.finance.billing.BillingApi.InvoiceBalance;
import com.pms.finance.billing.BillingApi.InvoiceSnapshot;
import com.pms.finance.billing.BillingApi.TaxPart;
import com.pms.finance.customers.CustomersApi;
import com.pms.finance.customers.CustomersApi.CustomerView;
import com.pms.finance.ledger.AccountPurpose;
import com.pms.finance.ledger.JournalRequest;
import com.pms.finance.ledger.LedgerApi;
import com.pms.finance.platform.Amounts;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.Json;
import com.pms.finance.platform.NumberSeries;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.receivables.ReceivablesEvents;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Corrections, each requested by one person and approved by another:
 * <ul>
 *   <li>credit note (partial, full) or void: Dr Sales returns (net), Dr NHIL/GETFund/VAT output, Cr Receivables;</li>
 *   <li>write-off: Dr Bad debts, Cr Receivables;</li>
 *   <li>refund of customer credit: Dr Customer deposits, Cr Refunds payable (then paid out by Payments).</li>
 * </ul>
 */
@Service
public class CorrectionsService implements com.pms.finance.receivables.ReturnsApi {

    private final JdbcClient jdbc;
    private final BillingApi billing;
    private final CustomersApi customers;
    private final LedgerApi ledger;
    private final ApprovalsApi approvals;
    private final ReceiptService receipts;
    private final NumberSeries numbers;
    private final AuditService audit;
    private final FinanceClock clock;
    private final Json json;
    private final ApplicationEventPublisher events;

    public CorrectionsService(JdbcClient jdbc, BillingApi billing, CustomersApi customers, LedgerApi ledger,
                              ApprovalsApi approvals, ReceiptService receipts, NumberSeries numbers, AuditService audit,
                              FinanceClock clock, Json json, ApplicationEventPublisher events) {
        this.jdbc = jdbc;
        this.billing = billing;
        this.customers = customers;
        this.ledger = ledger;
        this.approvals = approvals;
        this.receipts = receipts;
        this.numbers = numbers;
        this.audit = audit;
        this.clock = clock;
        this.json = json;
        this.events = events;
    }

    /* ================================================================ credit notes */

    /**
     * A credit on an issued invoice: PARTIAL (an amount), FULL (all of the invoice not yet credited) or VOID (an unpaid
     * invoice cancelled). A credit first clears what the invoice still owes; anything above that goes back to the
     * customer's account, where it pays for their next order. Every credit note is reviewed by the sales manager and
     * approved by the finance manager.
     */
    @Transactional
    public UUID requestCreditNote(UUID invoiceId, String kind, BigDecimal amount, String reason) {
        if (!List.of("PARTIAL", "FULL", "VOID").contains(kind)) {
            throw new BusinessRuleException("BAD_KIND", "Choose a partial credit, a full credit or a void.");
        }
        String why = reason(reason);
        InvoiceBalance inv = creditableInvoice(invoiceId);
        if ("VOID".equals(kind) && inv.paidTotal().signum() > 0) {
            throw new BusinessRuleException("HAS_PAYMENTS", "A paid or part-paid invoice cannot be voided; credit it instead.");
        }
        BigDecimal creditable = creditable(inv);
        BigDecimal total = switch (kind) {
            case "PARTIAL" -> Amounts.money(Amounts.nz(amount));
            case "VOID" -> inv.balance();
            default -> creditable;
        };
        if (total.signum() <= 0) {
            throw new BusinessRuleException("NOTHING_OWED", "PARTIAL".equals(kind) ? "Enter the amount to credit." : "Nothing is left to credit on this invoice.");
        }
        if (total.compareTo(creditable) > 0) {
            throw new BusinessRuleException("MORE_THAN_INVOICED", "A credit cannot be more than the GHS " + Amounts.moneyText(creditable)
                    + " of " + inv.invoiceNo() + " not yet credited.");
        }
        List<Map<String, Object>> split = taxSplit(billing.snapshot(invoiceId), total);
        UUID id = insert(invoiceId, inv.customerId(), kind, total, split, why, toAccount(total, inv), null, null);
        String summary = ("VOID".equals(kind) ? "Void " : "Credit GHS " + Amounts.moneyText(total) + " on ") + inv.invoiceNo() + ": " + why
                + accountNote(total, inv);
        submit(id, inv.invoiceNo(), total, summary, Map.of("invoiceId", invoiceId.toString(), "kind", kind));
        audit.record("credit_note.requested", "credit_note", id, null,
                Map.of("invoiceNo", inv.invoiceNo(), "kind", kind, "total", total.toPlainString(), "reason", why));
        return id;
    }

    /**
     * Undamaged cement brought back to the store (sales module review, item 12): credits the returned quantity at the
     * invoice's price, and once approved waits for the warehouse to confirm it has the bags back. Damaged cement that
     * doesn't go back into stock is a partial credit.
     */
    @Transactional
    public UUID requestReturn(UUID invoiceId, String sku, BigDecimal quantity, String reason) {
        String why = reason(reason);
        if (sku == null || quantity == null || quantity.signum() <= 0) {
            throw new BusinessRuleException("QUANTITY_REQUIRED", "Choose the product and enter how much came back.");
        }
        InvoiceBalance inv = creditableInvoice(invoiceId);
        InvoiceSnapshot snap = billing.snapshot(invoiceId);
        List<BillingApi.LinePart> lines = snap.lines().stream().filter(l -> sku.equals(l.sku())).toList();
        if (lines.isEmpty()) {
            throw new BusinessRuleException("NOT_ON_INVOICE", sku + " isn't on " + inv.invoiceNo() + ".");
        }
        BigDecimal invoiced = lines.stream().map(BillingApi.LinePart::quantity).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal gross = lines.stream().map(l -> l.net().add(Amounts.nz(l.tax()))).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal tonnes = lines.stream().map(l -> Amounts.nz(l.tonnes())).reduce(BigDecimal.ZERO, BigDecimal::add);
        BillingApi.LinePart first = lines.get(0);
        if ("BAG".equals(first.uom()) && quantity.stripTrailingZeros().scale() > 0) {
            throw new BusinessRuleException("WHOLE_BAGS", "Enter a whole number of bags.");
        }
        BigDecimal returned = jdbc.sql("""
                SELECT coalesce(sum(return_quantity), 0) FROM receivables.credit_notes
                WHERE invoice_id = :i AND kind = 'RETURN' AND return_sku = :s AND status IN ('REQUESTED','APPROVED')
                """).param("i", invoiceId).param("s", sku).query(BigDecimal.class).single();
        BigDecimal left = invoiced.subtract(returned);
        if (quantity.compareTo(left) > 0) {
            throw new BusinessRuleException("MORE_THAN_SOLD", "Only " + Amounts.quantityText(left) + " " + unit(first.uom()) + " of "
                    + first.description() + " on " + inv.invoiceNo() + " can still come back.");
        }
        BigDecimal total = Amounts.money(gross.multiply(quantity).divide(invoiced, 6, java.math.RoundingMode.HALF_UP));
        BigDecimal creditable = creditable(inv);
        if (total.compareTo(creditable) > 0) {
            throw new BusinessRuleException("MORE_THAN_INVOICED", "That comes to GHS " + Amounts.moneyText(total) + ", more than the GHS "
                    + Amounts.moneyText(creditable) + " of " + inv.invoiceNo() + " not yet credited.");
        }
        BigDecimal returnTonnes = tonnes.multiply(quantity).divide(invoiced, 3, java.math.RoundingMode.HALF_UP);
        List<Map<String, Object>> split = taxSplit(snap, total);
        UUID id = insert(invoiceId, inv.customerId(), "RETURN", total, split, why, toAccount(total, inv), null,
                new Returned(sku, first.description(), quantity, first.uom(), returnTonnes));
        String summary = "Return of " + Amounts.quantityText(quantity) + " " + unit(first.uom()) + " of " + first.description() + " on "
                + inv.invoiceNo() + ": credit GHS " + Amounts.moneyText(total) + ". " + why + accountNote(total, inv);
        submit(id, inv.invoiceNo(), total, summary, Map.of("invoiceId", invoiceId.toString(), "kind", "RETURN"));
        audit.record("credit_note.requested", "credit_note", id, null, Map.of("invoiceNo", inv.invoiceNo(), "kind", "RETURN",
                "total", total.toPlainString(), "quantity", quantity.toPlainString(), "sku", sku, "reason", why));
        return id;
    }

    /** A volume rebate worked out at period end (item 13), raised as a credit note to the customer's account. */
    @Transactional
    public UUID requestRebate(UUID rebateId) {
        Map<String, Object> r = jdbc.sql("""
                SELECT r.id, r.customer_id, r.period_start, r.period_end, r.tonnes, r.rate, r.net, r.tax, r.total,
                       r.tax_split::text AS tax_split, r.status
                FROM receivables.rebates r WHERE r.id = :id FOR UPDATE
                """).param("id", rebateId).query().listOfRows().stream().findFirst()
                .orElseThrow(() -> com.pms.finance.platform.error.NotFoundException.of("Rebate", rebateId));
        if (!List.of("DUE", "REJECTED").contains(r.get("status"))) {
            throw new BusinessRuleException("ALREADY_RAISED", "This rebate has already been raised.");
        }
        CustomerView c = customers.get((UUID) r.get("customer_id"));
        BigDecimal total = (BigDecimal) r.get("total");
        String period = Rebates.periodLabel(Rebates.day(r.get("period_start")), Rebates.day(r.get("period_end")));
        String why = "Volume rebate for " + period + ": " + Amounts.quantityText((BigDecimal) r.get("tonnes")) + " t at GHS "
                + Amounts.moneyText((BigDecimal) r.get("rate")) + " a tonne";
        UUID id = insert(null, c.id(), "REBATE", total, json.readList((String) r.get("tax_split")), why, total, rebateId, null);
        submit(id, c.code() + " rebate " + period, total, why + ", to " + c.name() + "'s account: GHS " + Amounts.moneyText(total) + ".",
                Map.of("rebateId", rebateId.toString(), "kind", "REBATE"));
        jdbc.sql("UPDATE receivables.rebates SET status = 'REQUESTED', credit_note_id = :cn WHERE id = :id")
                .param("cn", id).param("id", rebateId).update();
        audit.record("credit_note.requested", "credit_note", id, null, Map.of("kind", "REBATE", "customer", c.code(),
                "period", period, "total", total.toPlainString()));
        return id;
    }

    /** What a return brings back, stored with its credit note. */
    private record Returned(String sku, String description, BigDecimal quantity, String uom, BigDecimal tonnes) {}

    private UUID insert(UUID invoiceId, UUID customerId, String kind, BigDecimal total, List<Map<String, Object>> split, String reason,
                        BigDecimal toAccount, UUID rebateId, Returned ret) {
        BigDecimal tax = split.stream().map(m -> new BigDecimal(String.valueOf(m.get("amount")))).reduce(BigDecimal.ZERO, BigDecimal::add);
        UUID id = Ids.newId();
        CurrentUser u = CurrentUserProvider.current();
        jdbc.sql("""
                INSERT INTO receivables.credit_notes (id, invoice_id, customer_id, kind, net_amount, tax_amount, total, tax_split,
                    reason, status, requested_by, requested_name, to_account, rebate_id,
                    return_sku, return_description, return_quantity, return_uom, return_tonnes)
                VALUES (:id, :inv, :cust, :kind, :net, :tax, :total, CAST(:split AS jsonb), :reason, 'REQUESTED', :by, :name, :acct, :rebate,
                    :rsku, :rdesc, :rqty, :ruom, :rtonnes)
                """).param("id", id).param("inv", invoiceId).param("cust", customerId).param("kind", kind)
                .param("net", total.subtract(tax)).param("tax", tax).param("total", total).param("split", json.write(split))
                .param("reason", reason).param("by", u.id()).param("name", u.label()).param("acct", toAccount)
                .param("rebate", rebateId)
                .param("rsku", ret == null ? null : ret.sku()).param("rdesc", ret == null ? null : ret.description())
                .param("rqty", ret == null ? null : ret.quantity()).param("ruom", ret == null ? null : ret.uom())
                .param("rtonnes", ret == null ? null : ret.tonnes()).update();
        return id;
    }

    private void submit(UUID id, String ref, BigDecimal total, String summary, Map<String, Object> payload) {
        ApprovalsApi.Ticket t = approvals.submit(ApprovalsApi.Submission.of(ActionTypes.CREDIT_NOTE, "credit_note", id, ref, total,
                summary, payload));
        jdbc.sql("UPDATE receivables.credit_notes SET approval_request_id = :r WHERE id = :id").param("r", t.id()).param("id", id).update();
    }

    private static String reason(String reason) {
        if (reason == null || reason.trim().length() < 5) {
            throw new BusinessRuleException("REASON_REQUIRED", "Give the reason for the correction.");
        }
        return reason.trim();
    }

    /** An issued invoice with no other correction waiting. */
    private InvoiceBalance creditableInvoice(UUID invoiceId) {
        InvoiceBalance inv = billing.lockForSettlement(invoiceId);
        if (!List.of("ISSUED", "PART_PAID", "PAID").contains(inv.status()) || "PROFORMA".equals(inv.kind())) {
            throw new BusinessRuleException("NOT_ISSUED", "Only an issued invoice can be corrected (a draft is simply discarded).");
        }
        long pending = jdbc.sql("SELECT count(*) FROM receivables.credit_notes WHERE invoice_id = :i AND status = 'REQUESTED'")
                .param("i", invoiceId).query(Long.class).single();
        if (pending > 0) {
            throw new BusinessRuleException("ALREADY_REQUESTED", "A correction for this invoice is already waiting for approval.");
        }
        return inv;
    }

    /** What can still be credited on an invoice: its total, less earlier credit notes and write-offs. */
    private BigDecimal creditable(InvoiceBalance inv) {
        BigDecimal credited = jdbc.sql("SELECT coalesce(sum(total), 0) FROM receivables.credit_notes WHERE invoice_id = :i AND status = 'APPROVED'")
                .param("i", inv.id()).query(BigDecimal.class).single();
        return Amounts.money(inv.total().subtract(credited).subtract(Amounts.nz(inv.writtenOffTotal())).max(BigDecimal.ZERO));
    }

    private static BigDecimal toAccount(BigDecimal total, InvoiceBalance inv) {
        return total.subtract(inv.balance()).max(BigDecimal.ZERO);
    }

    private static String accountNote(BigDecimal total, InvoiceBalance inv) {
        BigDecimal acct = toAccount(total, inv);
        return acct.signum() > 0 ? " GHS " + Amounts.moneyText(acct) + " goes to the customer's account, as the invoice is paid." : "";
    }

    private static String unit(String uom) {
        return "BAG".equals(uom) ? "bags" : "TONNE".equals(uom) ? "t" : String.valueOf(uom).toLowerCase();
    }

    /** Splits a gross credit across net and each tax component in the invoice's own proportions. */
    static List<Map<String, Object>> taxSplit(InvoiceSnapshot s, BigDecimal gross) {
        List<Map<String, Object>> out = new ArrayList<>();
        BigDecimal invoiceTotal = s.header().total();
        for (TaxPart t : s.taxes()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("component", t.component());
            m.put("account", t.outputAccount());
            m.put("amount", Amounts.prorate(gross, t.amount(), invoiceTotal));
            out.add(m);
        }
        return out;
    }

    void approveCreditNote(ApprovalHandler.Decision d) {
        Map<String, Object> cn = jdbc.sql("""
                SELECT invoice_id, customer_id, kind, net_amount, tax_amount, total, tax_split::text AS tax_split, status, rebate_id
                FROM receivables.credit_notes WHERE id = :id FOR UPDATE
                """).param("id", d.subjectId()).query().singleRow();
        if (!"REQUESTED".equals(cn.get("status"))) {
            throw new BusinessRuleException("NOT_REQUESTED", "This credit note has already been decided.");
        }
        String kind = (String) cn.get("kind");
        BigDecimal total = (BigDecimal) cn.get("total");
        CustomerView customer = customers.get((UUID) cn.get("customer_id"));
        UUID invoiceId = (UUID) cn.get("invoice_id");
        InvoiceBalance inv = invoiceId == null ? null : billing.lockForSettlement(invoiceId);
        BigDecimal fromInvoice = Amounts.ZERO;
        if (inv != null) {
            if ("VOID".equals(kind) && inv.paidTotal().signum() > 0) {
                throw new BusinessRuleException("PAID_SINCE", "The invoice has been paid since the request, so it can no longer be voided.");
            }
            BigDecimal creditable = creditable(inv);
            if (total.compareTo(creditable) > 0) {
                throw new BusinessRuleException("BALANCE_CHANGED", "Only GHS " + Amounts.moneyText(creditable) + " of " + inv.invoiceNo()
                        + " can still be credited. Reject this request and ask again.");
            }
            fromInvoice = total.min(inv.balance());
        }
        BigDecimal toAccount = total.subtract(fromInvoice);
        LocalDate today = clock.today();
        String no = numbers.next("CN", today.getYear());
        String what = switch (kind) {
            case "REBATE" -> " (volume rebate)";
            case "RETURN" -> " (goods returned)";
            case "VOID" -> " (void)";
            default -> "";
        };
        JournalRequest.Builder j = JournalRequest.on(today).source("credit_note", d.subjectId(), no)
                .memo("Credit note " + no + (inv == null ? "" : " for " + inv.invoiceNo()) + what + " · " + customer.name())
                .debit("REBATE".equals(kind) ? AccountPurpose.VOLUME_REBATES : AccountPurpose.SALES_RETURNS, (BigDecimal) cn.get("net_amount"))
                .customer(customer.id());
        for (Map<String, Object> t : json.readList((String) cn.get("tax_split"))) {
            BigDecimal amount = new BigDecimal(String.valueOf(t.get("amount")));
            if (amount.signum() != 0) {
                j.debit(String.valueOf(t.get("account")), amount);
            }
        }
        if (fromInvoice.signum() > 0) {
            j.credit(AccountPurpose.RECEIVABLES, fromInvoice).customer(customer.id());
        }
        if (toAccount.signum() > 0) {
            j.credit(AccountPurpose.CUSTOMER_DEPOSITS, toAccount).customer(customer.id());
        }
        LedgerApi.PostedEntry e = ledger.post(j.build());
        if (fromInvoice.signum() > 0) {
            billing.settle(invoiceId, null, fromInvoice, null);
        }
        if ("VOID".equals(kind)) {
            billing.voidInvoice(invoiceId, "Voided by credit note " + no);
        }
        jdbc.sql("""
                UPDATE receivables.credit_notes SET cn_no = :no, status = 'APPROVED', decided_by = :by, decided_name = :name,
                  decided_at = now(), decision_note = :note, posted_entry_id = :e, verify_token = :token, to_account = :acct,
                  return_status = CASE WHEN kind = 'RETURN' THEN 'AWAITING_STORE' END
                WHERE id = :id
                """).param("no", no).param("by", d.decidedBy().id()).param("name", d.decidedBy().label())
                .param("note", d.note()).param("e", e.id()).param("token", Ids.newToken()).param("acct", toAccount)
                .param("id", d.subjectId()).update();
        if (cn.get("rebate_id") != null) {
            jdbc.sql("UPDATE receivables.rebates SET status = 'CREDITED' WHERE id = :id").param("id", cn.get("rebate_id")).update();
        }
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("status", "APPROVED");
        after.put("cnNo", no);
        after.put("invoiceNo", inv == null ? "" : inv.invoiceNo());
        after.put("total", total.toPlainString());
        after.put("toAccount", toAccount.toPlainString());
        after.put("entryNo", e.entryNo());
        audit.record("credit_note.approved", "credit_note", d.subjectId(), Map.of("status", "REQUESTED"), after);
        if (inv != null) {
            audit.record("invoice.credited", "invoice", invoiceId, null, Map.of("cnNo", no, "total", total.toPlainString(), "kind", kind));
        }
        events.publishEvent(new ReceivablesEvents.CreditNoteApproved(Ids.newId(), d.subjectId(), no, invoiceId,
                inv == null ? null : inv.invoiceNo(), customer.id(), kind, total, clock.now()));
    }

    void rejectCreditNote(ApprovalHandler.Decision d) {
        jdbc.sql("""
                UPDATE receivables.credit_notes SET status = :s, decided_by = :by, decided_name = :name, decided_at = now(),
                  decision_note = :note WHERE id = :id AND status = 'REQUESTED'
                """).param("s", "CANCELLED".equals(d.outcome()) ? "CANCELLED" : "REJECTED").param("by", d.decidedBy().id())
                .param("name", d.decidedBy().label()).param("note", d.note()).param("id", d.subjectId()).update();
        jdbc.sql("""
                UPDATE receivables.rebates SET status = 'REJECTED'
                WHERE id = (SELECT rebate_id FROM receivables.credit_notes WHERE id = :id) AND status = 'REQUESTED'
                """).param("id", d.subjectId()).update();
    }

    /* ================================================================ returns to the store */

    /** Approved returns whose cement the warehouse hasn't confirmed yet, oldest first. */
    @Override
    public List<AwaitingReturn> returnsAwaitingStore() {
        return jdbc.sql("""
                SELECT n.id AS credit_note_id, n.cn_no, i.invoice_no, n.customer_id, c.name AS customer_name, n.return_sku AS sku,
                       n.return_description AS description, n.return_quantity AS quantity, n.return_uom AS uom, n.return_tonnes AS tonnes,
                       n.reason, n.decided_at AS approved_at
                FROM receivables.credit_notes n JOIN billing.invoices i ON i.id = n.invoice_id JOIN customers.customers c ON c.id = n.customer_id
                WHERE n.return_status = 'AWAITING_STORE' ORDER BY n.decided_at
                """).query(AwaitingReturn.class).list();
    }

    /** The warehouse has the cement back: marks the return received (all of it, or less if fewer bags came). */
    @Override
    @Transactional
    public ReturnReceived receiveReturn(UUID creditNoteId, BigDecimal quantity) {
        Map<String, Object> n = jdbc.sql("""
                SELECT n.id, n.cn_no, n.invoice_id, i.invoice_no, n.customer_id, n.return_sku, n.return_quantity, n.return_uom,
                       n.return_tonnes, n.return_status
                FROM receivables.credit_notes n JOIN billing.invoices i ON i.id = n.invoice_id WHERE n.id = :id FOR UPDATE OF n
                """).param("id", creditNoteId).query().listOfRows().stream().findFirst()
                .orElseThrow(() -> com.pms.finance.platform.error.NotFoundException.of("Return", creditNoteId));
        if (!"AWAITING_STORE".equals(n.get("return_status"))) {
            throw new BusinessRuleException("NOT_AWAITED", "This return has already been taken into the store.");
        }
        BigDecimal approved = (BigDecimal) n.get("return_quantity");
        BigDecimal qty = quantity == null ? approved : quantity;
        if (qty.signum() <= 0 || qty.compareTo(approved) > 0) {
            throw new BusinessRuleException("BAD_QUANTITY", "Enter what came back: up to " + Amounts.quantityText(approved) + " "
                    + unit((String) n.get("return_uom")) + ".");
        }
        if ("BAG".equals(n.get("return_uom")) && qty.stripTrailingZeros().scale() > 0) {
            throw new BusinessRuleException("WHOLE_BAGS", "Enter a whole number of bags.");
        }
        BigDecimal tonnes = ((BigDecimal) n.get("return_tonnes")).multiply(qty).divide(approved, 3, java.math.RoundingMode.HALF_UP);
        CurrentUser u = CurrentUserProvider.current();
        jdbc.sql("""
                UPDATE receivables.credit_notes SET return_status = 'RECEIVED', return_received_quantity = :q, return_received_by = :by,
                    return_received_name = :name, return_received_at = now() WHERE id = :id
                """).param("q", qty).param("by", u.id()).param("name", u.label()).param("id", creditNoteId).update();
        audit.record("credit_note.return_received", "credit_note", creditNoteId, Map.of("returnStatus", "AWAITING_STORE"),
                Map.of("returnStatus", "RECEIVED", "quantity", qty.toPlainString(), "approved", approved.toPlainString()));
        return new ReturnReceived(creditNoteId, (String) n.get("cn_no"), (UUID) n.get("invoice_id"),
                (String) n.get("invoice_no"), (UUID) n.get("customer_id"), (String) n.get("return_sku"), (String) n.get("return_uom"), qty, tonnes);
    }

    /** The cost taken back off cost of sales for a return, as costing posted it. */
    @Override
    public void recordReturnCost(UUID creditNoteId, BigDecimal cost, UUID entryId) {
        jdbc.sql("UPDATE receivables.credit_notes SET return_cost = :c, return_entry_id = :e WHERE id = :id")
                .param("c", cost).param("e", entryId).param("id", creditNoteId).update();
    }

    /* ================================================================ write-offs */

    @Transactional
    public UUID requestWriteOff(UUID invoiceId, BigDecimal amount, String reason) {
        if (reason == null || reason.trim().length() < 5) {
            throw new BusinessRuleException("REASON_REQUIRED", "Give the reason for writing this off.");
        }
        InvoiceBalance inv = billing.lockForSettlement(invoiceId);
        if (!List.of("ISSUED", "PART_PAID").contains(inv.status())) {
            throw new BusinessRuleException("NOT_OPEN", "Only an open invoice can be written off.");
        }
        BigDecimal amt = amount == null ? inv.balance() : Amounts.money(amount);
        if (amt.signum() <= 0 || amt.compareTo(inv.balance()) > 0) {
            throw new BusinessRuleException("BAD_AMOUNT", "Write off between 0 and the " + Amounts.moneyText(inv.balance()) + " owed.");
        }
        UUID id = Ids.newId();
        CurrentUser u = CurrentUserProvider.current();
        jdbc.sql("""
                INSERT INTO receivables.write_offs (id, invoice_id, customer_id, amount, reason, status, requested_by, requested_name)
                VALUES (:id, :inv, :cust, :amt, :reason, 'REQUESTED', :by, :name)
                """).param("id", id).param("inv", invoiceId).param("cust", inv.customerId()).param("amt", amt)
                .param("reason", reason.trim()).param("by", u.id()).param("name", u.label()).update();
        audit.record("write_off.requested", "write_off", id, null, Map.of("invoiceNo", inv.invoiceNo(), "amount", amt.toPlainString()));
        ApprovalsApi.Ticket t = approvals.submit(ApprovalsApi.Submission.of(ActionTypes.WRITE_OFF, "write_off", id,
                inv.invoiceNo(), amt, "Write off " + Amounts.moneyText(amt) + " on " + inv.invoiceNo() + ": " + reason,
                Map.of("invoiceId", invoiceId.toString())));
        jdbc.sql("UPDATE receivables.write_offs SET approval_request_id = :r WHERE id = :id").param("r", t.id()).param("id", id).update();
        return id;
    }

    void approveWriteOff(ApprovalHandler.Decision d) {
        Map<String, Object> wo = jdbc.sql("SELECT invoice_id, customer_id, amount, status FROM receivables.write_offs WHERE id = :id FOR UPDATE")
                .param("id", d.subjectId()).query().singleRow();
        if (!"REQUESTED".equals(wo.get("status"))) {
            throw new BusinessRuleException("NOT_REQUESTED", "This write-off has already been decided.");
        }
        UUID invoiceId = (UUID) wo.get("invoice_id");
        InvoiceBalance inv = billing.lockForSettlement(invoiceId);
        BigDecimal amt = (BigDecimal) wo.get("amount");
        if (amt.compareTo(inv.balance()) > 0) {
            throw new BusinessRuleException("BALANCE_CHANGED", "The invoice balance changed since the request; it is now " + Amounts.moneyText(inv.balance()) + ".");
        }
        LocalDate today = clock.today();
        String no = numbers.next("WO", today.getYear());
        LedgerApi.PostedEntry e = ledger.post(JournalRequest.on(today).source("write_off", d.subjectId(), no)
                .memo("Write-off " + no + " of " + inv.invoiceNo())
                .debit(AccountPurpose.BAD_DEBT, amt).customer(inv.customerId())
                .credit(AccountPurpose.RECEIVABLES, amt).customer(inv.customerId())
                .build());
        billing.settle(invoiceId, null, null, amt);
        jdbc.sql("""
                UPDATE receivables.write_offs SET write_off_no = :no, status = 'APPROVED', decided_name = :name, decided_at = now(),
                  posted_entry_id = :e WHERE id = :id
                """).param("no", no).param("name", d.decidedBy().label()).param("e", e.id()).param("id", d.subjectId()).update();
        audit.record("write_off.approved", "write_off", d.subjectId(), Map.of("status", "REQUESTED"),
                Map.of("status", "APPROVED", "no", no, "entryNo", e.entryNo()));
        audit.record("invoice.written_off", "invoice", invoiceId, null, Map.of("writeOffNo", no, "amount", amt.toPlainString()));
    }

    void rejectWriteOff(ApprovalHandler.Decision d) {
        jdbc.sql("UPDATE receivables.write_offs SET status = :s, decided_name = :name, decided_at = now() WHERE id = :id AND status = 'REQUESTED'")
                .param("s", "CANCELLED".equals(d.outcome()) ? "CANCELLED" : "REJECTED").param("name", d.decidedBy().label())
                .param("id", d.subjectId()).update();
    }

    /* ================================================================ refunds */

    @Transactional
    public UUID requestRefund(UUID customerId, BigDecimal amount, String method, String payeeName, String payeeAccount,
                              String reason) {
        CustomerView c = customers.get(customerId);
        BigDecimal amt = Amounts.money(amount);
        BigDecimal pendingRefunds = jdbc.sql("""
                SELECT coalesce(sum(amount), 0) FROM receivables.refunds WHERE customer_id = :c AND status = 'REQUESTED'
                """).param("c", customerId).query(BigDecimal.class).single();
        BigDecimal available = receipts.depositBalance(customerId).subtract(pendingRefunds);
        if (amt.signum() <= 0 || amt.compareTo(available) > 0) {
            throw new BusinessRuleException("BAD_AMOUNT", c.name() + " has " + Amounts.moneyText(available)
                    + " of unused credit available to refund.");
        }
        if (reason == null || reason.trim().length() < 5) {
            throw new BusinessRuleException("REASON_REQUIRED", "Give the reason for the refund.");
        }
        UUID id = Ids.newId();
        CurrentUser u = CurrentUserProvider.current();
        jdbc.sql("""
                INSERT INTO receivables.refunds (id, customer_id, amount, method, payee_name, payee_account, reason, status,
                    requested_by, requested_name)
                VALUES (:id, :c, :a, :m, :pn, :pa, :r, 'REQUESTED', :by, :name)
                """).param("id", id).param("c", customerId).param("a", amt).param("m", method == null ? "BANK_TRANSFER" : method)
                .param("pn", payeeName != null ? payeeName : c.name()).param("pa", payeeAccount).param("r", reason.trim())
                .param("by", u.id()).param("name", u.label()).update();
        audit.record("refund.requested", "refund", id, null, Map.of("customer", c.code(), "amount", amt.toPlainString()));
        ApprovalsApi.Ticket t = approvals.submit(ApprovalsApi.Submission.of(ActionTypes.REFUND, "refund", id, c.code() + " " + c.name(),
                amt, "Refund " + Amounts.moneyText(amt) + " to " + c.name() + ": " + reason, Map.of("customerId", customerId.toString())));
        jdbc.sql("UPDATE receivables.refunds SET approval_request_id = :r WHERE id = :id").param("r", t.id()).param("id", id).update();
        return id;
    }

    void approveRefund(ApprovalHandler.Decision d) {
        Map<String, Object> r = jdbc.sql("""
                SELECT customer_id, amount, method, payee_name, payee_account, status FROM receivables.refunds WHERE id = :id FOR UPDATE
                """).param("id", d.subjectId()).query().singleRow();
        if (!"REQUESTED".equals(r.get("status"))) {
            throw new BusinessRuleException("NOT_REQUESTED", "This refund has already been decided.");
        }
        UUID customerId = (UUID) r.get("customer_id");
        BigDecimal amt = (BigDecimal) r.get("amount");
        if (amt.compareTo(receipts.depositBalance(customerId)) > 0) {
            throw new BusinessRuleException("CREDIT_USED", "The customer's credit has been used since the request.");
        }
        LocalDate today = clock.today();
        String no = numbers.next("RF", today.getYear());
        LedgerApi.PostedEntry e = ledger.post(JournalRequest.on(today).source("refund", d.subjectId(), no)
                .memo("Refund " + no + " approved")
                .debit(AccountPurpose.CUSTOMER_DEPOSITS, amt).customer(customerId)
                .credit(AccountPurpose.REFUNDS_PAYABLE, amt).customer(customerId)
                .build());
        jdbc.sql("""
                UPDATE receivables.refunds SET refund_no = :no, status = 'APPROVED', decided_name = :name, decided_at = now(),
                  approved_entry_id = :e WHERE id = :id
                """).param("no", no).param("name", d.decidedBy().label()).param("e", e.id()).param("id", d.subjectId()).update();
        audit.record("refund.approved", "refund", d.subjectId(), Map.of("status", "REQUESTED"), Map.of("status", "APPROVED", "no", no));
        events.publishEvent(new ReceivablesEvents.RefundApproved(Ids.newId(), d.subjectId(), no, customerId, amt,
                (String) r.get("method"), (String) r.get("payee_name"), (String) r.get("payee_account"), clock.now()));
        events.publishEvent(new ReceivablesEvents.DepositsChanged(customerId));
    }

    void rejectRefund(ApprovalHandler.Decision d) {
        jdbc.sql("UPDATE receivables.refunds SET status = :s, decided_name = :name, decided_at = now() WHERE id = :id AND status = 'REQUESTED'")
                .param("s", "CANCELLED".equals(d.outcome()) ? "CANCELLED" : "REJECTED").param("name", d.decidedBy().label())
                .param("id", d.subjectId()).update();
    }

    /* ================================================================ approval handlers */

    @Component
    static class CreditNoteApproval implements ApprovalHandler {
        private final CorrectionsService s;

        CreditNoteApproval(CorrectionsService s) {
            this.s = s;
        }

        @Override
        public String actionType() {
            return ActionTypes.CREDIT_NOTE;
        }

        @Override
        public void approved(Decision d) {
            s.approveCreditNote(d);
        }

        @Override
        public void rejected(Decision d) {
            s.rejectCreditNote(d);
        }
    }

    @Component
    static class WriteOffApproval implements ApprovalHandler {
        private final CorrectionsService s;

        WriteOffApproval(CorrectionsService s) {
            this.s = s;
        }

        @Override
        public String actionType() {
            return ActionTypes.WRITE_OFF;
        }

        @Override
        public void approved(Decision d) {
            s.approveWriteOff(d);
        }

        @Override
        public void rejected(Decision d) {
            s.rejectWriteOff(d);
        }
    }

    @Component
    static class RefundApproval implements ApprovalHandler {
        private final CorrectionsService s;

        RefundApproval(CorrectionsService s) {
            this.s = s;
        }

        @Override
        public String actionType() {
            return ActionTypes.REFUND;
        }

        @Override
        public void approved(Decision d) {
            s.approveRefund(d);
        }

        @Override
        public void rejected(Decision d) {
            s.rejectRefund(d);
        }
    }
}
