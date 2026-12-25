package com.pms.finance.banking.internal;

import com.pms.finance.billing.BillingApi;
import com.pms.finance.customers.CustomersApi;
import com.pms.finance.ledger.PeriodCloseCheck;
import com.pms.finance.platform.Amounts;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.Json;
import com.pms.finance.platform.PageResult;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.receivables.ReceivablesApi;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class BankingService {

    /** An invoice or debit note number in a narration, with or without the GCGL- in front (customers often leave it off). */
    private static final Pattern INVOICE_NO = Pattern.compile("(?:GCGL-)?((?:INV|DN)-\\d{4}-\\d{6})");
    private static final Pattern CUSTOMER_CODE = Pattern.compile("CUS-\\d{5}");
    private static final Pattern TIN = Pattern.compile("\\b([CPG]\\d{10}|GHA-?\\d{9}-?\\d)\\b");

    private final JdbcClient jdbc;
    private final SupplierPaymentMatching outgoing;
    private final ReceivablesApi receivables;
    private final BillingApi billing;
    private final CustomersApi customers;
    private final AuditService audit;
    private final FinanceClock clock;
    private final Json json;
    private final TransactionTemplate tx;

    public BankingService(JdbcClient jdbc, ReceivablesApi receivables, BillingApi billing, CustomersApi customers,
                          AuditService audit, FinanceClock clock, Json json, PlatformTransactionManager transactions, SupplierPaymentMatching outgoing) {
        this.jdbc = jdbc;
        this.outgoing = outgoing;
        this.receivables = receivables;
        this.billing = billing;
        this.customers = customers;
        this.audit = audit;
        this.clock = clock;
        this.json = json;
        this.tx = new TransactionTemplate(transactions);
    }

    /* ---------------------------------------------------------------- accounts and profiles */

    public List<Map<String, Object>> accounts() {
        return jdbc.sql("""
                SELECT b.id, b.name, b.bank_name, b.account_number, b.currency, b.ledger_account, b.kind, b.active,
                       (SELECT count(*) FROM banking.statement_lines l JOIN banking.statement_imports i ON i.id = l.import_id
                        WHERE i.bank_account_id = b.id AND l.status IN ('UNMATCHED','SUGGESTED')) AS open_lines,
                       (SELECT max(i.imported_at) FROM banking.statement_imports i WHERE i.bank_account_id = b.id) AS last_import,
                       coalesce((SELECT sum(debit) - sum(credit) FROM ledger.journal_lines WHERE account_code = b.ledger_account), 0) AS book_balance
                FROM banking.bank_accounts b ORDER BY b.kind, b.name
                """).query().listOfRows();
    }

    @Transactional
    public Map<String, Object> saveAccount(BankAccountInput in) {
        if (in.name() == null || in.name().isBlank() || in.ledgerAccount() == null) {
            throw new BusinessRuleException("FIELDS_REQUIRED", "A bank account needs a name and its ledger account.");
        }
        UUID id = in.id() != null ? in.id() : Ids.newId();
        jdbc.sql("""
                INSERT INTO banking.bank_accounts (id, name, bank_name, account_number, currency, ledger_account, kind, active)
                VALUES (:id, :n, :b, :a, :c, :l, :k, true)
                ON CONFLICT (id) DO UPDATE SET name = EXCLUDED.name, bank_name = EXCLUDED.bank_name,
                  account_number = EXCLUDED.account_number, currency = EXCLUDED.currency, ledger_account = EXCLUDED.ledger_account,
                  kind = EXCLUDED.kind
                """).param("id", id).param("n", in.name()).param("b", in.bankName()).param("a", in.accountNumber())
                .param("c", in.currency() == null ? "GHS" : in.currency()).param("l", in.ledgerAccount())
                .param("k", in.kind() == null ? "BANK" : in.kind()).update();
        audit.record("bank_account.saved", "bank_account", id, null, in);
        return accounts().stream().filter(a -> a.get("id").equals(id)).findFirst().orElseThrow();
    }

    /* ---------------------------------------------------------------- import */

    @Transactional
    public Map<String, Object> importStatement(UUID bankAccountId, String fileName, byte[] content, Map<String, String> mapping) {
        Map<String, Object> account = jdbc.sql("SELECT id, kind, ledger_account FROM banking.bank_accounts WHERE id = :id")
                .param("id", bankAccountId).query().listOfRows().stream().findFirst()
                .orElseThrow(() -> NotFoundException.of("Bank account", bankAccountId));
        String sha = Ids.sha256Hex(content);
        Optional<OffsetDateTime> dup = jdbc.sql("SELECT imported_at FROM banking.statement_imports WHERE file_sha256 = :s")
                .param("s", sha).query(OffsetDateTime.class).optional();
        if (dup.isPresent()) {
            throw new BusinessRuleException("ALREADY_IMPORTED", "This statement was already imported on " + dup.get().toLocalDate() + ".");
        }
        List<StatementParser.Line> lines = StatementParser.parse(fileName, content, mapping);
        UUID importId = Ids.newId();
        CurrentUser u = CurrentUserProvider.current();
        jdbc.sql("""
                INSERT INTO banking.statement_imports (id, bank_account_id, file_name, file_sha256, lines_total, imported_by, imported_name)
                VALUES (:id, :acct, :name, :sha, :n, :by, :byName)
                """).param("id", importId).param("acct", bankAccountId).param("name", fileName).param("sha", sha)
                .param("n", lines.size()).param("by", u.id()).param("byName", u.label()).update();
        int suggested = 0;
        int reconciled = 0;
        for (StatementParser.Line l : lines) {
            Suggestion s = "IN".equals(l.direction()) ? suggest(l) : Suggestion.NONE;
            String status = s.receiptId() != null ? "MATCHED" : s.customerId() != null ? "SUGGESTED" : "UNMATCHED";
            if ("MATCHED".equals(status)) {
                reconciled++;
            } else if ("SUGGESTED".equals(status)) {
                suggested++;
            }
            UUID lineId = Ids.newId();
            jdbc.sql("""
                    INSERT INTO banking.statement_lines (id, import_id, line_date, description, reference, amount, direction, status,
                        suggested_customer_id, suggested_invoice_id, receipt_id, confidence, match_reason)
                    VALUES (:id, :imp, :d, :desc, :ref, :amt, :dir, :st, :cust, :inv, :rct, :conf, :why)
                    """).param("id", lineId).param("imp", importId).param("d", l.date()).param("desc", l.description())
                    .param("ref", l.reference()).param("amt", l.amount()).param("dir", l.direction()).param("st", status)
                    .param("cust", s.customerId()).param("inv", s.invoiceId()).param("rct", s.receiptId())
                    .param("conf", s.confidence()).param("why", s.reason()).update();
            if ("OUT".equals(l.direction())) outgoing.suggest(lineId);
        }
        suggested = jdbc.sql("SELECT count(*) FROM banking.statement_lines WHERE import_id = :id AND status = 'SUGGESTED'")
                .param("id", importId).query(Integer.class).single();
        audit.record("bank.statement_imported", "statement_import", importId, null,
                Map.of("file", fileName, "lines", lines.size(), "suggested", suggested, "reconciled", reconciled,
                        "account", String.valueOf(account.get("id"))));
        return Map.of("importId", importId, "lines", lines.size(), "suggested", suggested, "reconciled", reconciled);
    }

    record Suggestion(UUID customerId, UUID invoiceId, UUID receiptId, int confidence, String reason) {
        static final Suggestion NONE = new Suggestion(null, null, null, 0, null);
    }

    /** Best guess for a money-in line, strongest evidence first. */
    Suggestion suggest(StatementParser.Line l) {
        String text = (l.description() + " " + (l.reference() == null ? "" : l.reference())).toUpperCase();
        if (l.reference() != null) {
            Optional<Map<String, Object>> receipt = jdbc.sql("""
                    SELECT id, receipt_no, customer_id FROM receivables.receipts
                    WHERE reference = :r AND settled_amount = :a AND status = 'POSTED' LIMIT 1
                    """).param("r", l.reference()).param("a", l.amount()).query().listOfRows().stream().findFirst();
            if (receipt.isPresent()) {
                return new Suggestion((UUID) receipt.get().get("customer_id"), null, (UUID) receipt.get().get("id"), 99,
                        "Already receipted as " + receipt.get().get("receipt_no"));
            }
        }
        Matcher m = INVOICE_NO.matcher(text);
        while (m.find()) {
            Optional<Map<String, Object>> inv = jdbc.sql("""
                    SELECT id, invoice_no, customer_id, total - paid_total - credited_total - written_off_total AS balance FROM billing.invoices
                    WHERE invoice_no IN ('GCGL-' || :n, :n) AND status IN ('ISSUED','PART_PAID')
                    """).param("n", m.group(1)).query().listOfRows().stream().findFirst();
            if (inv.isPresent()) {
                boolean exact = ((BigDecimal) inv.get().get("balance")).compareTo(l.amount()) == 0;
                return new Suggestion((UUID) inv.get().get("customer_id"), (UUID) inv.get().get("id"), null, exact ? 96 : 78,
                        "Invoice " + inv.get().get("invoice_no") + (exact ? ", amount matches the balance" : ", amount differs from the balance"));
            }
        }
        List<String> refs = new ArrayList<>();
        Matcher code = CUSTOMER_CODE.matcher(text);
        while (code.find()) {
            refs.add(code.group());
        }
        Matcher tin = TIN.matcher(text);
        while (tin.find()) {
            refs.add(tin.group(1).replace("-", ""));
        }
        for (String ref : refs) {
            Optional<CustomersApi.CustomerView> c = customers.findByReference(ref);
            if (c.isEmpty()) {
                continue;
            }
            for (BillingApi.InvoiceBalance inv : billing.openInvoices(c.get().id(), false)) {
                if (inv.balance().compareTo(l.amount()) == 0) {
                    return new Suggestion(c.get().id(), inv.id(), null, 86, ref + " and the exact balance of " + inv.invoiceNo());
                }
            }
            BigDecimal total = Amounts.sum(billing.openInvoices(c.get().id(), false), BillingApi.InvoiceBalance::balance);
            if (total.compareTo(l.amount()) == 0) {
                return new Suggestion(c.get().id(), null, null, 72, ref + " and the customer's total balance");
            }
            return new Suggestion(c.get().id(), null, null, 55, ref + " in the narration");
        }
        List<Map<String, Object>> named = jdbc.sql("""
                SELECT id, name FROM customers.customers WHERE status = 'ACTIVE' AND length(name) >= 6
                  AND position(upper(name) IN :t) > 0 ORDER BY length(name) DESC LIMIT 1
                """).param("t", text).query().listOfRows();
        if (!named.isEmpty()) {
            return new Suggestion((UUID) named.getFirst().get("id"), null, null, 40, "Customer name in the narration");
        }
        return Suggestion.NONE;
    }

    /* ---------------------------------------------------------------- decisions */

    @Transactional
    public Map<String, Object> confirm(UUID lineId, UUID customerId, UUID invoiceId) {
        Map<String, Object> l = lockLine(lineId);
        if (!List.of("UNMATCHED", "SUGGESTED").contains(l.get("status"))) {
            throw new BusinessRuleException("ALREADY_DECIDED", "This statement line has already been dealt with.");
        }
        if ("OUT".equals(l.get("direction"))) return outgoing.confirmSuggested(lineId);
        UUID cust = customerId != null ? customerId : (UUID) l.get("suggested_customer_id");
        if (cust == null) {
            throw new BusinessRuleException("CUSTOMER_REQUIRED", "Choose the customer who paid.");
        }
        UUID inv = invoiceId != null ? invoiceId : customerId == null ? (UUID) l.get("suggested_invoice_id") : null;
        BigDecimal amount = (BigDecimal) l.get("amount");
        List<ReceivablesApi.Allocation> split = null;
        if (inv != null) {
            BillingApi.InvoiceBalance b = billing.balance(inv);
            if (!b.customerId().equals(cust)) {
                throw new BusinessRuleException("WRONG_CUSTOMER", "That invoice belongs to another customer.");
            }
            split = List.of(new ReceivablesApi.Allocation(inv, Amounts.min(amount, b.balance())));
        }
        LocalDate date = ((java.sql.Date) l.get("line_date")).toLocalDate();
        String ref = l.get("reference") != null ? (String) l.get("reference") : "BANK-" + date + "-" + lineId.toString().substring(0, 8);
        String method = "MOMO".equals(l.get("kind")) ? momoMethod((String) l.get("ledger_account")) : "BANK_TRANSFER";
        ReceivablesApi.ReceiptResult r = receivables.recordReceipt(new ReceivablesApi.RecordReceipt(cust, method, amount, null, null,
                null, null, ref, (String) l.get("description"), date.atTime(LocalTime.NOON).atZone(clock.zone()).toOffsetDateTime(),
                "bankline:" + lineId, split, (String) l.get("ledger_account"), "From bank statement"));
        CurrentUser u = CurrentUserProvider.current();
        jdbc.sql("""
                UPDATE banking.statement_lines SET status = 'MATCHED', receipt_id = :r, decided_by = :by, decided_name = :name, decided_at = now()
                WHERE id = :id
                """).param("r", r.receiptId()).param("by", u.id()).param("name", u.label()).param("id", lineId).update();
        audit.record("bank.line_confirmed", "statement_line", lineId, Map.of("status", l.get("status")),
                Map.of("status", "MATCHED", "receiptNo", r.receiptNo()));
        return Map.of("receiptId", r.receiptId(), "receiptNo", r.receiptNo(), "applied", r.applied(), "unapplied", r.unapplied());
    }

    /** Confirms every suggested line at or above a confidence; each in its own transaction. */
    public Map<String, Object> confirmSuggested(UUID importId, int minConfidence) {
        List<UUID> ids = jdbc.sql("""
                SELECT id FROM banking.statement_lines WHERE status = 'SUGGESTED' AND confidence >= :c
                  AND (CAST(:imp AS uuid) IS NULL OR import_id = :imp) ORDER BY line_date
                """).param("c", minConfidence).param("imp", importId).query(UUID.class).list();
        int ok = 0;
        List<String> failed = new ArrayList<>();
        for (UUID id : ids) {
            try {
                tx.executeWithoutResult(s -> confirm(id, null, null));
                ok++;
            } catch (RuntimeException e) {
                failed.add(e.getMessage());
            }
        }
        return Map.of("confirmed", ok, "failed", failed);
    }

    @Transactional
    public void ignore(UUID lineId, String reason) {
        Map<String, Object> l = lockLine(lineId);
        if (!List.of("UNMATCHED", "SUGGESTED").contains(l.get("status"))) {
            throw new BusinessRuleException("ALREADY_DECIDED", "This statement line has already been dealt with.");
        }
        CurrentUser u = CurrentUserProvider.current();
        jdbc.sql("""
                UPDATE banking.statement_lines SET status = 'IGNORED', match_reason = :why, decided_by = :by, decided_name = :name,
                  decided_at = now() WHERE id = :id
                """).param("why", "Ignored: " + (reason == null ? "" : reason)).param("by", u.id()).param("name", u.label())
                .param("id", lineId).update();
        audit.record("bank.line_ignored", "statement_line", lineId, null, Map.of("reason", String.valueOf(reason)));
    }

    private Map<String, Object> lockLine(UUID lineId) {
        return jdbc.sql("""
                SELECT l.*, b.kind, b.ledger_account FROM banking.statement_lines l
                JOIN banking.statement_imports i ON i.id = l.import_id JOIN banking.bank_accounts b ON b.id = i.bank_account_id
                WHERE l.id = :id FOR UPDATE OF l
                """).param("id", lineId).query().listOfRows().stream().findFirst()
                .orElseThrow(() -> NotFoundException.of("Statement line", lineId));
    }

    private String momoMethod(String ledgerAccount) {
        String purpose = jdbc.sql("SELECT purpose FROM ledger.accounts WHERE code = :c").param("c", ledgerAccount)
                .query(String.class).optional().orElse("");
        return switch (purpose) {
            case "momo_telecel" -> "TELECEL_CASH";
            case "momo_at" -> "AT_MONEY";
            default -> "MTN_MOMO";
        };
    }

    /* ---------------------------------------------------------------- reads */

    public List<Map<String, Object>> imports(UUID bankAccountId) {
        return jdbc.sql("""
                SELECT i.id, i.bank_account_id, b.name AS account_name, i.file_name, i.lines_total, i.imported_name, i.imported_at,
                       i.review_status, i.submitted_name, i.submitted_at, i.reviewed_name, i.reviewed_at, i.review_note,
                       count(l.*) FILTER (WHERE l.status = 'MATCHED') AS matched,
                       count(l.*) FILTER (WHERE l.status = 'SUGGESTED') AS suggested,
                       count(l.*) FILTER (WHERE l.status = 'UNMATCHED') AS unmatched,
                       coalesce(sum(l.amount) FILTER (WHERE l.direction = 'IN'), 0) AS money_in
                FROM banking.statement_imports i JOIN banking.bank_accounts b ON b.id = i.bank_account_id
                LEFT JOIN banking.statement_lines l ON l.import_id = i.id
                WHERE (CAST(:a AS uuid) IS NULL OR i.bank_account_id = :a)
                GROUP BY i.id, b.name ORDER BY i.imported_at DESC, i.id DESC LIMIT 100
                """).param("a", bankAccountId).query().listOfRows();
    }

    public PageResult<Map<String, Object>> lines(UUID importId, UUID bankAccountId, String status, String direction,
                                                 String q, Integer page, Integer size) {
        StringBuilder where = new StringBuilder(" WHERE 1=1");
        Map<String, Object> args = new LinkedHashMap<>();
        if (importId != null) {
            where.append(" AND l.import_id = :imp");
            args.put("imp", importId);
        }
        if (bankAccountId != null) {
            where.append(" AND i.bank_account_id = :acct");
            args.put("acct", bankAccountId);
        }
        if (status != null && !status.isBlank()) {
            where.append(" AND l.status = :st");
            args.put("st", status);
        }
        if (direction != null && !direction.isBlank()) {
            where.append(" AND l.direction = :dir");
            args.put("dir", direction);
        }
        if (q != null && !q.isBlank()) {
            // Narration, reference, suggested customer or invoice, or the receipt it became.
            where.append(" AND (l.description ILIKE :q OR l.reference ILIKE :q OR c.name ILIKE :q OR inv.invoice_no ILIKE :q OR r.receipt_no ILIKE :q OR sp.name ILIKE :q OR l.payment_ref ILIKE :q)");
            args.put("q", "%" + q.trim() + "%");
        }
        String base = " FROM banking.statement_lines l JOIN banking.statement_imports i ON i.id = l.import_id"
                + " LEFT JOIN customers.customers c ON c.id = l.suggested_customer_id"
                + " LEFT JOIN billing.invoices inv ON inv.id = l.suggested_invoice_id"
                + " LEFT JOIN receivables.receipts r ON r.id = l.receipt_id"
                + " LEFT JOIN payables.suppliers sp ON sp.id = l.suggested_supplier_id";
        long total = jdbc.sql("SELECT count(*)" + base + where).params(args).query(Long.class).single();
        args.put("limit", PageResult.limit(size));
        args.put("offset", PageResult.offset(page, size));
        List<Map<String, Object>> items = jdbc.sql("""
                SELECT l.id, l.import_id, l.line_date, l.description, l.reference, l.amount, l.direction, l.status, l.confidence,
                       l.match_reason, l.suggested_customer_id, c.name AS suggested_customer_name, l.suggested_invoice_id,
                       inv.invoice_no AS suggested_invoice_no, l.receipt_id, r.receipt_no, l.decided_name, l.decided_at, l.suggested_supplier_id, sp.name AS suggested_supplier_name, l.payment_ref
                """ + base + where + " ORDER BY l.line_date DESC, l.id DESC LIMIT :limit OFFSET :offset")
                .params(args).query().listOfRows();
        return new PageResult<>(items, page == null ? 0 : page, PageResult.limit(size), total);
    }

    public record BankAccountInput(UUID id, String name, String bankName, String accountNumber, String currency,
                               String ledgerAccount, String kind) {
    }

    /** Unmatched money-in lines dated in the month are a warning on the close checklist. */
    @Component
    static class BankingCloseCheck implements PeriodCloseCheck {

        private final JdbcClient jdbc;

        BankingCloseCheck(JdbcClient jdbc) {
            this.jdbc = jdbc;
        }

        @Override
        public List<Issue> check(String period, LocalDate from, LocalDate to) {
            long n = jdbc.sql("""
                    SELECT count(*) FROM banking.statement_lines WHERE status IN ('UNMATCHED','SUGGESTED')
                      AND line_date BETWEEN :f AND :t
                    """).param("f", from).param("t", to).query(Long.class).single();
            long unreviewed = jdbc.sql("""
                    SELECT count(DISTINCT i.id) FROM banking.statement_imports i JOIN banking.statement_lines l ON l.import_id = i.id
                    WHERE l.line_date BETWEEN :f AND :t AND i.review_status IS DISTINCT FROM 'REVIEWED'
                    """).param("f", from).param("t", to).query(Long.class).single();
            List<Issue> issues = new java.util.ArrayList<>();
            if (n > 0) {
                issues.add(new Issue("Banking", "UNMATCHED_BANK_LINES", n + " bank statement line(s) in the month are not matched", n, false, "/finance/banking"));
            }
            if (unreviewed > 0) {
                issues.add(new Issue("Banking", "BANK_STATEMENTS_NOT_REVIEWED",
                        unreviewed + " bank statement(s) in the month aren't reviewed by the finance manager", unreviewed, false, "/finance/banking"));
            }
            return issues;
        }
    }

    @SuppressWarnings("unused")
    private Json json() {
        return json;
    }
}
