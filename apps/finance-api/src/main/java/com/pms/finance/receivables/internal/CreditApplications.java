package com.pms.finance.receivables.internal;

import com.pms.finance.billing.BillingApi;
import com.pms.finance.billing.BillingApi.InvoiceBalance;
import com.pms.finance.customers.CustomersApi;
import com.pms.finance.customers.CustomersApi.CustomerView;
import com.pms.finance.ledger.AccountPurpose;
import com.pms.finance.ledger.JournalRequest;
import com.pms.finance.ledger.LedgerApi;
import com.pms.finance.platform.Amounts;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.NumberSeries;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.receivables.ReceivablesApi.AppliedBatch;
import com.pms.finance.receivables.ReceivablesApi.CreditLine;
import com.pms.finance.receivables.ReceivablesApi.CreditSource;
import com.pms.finance.receivables.ReceivablesEvents;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Credit on account applied to invoices in batches: which receipt's money paid which invoice, one journal per batch,
 * and the undo. The cash allocation desk decides what to apply; this keeps the books right.
 */
@Component
class CreditApplications {

    private final JdbcClient jdbc;
    private final BillingApi billing;
    private final CustomersApi customers;
    private final LedgerApi ledger;
    private final NumberSeries numbers;
    private final AuditService audit;
    private final FinanceClock clock;
    private final ApplicationEventPublisher events;

    CreditApplications(JdbcClient jdbc, BillingApi billing, CustomersApi customers, LedgerApi ledger, NumberSeries numbers,
                       AuditService audit, FinanceClock clock, ApplicationEventPublisher events) {
        this.jdbc = jdbc;
        this.billing = billing;
        this.customers = customers;
        this.ledger = ledger;
        this.numbers = numbers;
        this.audit = audit;
        this.clock = clock;
        this.events = events;
    }

    BigDecimal depositBalance(UUID customerId) {
        return ledger.balance(AccountPurpose.CUSTOMER_DEPOSITS, customerId, null, null);
    }

    /**
     * Each posted receipt's money still on account: what it settled, less what it paid when it was recorded and what
     * the desk has paid from it since. The ledger's deposit balance is the truth: money spent without a named receipt
     * (older applications, wallets) is taken from the oldest receipts first, and credit no receipt explains (credit
     * notes, opening balances) is shown as other credit.
     */
    @Transactional(readOnly = true)
    List<CreditSource> sources(UUID customerId) {
        BigDecimal balance = depositBalance(customerId);
        List<Map<String, Object>> rows = jdbc.sql("""
                SELECT r.id, r.receipt_no, r.received_at, r.method, r.reference,
                       r.settled_amount
                         - coalesce((SELECT sum(a.amount) FROM receivables.allocations a
                                     WHERE a.receipt_id = r.id AND a.kind = 'RECEIPT' AND a.reversed_at IS NULL), 0)
                         - coalesce((SELECT sum(a.amount) FROM receivables.allocations a
                                     WHERE a.source_receipt_id = r.id AND a.kind = 'DEPOSIT' AND a.reversed_at IS NULL), 0) AS left_amount
                FROM receivables.receipts r
                WHERE r.customer_id = :c AND r.status = 'POSTED'
                ORDER BY r.received_at, r.receipt_no
                """).param("c", customerId).query().listOfRows();
        List<CreditSource> out = new ArrayList<>();
        BigDecimal named = BigDecimal.ZERO;
        for (Map<String, Object> r : rows) {
            BigDecimal left = Amounts.money((BigDecimal) r.get("left_amount"));
            if (left.signum() > 0) {
                out.add(new CreditSource((UUID) r.get("id"), (String) r.get("receipt_no"), odt(r.get("received_at")),
                        (String) r.get("method"), (String) r.get("reference"), left));
                named = named.add(left);
            }
        }
        if (balance.signum() <= 0) {
            return List.of();
        }
        // More named than the ledger holds: the rest was spent oldest first.
        BigDecimal spent = named.subtract(balance);
        List<CreditSource> kept = new ArrayList<>();
        for (CreditSource s : out) {
            if (spent.signum() > 0) {
                BigDecimal take = Amounts.min(spent, s.amount());
                spent = spent.subtract(take);
                BigDecimal rest = s.amount().subtract(take);
                if (rest.signum() > 0) {
                    kept.add(new CreditSource(s.receiptId(), s.receiptNo(), s.receivedAt(), s.method(), s.reference(), rest));
                }
            } else {
                kept.add(s);
            }
        }
        BigDecimal other = balance.subtract(Amounts.sum(kept, CreditSource::amount));
        if (other.signum() > 0) {
            kept.add(new CreditSource(null, null, null, null, null, other));
        }
        return kept;
    }

    @Transactional
    AppliedBatch apply(UUID customerId, List<CreditLine> lines, BigDecimal cap, String strategy, boolean auto) {
        CustomerView customer = customers.get(customerId);
        // the same lock as every other use of this customer's credit, so two cannot spend the same money
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtext(:k))").param("k", "deposits:" + customerId).query().listOfRows();
        BigDecimal balance = depositBalance(customerId);
        BigDecimal available = cap == null ? balance : Amounts.min(balance, Amounts.money(cap));
        if (available.signum() <= 0) {
            throw new BusinessRuleException("NO_CREDIT", balance.signum() > 0
                    ? customer.name() + "'s credit is held for trucks being loaded; none is free to apply."
                    : customer.name() + " has no unused credit to apply.");
        }
        if (lines == null || lines.isEmpty()) {
            throw new BusinessRuleException("NOTHING_TO_APPLY", "Choose the invoices to pay.");
        }
        Map<UUID, InvoiceBalance> open = new LinkedHashMap<>();
        billing.openInvoices(customerId, true).forEach(i -> open.put(i.id(), i));
        Map<UUID, BigDecimal> perInvoice = new HashMap<>();
        BigDecimal total = BigDecimal.ZERO;
        for (CreditLine l : lines) {
            BigDecimal amt = Amounts.money(l.amount());
            if (amt.signum() <= 0) {
                continue;
            }
            InvoiceBalance inv = open.get(l.invoiceId());
            if (inv == null) {
                throw new BusinessRuleException("NOT_OPEN", "An invoice in the allocation is no longer open for " + customer.name() + ".");
            }
            BigDecimal sum = perInvoice.merge(inv.id(), amt, BigDecimal::add);
            if (sum.compareTo(inv.balance()) > 0) {
                throw new BusinessRuleException("OVER_ALLOCATED",
                        "More than the " + Amounts.moneyText(inv.balance()) + " owed on " + inv.invoiceNo() + " was allocated.");
            }
            total = total.add(amt);
        }
        if (total.signum() <= 0) {
            throw new BusinessRuleException("NOTHING_TO_APPLY", "Enter what to apply to each invoice.");
        }
        if (total.compareTo(available) > 0) {
            throw new BusinessRuleException("OVER_PAYMENT", "That is more than the " + Amounts.moneyText(available)
                    + " of credit free to apply" + (available.compareTo(balance) < 0 ? " (the rest is held for trucks being loaded)." : "."));
        }

        // Which receipt pays each line: the one named, else the oldest with money left.
        Map<UUID, BigDecimal> left = new LinkedHashMap<>();
        for (CreditSource s : sources(customerId)) {
            if (s.receiptId() != null) {
                left.put(s.receiptId(), s.amount());
            }
        }
        List<Object[]> planned = new ArrayList<>();
        for (CreditLine l : lines) {
            BigDecimal amt = Amounts.money(l.amount());
            if (amt.signum() <= 0 || l.sourceReceiptId() == null) {
                continue;
            }
            BigDecimal has = left.getOrDefault(l.sourceReceiptId(), BigDecimal.ZERO);
            if (amt.compareTo(has) > 0) {
                throw new BusinessRuleException("SOURCE_SHORT", "That receipt has only " + Amounts.moneyText(has) + " left on account.");
            }
            left.put(l.sourceReceiptId(), has.subtract(amt));
            planned.add(new Object[]{l.invoiceId(), amt, l.sourceReceiptId()});
        }
        for (CreditLine l : lines) {
            BigDecimal amt = Amounts.money(l.amount());
            if (amt.signum() <= 0 || l.sourceReceiptId() != null) {
                continue;
            }
            for (Map.Entry<UUID, BigDecimal> s : left.entrySet()) {
                if (amt.signum() <= 0) {
                    break;
                }
                BigDecimal take = Amounts.min(amt, s.getValue());
                if (take.signum() > 0) {
                    planned.add(new Object[]{l.invoiceId(), take, s.getKey()});
                    s.setValue(s.getValue().subtract(take));
                    amt = amt.subtract(take);
                }
            }
            if (amt.signum() > 0) {
                planned.add(new Object[]{l.invoiceId(), amt, null});
            }
        }

        LocalDate today = clock.today();
        UUID batchId = Ids.newId();
        String batchNo = numbers.next("RA", today.getYear());
        CurrentUser user = CurrentUserProvider.current();
        int invoices = new LinkedHashSet<>(perInvoice.keySet()).size();
        jdbc.sql("""
                INSERT INTO receivables.allocation_batches (id, batch_no, customer_id, amount, invoices, strategy, auto, verify_token,
                                                           created_by, created_name)
                VALUES (:id, :no, :c, :amt, :n, :s, :auto, :token, :by, :name)
                """).param("id", batchId).param("token", Ids.newToken()).param("no", batchNo).param("c", customerId).param("amt", total).param("n", invoices)
                .param("s", strategy).param("auto", auto).param("by", user.id()).param("name", user.label()).update();
        for (Object[] p : planned) {
            UUID invoiceId = (UUID) p[0];
            BigDecimal amt = (BigDecimal) p[1];
            billing.settle(invoiceId, amt, null, null);
            jdbc.sql("""
                    INSERT INTO receivables.allocations (id, receipt_id, invoice_id, customer_id, kind, amount, created_by, created_name,
                        batch_id, source_receipt_id)
                    VALUES (:id, NULL, :i, :c, 'DEPOSIT', :a, :by, :name, :b, :src)
                    """).param("id", Ids.newId()).param("i", invoiceId).param("c", customerId).param("a", amt)
                    .param("by", user.id()).param("name", user.label()).param("b", batchId).param("src", p[2]).update();
        }
        LedgerApi.PostedEntry e = ledger.post(JournalRequest.on(today).source("credit_application", batchId, batchNo)
                .memo("Customer credit applied · " + customer.name() + " · " + batchNo)
                .debit(AccountPurpose.CUSTOMER_DEPOSITS, total).customer(customerId)
                .credit(AccountPurpose.RECEIVABLES, total).customer(customerId)
                .build());
        jdbc.sql("UPDATE receivables.allocation_batches SET entry_id = :e WHERE id = :id").param("e", e.id()).param("id", batchId).update();
        audit.record("credit.applied", "allocation_batch", batchId, null, Map.of("batchNo", batchNo, "customer", customer.code(),
                "amount", total.toPlainString(), "invoices", invoices, "strategy", strategy == null ? "" : strategy, "auto", auto,
                "entryNo", e.entryNo()));
        events.publishEvent(new ReceivablesEvents.DepositsChanged(customerId));
        events.publishEvent(new ReceivablesEvents.CreditApplied(Ids.newId(), batchId, batchNo, customerId, total, auto));
        return new AppliedBatch(batchId, batchNo, total, invoices, balance.subtract(total));
    }

    @Transactional
    void undo(UUID batchId, String reason) {
        Map<String, Object> b = jdbc.sql("""
                SELECT batch_no, customer_id, amount, entry_id, undone_at FROM receivables.allocation_batches WHERE id = :id FOR UPDATE
                """).param("id", batchId).query().listOfRows().stream().findFirst()
                .orElseThrow(() -> NotFoundException.of("Credit application", batchId));
        String batchNo = (String) b.get("batch_no");
        if (b.get("undone_at") != null) {
            throw new BusinessRuleException("ALREADY_UNDONE", batchNo + " has already been undone.");
        }
        if (reason == null || reason.trim().length() < 3) {
            throw new BusinessRuleException("REASON_REQUIRED", "Say why the credit is taken back.");
        }
        UUID customerId = (UUID) b.get("customer_id");
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtext(:k))").param("k", "deposits:" + customerId).query().listOfRows();
        List<Map<String, Object>> allocs = jdbc.sql("""
                SELECT a.id, a.invoice_id, a.amount, i.invoice_no, i.status FROM receivables.allocations a
                JOIN billing.invoices i ON i.id = a.invoice_id
                WHERE a.batch_id = :b AND a.reversed_at IS NULL
                """).param("b", batchId).query().listOfRows();
        for (Map<String, Object> a : allocs) {
            if ("VOID".equals(a.get("status"))) {
                throw new BusinessRuleException("INVOICE_VOID", a.get("invoice_no") + " was voided after the credit was applied.");
            }
            billing.settle((UUID) a.get("invoice_id"), ((BigDecimal) a.get("amount")).negate(), null, null);
            jdbc.sql("UPDATE receivables.allocations SET reversed_at = now() WHERE id = :id").param("id", a.get("id")).update();
        }
        String why = reason.trim();
        LedgerApi.PostedEntry e = ledger.reverse((UUID) b.get("entry_id"), clock.today(), "Credit application " + batchNo + " undone: " + why);
        CurrentUser user = CurrentUserProvider.current();
        jdbc.sql("""
                UPDATE receivables.allocation_batches SET undone_at = now(), undone_by = :by, undone_name = :name, undo_reason = :r,
                    undo_entry_id = :e WHERE id = :id
                """).param("by", user.id()).param("name", user.label()).param("r", why).param("e", e.id()).param("id", batchId).update();
        BigDecimal amount = (BigDecimal) b.get("amount");
        audit.record("credit.undone", "allocation_batch", batchId, Map.of("status", "APPLIED"),
                Map.of("status", "UNDONE", "batchNo", batchNo, "amount", amount.toPlainString(), "reason", why, "entryNo", e.entryNo()));
        events.publishEvent(new ReceivablesEvents.DepositsChanged(customerId));
        events.publishEvent(new ReceivablesEvents.CreditApplicationUndone(Ids.newId(), batchId, batchNo, customerId, amount, why));
    }

    /** A timestamptz column as the driver returns it (java.sql.Timestamp), as an OffsetDateTime. */
    static OffsetDateTime odt(Object o) {
        if (o == null) {
            return null;
        }
        if (o instanceof OffsetDateTime t) {
            return t;
        }
        if (o instanceof java.sql.Timestamp t) {
            return t.toInstant().atOffset(java.time.ZoneOffset.UTC);
        }
        if (o instanceof java.time.Instant i) {
            return i.atOffset(java.time.ZoneOffset.UTC);
        }
        return OffsetDateTime.parse(String.valueOf(o));
    }
}
