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
public class CorrectionsService {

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

    @Transactional
    public UUID requestCreditNote(UUID invoiceId, String kind, BigDecimal amount, String reason) {
        if (!List.of("PARTIAL", "FULL", "VOID").contains(kind)) {
            throw new BusinessRuleException("BAD_KIND", "Choose a partial credit, a full credit or a void.");
        }
        if (reason == null || reason.trim().length() < 5) {
            throw new BusinessRuleException("REASON_REQUIRED", "Give the reason for the correction.");
        }
        InvoiceBalance inv = billing.lockForSettlement(invoiceId);
        if (!List.of("ISSUED", "PART_PAID", "PAID").contains(inv.status()) || "PROFORMA".equals(inv.kind())) {
            throw new BusinessRuleException("NOT_ISSUED", "Only an issued invoice can be corrected (a draft is simply discarded).");
        }
        long pending = jdbc.sql("SELECT count(*) FROM receivables.credit_notes WHERE invoice_id = :i AND status = 'REQUESTED'")
                .param("i", invoiceId).query(Long.class).single();
        if (pending > 0) {
            throw new BusinessRuleException("ALREADY_REQUESTED", "A correction for this invoice is already waiting for approval.");
        }
        if ("VOID".equals(kind) && inv.paidTotal().signum() > 0) {
            throw new BusinessRuleException("HAS_PAYMENTS", "A paid or part-paid invoice cannot be voided; credit what is still owed instead.");
        }
        BigDecimal total = "PARTIAL".equals(kind) ? Amounts.money(amount) : inv.balance();
        if (total.signum() <= 0) {
            throw new BusinessRuleException("NOTHING_OWED", "PARTIAL".equals(kind) ? "Enter the amount to credit." : "Nothing is owed on this invoice.");
        }
        if (total.compareTo(inv.balance()) > 0) {
            throw new BusinessRuleException("MORE_THAN_OWED", "A credit cannot be more than the " + Amounts.moneyText(inv.balance()) + " still owed.");
        }
        List<Map<String, Object>> split = taxSplit(billing.snapshot(invoiceId), total);
        BigDecimal tax = split.stream().map(m -> (BigDecimal) m.get("amount")).reduce(BigDecimal.ZERO, BigDecimal::add);
        UUID id = Ids.newId();
        CurrentUser u = CurrentUserProvider.current();
        jdbc.sql("""
                INSERT INTO receivables.credit_notes (id, invoice_id, customer_id, kind, net_amount, tax_amount, total, tax_split,
                    reason, status, requested_by, requested_name)
                VALUES (:id, :inv, :cust, :kind, :net, :tax, :total, CAST(:split AS jsonb), :reason, 'REQUESTED', :by, :name)
                """).param("id", id).param("inv", invoiceId).param("cust", inv.customerId()).param("kind", kind)
                .param("net", total.subtract(tax)).param("tax", tax).param("total", total).param("split", json.write(split))
                .param("reason", reason.trim()).param("by", u.id()).param("name", u.label()).update();
        audit.record("credit_note.requested", "credit_note", id, null,
                Map.of("invoiceNo", inv.invoiceNo(), "kind", kind, "total", total.toPlainString(), "reason", reason));
        ApprovalsApi.Ticket t = approvals.submit(ApprovalsApi.Submission.of(ActionTypes.CREDIT_NOTE, "credit_note", id,
                inv.invoiceNo(), total, ("VOID".equals(kind) ? "Void " : "Credit " + Amounts.moneyText(total) + " on ")
                        + inv.invoiceNo() + ": " + reason, Map.of("invoiceId", invoiceId.toString(), "kind", kind)));
        jdbc.sql("UPDATE receivables.credit_notes SET approval_request_id = :r WHERE id = :id").param("r", t.id()).param("id", id).update();
        return id;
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
                SELECT invoice_id, customer_id, kind, net_amount, tax_amount, total, tax_split::text AS tax_split, status
                FROM receivables.credit_notes WHERE id = :id FOR UPDATE
                """).param("id", d.subjectId()).query().singleRow();
        if (!"REQUESTED".equals(cn.get("status"))) {
            throw new BusinessRuleException("NOT_REQUESTED", "This credit note has already been decided.");
        }
        UUID invoiceId = (UUID) cn.get("invoice_id");
        InvoiceBalance inv = billing.lockForSettlement(invoiceId);
        BigDecimal total = (BigDecimal) cn.get("total");
        String kind = (String) cn.get("kind");
        if (total.compareTo(inv.balance()) > 0) {
            throw new BusinessRuleException("BALANCE_CHANGED", "The invoice balance changed since the request; it is now "
                    + Amounts.moneyText(inv.balance()) + ". Reject this request and ask again.");
        }
        if ("VOID".equals(kind) && inv.paidTotal().signum() > 0) {
            throw new BusinessRuleException("PAID_SINCE", "The invoice has been paid since the request, so it can no longer be voided.");
        }
        CustomerView customer = customers.get(inv.customerId());
        LocalDate today = clock.today();
        String no = numbers.next("CN", today.getYear());
        JournalRequest.Builder j = JournalRequest.on(today).source("credit_note", d.subjectId(), no)
                .memo("Credit note " + no + " for " + inv.invoiceNo() + ("VOID".equals(kind) ? " (void)" : "") + " · " + customer.name())
                .debit(AccountPurpose.SALES_RETURNS, (BigDecimal) cn.get("net_amount")).customer(customer.id());
        for (Map<String, Object> t : json.readList((String) cn.get("tax_split"))) {
            j.debit(String.valueOf(t.get("account")), new BigDecimal(String.valueOf(t.get("amount"))));
        }
        j.credit(AccountPurpose.RECEIVABLES, total).customer(customer.id());
        LedgerApi.PostedEntry e = ledger.post(j.build());
        billing.settle(invoiceId, null, total, null);
        if ("VOID".equals(kind)) {
            billing.voidInvoice(invoiceId, "Voided by credit note " + no);
        }
        jdbc.sql("""
                UPDATE receivables.credit_notes SET cn_no = :no, status = 'APPROVED', decided_by = :by, decided_name = :name,
                  decided_at = now(), decision_note = :note, posted_entry_id = :e, verify_token = :token WHERE id = :id
                """).param("no", no).param("by", d.decidedBy().id()).param("name", d.decidedBy().label())
                .param("note", d.note()).param("e", e.id()).param("token", Ids.newToken()).param("id", d.subjectId()).update();
        audit.record("credit_note.approved", "credit_note", d.subjectId(), Map.of("status", "REQUESTED"),
                Map.of("status", "APPROVED", "cnNo", no, "invoiceNo", inv.invoiceNo(), "total", total.toPlainString(), "entryNo", e.entryNo()));
        audit.record("invoice.credited", "invoice", invoiceId, null, Map.of("cnNo", no, "total", total.toPlainString(), "kind", kind));
        events.publishEvent(new ReceivablesEvents.CreditNoteApproved(Ids.newId(), d.subjectId(), no, invoiceId, inv.invoiceNo(),
                customer.id(), kind, total, clock.now()));
    }

    void rejectCreditNote(ApprovalHandler.Decision d) {
        jdbc.sql("""
                UPDATE receivables.credit_notes SET status = :s, decided_by = :by, decided_name = :name, decided_at = now(),
                  decision_note = :note WHERE id = :id AND status = 'REQUESTED'
                """).param("s", "CANCELLED".equals(d.outcome()) ? "CANCELLED" : "REJECTED").param("by", d.decidedBy().id())
                .param("name", d.decidedBy().label()).param("note", d.note()).param("id", d.subjectId()).update();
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
