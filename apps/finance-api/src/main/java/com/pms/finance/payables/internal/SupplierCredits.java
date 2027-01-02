package com.pms.finance.payables.internal;

import com.pms.finance.approvals.ActionTypes;
import com.pms.finance.approvals.ApprovalHandler;
import com.pms.finance.approvals.ApprovalsApi;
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
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * What reduces a supplier's bill other than a payment: their credit notes (recorded by us as debit notes) and advances
 * paid before the bill. Both go through the finance manager.
 *
 * <p>A debit note: Dr trade payables, Cr the account the bill charged (or purchase price variance) and the input taxes
 * in proportion. An advance: Dr advances to suppliers, Cr bank when paid; applied to a bill, Dr trade payables, Cr advances,
 * never so far that the withholding tax could not still be withheld from the final payment.
 */
@Service
public class SupplierCredits {

    private final JdbcClient jdbc;
    private final LedgerApi ledger;
    private final ApprovalsApi approvals;
    private final NumberSeries numbers;
    private final AuditService audit;
    private final FinanceClock clock;
    private final FinanceProperties properties;
    private final org.springframework.context.ApplicationEventPublisher events;
    private final PaymentVouchers vouchers;

    public SupplierCredits(JdbcClient jdbc, LedgerApi ledger, ApprovalsApi approvals, NumberSeries numbers, AuditService audit,
                           FinanceClock clock, FinanceProperties properties, org.springframework.context.ApplicationEventPublisher events,
                           PaymentVouchers vouchers) {
        this.events = events;
        this.vouchers = vouchers;
        this.jdbc = jdbc;
        this.ledger = ledger;
        this.approvals = approvals;
        this.numbers = numbers;
        this.audit = audit;
        this.clock = clock;
        this.properties = properties;
    }

    /** {@code netAmount} in the bill's currency, before tax; the tax follows the bill's own proportion. */
    public record CreditInput(String supplierCreditRef, BigDecimal netAmount, String reason, String accountCode) {
    }

    public record AdvanceInput(UUID supplierId, String currency, BigDecimal amount, String poRef, String purpose) {
    }

    /* ================================================================ debit notes */

    /** A supplier's credit note against a posted bill, for the finance manager to approve. */
    @Transactional
    public Map<String, Object> createDebitNote(UUID billId, CreditInput in) {
        Map<String, Object> b = lockBill(billId);
        if (!List.of("POSTED", "PART_PAID").contains(b.get("status"))) {
            throw new BusinessRuleException("BILL_NOT_OPEN", "A credit note goes against a posted bill that is not fully paid. "
                    + ("ON_HOLD".equals(b.get("status")) ? "This bill is on hold: record the credit note to release it." : ""));
        }
        refuseInOpenRun(billId);
        if (jdbc.sql("SELECT count(*) FROM payables.debit_notes WHERE bill_id = :b AND status = 'PENDING_APPROVAL'").param("b", billId)
                .query(Long.class).single() > 0) {
            throw new BusinessRuleException("CREDIT_PENDING", "A credit note on this bill is already waiting for approval.");
        }
        Map<String, Object> n = insertNote(b, in, "PENDING_APPROVAL");
        BigDecimal total = (BigDecimal) n.get("total");
        BigDecimal open = open(b);
        if (total.compareTo(open) > 0) {
            throw new BusinessRuleException("CREDIT_TOO_LARGE", "The credit note (" + b.get("currency") + " " + Amounts.moneyText(total)
                    + " with tax) is more than the " + Amounts.moneyText(open) + " still owed on the bill.");
        }
        UUID id = (UUID) n.get("id");
        ApprovalsApi.Ticket t = approvals.submit(ApprovalsApi.Submission.of(ActionTypes.SUPPLIER_DEBIT_NOTE, "debit_note", id,
                n.get("note_no") + " · " + in.supplierCreditRef(), Amounts.money(total.multiply((BigDecimal) b.get("fx_rate"))),
                "Credit note " + in.supplierCreditRef() + " from " + b.get("supplier_name") + " against " + b.get("bill_no") + ": "
                        + b.get("currency") + " " + Amounts.moneyText(total) + ". " + in.reason(),
                Map.of("noteNo", String.valueOf(n.get("note_no")), "billNo", String.valueOf(b.get("bill_no")))));
        jdbc.sql("UPDATE payables.debit_notes SET approval_request_id = :r WHERE id = :id").param("r", t.id()).param("id", id).update();
        return note(id);
    }

    /** A held bill released by the supplier's credit note: the note waits and posts when the bill is approved. */
    Map<String, Object> waitForBill(Map<String, Object> bill, CreditInput in) {
        Map<String, Object> n = insertNote(bill, in, "WAITING_BILL");
        if (((BigDecimal) n.get("total")).compareTo((BigDecimal) bill.get("total")) >= 0) {
            throw new BusinessRuleException("CREDIT_TOO_LARGE", "The credit note would cancel the whole bill: void the bill instead.");
        }
        return n;
    }

    private Map<String, Object> insertNote(Map<String, Object> b, CreditInput in, String status) {
        String ref = in.supplierCreditRef() == null ? "" : in.supplierCreditRef().trim();
        if (ref.isEmpty()) {
            throw new BusinessRuleException("CREDIT_REF_REQUIRED", "Enter the number on the supplier's credit note.");
        }
        if (in.netAmount() == null || in.netAmount().signum() <= 0) {
            throw new BusinessRuleException("AMOUNT_REQUIRED", "Enter the credit note's amount before tax.");
        }
        if (in.reason() == null || in.reason().trim().length() < 3) {
            throw new BusinessRuleException("REASON_REQUIRED", "Say what the credit note is for.");
        }
        if (jdbc.sql("""
                SELECT count(*) FROM payables.debit_notes WHERE supplier_id = :s AND supplier_credit_ref = :r AND status NOT IN ('REJECTED','CANCELLED')
                """).param("s", b.get("supplier_id")).param("r", ref).query(Long.class).single() > 0) {
            throw new BusinessRuleException("DUPLICATE_CREDIT", "Credit note " + ref + " from this supplier is already recorded.");
        }
        UUID billId = (UUID) b.get("id");
        BigDecimal net = Amounts.money(in.netAmount());
        BigDecimal subtotal = (BigDecimal) b.get("subtotal");
        BigDecimal tax = subtotal.signum() == 0 ? Amounts.ZERO
                : Amounts.money(net.multiply((BigDecimal) b.get("tax_total")).divide(subtotal, 10, RoundingMode.HALF_UP));
        String account = in.accountCode() != null && !in.accountCode().isBlank() ? in.accountCode().trim() : defaultAccount(billId);
        UUID id = Ids.newId();
        LocalDate today = clock.today();
        CurrentUser u = CurrentUserProvider.current();
        String no = numbers.next("SDN", today.getYear());
        jdbc.sql("""
                INSERT INTO payables.debit_notes (id, note_no, supplier_id, bill_id, supplier_credit_ref, note_date, currency, fx_rate,
                    net_amount, tax_amount, total, account_code, reason, status, created_by, created_name)
                VALUES (:id, :no, :s, :b, :ref, :d, :cur, :rate, :net, :tax, :total, :acct, :reason, :status, :by, :name)
                """).param("id", id).param("no", no).param("s", b.get("supplier_id")).param("b", billId).param("ref", ref)
                .param("d", today).param("cur", b.get("currency")).param("rate", b.get("fx_rate")).param("net", net).param("tax", tax)
                .param("total", net.add(tax)).param("acct", account).param("reason", in.reason().trim()).param("status", status)
                .param("by", u.id()).param("name", u.label()).update();
        audit.record("debit_note.created", "debit_note", id, null, Map.of("noteNo", no, "bill", String.valueOf(b.get("bill_no")),
                "supplierCreditRef", ref, "total", net.add(tax).toPlainString(), "status", status));
        return note(id);
    }

    /** What a credit goes against when no account is chosen: the price variance a valued receipt left, else the bill's first line. */
    private String defaultAccount(UUID billId) {
        boolean ppv = jdbc.sql("SELECT count(*) FROM payables.bill_lines WHERE bill_id = :b AND grn_cost IS NOT NULL").param("b", billId)
                .query(Long.class).single() > 0;
        return ppv ? AccountPurpose.PPV : jdbc.sql("SELECT account_code FROM payables.bill_lines WHERE bill_id = :b ORDER BY line_no LIMIT 1")
                .param("b", billId).query(String.class).single();
    }

    void approvedNote(ApprovalHandler.Decision d) {
        Map<String, Object> n = lockNote(d.subjectId());
        if (!"PENDING_APPROVAL".equals(n.get("status"))) {
            throw new BusinessRuleException("NOT_PENDING", "This credit note is not waiting for approval.");
        }
        post(n, d.decidedBy().label());
    }

    void rejectedNote(ApprovalHandler.Decision d) {
        jdbc.sql("UPDATE payables.debit_notes SET status = 'REJECTED' WHERE id = :id AND status = 'PENDING_APPROVAL'")
                .param("id", d.subjectId()).update();
    }

    /** The credit note that released a held bill, still waiting for the bill to be approved. */
    Map<String, Object> waitingFor(UUID billId) {
        return jdbc.sql("SELECT * FROM payables.debit_notes WHERE bill_id = :b AND status = 'WAITING_BILL'").param("b", billId)
                .query().listOfRows().stream().findFirst().orElse(null);
    }

    void postWaiting(UUID billId, String approvedName) {
        for (UUID id : jdbc.sql("SELECT id FROM payables.debit_notes WHERE bill_id = :b AND status = 'WAITING_BILL' ORDER BY created_at")
                .param("b", billId).query(UUID.class).list()) {
            post(lockNote(id), approvedName);
        }
    }

    void cancelWaiting(UUID billId, String reason) {
        for (UUID id : jdbc.sql("SELECT id FROM payables.debit_notes WHERE bill_id = :b AND status = 'WAITING_BILL'")
                .param("b", billId).query(UUID.class).list()) {
            jdbc.sql("UPDATE payables.debit_notes SET status = 'CANCELLED' WHERE id = :id").param("id", id).update();
            audit.record("debit_note.cancelled", "debit_note", id, Map.of("status", "WAITING_BILL"), Map.of("status", "CANCELLED", "reason", reason));
        }
    }

    private void post(Map<String, Object> n, String approvedName) {
        UUID id = (UUID) n.get("id");
        Map<String, Object> b = lockBill((UUID) n.get("bill_id"));
        BigDecimal total = (BigDecimal) n.get("total");
        BigDecimal open = open(b);
        if (total.compareTo(open) > 0) {
            throw new BusinessRuleException("CREDIT_TOO_LARGE", "Only " + b.get("currency") + " " + Amounts.moneyText(open)
                    + " is still owed on " + b.get("bill_no") + ": the credit note is more than that now.");
        }
        refuseInOpenRun((UUID) b.get("id"));
        BigDecimal rate = (BigDecimal) b.get("fx_rate");
        String currency = (String) b.get("currency");
        UUID supplierId = (UUID) b.get("supplier_id");
        BigDecimal totalBase = Amounts.money(total.multiply(rate));
        BigDecimal netBase = Amounts.money(((BigDecimal) n.get("net_amount")).multiply(rate));
        BigDecimal taxBase = totalBase.subtract(netBase);
        LocalDate date = clock.today();
        JournalRequest.Builder j = JournalRequest.on(date).source("debit_note", id, (String) n.get("note_no"))
                .memo("Supplier credit note " + n.get("supplier_credit_ref") + " · " + b.get("supplier_name") + " · against " + b.get("bill_no"))
                .debit(AccountPurpose.PAYABLES, totalBase).supplier(supplierId).foreign(currency, total, rate)
                .credit((String) n.get("account_code"), netBase).supplier(supplierId).foreign(currency, (BigDecimal) n.get("net_amount"), rate);
        if (taxBase.signum() > 0) {
            List<Map<String, Object>> taxes = jdbc.sql("SELECT input_account, amount FROM payables.bill_taxes WHERE bill_id = :b ORDER BY component")
                    .param("b", b.get("id")).query().listOfRows();
            BigDecimal billTax = taxes.stream().map(t -> (BigDecimal) t.get("amount")).reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal left = taxBase;
            for (int i = 0; i < taxes.size(); i++) {
                Map<String, Object> t = taxes.get(i);
                BigDecimal part = i == taxes.size() - 1 ? left
                        : Amounts.money(taxBase.multiply((BigDecimal) t.get("amount")).divide(billTax, 10, RoundingMode.HALF_UP));
                left = left.subtract(part);
                if (part.signum() > 0) {
                    j.credit((String) t.get("input_account"), part);
                }
            }
        }
        LedgerApi.PostedEntry e = ledger.post(j.build());
        BigDecimal subtotal = (BigDecimal) b.get("subtotal");
        BigDecimal whtAmount = (BigDecimal) b.get("wht_amount");
        BigDecimal whtCut = subtotal.signum() == 0 ? Amounts.ZERO
                : Amounts.money(whtAmount.multiply((BigDecimal) n.get("net_amount")).divide(subtotal, 10, RoundingMode.HALF_UP));
        BigDecimal newWht = whtAmount.subtract(whtCut).max((BigDecimal) b.get("wht_withheld"));
        jdbc.sql("""
                UPDATE payables.bills SET credited_total = credited_total + :t, wht_amount = :wht,
                  status = CASE WHEN paid_total + credited_total + :t >= total THEN 'PAID' ELSE status END WHERE id = :b
                """).param("t", total).param("wht", newWht).param("b", b.get("id")).update();
        jdbc.sql("UPDATE payables.debit_notes SET status = 'POSTED', posted_entry_id = :e, approved_name = :n, approved_at = now() WHERE id = :id")
                .param("e", e.id()).param("n", approvedName).param("id", id).update();
        audit.record("debit_note.posted", "debit_note", id, Map.of("status", n.get("status")),
                Map.of("status", "POSTED", "entryNo", e.entryNo(), "bill", String.valueOf(b.get("bill_no"))));
    }

    public List<Map<String, Object>> notes(UUID supplierId, String status) {
        return jdbc.sql("""
                SELECT n.*, s.name AS supplier_name, b.bill_no, b.supplier_invoice_no FROM payables.debit_notes n
                JOIN payables.suppliers s ON s.id = n.supplier_id JOIN payables.bills b ON b.id = n.bill_id
                WHERE (CAST(:s AS uuid) IS NULL OR n.supplier_id = :s) AND (CAST(:st AS text) IS NULL OR n.status = :st)
                ORDER BY n.created_at DESC, n.id DESC LIMIT 300
                """).param("s", supplierId).param("st", status == null || status.isBlank() ? null : status).query().listOfRows();
    }

    List<Map<String, Object>> notesFor(UUID billId) {
        return jdbc.sql("SELECT * FROM payables.debit_notes WHERE bill_id = :b ORDER BY created_at DESC, id DESC").param("b", billId)
                .query().listOfRows();
    }

    public Map<String, Object> note(UUID id) {
        return jdbc.sql("""
                SELECT n.*, s.name AS supplier_name, b.bill_no, b.supplier_invoice_no FROM payables.debit_notes n
                JOIN payables.suppliers s ON s.id = n.supplier_id JOIN payables.bills b ON b.id = n.bill_id WHERE n.id = :id
                """).param("id", id).query().listOfRows().stream().findFirst().orElseThrow(() -> NotFoundException.of("Credit note", id));
    }

    private Map<String, Object> lockNote(UUID id) {
        jdbc.sql("SELECT id FROM payables.debit_notes WHERE id = :id FOR UPDATE").param("id", id).query(UUID.class).optional()
                .orElseThrow(() -> NotFoundException.of("Credit note", id));
        return note(id);
    }

    /* ================================================================ advances */

    /** An advance to a supplier, for the finance manager to approve. */
    @Transactional
    public Map<String, Object> createAdvance(AdvanceInput in) {
        Map<String, Object> s = jdbc.sql("SELECT id, name, currency, status FROM payables.suppliers WHERE id = :id").param("id", in.supplierId())
                .query().listOfRows().stream().findFirst().orElseThrow(() -> NotFoundException.of("Supplier", in.supplierId()));
        if (!"ACTIVE".equals(s.get("status"))) {
            throw new BusinessRuleException("SUPPLIER_NOT_ACTIVE", s.get("name") + " is not an active supplier.");
        }
        if (in.amount() == null || in.amount().signum() <= 0) {
            throw new BusinessRuleException("AMOUNT_REQUIRED", "Enter the amount to advance.");
        }
        if (in.purpose() == null || in.purpose().trim().length() < 3) {
            throw new BusinessRuleException("PURPOSE_REQUIRED", "Say what the advance is for, for example the order it secures.");
        }
        String currency = in.currency() != null && !in.currency().isBlank() ? in.currency().trim().toUpperCase() : (String) s.get("currency");
        BigDecimal amount = Amounts.money(in.amount());
        UUID id = Ids.newId();
        CurrentUser u = CurrentUserProvider.current();
        String no = numbers.next("ADV", clock.today().getYear());
        jdbc.sql("""
                INSERT INTO payables.advances (id, advance_no, supplier_id, currency, amount, po_ref, purpose, status, created_by, created_name)
                VALUES (:id, :no, :s, :cur, :amt, :po, :purpose, 'PENDING_APPROVAL', :by, :name)
                """).param("id", id).param("no", no).param("s", in.supplierId()).param("cur", currency).param("amt", amount)
                .param("po", in.poRef() == null || in.poRef().isBlank() ? null : in.poRef().trim()).param("purpose", in.purpose().trim())
                .param("by", u.id()).param("name", u.label()).update();
        audit.record("advance.requested", "advance", id, null, Map.of("advanceNo", no, "supplier", String.valueOf(s.get("name")),
                "amount", amount.toPlainString(), "currency", currency));
        BigDecimal base = Amounts.money(amount.multiply(ledger.fxRate(currency, clock.today())));
        ApprovalsApi.Ticket t = approvals.submit(ApprovalsApi.Submission.of(ActionTypes.SUPPLIER_ADVANCE, "advance", id, no, base,
                "Advance to " + s.get("name") + ": " + currency + " " + Amounts.moneyText(amount) + " for " + in.purpose().trim(),
                Map.of("advanceNo", no)));
        jdbc.sql("UPDATE payables.advances SET approval_request_id = :r WHERE id = :id").param("r", t.id()).param("id", id).update();
        vouchers.openAdvance(id);
        return advance(id);
    }

    void approvedAdvance(ApprovalHandler.Decision d) {
        jdbc.sql("UPDATE payables.advances SET status = 'APPROVED', approved_name = :n, approved_at = now() WHERE id = :id AND status = 'PENDING_APPROVAL'")
                .param("n", d.decidedBy().label()).param("id", d.subjectId()).update();
    }

    void rejectedAdvance(ApprovalHandler.Decision d) {
        jdbc.sql("UPDATE payables.advances SET status = 'REJECTED' WHERE id = :id AND status = 'PENDING_APPROVAL'")
                .param("id", d.subjectId()).update();
    }

    /** The approved advance was paid: Dr advances to suppliers, Cr bank, at the day's rate. */
    @Transactional
    public Map<String, Object> markAdvancePaid(UUID id, String reference) {
        Map<String, Object> a = lockAdvance(id);
        if (!"APPROVED".equals(a.get("status"))) {
            throw new BusinessRuleException("ADVANCE_NOT_APPROVED", "Only an approved advance can be paid.");
        }
        if (reference == null || reference.isBlank()) {
            throw new BusinessRuleException("REFERENCE_REQUIRED", "Enter the bank or transfer reference.");
        }
        LocalDate today = clock.today();
        String currency = (String) a.get("currency");
        BigDecimal amount = (BigDecimal) a.get("amount");
        BigDecimal rate = ledger.fxRate(currency, today);
        BigDecimal base = Amounts.money(amount.multiply(rate));
        UUID supplierId = (UUID) a.get("supplier_id");
        LedgerApi.PostedEntry e = ledger.post(JournalRequest.on(today).source("supplier_advance", id, (String) a.get("advance_no"))
                .memo("Advance " + a.get("advance_no") + " · " + a.get("supplier_name") + " · " + reference.trim())
                .debit(AccountPurpose.SUPPLIER_ADVANCES, base).supplier(supplierId).foreign(currency, amount, rate)
                .credit(properties.baseCurrency().equals(currency) ? AccountPurpose.BANK : AccountPurpose.BANK_USD, base).foreign(currency, amount, rate)
                .build());
        CurrentUser u = CurrentUserProvider.current();
        jdbc.sql("""
                UPDATE payables.advances SET status = 'PAID', fx_rate = :rate, paid_ref = :ref, paid_at = now(), paid_entry_id = :e, paid_name = :n
                WHERE id = :id
                """).param("rate", rate).param("ref", reference.trim()).param("e", e.id()).param("n", u.label()).param("id", id).update();
        audit.record("advance.paid", "advance", id, Map.of("status", "APPROVED"), Map.of("status", "PAID", "entryNo", e.entryNo()));
        events.publishEvent(new com.pms.finance.payables.PayablesApi.SupplierPaymentMade(com.pms.finance.platform.Ids.newId(), "ADVANCE", id, currency));
        return advance(id);
    }

    /**
     * Clears part of a bill from an advance: Dr trade payables at the bill's rate, Cr advances at the advance's rate, the
     * difference to FX. It stops short of the withholding tax still due, so the final payment can still withhold it.
     */
    @Transactional
    public Map<String, Object> applyAdvance(UUID billId, UUID advanceId, BigDecimal amount) {
        Map<String, Object> b = lockBill(billId);
        Map<String, Object> a = lockAdvance(advanceId);
        if (!List.of("POSTED", "PART_PAID").contains(b.get("status"))) {
            throw new BusinessRuleException("BILL_NOT_OPEN", "An advance clears a posted bill that is not fully paid.");
        }
        if (!"PAID".equals(a.get("status"))) {
            throw new BusinessRuleException("ADVANCE_NOT_PAID", "Only an advance that has been paid can be applied.");
        }
        if (!a.get("supplier_id").equals(b.get("supplier_id")) || !a.get("currency").equals(b.get("currency"))) {
            throw new BusinessRuleException("ADVANCE_MISMATCH", "The advance must be to the same supplier, in the bill's currency.");
        }
        refuseInOpenRun(billId);
        if (amount == null || amount.signum() <= 0) {
            throw new BusinessRuleException("AMOUNT_REQUIRED", "Enter the amount to apply.");
        }
        BigDecimal amt = Amounts.money(amount);
        BigDecimal advanceOpen = ((BigDecimal) a.get("amount")).subtract((BigDecimal) a.get("applied_total"));
        BigDecimal whtDue = ((BigDecimal) b.get("wht_amount")).subtract((BigDecimal) b.get("wht_withheld"));
        BigDecimal limit = open(b).subtract(whtDue);
        if (amt.compareTo(advanceOpen) > 0) {
            throw new BusinessRuleException("ADVANCE_TOO_SMALL", "Only " + a.get("currency") + " " + Amounts.moneyText(advanceOpen)
                    + " of " + a.get("advance_no") + " is left to apply.");
        }
        if (amt.compareTo(limit) > 0) {
            throw new BusinessRuleException("WHT_STILL_DUE", "At most " + b.get("currency") + " " + Amounts.moneyText(limit.max(Amounts.ZERO))
                    + " can come from the advance: the final payment withholds the " + Amounts.moneyText(whtDue) + " withholding tax.");
        }
        String currency = (String) b.get("currency");
        BigDecimal billRate = (BigDecimal) b.get("fx_rate");
        BigDecimal advRate = (BigDecimal) a.get("fx_rate");
        BigDecimal apBase = Amounts.money(amt.multiply(billRate));
        BigDecimal advBase = Amounts.money(amt.multiply(advRate));
        BigDecimal diff = apBase.subtract(advBase);
        UUID supplierId = (UUID) b.get("supplier_id");
        JournalRequest.Builder j = JournalRequest.on(clock.today()).source("advance_applied", advanceId, (String) b.get("bill_no"))
                .memo("Advance " + a.get("advance_no") + " applied to " + b.get("bill_no") + " · " + b.get("supplier_name"))
                .debit(AccountPurpose.PAYABLES, apBase).supplier(supplierId).foreign(currency, amt, billRate)
                .credit(AccountPurpose.SUPPLIER_ADVANCES, advBase).supplier(supplierId).foreign(currency, amt, advRate);
        if (diff.signum() > 0) {
            j.credit(AccountPurpose.FX_GAIN, diff);
        } else if (diff.signum() < 0) {
            j.debit(AccountPurpose.FX_LOSS, diff.negate());
        }
        LedgerApi.PostedEntry e = ledger.post(j.build());
        CurrentUser u = CurrentUserProvider.current();
        jdbc.sql("""
                INSERT INTO payables.advance_applications (id, advance_id, bill_id, amount, base_amount, entry_id, applied_by, applied_name)
                VALUES (:id, :a, :b, :amt, :base, :e, :by, :name)
                """).param("id", Ids.newId()).param("a", advanceId).param("b", billId).param("amt", amt).param("base", apBase)
                .param("e", e.id()).param("by", u.id()).param("name", u.label()).update();
        jdbc.sql("""
                UPDATE payables.bills SET paid_total = paid_total + :amt, advance_applied = advance_applied + :amt,
                  status = CASE WHEN paid_total + :amt + credited_total >= total THEN 'PAID' ELSE 'PART_PAID' END WHERE id = :b
                """).param("amt", amt).param("b", billId).update();
        jdbc.sql("""
                UPDATE payables.advances SET applied_total = applied_total + :amt,
                  status = CASE WHEN applied_total + :amt >= amount THEN 'CLOSED' ELSE status END WHERE id = :a
                """).param("amt", amt).param("a", advanceId).update();
        audit.record("advance.applied", "bill", billId, null, Map.of("advanceNo", String.valueOf(a.get("advance_no")),
                "amount", amt.toPlainString(), "entryNo", e.entryNo()));
        return advance(advanceId);
    }

    public List<Map<String, Object>> advances(UUID supplierId, String status) {
        return jdbc.sql("""
                SELECT a.*, s.name AS supplier_name, a.amount - a.applied_total AS open_amount FROM payables.advances a
                JOIN payables.suppliers s ON s.id = a.supplier_id
                WHERE (CAST(:s AS uuid) IS NULL OR a.supplier_id = :s) AND (CAST(:st AS text) IS NULL OR a.status = :st)
                ORDER BY a.created_at DESC, a.id DESC LIMIT 300
                """).param("s", supplierId).param("st", status == null || status.isBlank() ? null : status).query().listOfRows();
    }

    public Map<String, Object> advance(UUID id) {
        Map<String, Object> a = jdbc.sql("""
                SELECT a.*, s.name AS supplier_name, a.amount - a.applied_total AS open_amount FROM payables.advances a
                JOIN payables.suppliers s ON s.id = a.supplier_id WHERE a.id = :id
                """).param("id", id).query().listOfRows().stream().findFirst().orElseThrow(() -> NotFoundException.of("Advance", id));
        Map<String, Object> out = new LinkedHashMap<>(a);
        out.put("applications", jdbc.sql("""
                SELECT x.id, x.amount, x.base_amount, x.applied_name, x.applied_at, b.id AS bill_id, b.bill_no, b.supplier_invoice_no
                FROM payables.advance_applications x JOIN payables.bills b ON b.id = x.bill_id WHERE x.advance_id = :id ORDER BY x.applied_at
                """).param("id", id).query().listOfRows());
        return out;
    }

    List<Map<String, Object>> openAdvances(UUID supplierId, String currency) {
        return jdbc.sql("""
                SELECT id, advance_no, amount, applied_total, amount - applied_total AS open_amount, paid_at FROM payables.advances
                WHERE supplier_id = :s AND currency = :c AND status = 'PAID' ORDER BY paid_at
                """).param("s", supplierId).param("c", currency).query().listOfRows();
    }

    List<Map<String, Object>> applicationsFor(UUID billId) {
        return jdbc.sql("""
                SELECT x.id, x.amount, x.base_amount, x.applied_name, x.applied_at, a.id AS advance_id, a.advance_no
                FROM payables.advance_applications x JOIN payables.advances a ON a.id = x.advance_id WHERE x.bill_id = :b ORDER BY x.applied_at
                """).param("b", billId).query().listOfRows();
    }

    private Map<String, Object> lockAdvance(UUID id) {
        jdbc.sql("SELECT id FROM payables.advances WHERE id = :id FOR UPDATE").param("id", id).query(UUID.class).optional()
                .orElseThrow(() -> NotFoundException.of("Advance", id));
        return advance(id);
    }

    /* ================================================================ shared */

    private Map<String, Object> lockBill(UUID id) {
        jdbc.sql("SELECT id FROM payables.bills WHERE id = :id FOR UPDATE").param("id", id).query(UUID.class).optional()
                .orElseThrow(() -> NotFoundException.of("Bill", id));
        return jdbc.sql("SELECT b.*, s.name AS supplier_name FROM payables.bills b JOIN payables.suppliers s ON s.id = b.supplier_id WHERE b.id = :id")
                .param("id", id).query().singleRow();
    }

    private static BigDecimal open(Map<String, Object> b) {
        return ((BigDecimal) b.get("total")).subtract((BigDecimal) b.get("paid_total")).subtract((BigDecimal) b.get("credited_total"));
    }

    /** A bill in a payment run not yet paid would be paid in full: the run is finished (or rejected) first. */
    private void refuseInOpenRun(UUID billId) {
        String run = jdbc.sql("""
                SELECT r.run_no FROM payables.payment_run_items i JOIN payables.payment_runs r ON r.id = i.run_id
                WHERE i.bill_id = :b AND i.status = 'PENDING' AND r.status NOT IN ('REJECTED','COMPLETED','CANCELLED') LIMIT 1
                """).param("b", billId).query(String.class).optional().orElse(null);
        if (run != null) {
            throw new BusinessRuleException("BILL_IN_RUN", "This bill is in payment run " + run + ": wait until it is paid or the run is rejected.");
        }
    }

    @Component
    static class DebitNoteApproval implements ApprovalHandler {
        private final SupplierCredits s;

        DebitNoteApproval(SupplierCredits s) {
            this.s = s;
        }

        @Override
        public String actionType() {
            return ActionTypes.SUPPLIER_DEBIT_NOTE;
        }

        @Override
        public void approved(Decision d) {
            s.approvedNote(d);
        }

        @Override
        public void rejected(Decision d) {
            s.rejectedNote(d);
        }
    }

    @Component
    static class AdvanceApproval implements ApprovalHandler {
        private final SupplierCredits s;

        AdvanceApproval(SupplierCredits s) {
            this.s = s;
        }

        @Override
        public String actionType() {
            return ActionTypes.SUPPLIER_ADVANCE;
        }

        @Override
        public void approved(Decision d) {
            s.approvedAdvance(d);
        }

        @Override
        public void rejected(Decision d) {
            s.rejectedAdvance(d);
        }
    }
}
