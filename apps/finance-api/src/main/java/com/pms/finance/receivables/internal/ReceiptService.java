package com.pms.finance.receivables.internal;

import com.pms.finance.approvals.ActionTypes;
import com.pms.finance.approvals.ApprovalHandler;
import com.pms.finance.approvals.ApprovalsApi;
import com.pms.finance.billing.BillingApi;
import com.pms.finance.billing.BillingApi.InvoiceBalance;
import com.pms.finance.customers.CustomersApi;
import com.pms.finance.customers.CustomersApi.CustomerView;
import com.pms.finance.ledger.AccountPurpose;
import com.pms.finance.ledger.JournalRequest;
import com.pms.finance.ledger.LedgerApi;
import com.pms.finance.pricing.PricingApi;
import com.pms.finance.platform.Amounts;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.NumberSeries;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.receivables.ReceivablesApi;
import com.pms.finance.receivables.ReceivablesEvents;
import java.math.BigDecimal;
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
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ReceiptService implements ReceivablesApi, ApprovalHandler {

    /** Golden Cement Ghana Ltd, in front of every receipt number. */
    static final String RECEIPT_PREFIX = NumberSeries.COMPANY_PREFIX;

    static final Map<String, String> METHOD_ACCOUNT = Map.of(
            "CASH", AccountPurpose.CASH,
            "BANK_TRANSFER", AccountPurpose.BANK,
            "CHEQUE", AccountPurpose.BANK,
            "MTN_MOMO", AccountPurpose.MOMO_MTN,
            "TELECEL_CASH", AccountPurpose.MOMO_TELECEL,
            "AT_MONEY", AccountPurpose.MOMO_AT,
            "CARD", AccountPurpose.CARD_CLEARING,
            // a withholding certificate received on its own: no money moves (amount 0), the amount withheld settles
            "WITHHOLDING", AccountPurpose.WHT_RECEIVABLE);

    private final JdbcClient jdbc;
    private final BillingApi billing;
    private final CustomersApi customers;
    private final LedgerApi ledger;
    private final ApprovalsApi approvals;
    private final NumberSeries numbers;
    private final AuditService audit;
    private final FinanceClock clock;
    private final ApplicationEventPublisher events;
    private final CreditApplications credit;
    private final PricingApi pricing;

    public ReceiptService(JdbcClient jdbc, BillingApi billing, CustomersApi customers, LedgerApi ledger,
                          ApprovalsApi approvals, NumberSeries numbers, AuditService audit, FinanceClock clock,
                          ApplicationEventPublisher events, CreditApplications credit, PricingApi pricing) {
        this.credit = credit;
        this.pricing = pricing;
        this.jdbc = jdbc;
        this.billing = billing;
        this.customers = customers;
        this.ledger = ledger;
        this.approvals = approvals;
        this.numbers = numbers;
        this.audit = audit;
        this.clock = clock;
        this.events = events;
    }

    /* ================================================================ receipts */

    @Override
    @Transactional
    public ReceiptResult recordReceipt(RecordReceipt c) {
        CustomerView customer = customers.get(c.customerId());
        String method = c.method() == null ? "" : c.method().toUpperCase();
        if (!METHOD_ACCOUNT.containsKey(method)) {
            throw new BusinessRuleException("BAD_METHOD", "Choose how the customer paid: " + String.join(", ", METHOD_ACCOUNT.keySet()));
        }
        BigDecimal amount = Amounts.money(c.amount());
        BigDecimal wht = Amounts.money(c.whtAmount());
        BigDecimal vatwh = Amounts.money(c.vatWithheldAmount());
        if (amount.signum() < 0 || wht.signum() < 0 || vatwh.signum() < 0) {
            throw new BusinessRuleException("NEGATIVE", "Amounts cannot be negative.");
        }
        BigDecimal settled = amount.add(wht).add(vatwh);
        if (settled.signum() <= 0) {
            throw new BusinessRuleException("AMOUNT_REQUIRED", "Enter the amount received.");
        }
        if ("WITHHOLDING".equals(method) && (amount.signum() != 0 || wht.add(vatwh).signum() <= 0)) {
            throw new BusinessRuleException("WITHHOLDING_ONLY", "A withholding certificate settles only the amount withheld: no money is received with it.");
        }
        String reference = c.reference() == null || c.reference().isBlank() ? null : c.reference().trim();
        if (!"CASH".equals(method) && reference == null) {
            throw new BusinessRuleException("REFERENCE_REQUIRED", "Enter the transaction reference for this " + method.toLowerCase().replace('_', ' ') + ".");
        }
        if (wht.signum() > 0) {
            LocalDate on = c.receivedAt() != null ? c.receivedAt().atZoneSameInstant(clock.zone()).toLocalDate() : clock.today();
            Optional<PricingApi.WhtExemption> exempt = pricing.whtExemption(on);
            if (exempt.isPresent()) {
                throw new BusinessRuleException("WHT_EXEMPT", "Golden Cement is exempt from withholding tax until "
                        + exempt.get().validTo().format(java.time.format.DateTimeFormatter.ofPattern("d MMMM yyyy"))
                        + " (certificate " + exempt.get().certificateNo() + "): receive the full amount, with no tax withheld.");
            }
            if (!customer.whtAgent()) {
                throw new BusinessRuleException("NOT_WHT_AGENT", customer.name() + " is not marked as a withholding tax agent.");
            }
            if (c.whtCertificateNo() == null || c.whtCertificateNo().isBlank()) {
                throw new BusinessRuleException("WHT_CERT_REQUIRED", "Enter the withholding tax certificate number.");
            }
        }
        if (vatwh.signum() > 0) {
            if (!customer.vatWithholdingAgent()) {
                throw new BusinessRuleException("NOT_VAT_WH_AGENT", customer.name() + " is not a VAT withholding agent.");
            }
            if (c.vatWithholdingCertificateNo() == null || c.vatWithholdingCertificateNo().isBlank()) {
                throw new BusinessRuleException("VAT_WH_CERT_REQUIRED", "Enter the withholding VAT credit certificate number.");
            }
        }
        if (c.paymentId() != null) {
            jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended(:key,0))").param("key","receipt-payment:"+c.paymentId()).query().listOfRows();
            Optional<Map<String, Object>> existing = jdbc.sql("SELECT id, receipt_no FROM receivables.receipts WHERE payment_id = :p")
                    .param("p", c.paymentId()).query().listOfRows().stream().findFirst();
            if (existing.isPresent()) {
                UUID id = (UUID) existing.get().get("id");
                Receipt r = receipt(id);
                if(!customer.id().equals(r.customerId())||!method.equals(r.method())||amount.compareTo(r.amount())!=0||settled.compareTo(r.settledAmount())!=0||!java.util.Objects.equals(reference==null?null:reference.toUpperCase(java.util.Locale.ROOT),r.reference()==null?null:r.reference().trim().toUpperCase(java.util.Locale.ROOT)))
                    throw new BusinessRuleException("PAYMENT_ID_CONFLICT","This payment ID was already recorded with different customer or payment details.");
                return new ReceiptResult(id, r.receiptNo(), r.settledAmount(), r.applied(), r.settledAmount().subtract(r.applied()),
                        List.of(), true);
            }
        }
        if(reference!=null)jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended(:key,0))").param("key","receipt-reference:"+method+":"+reference.toUpperCase(java.util.Locale.ROOT)).query().listOfRows();
        if (reference != null && jdbc.sql("SELECT count(*) FROM receivables.receipts WHERE method = :m AND upper(trim(reference)) = upper(:r) AND status = 'POSTED'")
                .param("m", method).param("r", reference).query(Long.class).single() > 0) {
            throw new BusinessRuleException("DUPLICATE_REFERENCE", "Reference " + reference + " has already been receipted.");
        }
        OffsetDateTime receivedAt = c.receivedAt() != null ? c.receivedAt() : clock.now();
        LocalDate date = receivedAt.atZoneSameInstant(clock.zone()).toLocalDate();
        UUID id = Ids.newId();
        // GCGL-RCT-2026-000170: Golden Cement Ghana Ltd's receipts, counted on in the same RCT series as before.
        String no = RECEIPT_PREFIX + numbers.next("RCT", date.getYear());
        CurrentUser user = CurrentUserProvider.current();
        jdbc.sql("""
                INSERT INTO receivables.receipts (id, receipt_no, customer_id, method, amount, wht_amount, wht_certificate_no,
                    vat_withheld_amount, vat_withholding_certificate_no, settled_amount, reference, payer_name, received_at,
                    payment_id, ledger_account, note, status, verify_token, cashier_id, cashier_name)
                VALUES (:id, :no, :cust, :method, :amount, :wht, :whtCert, :vatwh, :vatwhCert, :settled, :ref, :payer, :at,
                    :payment, :acct, :note, 'POSTED', :token, :by, :byName)
                """)
                .param("id", id).param("no", no).param("cust", customer.id()).param("method", method)
                .param("amount", amount).param("wht", wht).param("whtCert", trim(c.whtCertificateNo()))
                .param("vatwh", vatwh).param("vatwhCert", trim(c.vatWithholdingCertificateNo()))
                .param("settled", settled).param("ref", reference).param("payer", trim(c.payerName()))
                .param("at", receivedAt).param("payment", c.paymentId()).param("acct", trim(c.ledgerAccount()))
                .param("note", trim(c.note())).param("token", Ids.newToken())
                .param("by", user.id()).param("byName", user.label())
                .update();

        List<Allocation> applied = allocate(customer.id(), settled, c.allocations(), id, "RECEIPT");
        BigDecimal appliedTotal = Amounts.sum(applied, Allocation::amount);
        BigDecimal unapplied = settled.subtract(appliedTotal);

        String cashAccount = c.ledgerAccount() != null && !c.ledgerAccount().isBlank() ? c.ledgerAccount() : METHOD_ACCOUNT.get(method);
        JournalRequest.Builder j = JournalRequest.on(date).source("receipt", id, no)
                .memo("Receipt " + no + " · " + customer.name() + " · " + method.replace('_', ' ').toLowerCase()
                        + (reference != null ? " " + reference : ""))
                .debit(cashAccount, amount)
                .debit(AccountPurpose.WHT_RECEIVABLE, wht).customer(customer.id())
                .debit(AccountPurpose.VAT_WITHHELD_RECEIVABLE, vatwh).customer(customer.id())
                .credit(AccountPurpose.RECEIVABLES, appliedTotal).customer(customer.id())
                .credit(AccountPurpose.CUSTOMER_DEPOSITS, unapplied).customer(customer.id());
        LedgerApi.PostedEntry entry = ledger.post(j.build());
        jdbc.sql("UPDATE receivables.receipts SET posted_entry_id = :e WHERE id = :id").param("e", entry.id()).param("id", id).update();
        audit.record("receipt.recorded", "receipt", id, null, Map.of("receiptNo", no, "customer", customer.code(),
                "method", method, "amount", amount.toPlainString(), "settled", settled.toPlainString(),
                "applied", appliedTotal.toPlainString(), "entryNo", entry.entryNo()));
        events.publishEvent(new ReceivablesEvents.ReceiptPosted(Ids.newId(), id, no, customer.id(), method, amount, settled,
                appliedTotal, unapplied, c.paymentId(), clock.now()));
        events.publishEvent(new ReceivablesEvents.DepositsChanged(customer.id()));
        return new ReceiptResult(id, no, settled, appliedTotal, unapplied, applied, false);
    }

    /**
     * Applies up to {@code available} to the customer's open invoices: the split given, or oldest
     * first. Settles each invoice and records the allocation rows. Inside the caller's transaction.
     */
    List<Allocation> allocate(UUID customerId, BigDecimal available, List<Allocation> split, UUID receiptId, String kind) {
        List<InvoiceBalance> open = billing.openInvoices(customerId, true);
        Map<UUID, InvoiceBalance> byId = new LinkedHashMap<>();
        open.forEach(i -> byId.put(i.id(), i));
        List<Allocation> plan = new ArrayList<>();
        if (split == null) {
            BigDecimal left = available;
            for (InvoiceBalance inv : open) {
                if (left.signum() <= 0) {
                    break;
                }
                BigDecimal take = Amounts.min(left, inv.balance());
                if (take.signum() > 0) {
                    plan.add(new Allocation(inv.id(), take));
                    left = left.subtract(take);
                }
            }
        } else {
            for (Allocation a : split) {
                BigDecimal amt = Amounts.money(a.amount());
                if (amt.signum() <= 0) {
                    continue;
                }
                InvoiceBalance inv = byId.get(a.invoiceId());
                if (inv == null) {
                    throw new BusinessRuleException("NOT_OPEN", "An invoice in the allocation is not open for this customer.");
                }
                if (amt.compareTo(inv.balance()) > 0) {
                    throw new BusinessRuleException("OVER_ALLOCATED",
                            "More than the " + Amounts.moneyText(inv.balance()) + " owed on " + inv.invoiceNo() + " was allocated.");
                }
                plan.add(new Allocation(inv.id(), amt));
            }
            if (Amounts.sum(plan, Allocation::amount).compareTo(available) > 0) {
                throw new BusinessRuleException("OVER_PAYMENT", "The allocation is more than the amount available ("
                        + Amounts.moneyText(available) + ").");
            }
        }
        CurrentUser user = CurrentUserProvider.current();
        for (Allocation a : plan) {
            billing.settle(a.invoiceId(), a.amount(), null, null);
            jdbc.sql("""
                    INSERT INTO receivables.allocations (id, receipt_id, invoice_id, customer_id, kind, amount, created_by, created_name)
                    VALUES (:id, :r, :i, :c, :k, :a, :by, :name)
                    """).param("id", Ids.newId()).param("r", receiptId).param("i", a.invoiceId()).param("c", customerId)
                    .param("k", kind).param("a", a.amount()).param("by", user.id()).param("name", user.label()).update();
        }
        return plan;
    }

    @Override
    @Transactional
    public BigDecimal applyDeposits(UUID customerId, List<Allocation> split) {
        CustomerView customer = customers.get(customerId);
        // serialise applications for one customer so two cannot spend the same credit
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtext(:k))").param("k", "deposits:" + customerId).query().listOfRows();
        BigDecimal available = depositBalance(customerId);
        if (available.signum() <= 0) {
            if (split != null && !split.isEmpty()) {
                throw new BusinessRuleException("NO_CREDIT", customer.name() + " has no unused credit to apply.");
            }
            return Amounts.ZERO;
        }
        List<Allocation> applied = allocate(customerId, available, split, null, "DEPOSIT");
        BigDecimal total = Amounts.sum(applied, Allocation::amount);
        if (total.signum() == 0) {
            return total;
        }
        LocalDate today = clock.today();
        LedgerApi.PostedEntry e = ledger.post(JournalRequest.on(today).source("credit_application", customerId, customer.code())
                .memo("Customer credit applied · " + customer.name())
                .debit(AccountPurpose.CUSTOMER_DEPOSITS, total).customer(customerId)
                .credit(AccountPurpose.RECEIVABLES, total).customer(customerId)
                .build());
        audit.record("credit.applied", "customer", customerId, null, Map.of("amount", total.toPlainString(), "entryNo", e.entryNo(),
                "invoices", applied.stream().map(a -> a.invoiceId() + "=" + a.amount()).toList()));
        events.publishEvent(new ReceivablesEvents.DepositsChanged(customerId));
        return total;
    }

    @Override
    public BigDecimal depositBalance(UUID customerId) {
        return ledger.balance(AccountPurpose.CUSTOMER_DEPOSITS, customerId, null, null);
    }

    /** Money on the customer's account at the end of {@code asAt}. */
    public BigDecimal depositBalance(UUID customerId, java.time.LocalDate asAt) {
        return ledger.balance(AccountPurpose.CUSTOMER_DEPOSITS, customerId, null, asAt);
    }

    @Override
    public AppliedBatch applyCredit(UUID customerId, List<CreditLine> lines, BigDecimal cap, String strategy, boolean auto) {
        return credit.apply(customerId, lines, cap, strategy, auto);
    }

    @Override
    public void undoCreditBatch(UUID batchId, String reason) {
        credit.undo(batchId, reason);
    }

    @Override
    public List<CreditSource> creditSources(UUID customerId) {
        return credit.sources(customerId);
    }

    /* ================================================================ reversal (dishonoured cheque, wrong receipt) */

    @Transactional
    public ApprovalsApi.Ticket requestReversal(UUID receiptId, String reason) {
        Receipt r = receipt(receiptId);
        if (!"POSTED".equals(r.status())) {
            throw new BusinessRuleException("NOT_POSTED", "Receipt " + r.receiptNo() + " is " + r.status().toLowerCase() + ".");
        }
        if (reason == null || reason.trim().length() < 5) {
            throw new BusinessRuleException("REASON_REQUIRED", "Say why the receipt is reversed (for example: cheque returned unpaid).");
        }
        boolean pending = jdbc.sql("""
                SELECT count(*) FROM approvals.requests WHERE subject_id = :id AND action_type = 'RECEIPT_REVERSAL' AND status = 'PENDING'
                """).param("id", receiptId).query(Long.class).single() > 0;
        if (pending) {
            throw new BusinessRuleException("ALREADY_REQUESTED", "A reversal of this receipt is already waiting for approval.");
        }
        return approvals.submit(ApprovalsApi.Submission.of(ActionTypes.RECEIPT_REVERSAL, "receipt", receiptId, r.receiptNo(),
                r.settledAmount(), "Reverse receipt " + r.receiptNo() + " (" + r.customerName() + "): " + reason,
                Map.of("reason", reason)));
    }

    @Override
    public String actionType() {
        return ActionTypes.RECEIPT_REVERSAL;
    }

    @Override
    public void approved(Decision d) {
        UUID receiptId = d.subjectId();
        Map<String, Object> row = jdbc.sql("SELECT status, posted_entry_id, customer_id, receipt_no FROM receivables.receipts WHERE id = :id FOR UPDATE")
                .param("id", receiptId).query().singleRow();
        if (!"POSTED".equals(row.get("status"))) {
            throw new BusinessRuleException("NOT_POSTED", "This receipt is no longer posted.");
        }
        List<Map<String, Object>> allocs = jdbc.sql("""
                SELECT id, invoice_id, amount FROM receivables.allocations WHERE receipt_id = :r AND reversed_at IS NULL
                """).param("r", receiptId).query().listOfRows();
        for (Map<String, Object> a : allocs) {
            billing.settle((UUID) a.get("invoice_id"), ((BigDecimal) a.get("amount")).negate(), null, null);
            jdbc.sql("UPDATE receivables.allocations SET reversed_at = now() WHERE id = :id").param("id", a.get("id")).update();
        }
        String reason = String.valueOf(d.payload().get("reason"));
        LedgerApi.PostedEntry e = ledger.reverse((UUID) row.get("posted_entry_id"), clock.today(),
                "Reversal of receipt " + row.get("receipt_no") + ": " + reason);
        jdbc.sql("""
                UPDATE receivables.receipts SET status = 'REVERSED', reversal_reason = :r, reversed_at = now(), reversal_entry_id = :e
                WHERE id = :id
                """).param("r", reason).param("e", e.id()).param("id", receiptId).update();
        audit.record("receipt.reversed", "receipt", receiptId, Map.of("status", "POSTED"),
                Map.of("status", "REVERSED", "reason", reason, "entryNo", e.entryNo(), "approval", d.requestNo()));
        UUID customerId = (UUID) row.get("customer_id");
        events.publishEvent(new ReceivablesEvents.ReceiptReversed(Ids.newId(), receiptId, (String) row.get("receipt_no"),
                customerId, reason, clock.now()));
        events.publishEvent(new ReceivablesEvents.DepositsChanged(customerId));
    }

    /* ================================================================ refunds paid out */

    @Override
    @Transactional
    public void confirmRefundPayout(UUID refundId, String payoutRef, String method, OffsetDateTime paidAt) {
        Map<String, Object> r = jdbc.sql("SELECT status, amount, customer_id, refund_no FROM receivables.refunds WHERE id = :id FOR UPDATE")
                .param("id", refundId).query().listOfRows().stream().findFirst()
                .orElseThrow(() -> NotFoundException.of("Refund", refundId));
        if ("PAID".equals(r.get("status"))) {
            return;
        }
        if (!"APPROVED".equals(r.get("status"))) {
            throw new BusinessRuleException("NOT_APPROVED", "Only an approved refund can be paid out.");
        }
        String m = method == null ? "BANK_TRANSFER" : method.toUpperCase();
        LocalDate date = paidAt != null ? paidAt.atZoneSameInstant(clock.zone()).toLocalDate() : clock.today();
        BigDecimal amount = (BigDecimal) r.get("amount");
        LedgerApi.PostedEntry e = ledger.post(JournalRequest.on(date).source("refund", refundId, (String) r.get("refund_no"))
                .memo("Refund " + r.get("refund_no") + " paid · " + (payoutRef == null ? "" : payoutRef))
                .debit(AccountPurpose.REFUNDS_PAYABLE, amount).customer((UUID) r.get("customer_id"))
                .credit(METHOD_ACCOUNT.getOrDefault(m, AccountPurpose.BANK), amount)
                .build());
        jdbc.sql("""
                UPDATE receivables.refunds SET status = 'PAID', payout_ref = :ref, paid_at = :at, paid_entry_id = :e WHERE id = :id
                """).param("ref", payoutRef).param("at", paidAt != null ? paidAt : clock.now()).param("e", e.id())
                .param("id", refundId).update();
        audit.record("refund.paid", "refund", refundId, Map.of("status", "APPROVED"),
                Map.of("status", "PAID", "payoutRef", String.valueOf(payoutRef), "entryNo", e.entryNo()));
    }

    /* ================================================================ reads */

    public Receipt receipt(UUID id) {
        return jdbc.sql(RECEIPT_SELECT + " WHERE r.id = :id").param("id", id).query(Receipt.class).optional()
                .orElseThrow(() -> NotFoundException.of("Receipt", id));
    }

    static final String RECEIPT_SELECT = """
            SELECT r.id, r.receipt_no, r.customer_id, c.code AS customer_code, c.name AS customer_name, r.method, r.amount,
                   r.wht_amount, r.wht_certificate_no, r.vat_withheld_amount, r.vat_withholding_certificate_no,
                   r.settled_amount, coalesce((SELECT sum(a.amount) FROM receivables.allocations a
                       WHERE a.receipt_id = r.id AND a.reversed_at IS NULL), 0) AS applied,
                   r.reference, r.payer_name, r.received_at, r.payment_id, r.status, r.reversal_reason, r.cashier_name,
                   r.note, r.document_id, r.verify_token, r.created_at
            FROM receivables.receipts r JOIN customers.customers c ON c.id = r.customer_id""";

    private static String trim(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    public record Receipt(UUID id, String receiptNo, UUID customerId, String customerCode, String customerName,
                          String method, BigDecimal amount, BigDecimal whtAmount, String whtCertificateNo,
                          BigDecimal vatWithheldAmount, String vatWithholdingCertificateNo, BigDecimal settledAmount,
                          BigDecimal applied, String reference, String payerName, OffsetDateTime receivedAt,
                          String paymentId, String status, String reversalReason, String cashierName, String note,
                          UUID documentId, String verifyToken, OffsetDateTime createdAt) {
    }
}
