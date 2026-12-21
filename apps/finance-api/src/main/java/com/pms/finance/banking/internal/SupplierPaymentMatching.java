package com.pms.finance.banking.internal;

import com.pms.finance.payables.PayablesApi;
import com.pms.finance.payables.PayablesApi.PaidOut;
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

/** Matches existing disbursements; never posts another payment to the ledger. */
@Service
public class SupplierPaymentMatching {
    private final JdbcClient jdbc;
    private final PayablesApi payables;
    private final AuditService audit;

    public SupplierPaymentMatching(JdbcClient jdbc, PayablesApi payables, AuditService audit) {
        this.jdbc = jdbc;
        this.payables = payables;
        this.audit = audit;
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
        String reference = l.get("reference") == null ? "" : String.valueOf(l.get("reference")).trim();
        String narration = String.valueOf(l.get("description")).toUpperCase();
        List<PaidOut> found = options.stream().filter(p -> !reference.isBlank() && p.payoutRef() != null
                && p.payoutRef().equalsIgnoreCase(reference)).toList();
        int confidence = 98;
        if (found.isEmpty()) {
            found = options.stream().filter(p -> !reference.isBlank() && p.ref().equalsIgnoreCase(reference)
                    || narration.contains(p.ref().toUpperCase())).toList();
            confidence = 90;
        }
        if (found.isEmpty() || found.stream().map(PaidOut::amount).reduce(BigDecimal.ZERO, BigDecimal::add)
                .compareTo((BigDecimal) l.get("amount")) != 0) return;
        for (PaidOut p : found) {
            jdbc.sql("INSERT INTO banking.payment_matches (line_id, kind, payment_id, amount) VALUES (:l,:k,:p,:a)")
                    .param("l", id).param("k", p.kind()).param("p", p.id()).param("a", p.amount()).update();
        }
        UUID supplier = found.stream().map(PaidOut::supplierId).distinct().count() == 1 ? found.getFirst().supplierId() : null;
        jdbc.sql("""
                UPDATE banking.statement_lines SET status = 'SUGGESTED', suggested_supplier_id = :s, confidence = :c,
                    match_reason = 'Supplier payment reference and exact amount', payment_ref = :ref WHERE id = :id
                """).param("s", supplier).param("c", confidence).param("ref", found.getFirst().ref()).param("id", id).update();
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
