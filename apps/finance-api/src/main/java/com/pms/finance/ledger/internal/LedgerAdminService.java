package com.pms.finance.ledger.internal;

import com.pms.finance.approvals.ActionTypes;
import com.pms.finance.approvals.ApprovalHandler;
import com.pms.finance.approvals.ApprovalsApi;
import com.pms.finance.ledger.AccountPurpose;
import com.pms.finance.ledger.JournalRequest;
import com.pms.finance.ledger.LedgerApi;
import com.pms.finance.ledger.PeriodCloseCheck;
import com.pms.finance.platform.Amounts;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.Json;
import com.pms.finance.platform.NumberSeries;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Chart of accounts, months (close, reopen), manual journals and exchange rates. */
@Service
public class LedgerAdminService {

    private final JdbcClient jdbc;
    private final LedgerService ledger;
    private final ApprovalsApi approvals;
    private final AuditService audit;
    private final NumberSeries numbers;
    private final FinanceClock clock;
    private final Json json;
    private final List<PeriodCloseCheck> checks;

    public LedgerAdminService(JdbcClient jdbc, LedgerService ledger, ApprovalsApi approvals, AuditService audit,
                              NumberSeries numbers, FinanceClock clock, Json json, List<PeriodCloseCheck> checks) {
        this.jdbc = jdbc;
        this.ledger = ledger;
        this.approvals = approvals;
        this.audit = audit;
        this.numbers = numbers;
        this.clock = clock;
        this.json = json;
        this.checks = checks;
    }

    /* ---------------------------------------------------------------- chart of accounts */

    public List<Account> accounts(boolean withBalances) {
        List<Account> list = jdbc.sql("""
                SELECT a.code, a.name, a.type, a.normal_side, a.purpose, a.pms_code, a.parent_code, a.is_control,
                       a.is_active, a.description,
                       CASE WHEN a.normal_side = 'DEBIT' THEN coalesce(sum(l.debit) - sum(l.credit), 0)
                            ELSE coalesce(sum(l.credit) - sum(l.debit), 0) END AS balance
                FROM ledger.accounts a LEFT JOIN ledger.journal_lines l ON l.account_code = a.code
                GROUP BY a.code ORDER BY a.code
                """).query(Account.class).list();
        return withBalances ? list : list.stream().map(a -> a.withBalance(null)).toList();
    }

    @Transactional
    public Account saveAccount(String code, AccountInput in, boolean create) {
        if (create) {
            if (in.code() == null || !in.code().matches("\\d{3,8}")) {
                throw new BusinessRuleException("BAD_CODE", "Account codes are 3 to 8 digits.");
            }
            String side = in.normalSide() != null ? in.normalSide()
                    : ("ASSET".equals(in.type()) || "EXPENSE".equals(in.type()) ? "DEBIT" : "CREDIT");
            jdbc.sql("""
                    INSERT INTO ledger.accounts (code, name, type, normal_side, purpose, pms_code, parent_code, is_control, description)
                    VALUES (:code, :name, :type, :side, :purpose, :pms, :parent, :control, :desc)
                    """).param("code", in.code()).param("name", in.name()).param("type", in.type()).param("side", side)
                    .param("purpose", blankToNull(in.purpose())).param("pms", blankToNull(in.pmsCode()))
                    .param("parent", blankToNull(in.parentCode())).param("control", in.control() != null && in.control())
                    .param("desc", in.description()).update();
            audit.record("account.created", "account", in.code(), null, in);
            ledger.forgetPurposes();
            return account(in.code());
        }
        Account before = account(code);
        jdbc.sql("""
                UPDATE ledger.accounts SET name = coalesce(:name, name), pms_code = coalesce(:pms, pms_code),
                  description = coalesce(:desc, description), is_active = coalesce(:active, is_active),
                  purpose = CASE WHEN :purposeSet THEN :purpose ELSE purpose END
                WHERE code = :code
                """).param("name", in.name()).param("pms", in.pmsCode()).param("desc", in.description())
                .param("active", in.active()).param("purposeSet", in.purpose() != null)
                .param("purpose", blankToNull(in.purpose())).param("code", code).update();
        audit.record("account.updated", "account", code, before, account(code));
        ledger.forgetPurposes();
        return account(code);
    }

    public Account account(String code) {
        return accounts(true).stream().filter(a -> a.code().equals(code)).findFirst()
                .orElseThrow(() -> NotFoundException.of("Account", code));
    }

    /* ---------------------------------------------------------------- months */

    public List<Period> periods() {
        LocalDate today = clock.today();
        ledger.ensurePeriod(today);
        ledger.ensurePeriod(today.minusMonths(1));
        return jdbc.sql("""
                SELECT period, fiscal_year, starts_on, ends_on, status, soft_closed_name, soft_closed_at, closed_name,
                       closed_at, reopened_name, reopened_at, note,
                       (SELECT count(*) FROM ledger.journal_entries e WHERE e.period = p.period) AS entries
                FROM ledger.fiscal_periods p ORDER BY period DESC LIMIT 24
                """).query(Period.class).list();
    }

    public Checklist checklist(String period) {
        YearMonth ym = parse(period);
        List<PeriodCloseCheck.Issue> issues = new ArrayList<>();
        for (PeriodCloseCheck check : checks) {
            issues.addAll(check.check(period, ym.atDay(1), ym.atEndOfMonth()));
        }
        Map<String, Object> tb = jdbc.sql("""
                SELECT coalesce(sum(debit),0) AS debits, coalesce(sum(credit),0) AS credits
                FROM ledger.journal_lines WHERE entry_date BETWEEN :f AND :t
                """).param("f", ym.atDay(1)).param("t", ym.atEndOfMonth()).query().singleRow();
        BigDecimal d = (BigDecimal) tb.get("debits");
        BigDecimal c = (BigDecimal) tb.get("credits");
        if (d.compareTo(c) != 0) {
            issues.add(new PeriodCloseCheck.Issue("Ledger", "TRIAL_BALANCE", "The trial balance for the month does not agree",
                    1, true, "/finance/ledger/trial-balance"));
        }
        long pendingJournals = jdbc.sql("""
                SELECT count(*) FROM ledger.manual_journals WHERE status = 'PENDING_APPROVAL' AND entry_date BETWEEN :f AND :t
                """).param("f", ym.atDay(1)).param("t", ym.atEndOfMonth()).query(Long.class).single();
        if (pendingJournals > 0) {
            issues.add(new PeriodCloseCheck.Issue("Ledger", "PENDING_JOURNALS",
                    pendingJournals + " manual journal(s) dated in this month are waiting for approval", pendingJournals,
                    true, "/finance/approvals"));
        }
        boolean ended = ym.atEndOfMonth().isBefore(clock.today());
        if (!ended) {
            issues.add(new PeriodCloseCheck.Issue("Ledger", "NOT_ENDED", "The month has not ended yet", 1, true, null));
        }
        String status = jdbc.sql("SELECT status FROM ledger.fiscal_periods WHERE period = :p").param("p", period)
                .query(String.class).optional().orElse("OPEN");
        long blockers = issues.stream().filter(PeriodCloseCheck.Issue::blocking).count();
        return new Checklist(period, status, issues, blockers == 0, Amounts.money(d), Amounts.money(c));
    }

    @Transactional
    public Period softClose(String period) {
        YearMonth ym = parse(period);
        if (!ym.atEndOfMonth().isBefore(clock.today())) {
            throw new BusinessRuleException("NOT_ENDED", "Only a month that has ended can be closed.");
        }
        ledger.ensurePeriod(ym.atDay(1));
        CurrentUser u = CurrentUserProvider.current();
        int n = jdbc.sql("""
                UPDATE ledger.fiscal_periods SET status = 'SOFT_CLOSED', soft_closed_by = :by, soft_closed_name = :name,
                  soft_closed_at = now() WHERE period = :p AND status = 'OPEN'
                """).param("by", u.id()).param("name", u.label()).param("p", period).update();
        if (n == 0) {
            throw new BusinessRuleException("NOT_OPEN", period + " is not open.");
        }
        audit.record("period.soft_closed", "period", period, Map.of("status", "OPEN"), Map.of("status", "SOFT_CLOSED"));
        return period(period);
    }

    @Transactional
    public Period close(String period, String note) {
        Checklist list = checklist(period);
        if (!list.canClose()) {
            throw new BusinessRuleException("CLOSE_BLOCKED", "The month cannot be closed until the checklist is clear.",
                    Map.of("issues", list.issues()));
        }
        CurrentUser u = CurrentUserProvider.current();
        int n = jdbc.sql("""
                UPDATE ledger.fiscal_periods SET status = 'CLOSED', closed_by = :by, closed_name = :name, closed_at = now(),
                  note = :note WHERE period = :p AND status IN ('OPEN','SOFT_CLOSED')
                """).param("by", u.id()).param("name", u.label()).param("note", note).param("p", period).update();
        if (n == 0) {
            throw new BusinessRuleException("ALREADY_CLOSED", period + " is already closed.");
        }
        audit.record("period.closed", "period", period, Map.of("status", list.status()), Map.of("status", "CLOSED", "note", String.valueOf(note)));
        return period(period);
    }

    @Transactional
    public ApprovalsApi.Ticket requestReopen(String period, String reason) {
        Period p = period(period);
        if ("OPEN".equals(p.status())) {
            throw new BusinessRuleException("NOT_CLOSED", period + " is already open.");
        }
        if (reason == null || reason.trim().length() < 5) {
            throw new BusinessRuleException("REASON_REQUIRED", "Give the reason for reopening the month.");
        }
        return approvals.submit(ApprovalsApi.Submission.of(ActionTypes.PERIOD_REOPEN, "period", null, period, null,
                "Reopen " + period + ": " + reason, Map.of("period", period, "reason", reason)));
    }

    public Period period(String period) {
        return periods().stream().filter(p -> p.period().equals(period)).findFirst()
                .orElseGet(() -> jdbc.sql("""
                        SELECT period, fiscal_year, starts_on, ends_on, status, soft_closed_name, soft_closed_at, closed_name,
                               closed_at, reopened_name, reopened_at, note, 0 AS entries
                        FROM ledger.fiscal_periods WHERE period = :p
                        """).param("p", period).query(Period.class).optional()
                        .orElseThrow(() -> NotFoundException.of("Month", period)));
    }

    /* ---------------------------------------------------------------- manual journals */

    @Transactional
    public ManualJournal requestManualJournal(ManualJournalInput in) {
        if (in.lines() == null || in.lines().size() < 2) {
            throw new BusinessRuleException("LINES_REQUIRED", "A journal needs at least two lines.");
        }
        BigDecimal debits = Amounts.sum(in.lines(), ManualLine::debit);
        BigDecimal credits = Amounts.sum(in.lines(), ManualLine::credit);
        if (debits.compareTo(credits) != 0 || debits.signum() == 0) {
            throw new BusinessRuleException("UNBALANCED", "Debits (" + debits + ") must equal credits (" + credits + ").");
        }
        for (ManualLine l : in.lines()) {
            Account a = account(l.accountCode());
            if (!a.active()) {
                throw new BusinessRuleException("INACTIVE_ACCOUNT", "Account " + a.code() + " is not active.");
            }
            if (AccountPurpose.RECEIVABLES.equals(a.purpose())) {
                throw new BusinessRuleException("RECEIVABLES_CONTROL",
                        a.code() + " " + a.name() + " is kept by invoices, receipts, credit notes and write-offs only: record one of those instead of a journal.");
            }
            if (AccountPurpose.INVENTORY_FINISHED.equals(a.purpose())) {
                throw new BusinessRuleException("INVENTORY_CONTROL",
                        a.code() + " " + a.name() + " is kept by production, dispatches, returns and stock counts only: record one of those instead of a journal.");
            }
            if (AccountPurpose.PAYABLES.equals(a.purpose())) {
                throw new BusinessRuleException("PAYABLES_CONTROL",
                        a.code() + " " + a.name() + " is kept by supplier bills, credit notes, advances and payments only: record one of those instead of a journal.");
            }
            if (a.control() && l.customerId() == null && l.supplierId() == null) {
                throw new BusinessRuleException("CONTROL_ACCOUNT",
                        a.code() + " " + a.name() + " is a control account: choose the customer or supplier for that line.");
            }
        }
        if ("CLOSED".equals(ledger.periodStatus(in.entryDate()))) {
            throw new BusinessRuleException("PERIOD_CLOSED", "That month is closed.");
        }
        UUID id = Ids.newId();
        String no = numbers.next("MJ", in.entryDate().getYear());
        CurrentUser u = CurrentUserProvider.current();
        jdbc.sql("""
                INSERT INTO ledger.manual_journals (id, journal_no, entry_date, memo, lines, total, status, requested_by, requested_name)
                VALUES (:id, :no, :date, :memo, CAST(:lines AS jsonb), :total, 'PENDING_APPROVAL', :by, :name)
                """).param("id", id).param("no", no).param("date", in.entryDate()).param("memo", in.memo())
                .param("lines", json.write(in.lines())).param("total", debits).param("by", u.id()).param("name", u.label())
                .update();
        audit.record("manual_journal.requested", "manual_journal", id, null, in);
        ApprovalsApi.Ticket t = approvals.submit(ApprovalsApi.Submission.of(ActionTypes.MANUAL_JOURNAL, "manual_journal",
                id, no, debits, "Manual journal " + no + ": " + in.memo(), Map.of("journalNo", no)));
        jdbc.sql("UPDATE ledger.manual_journals SET approval_request_id = :r WHERE id = :id AND approval_request_id IS NULL")
                .param("r", t.id()).param("id", id).update();
        return manualJournal(id);
    }

    public List<ManualJournal> manualJournals() {
        return jdbc.sql(MJ_SELECT + " ORDER BY created_at DESC, id DESC LIMIT 200").query(ManualJournal.class).list();
    }

    public ManualJournal manualJournal(UUID id) {
        return jdbc.sql(MJ_SELECT + " WHERE id = :id").param("id", id).query(ManualJournal.class).optional()
                .orElseThrow(() -> NotFoundException.of("Manual journal", id));
    }

    private static final String MJ_SELECT = """
            SELECT id, journal_no, entry_date, memo, lines::text AS lines, total, status, approval_request_id,
                   requested_name, created_at, posted_entry_no FROM ledger.manual_journals""";

    /* ---------------------------------------------------------------- exchange rates */

    public List<FxRate> rates(String currency) {
        return jdbc.sql("""
                SELECT currency, rate_date, rate, source, created_name, created_at FROM ledger.fx_rates
                WHERE (CAST(:c AS text) IS NULL OR currency = :c) ORDER BY rate_date DESC, currency LIMIT 500
                """).param("c", currency == null || currency.isBlank() ? null : currency.toUpperCase())
                .query(FxRate.class).list();
    }

    @Transactional
    public FxRate saveRate(String currency, LocalDate date, BigDecimal rate, String source) {
        if (currency == null || !currency.matches("[A-Za-z]{3}") || rate == null || rate.signum() <= 0) {
            throw new BusinessRuleException("BAD_RATE", "Enter a three-letter currency and a rate above zero.");
        }
        CurrentUser u = CurrentUserProvider.current();
        jdbc.sql("""
                INSERT INTO ledger.fx_rates (currency, rate_date, rate, source, created_name) VALUES (:c, :d, :r, :s, :n)
                ON CONFLICT (currency, rate_date) DO UPDATE SET rate = EXCLUDED.rate, source = EXCLUDED.source,
                  created_name = EXCLUDED.created_name, created_at = now()
                """).param("c", currency.toUpperCase()).param("d", date).param("r", rate)
                .param("s", source == null ? "manual" : source).param("n", u.label()).update();
        audit.record("fx_rate.saved", "fx_rate", currency.toUpperCase() + "@" + date, null,
                Map.of("rate", rate.toPlainString(), "source", String.valueOf(source)));
        return rates(currency).stream().filter(r -> r.rateDate().equals(date)).findFirst().orElseThrow();
    }

    /* ---------------------------------------------------------------- approval handlers */

    @Service
    static class ManualJournalApproval implements ApprovalHandler {

        private final JdbcClient jdbc;
        private final LedgerApi ledger;
        private final Json json;
        private final AuditService audit;

        ManualJournalApproval(JdbcClient jdbc, LedgerApi ledger, Json json, AuditService audit) {
            this.jdbc = jdbc;
            this.ledger = ledger;
            this.json = json;
            this.audit = audit;
        }

        @Override
        public String actionType() {
            return ActionTypes.MANUAL_JOURNAL;
        }

        @Override
        public void approved(Decision d) {
            Map<String, Object> mj = jdbc.sql("""
                    SELECT journal_no, entry_date, memo, lines::text AS lines, status FROM ledger.manual_journals WHERE id = :id FOR UPDATE
                    """).param("id", d.subjectId()).query().singleRow();
            if (!"PENDING_APPROVAL".equals(mj.get("status"))) {
                throw new BusinessRuleException("NOT_PENDING", "This journal is no longer waiting for approval.");
            }
            String no = (String) mj.get("journal_no");
            LocalDate date = ((java.sql.Date) mj.get("entry_date")).toLocalDate();
            JournalRequest.Builder b = JournalRequest.on(date).source("manual_journal", d.subjectId(), no)
                    .memo("Manual journal " + no + ": " + mj.get("memo"));
            for (Map<String, Object> l : json.readList((String) mj.get("lines"))) {
                BigDecimal debit = l.get("debit") == null ? Amounts.ZERO : Amounts.money(String.valueOf(l.get("debit")));
                BigDecimal credit = l.get("credit") == null ? Amounts.ZERO : Amounts.money(String.valueOf(l.get("credit")));
                b.line(new JournalRequest.JournalLine((String) l.get("accountCode"), debit, credit,
                        uuid(l.get("customerId")), uuid(l.get("supplierId")), null, (String) l.get("costCentre"),
                        (String) l.get("memo"), null, null, null));
            }
            LedgerApi.PostedEntry e = ledger.post(b.build());
            jdbc.sql("""
                    UPDATE ledger.manual_journals SET status = 'POSTED', posted_entry_id = :e, posted_entry_no = :no WHERE id = :id
                    """).param("e", e.id()).param("no", e.entryNo()).param("id", d.subjectId()).update();
            audit.record("manual_journal.posted", "manual_journal", d.subjectId(), Map.of("status", "PENDING_APPROVAL"),
                    Map.of("status", "POSTED", "entryNo", e.entryNo()));
        }

        @Override
        public void rejected(Decision d) {
            jdbc.sql("UPDATE ledger.manual_journals SET status = :s WHERE id = :id AND status = 'PENDING_APPROVAL'")
                    .param("s", "CANCELLED".equals(d.outcome()) ? "CANCELLED" : "REJECTED").param("id", d.subjectId()).update();
        }

        private static UUID uuid(Object v) {
            return v == null || String.valueOf(v).isBlank() ? null : UUID.fromString(String.valueOf(v));
        }
    }

    @Service
    static class PeriodReopenApproval implements ApprovalHandler {

        private final JdbcClient jdbc;
        private final AuditService audit;

        PeriodReopenApproval(JdbcClient jdbc, AuditService audit) {
            this.jdbc = jdbc;
            this.audit = audit;
        }

        @Override
        public String actionType() {
            return ActionTypes.PERIOD_REOPEN;
        }

        @Override
        public void approved(Decision d) {
            String period = String.valueOf(d.payload().get("period"));
            jdbc.sql("""
                    UPDATE ledger.fiscal_periods SET status = 'OPEN', reopened_by = :by, reopened_name = :name, reopened_at = now(),
                      note = :note WHERE period = :p
                    """).param("by", d.decidedBy().id()).param("name", d.decidedBy().label())
                    .param("note", "Reopened: " + d.payload().get("reason")).param("p", period).update();
            audit.record("period.reopened", "period", period, Map.of("status", "CLOSED"),
                    Map.of("status", "OPEN", "reason", String.valueOf(d.payload().get("reason")), "approval", d.requestNo()));
        }
    }

    /* ---------------------------------------------------------------- types */

    private static YearMonth parse(String period) {
        try {
            return YearMonth.parse(period);
        } catch (RuntimeException e) {
            throw new BusinessRuleException("BAD_PERIOD", "Months are written YYYY-MM.");
        }
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    public record Account(String code, String name, String type, String normalSide, String purpose, String pmsCode,
                          String parentCode, boolean isControl, boolean isActive, String description, BigDecimal balance) {

        boolean control() {
            return isControl;
        }

        boolean active() {
            return isActive;
        }

        Account withBalance(BigDecimal b) {
            return new Account(code, name, type, normalSide, purpose, pmsCode, parentCode, isControl, isActive, description, b);
        }
    }

    public record AccountInput(String code, String name, String type, String normalSide, String purpose, String pmsCode,
                               String parentCode, Boolean control, Boolean active, String description) {
    }

    public record Period(String period, int fiscalYear, LocalDate startsOn, LocalDate endsOn, String status,
                         String softClosedName, OffsetDateTime softClosedAt, String closedName, OffsetDateTime closedAt,
                         String reopenedName, OffsetDateTime reopenedAt, String note, long entries) {
    }

    public record Checklist(String period, String status, List<PeriodCloseCheck.Issue> issues, boolean canClose,
                            BigDecimal debits, BigDecimal credits) {
    }

    public record ManualLine(String accountCode, BigDecimal debit, BigDecimal credit, UUID customerId, UUID supplierId,
                             String costCentre, String memo) {
    }

    public record ManualJournalInput(LocalDate entryDate, String memo, List<ManualLine> lines) {
    }

    public record ManualJournal(UUID id, String journalNo, LocalDate entryDate, String memo, String lines,
                                BigDecimal total, String status, UUID approvalRequestId, String requestedName,
                                OffsetDateTime createdAt, String postedEntryNo) {
    }

    public record FxRate(String currency, LocalDate rateDate, BigDecimal rate, String source, String createdName,
                         OffsetDateTime createdAt) {
    }

    @SuppressWarnings("unused")
    private static Map<String, Object> map() {
        return new LinkedHashMap<>();
    }
}
