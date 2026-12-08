package com.pms.finance.ledger.internal;

import com.pms.finance.ledger.JournalRequest;
import com.pms.finance.ledger.LedgerApi;
import com.pms.finance.platform.Amounts;
import com.pms.finance.platform.FinanceProperties;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.NumberSeries;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Posting rules for the whole service. Checks here give readable errors; the same rules are enforced
 * again by database triggers (V3__ledger.sql) so no code path can bypass them.
 */
@Service
public class LedgerService implements LedgerApi {

    private static final Pattern CODE = Pattern.compile("\\d+");
    /** Sources allowed to post into a soft-closed month (adjustments made while closing it). */
    private static final Set<String> SOFT_CLOSE_SOURCES = Set.of("manual_journal", "fx_revaluation", "reversal");

    private final JdbcClient jdbc;
    private final NumberSeries numbers;
    private final FinanceProperties properties;
    private final Map<String, String> purposeCache = new ConcurrentHashMap<>();

    public LedgerService(JdbcClient jdbc, NumberSeries numbers, FinanceProperties properties) {
        this.jdbc = jdbc;
        this.numbers = numbers;
        this.properties = properties;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public PostedEntry post(JournalRequest request) {
        if (request.date() == null) {
            throw new BusinessRuleException("ENTRY_DATE_REQUIRED", "A journal entry needs a date.");
        }
        List<Resolved> lines = new ArrayList<>();
        BigDecimal debits = Amounts.ZERO;
        BigDecimal credits = Amounts.ZERO;
        for (JournalRequest.JournalLine l : request.lines()) {
            BigDecimal d = Amounts.money(l.debit());
            BigDecimal c = Amounts.money(l.credit());
            if (d.signum() < 0 || c.signum() < 0 || (d.signum() > 0 && c.signum() > 0)) {
                throw new BusinessRuleException("BAD_LINE", "A journal line is either a debit or a credit, never negative.");
            }
            if (d.signum() == 0 && c.signum() == 0) {
                continue;
            }
            lines.add(new Resolved(resolve(l.account()), d, c, l));
            debits = debits.add(d);
            credits = credits.add(c);
        }
        if (lines.size() < 2 || debits.compareTo(credits) != 0 || debits.signum() == 0) {
            throw new BusinessRuleException("UNBALANCED",
                    "The entry does not balance: debits " + Amounts.moneyText(debits) + ", credits " + Amounts.moneyText(credits) + ".");
        }
        String period = ensurePeriod(request.date());
        String status = jdbc.sql("SELECT status FROM ledger.fiscal_periods WHERE period = :p").param("p", period)
                .query(String.class).single();
        if ("CLOSED".equals(status)) {
            throw new BusinessRuleException("PERIOD_CLOSED", "The month " + period + " is closed. Post in an open month.");
        }
        if ("SOFT_CLOSED".equals(status) && !SOFT_CLOSE_SOURCES.contains(request.sourceType())) {
            throw new BusinessRuleException("PERIOD_SOFT_CLOSED",
                    "The month " + period + " is being closed. Only approved adjustments can be posted into it.");
        }
        CurrentUser user = CurrentUserProvider.current();
        UUID id = Ids.newId();
        String entryNo = numbers.next("JE", request.date().getYear());
        jdbc.sql("""
                INSERT INTO ledger.journal_entries (id, entry_no, entry_date, period, source_type, source_id, source_no,
                    memo, currency, total, reversal_of, created_by, created_name)
                VALUES (:id, :no, :date, :period, :type, :sourceId, :sourceNo, :memo, :currency, :total, :reversalOf, :by, :byName)
                """)
                .param("id", id).param("no", entryNo).param("date", request.date()).param("period", period)
                .param("type", request.sourceType()).param("sourceId", request.sourceId())
                .param("sourceNo", request.sourceNo()).param("memo", truncate(request.memo(), 500))
                .param("currency", properties.baseCurrency()).param("total", debits)
                .param("reversalOf", request.reversalOf()).param("by", user.id()).param("byName", user.label())
                .update();
        int n = 1;
        for (Resolved r : lines) {
            JournalRequest.JournalLine l = r.source();
            jdbc.sql("""
                    INSERT INTO ledger.journal_lines (entry_id, line_no, entry_date, account_code, debit, credit, customer_id,
                        supplier_id, sku, cost_centre, memo, txn_currency, txn_amount, fx_rate)
                    VALUES (:entry, :n, :date, :code, :d, :c, :customer, :supplier, :sku, :cc, :memo, :cur, :amt, :rate)
                    """)
                    .param("entry", id).param("n", n++).param("date", request.date()).param("code", r.code())
                    .param("d", r.debit()).param("c", r.credit()).param("customer", l.customerId())
                    .param("supplier", l.supplierId()).param("sku", l.sku()).param("cc", l.costCentre())
                    .param("memo", truncate(l.memo() != null ? l.memo() : request.memo(), 500))
                    .param("cur", l.txnCurrency()).param("amt", l.txnAmount()).param("rate", l.fxRate())
                    .update();
        }
        return new PostedEntry(id, entryNo, period, request.date(), debits);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public PostedEntry reverse(UUID entryId, LocalDate date, String memo) {
        Header h = jdbc.sql("SELECT id, entry_no, source_type, source_id, source_no FROM ledger.journal_entries WHERE id = :id")
                .param("id", entryId).query(Header.class).optional()
                .orElseThrow(() -> NotFoundException.of("Journal entry", entryId));
        boolean reversed = jdbc.sql("SELECT count(*) FROM ledger.journal_entries WHERE reversal_of = :id")
                .param("id", entryId).query(Long.class).single() > 0;
        if (reversed) {
            throw new BusinessRuleException("ALREADY_REVERSED", "Entry " + h.entryNo() + " has already been reversed.");
        }
        List<LineRow> lines = jdbc.sql("""
                SELECT account_code, debit, credit, customer_id, supplier_id, sku, cost_centre, memo, txn_currency, txn_amount, fx_rate
                FROM ledger.journal_lines WHERE entry_id = :id ORDER BY line_no
                """).param("id", entryId).query(LineRow.class).list();
        JournalRequest.Builder b = JournalRequest.on(date).source("reversal", h.sourceId(), h.sourceNo())
                .memo(memo != null ? memo : "Reversal of " + h.entryNo()).reversalOf(entryId);
        for (LineRow l : lines) {
            b.line(new JournalRequest.JournalLine(l.accountCode(), l.credit(), l.debit(), l.customerId(), l.supplierId(),
                    l.sku(), l.costCentre(), l.memo(), l.txnCurrency(),
                    l.txnAmount() == null ? null : l.txnAmount().negate(), l.fxRate()));
        }
        return post(b.build());
    }

    @Override
    public String accountFor(String purpose) {
        return purposeCache.computeIfAbsent(purpose, p -> jdbc.sql(
                        "SELECT code FROM ledger.accounts WHERE purpose = :p AND is_active").param("p", p)
                .query(String.class).optional()
                .orElseThrow(() -> new BusinessRuleException("NO_ACCOUNT",
                        "No active account is set up for '" + p + "' in the chart of accounts.")));
    }

    void forgetPurposes() {
        purposeCache.clear();
    }

    @Override
    public BigDecimal balance(String purposeOrCode, UUID customerId, UUID supplierId, LocalDate asAt) {
        String code = resolve(purposeOrCode);
        String side = jdbc.sql("SELECT normal_side FROM ledger.accounts WHERE code = :c").param("c", code)
                .query(String.class).single();
        Map<String, Object> args = new HashMap<>();
        args.put("code", code);
        StringBuilder sql = new StringBuilder(
                "SELECT coalesce(sum(debit),0) - coalesce(sum(credit),0) FROM ledger.journal_lines WHERE account_code = :code");
        if (customerId != null) {
            sql.append(" AND customer_id = :cust");
            args.put("cust", customerId);
        }
        if (supplierId != null) {
            sql.append(" AND supplier_id = :supp");
            args.put("supp", supplierId);
        }
        if (asAt != null) {
            sql.append(" AND entry_date <= :asAt");
            args.put("asAt", asAt);
        }
        BigDecimal net = jdbc.sql(sql.toString()).params(args).query(BigDecimal.class).single();
        return Amounts.money("DEBIT".equals(side) ? net : net.negate());
    }

    @Override
    public Map<String, BigDecimal> movements(LocalDate from, LocalDate to) {
        Map<String, BigDecimal> out = new HashMap<>();
        jdbc.sql("""
                SELECT l.account_code, a.normal_side, coalesce(sum(l.debit),0) - coalesce(sum(l.credit),0) AS net
                FROM ledger.journal_lines l JOIN ledger.accounts a ON a.code = l.account_code
                WHERE l.entry_date BETWEEN :from AND :to GROUP BY l.account_code, a.normal_side
                """).param("from", from).param("to", to).query((rs, i) -> {
            BigDecimal net = rs.getBigDecimal("net");
            out.put(rs.getString("account_code"), Amounts.money("DEBIT".equals(rs.getString("normal_side")) ? net : net.negate()));
            return null;
        }).list();
        return out;
    }

    @Override
    public String periodStatus(LocalDate date) {
        String period = ensurePeriod(date);
        return jdbc.sql("SELECT status FROM ledger.fiscal_periods WHERE period = :p").param("p", period)
                .query(String.class).single();
    }

    @Override
    public BigDecimal fxRate(String currency, LocalDate date) {
        if (currency == null || currency.equalsIgnoreCase(properties.baseCurrency())) {
            return BigDecimal.ONE;
        }
        return jdbc.sql("""
                SELECT rate FROM ledger.fx_rates WHERE currency = :c AND rate_date <= :d ORDER BY rate_date DESC LIMIT 1
                """).param("c", currency.toUpperCase()).param("d", date).query(BigDecimal.class).optional()
                .orElseThrow(() -> new BusinessRuleException("NO_FX_RATE",
                        "There is no " + currency + " exchange rate on or before " + date + ". Add one under Exchange rates."));
    }

    /** Creates the month on first use (open) and returns its key (YYYY-MM). */
    String ensurePeriod(LocalDate date) {
        YearMonth ym = YearMonth.from(date);
        String period = ym.toString();
        jdbc.sql("""
                INSERT INTO ledger.fiscal_periods (period, fiscal_year, starts_on, ends_on, status)
                VALUES (:p, :y, :s, :e, 'OPEN') ON CONFLICT (period) DO NOTHING
                """).param("p", period).param("y", ym.getYear()).param("s", ym.atDay(1)).param("e", ym.atEndOfMonth()).update();
        return period;
    }

    private String resolve(String account) {
        if (account == null || account.isBlank()) {
            throw new BusinessRuleException("ACCOUNT_REQUIRED", "Every journal line needs an account.");
        }
        if (CODE.matcher(account).matches()) {
            Boolean active = jdbc.sql("SELECT is_active FROM ledger.accounts WHERE code = :c").param("c", account)
                    .query(Boolean.class).optional()
                    .orElseThrow(() -> new BusinessRuleException("UNKNOWN_ACCOUNT", "Account " + account + " does not exist."));
            if (!active) {
                throw new BusinessRuleException("INACTIVE_ACCOUNT", "Account " + account + " is not active.");
            }
            return account;
        }
        return accountFor(account);
    }

    private static String truncate(String s, int max) {
        return s == null ? null : s.length() <= max ? s : s.substring(0, max);
    }

    record Resolved(String code, BigDecimal debit, BigDecimal credit, JournalRequest.JournalLine source) {
    }

    record Header(UUID id, String entryNo, String sourceType, UUID sourceId, String sourceNo) {
    }

    record LineRow(String accountCode, BigDecimal debit, BigDecimal credit, UUID customerId, UUID supplierId, String sku,
                   String costCentre, String memo, String txnCurrency, BigDecimal txnAmount, BigDecimal fxRate) {
    }
}
