package com.pms.finance.ledger.internal;

import com.pms.finance.platform.Amounts;
import com.pms.finance.platform.PageResult;
import com.pms.finance.platform.error.NotFoundException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/** Read side of the ledger: journal listings, entry detail, trial balance and account activity. */
@Service
public class LedgerQueries {

    private final JdbcClient jdbc;

    public LedgerQueries(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public PageResult<EntrySummary> entries(LocalDate from, LocalDate to, String account, String sourceType, String q,
                                            Integer page, Integer size) {
        StringBuilder where = new StringBuilder(" WHERE 1=1");
        Map<String, Object> args = new LinkedHashMap<>();
        if (from != null) {
            where.append(" AND e.entry_date >= :from");
            args.put("from", from);
        }
        if (to != null) {
            where.append(" AND e.entry_date <= :to");
            args.put("to", to);
        }
        if (account != null && !account.isBlank()) {
            where.append(" AND EXISTS (SELECT 1 FROM ledger.journal_lines l WHERE l.entry_id = e.id AND l.account_code = :acct)");
            args.put("acct", account);
        }
        if (sourceType != null && !sourceType.isBlank()) {
            where.append(" AND e.source_type = :st");
            args.put("st", sourceType);
        }
        if (q != null && !q.isBlank()) {
            where.append(" AND (e.entry_no ILIKE :q OR e.source_no ILIKE :q OR e.memo ILIKE :q)");
            args.put("q", "%" + q.trim() + "%");
        }
        long total = jdbc.sql("SELECT count(*) FROM ledger.journal_entries e" + where).params(args).query(Long.class).single();
        args.put("limit", PageResult.limit(size));
        args.put("offset", PageResult.offset(page, size));
        List<EntrySummary> items = jdbc.sql("""
                SELECT e.id, e.entry_no, e.entry_date, e.period, e.source_type, e.source_id, e.source_no, e.memo, e.total,
                       e.reversal_of, e.created_name, e.created_at,
                       EXISTS (SELECT 1 FROM ledger.journal_entries r WHERE r.reversal_of = e.id) AS reversed
                FROM ledger.journal_entries e""" + where + " ORDER BY e.created_at DESC, e.id DESC LIMIT :limit OFFSET :offset")
                .params(args).query(EntrySummary.class).list();
        return new PageResult<>(items, page == null ? 0 : page, PageResult.limit(size), total);
    }

    public EntryDetail entry(UUID id) {
        EntrySummary h = jdbc.sql("""
                SELECT e.id, e.entry_no, e.entry_date, e.period, e.source_type, e.source_id, e.source_no, e.memo, e.total,
                       e.reversal_of, e.created_name, e.created_at,
                       EXISTS (SELECT 1 FROM ledger.journal_entries r WHERE r.reversal_of = e.id) AS reversed
                FROM ledger.journal_entries e WHERE e.id = :id
                """).param("id", id).query(EntrySummary.class).optional()
                .orElseThrow(() -> NotFoundException.of("Journal entry", id));
        List<EntryLine> lines = jdbc.sql("""
                SELECT l.line_no, l.account_code, a.name AS account_name, l.debit, l.credit, l.customer_id,
                       c.name AS customer_name, l.supplier_id, s.name AS supplier_name, l.sku, l.cost_centre, l.memo,
                       l.txn_currency, l.txn_amount, l.fx_rate
                FROM ledger.journal_lines l JOIN ledger.accounts a ON a.code = l.account_code
                LEFT JOIN customers.customers c ON c.id = l.customer_id
                LEFT JOIN payables.suppliers s ON s.id = l.supplier_id
                WHERE l.entry_id = :id ORDER BY l.line_no
                """).param("id", id).query(EntryLine.class).list();
        return new EntryDetail(h, lines);
    }

    public List<EntrySummary> forSource(String sourceType, UUID sourceId) {
        return jdbc.sql("""
                SELECT e.id, e.entry_no, e.entry_date, e.period, e.source_type, e.source_id, e.source_no, e.memo, e.total,
                       e.reversal_of, e.created_name, e.created_at,
                       EXISTS (SELECT 1 FROM ledger.journal_entries r WHERE r.reversal_of = e.id) AS reversed
                FROM ledger.journal_entries e WHERE e.source_id = :id ORDER BY e.created_at DESC, e.id DESC
                """).param("id", sourceId).query(EntrySummary.class).list();
    }

    public TrialBalance trialBalance(LocalDate asAt) {
        List<TrialRow> rows = jdbc.sql("""
                SELECT a.code, a.name, a.type, a.normal_side,
                       coalesce(sum(l.debit), 0) AS debits, coalesce(sum(l.credit), 0) AS credits
                FROM ledger.accounts a
                JOIN ledger.journal_lines l ON l.account_code = a.code AND l.entry_date <= :asAt
                GROUP BY a.code ORDER BY a.code
                """).param("asAt", asAt).query((rs, i) -> {
            BigDecimal d = rs.getBigDecimal("debits");
            BigDecimal c = rs.getBigDecimal("credits");
            BigDecimal net = d.subtract(c);
            return new TrialRow(rs.getString("code"), rs.getString("name"), rs.getString("type"),
                    net.signum() >= 0 ? Amounts.money(net) : Amounts.ZERO,
                    net.signum() < 0 ? Amounts.money(net.negate()) : Amounts.ZERO);
        }).list();
        BigDecimal debit = Amounts.sum(rows, TrialRow::debit);
        BigDecimal credit = Amounts.sum(rows, TrialRow::credit);
        return new TrialBalance(asAt, rows, debit, credit, debit.compareTo(credit) == 0);
    }

    public AccountActivity activity(String code, LocalDate from, LocalDate to) {
        String side = jdbc.sql("SELECT normal_side FROM ledger.accounts WHERE code = :c").param("c", code)
                .query(String.class).optional().orElseThrow(() -> NotFoundException.of("Account", code));
        String name = jdbc.sql("SELECT name FROM ledger.accounts WHERE code = :c").param("c", code).query(String.class).single();
        int sign = "DEBIT".equals(side) ? 1 : -1;
        BigDecimal opening = jdbc.sql("""
                SELECT coalesce(sum(debit),0) - coalesce(sum(credit),0) FROM ledger.journal_lines
                WHERE account_code = :c AND entry_date < :from
                """).param("c", code).param("from", from).query(BigDecimal.class).single().multiply(BigDecimal.valueOf(sign));
        List<ActivityLine> lines = new ArrayList<>();
        BigDecimal[] running = {Amounts.money(opening)};
        jdbc.sql("""
                SELECT e.id AS entry_id, e.entry_no, l.entry_date, e.source_type, e.source_no, coalesce(l.memo, e.memo) AS memo,
                       l.debit, l.credit, c.name AS customer_name, s.name AS supplier_name
                FROM ledger.journal_lines l JOIN ledger.journal_entries e ON e.id = l.entry_id
                LEFT JOIN customers.customers c ON c.id = l.customer_id
                LEFT JOIN payables.suppliers s ON s.id = l.supplier_id
                WHERE l.account_code = :c AND l.entry_date BETWEEN :from AND :to
                ORDER BY l.entry_date, e.entry_no, l.line_no
                """).param("c", code).param("from", from).param("to", to).query((rs, i) -> {
            BigDecimal d = rs.getBigDecimal("debit");
            BigDecimal c = rs.getBigDecimal("credit");
            running[0] = running[0].add(d.subtract(c).multiply(BigDecimal.valueOf(sign)));
            lines.add(new ActivityLine(rs.getObject("entry_id", UUID.class), rs.getString("entry_no"),
                    rs.getObject("entry_date", LocalDate.class), rs.getString("source_type"), rs.getString("source_no"),
                    rs.getString("memo"), d, c, rs.getString("customer_name"), rs.getString("supplier_name"),
                    Amounts.money(running[0])));
            return null;
        }).list();
        return new AccountActivity(code, name, side, from, to, Amounts.money(opening), lines, Amounts.money(running[0]));
    }

    public record EntrySummary(UUID id, String entryNo, LocalDate entryDate, String period, String sourceType,
                               UUID sourceId, String sourceNo, String memo, BigDecimal total, UUID reversalOf,
                               String createdName, OffsetDateTime createdAt, boolean reversed) {
    }

    public record EntryLine(int lineNo, String accountCode, String accountName, BigDecimal debit, BigDecimal credit,
                            UUID customerId, String customerName, UUID supplierId, String supplierName, String sku,
                            String costCentre, String memo, String txnCurrency, BigDecimal txnAmount, BigDecimal fxRate) {
    }

    public record EntryDetail(EntrySummary entry, List<EntryLine> lines) {
    }

    public record TrialRow(String code, String name, String type, BigDecimal debit, BigDecimal credit) {
    }

    public record TrialBalance(LocalDate asAt, List<TrialRow> rows, BigDecimal totalDebit, BigDecimal totalCredit,
                               boolean balanced) {
    }

    public record ActivityLine(UUID entryId, String entryNo, LocalDate entryDate, String sourceType, String sourceNo,
                               String memo, BigDecimal debit, BigDecimal credit, String customerName,
                               String supplierName, BigDecimal balance) {
    }

    public record AccountActivity(String code, String name, String normalSide, LocalDate from, LocalDate to,
                                  BigDecimal opening, List<ActivityLine> lines, BigDecimal closing) {
    }
}
