package com.pms.finance.banking.internal;

import com.pms.finance.payables.PayablesApi;
import com.pms.finance.payables.PayablesApi.PaidOut;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.security.CurrentUserProvider;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/** Matches existing disbursements; never posts another payment to the ledger. */
@Service
public class SupplierPaymentMatching {
    private final JdbcClient jdbc;
    private final PayablesApi payables;
    private final AuditService audit;
    private final FinanceClock clock;

    public SupplierPaymentMatching(JdbcClient jdbc, PayablesApi payables, AuditService audit, FinanceClock clock) {
        this.jdbc = jdbc;
        this.payables = payables;
        this.audit = audit;
        this.clock = clock;
    }

    /**
     * A supplier was paid after its bank statement came in: look again at that currency's unmatched money-out lines, so the
     * transfer is suggested without importing the statement again.
     */
    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT, fallbackExecution = true)
    void onPaid(PayablesApi.SupplierPaymentMade e) {
        jdbc.sql("""
                SELECT l.id FROM banking.statement_lines l JOIN banking.statement_imports i ON i.id = l.import_id
                JOIN banking.bank_accounts b ON b.id = i.bank_account_id
                WHERE l.direction = 'OUT' AND l.status = 'UNMATCHED' AND b.currency = :c ORDER BY l.line_date, l.id
                """).param("c", e.currency()).query(UUID.class).list().forEach(this::suggest);
    }

    /**
     * Supplier payments and advances paid from these accounts that no statement line clears yet: the payments the bank
     * has still to show. {@code suggestedOn}: the statement line already suggested for it, waiting to be confirmed.
     */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> unpresented(UUID bankAccountId) {
        LocalDate today = clock.today();
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> a : jdbc.sql("""
                SELECT id, name, currency, ledger_account FROM banking.bank_accounts
                WHERE (CAST(:id AS uuid) IS NULL OR id = :id) ORDER BY name
                """).param("id", bankAccountId).query().listOfRows()) {
            for (PaidOut p : payables.paidOut((String) a.get("currency"), today.minusDays(365), today.plusDays(1))) {
                if (!a.get("ledger_account").equals(p.ledgerAccount())) continue;
                Map<String, Object> m = jdbc.sql("""
                        SELECT bool_or(m.matched) AS matched, (array_agg(l.line_date ORDER BY l.line_date) FILTER (WHERE NOT m.matched))[1] AS suggested_on
                        FROM banking.payment_matches m JOIN banking.statement_lines l ON l.id = m.line_id
                        WHERE m.kind = :k AND m.payment_id = :p
                        """).param("k", p.kind()).param("p", p.id()).query().singleRow();
                if (Boolean.TRUE.equals(m.get("matched"))) continue;
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("kind", p.kind());
                row.put("id", p.id());
                row.put("runId", p.runId());
                row.put("ref", p.ref());
                row.put("billNo", p.billNo());
                row.put("payoutRef", p.payoutRef());
                row.put("supplierName", p.supplierName());
                row.put("currency", p.currency());
                row.put("amount", p.amount());
                row.put("paidOn", p.paidOn());
                row.put("paidAt", p.paidAt());
                row.put("daysOut", java.time.temporal.ChronoUnit.DAYS.between(p.paidOn(), today));
                row.put("bankAccountId", a.get("id"));
                row.put("bankAccount", a.get("name"));
                row.put("suggestedOn", m.get("suggested_on"));
                out.add(row);
            }
        }
        // Newest first, across every account, so the payment just made is at the top.
        out.sort(java.util.Comparator.comparing((Map<String, Object> r) -> (java.time.OffsetDateTime) r.get("paidAt"),
                java.util.Comparator.nullsLast(java.util.Comparator.<java.time.OffsetDateTime>reverseOrder())));
        return out;
    }

    public record PaymentRef(String kind, UUID id) { }

    private Map<String, Object> line(UUID id, boolean lock) {
        return jdbc.sql("""
                SELECT l.*, b.currency, b.ledger_account FROM banking.statement_lines l
                JOIN banking.statement_imports i ON i.id = l.import_id JOIN banking.bank_accounts b ON b.id = i.bank_account_id
                WHERE l.id = :id
                """ + (lock ? " FOR UPDATE OF l" : "")).param("id", id).query().listOfRows().stream().findFirst()
                .orElseThrow(() -> NotFoundException.of("Statement line", id));
    }

    public List<PaidOut> candidates(UUID id) {
        return candidates(line(id, false));
    }

    private List<PaidOut> candidates(Map<String, Object> l) {
        if (!"OUT".equals(l.get("direction"))) return List.of();
        LocalDate day = ((java.sql.Date) l.get("line_date")).toLocalDate();
        return payables.paidOut((String) l.get("currency"), day.minusDays(90), day.plusDays(7)).stream()
                .filter(p -> l.get("ledger_account").equals(p.ledgerAccount()))
                .filter(p -> jdbc.sql("SELECT count(*) FROM banking.payment_matches WHERE kind = :k AND payment_id = :id AND matched")
                        .param("k", p.kind()).param("id", p.id()).query(Long.class).single() == 0).toList();
    }

    void suggest(UUID id) {
        Map<String, Object> l = line(id, false);
        List<PaidOut> options = candidates(l);
        // The guesses below (name, amount and date) only take a payment no other line is already suggested for.
        List<PaidOut> free = options.stream().filter(p -> jdbc.sql(
                "SELECT count(*) FROM banking.payment_matches WHERE kind = :k AND payment_id = :p AND line_id <> :l")
                .param("k", p.kind()).param("p", p.id()).param("l", id).query(Long.class).single() == 0).toList();
        BigDecimal amount = (BigDecimal) l.get("amount");
        String reference = l.get("reference") == null ? "" : String.valueOf(l.get("reference")).trim();
        String narration = String.valueOf(l.get("description")).toUpperCase();
        String text = (narration + " " + reference.toUpperCase());
        List<PaidOut> found = options.stream().filter(p -> p.payoutRef() != null && !p.payoutRef().isBlank()
                && (p.payoutRef().equalsIgnoreCase(reference) || text.contains(p.payoutRef().toUpperCase()))).toList();
        int confidence = 98;
        String reason = "The bank reference given when it was paid, and the exact amount";
        if (found.isEmpty()) {
            found = options.stream().filter(p -> !reference.isBlank() && p.ref().equalsIgnoreCase(reference)
                    || narration.contains(p.ref().toUpperCase())).toList();
            confidence = 90;
            reason = "The payment run or advance number, and the exact amount";
        }
        if (found.isEmpty() || sum(found).compareTo(amount) != 0) {
            // The supplier's name in the narration and one payment of exactly this amount.
            List<PaidOut> named = free.stream().filter(p -> p.amount().compareTo(amount) == 0 && named(narration, p.supplierName())).toList();
            found = named.size() == 1 ? named : List.of();
            confidence = 80;
            reason = "Supplier's name in the narration, and the exact amount";
        }
        if (found.isEmpty()) {
            // Only one payment of exactly this amount, paid within three days of the line: worth a look, not confirmed on its own.
            LocalDate day = ((java.sql.Date) l.get("line_date")).toLocalDate();
            List<PaidOut> near = free.stream().filter(p -> p.amount().compareTo(amount) == 0
                    && Math.abs(java.time.temporal.ChronoUnit.DAYS.between(p.paidOn(), day)) <= 3).toList();
            found = near.size() == 1 ? near : List.of();
            confidence = 60;
            reason = "The only payment of this exact amount within three days";
        }
        if (found.isEmpty() || sum(found).compareTo(amount) != 0) return;
        if (confidence >= 90) {
            // A line with the payment's own reference takes it from any weaker guess on another line, which goes back to unmatched.
            for (PaidOut p : found) {
                for (UUID other : jdbc.sql("SELECT line_id FROM banking.payment_matches WHERE kind = :k AND payment_id = :p AND NOT matched AND line_id <> :l")
                        .param("k", p.kind()).param("p", p.id()).param("l", id).query(UUID.class).list()) {
                    jdbc.sql("DELETE FROM banking.payment_matches WHERE line_id = :o AND NOT matched").param("o", other).update();
                    jdbc.sql("""
                            UPDATE banking.statement_lines SET status = 'UNMATCHED', suggested_supplier_id = NULL, confidence = 0, match_reason = NULL, payment_ref = NULL
                            WHERE id = :o AND status = 'SUGGESTED'
                            """).param("o", other).update();
                }
            }
        }
        for (PaidOut p : found) {
            jdbc.sql("INSERT INTO banking.payment_matches (line_id, kind, payment_id, amount) VALUES (:l,:k,:p,:a)")
                    .param("l", id).param("k", p.kind()).param("p", p.id()).param("a", p.amount()).update();
        }
        UUID supplier = found.stream().map(PaidOut::supplierId).distinct().count() == 1 ? found.getFirst().supplierId() : null;
        jdbc.sql("""
                UPDATE banking.statement_lines SET status = 'SUGGESTED', suggested_supplier_id = :s, confidence = :c,
                    match_reason = :why, payment_ref = :ref WHERE id = :id
                """).param("s", supplier).param("c", confidence).param("why", reason).param("ref", found.getFirst().ref()).param("id", id).update();
    }

    private static BigDecimal sum(List<PaidOut> ps) {
        return ps.stream().map(PaidOut::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /** The supplier's name in a narration: its first two words of three letters or more, ignoring LTD, LIMITED and the like. */
    public static boolean named(String narration, String supplier) {
        if (supplier == null) return false;
        List<String> words = java.util.Arrays.stream(supplier.toUpperCase().replaceAll("[^A-Z0-9 ]", " ").split("\\s+"))
                .filter(w -> w.length() >= 3 && !List.of("LTD", "LIMITED", "COMPANY", "SERVICES", "THE", "AND", "GHANA", "ENTERPRISE", "ENTERPRISES").contains(w))
                .limit(2).toList();
        return !words.isEmpty() && words.stream().allMatch(narration::contains);
    }

    @Transactional
    public Map<String, Object> confirmSuggested(UUID id) {
        List<PaymentRef> refs = jdbc.sql("SELECT kind, payment_id FROM banking.payment_matches WHERE line_id = :id ORDER BY kind,payment_id")
                .param("id", id).query((rs, n) -> new PaymentRef(rs.getString("kind"), rs.getObject("payment_id", UUID.class))).list();
        return confirm(id, refs);
    }

    @Transactional
    public Map<String, Object> confirm(UUID id, List<PaymentRef> refs) {
        Map<String, Object> l = line(id, true);
        if (!"OUT".equals(l.get("direction")) || !List.of("UNMATCHED", "SUGGESTED").contains(l.get("status"))) {
            throw new BusinessRuleException("NOT_OPEN_MONEY_OUT", "Choose an unmatched money-out statement line.");
        }
        if (refs == null || refs.isEmpty() || refs.size() > 200) throw new BusinessRuleException("PAYMENT_REQUIRED", "Choose the supplier payment or advance this line clears.");
        List<PaymentRef> unique = refs.stream().distinct().sorted(java.util.Comparator.comparing(r -> r.kind() + r.id())).toList();
        if (unique.size() != refs.size()) throw new BusinessRuleException("DUPLICATE_PAYMENT", "Choose each payment once.");
        for (PaymentRef r : unique) {
            if (r.id() == null || r.kind() == null || !List.of("PAYMENT", "ADVANCE").contains(r.kind())) throw new BusinessRuleException("BAD_PAYMENT", "Choose a supplier payment or advance.");
            String table = "PAYMENT".equals(r.kind()) ? "payables.payment_run_items" : "payables.advances";
            jdbc.sql("SELECT id FROM " + table + " WHERE id = :id FOR UPDATE").param("id", r.id()).query(UUID.class).optional()
                    .orElseThrow(() -> NotFoundException.of("Payment", r.id()));
        }
        List<PaidOut> available = candidates(l);
        List<PaidOut> picked = new ArrayList<>();
        for (PaymentRef r : unique) {
            picked.add(available.stream().filter(p -> p.kind().equals(r.kind()) && p.id().equals(r.id())).findFirst()
                    .orElseThrow(() -> new BusinessRuleException("PAYMENT_UNAVAILABLE", "A payment was already matched, or differs from this account, currency or date window.")));
        }
        BigDecimal total = picked.stream().map(PaidOut::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (total.compareTo((BigDecimal) l.get("amount")) != 0) throw new BusinessRuleException("PAYMENT_TOTAL", "Selected payments must equal the statement amount exactly. Record bank fees separately.");
        jdbc.sql("DELETE FROM banking.payment_matches WHERE line_id = :id AND NOT matched").param("id", id).update();
        for (PaidOut p : picked) {
            jdbc.sql("INSERT INTO banking.payment_matches (line_id,kind,payment_id,amount,matched) VALUES (:l,:k,:p,:a,true)")
                    .param("l", id).param("k", p.kind()).param("p", p.id()).param("a", p.amount()).update();
        }
        var user = CurrentUserProvider.current();
        String reference = picked.stream().map(PaidOut::ref).distinct().collect(java.util.stream.Collectors.joining(", "));
        jdbc.sql("UPDATE banking.statement_lines SET status='MATCHED', payment_ref=:r, decided_by=:u, decided_name=:n, decided_at=now() WHERE id=:id")
                .param("r", reference).param("u", user.id()).param("n", user.label()).param("id", id).update();
        audit.record("bank.supplier_payment_matched", "statement_line", id, null, Map.of("payments", refs, "amount", total));
        return Map.of("reference", reference, "payments", picked.size(), "amount", total);
    }
}
