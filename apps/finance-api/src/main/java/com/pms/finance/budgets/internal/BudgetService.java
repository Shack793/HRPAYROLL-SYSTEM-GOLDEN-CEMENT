package com.pms.finance.budgets.internal;

import com.pms.finance.approvals.ActionTypes;
import com.pms.finance.approvals.ApprovalHandler;
import com.pms.finance.approvals.ApprovalsApi;
import com.pms.finance.ledger.LedgerApi;
import com.pms.finance.platform.Amounts;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Service
public class BudgetService implements ApprovalHandler {

    private final JdbcClient jdbc;
    private final LedgerApi ledger;
    private final ApprovalsApi approvals;
    private final AuditService audit;
    private final FinanceClock clock;

    public BudgetService(JdbcClient jdbc, LedgerApi ledger, ApprovalsApi approvals, AuditService audit, FinanceClock clock) {
        this.jdbc = jdbc;
        this.ledger = ledger;
        this.approvals = approvals;
        this.audit = audit;
        this.clock = clock;
    }

    public List<Map<String, Object>> budgets() {
        return jdbc.sql("""
                SELECT b.id, b.fiscal_year, b.name, b.version, b.status, b.created_name, b.created_at, b.approved_name, b.approved_at,
                       coalesce((SELECT sum(amount) FROM budgets.lines l WHERE l.budget_id = b.id), 0) AS total,
                       (SELECT count(DISTINCT account_code) FROM budgets.lines l WHERE l.budget_id = b.id) AS accounts
                FROM budgets.budgets b ORDER BY b.fiscal_year DESC, b.version DESC
                """).query().listOfRows();
    }

    @Transactional
    public UUID create(int year, String name, UUID copyFrom) {
        int version = jdbc.sql("SELECT coalesce(max(version), 0) + 1 FROM budgets.budgets WHERE fiscal_year = :y")
                .param("y", year).query(Integer.class).single();
        UUID id = Ids.newId();
        CurrentUser u = CurrentUserProvider.current();
        jdbc.sql("""
                INSERT INTO budgets.budgets (id, fiscal_year, name, version, status, created_by, created_name)
                VALUES (:id, :y, :n, :v, 'DRAFT', :by, :name)
                """).param("id", id).param("y", year).param("n", name == null ? "Budget " + year : name).param("v", version)
                .param("by", u.id()).param("name", u.label()).update();
        if (copyFrom != null) {
            jdbc.sql("""
                    INSERT INTO budgets.lines (budget_id, account_code, period, amount)
                    SELECT :id, account_code, :y || substr(period, 5), amount FROM budgets.lines WHERE budget_id = :from
                    """).param("id", id).param("y", String.valueOf(year)).param("from", copyFrom).update();
        }
        audit.record("budget.created", "budget", id, null, Map.of("year", year, "version", version));
        return id;
    }

    /** Sets twelve monthly amounts for each account given. */
    @Transactional
    public void setLines(UUID id, List<LineInput> lines) {
        Map<String, Object> b = budget(id);
        if (!"DRAFT".equals(b.get("status"))) {
            throw new BusinessRuleException("NOT_DRAFT", "Only a draft budget can be changed. Create a new version instead.");
        }
        int year = ((Number) b.get("fiscal_year")).intValue();
        for (LineInput l : lines) {
            if (l.months() == null || l.months().size() != 12) {
                throw new BusinessRuleException("TWELVE_MONTHS", "Give twelve monthly amounts for account " + l.accountCode() + ".");
            }
            for (int m = 1; m <= 12; m++) {
                BigDecimal amt = Amounts.money(l.months().get(m - 1));
                jdbc.sql("""
                        INSERT INTO budgets.lines (budget_id, account_code, period, amount) VALUES (:b, :a, :p, :amt)
                        ON CONFLICT (budget_id, account_code, period) DO UPDATE SET amount = EXCLUDED.amount
                        """).param("b", id).param("a", l.accountCode()).param("p", YearMonth.of(year, m).toString())
                        .param("amt", amt).update();
            }
        }
        audit.record("budget.lines_set", "budget", id, null, Map.of("accounts", lines.size()));
    }

    @Transactional
    public ApprovalsApi.Ticket submit(UUID id) {
        Map<String, Object> b = budget(id);
        if (!"DRAFT".equals(b.get("status"))) {
            throw new BusinessRuleException("NOT_DRAFT", "Only a draft budget can be submitted.");
        }
        BigDecimal total = jdbc.sql("SELECT coalesce(sum(amount), 0) FROM budgets.lines WHERE budget_id = :b").param("b", id)
                .query(BigDecimal.class).single();
        jdbc.sql("UPDATE budgets.budgets SET status = 'PENDING_APPROVAL' WHERE id = :id").param("id", id).update();
        return approvals.submit(ApprovalsApi.Submission.of(ActionTypes.BUDGET, "budget", id, b.get("name") + " v" + b.get("version"),
                total, "Approve " + b.get("name") + " (version " + b.get("version") + ")", Map.of("year", b.get("fiscal_year"))));
    }

    @Override
    public String actionType() {
        return ActionTypes.BUDGET;
    }

    @Override
    public void approved(Decision d) {
        jdbc.sql("UPDATE budgets.budgets SET status = 'APPROVED', approved_name = :n, approved_at = now() WHERE id = :id")
                .param("n", d.decidedBy().label()).param("id", d.subjectId()).update();
        audit.record("budget.approved", "budget", d.subjectId(), null, Map.of("approval", d.requestNo()));
    }

    @Override
    public void rejected(Decision d) {
        jdbc.sql("UPDATE budgets.budgets SET status = 'DRAFT' WHERE id = :id AND status = 'PENDING_APPROVAL'")
                .param("id", d.subjectId()).update();
    }

    public Map<String, Object> budget(UUID id) {
        return jdbc.sql("SELECT * FROM budgets.budgets WHERE id = :id").param("id", id).query().listOfRows().stream().findFirst()
                .orElseThrow(() -> NotFoundException.of("Budget", id));
    }

    public Map<String, Object> detail(UUID id) {
        Map<String, Object> out = new LinkedHashMap<>(budget(id));
        List<Map<String, Object>> rows = jdbc.sql("""
                SELECT l.account_code, a.name AS account_name, a.type, array_agg(l.amount ORDER BY l.period) AS months, sum(l.amount) AS total
                FROM budgets.lines l JOIN ledger.accounts a ON a.code = l.account_code WHERE l.budget_id = :b
                GROUP BY l.account_code, a.name, a.type ORDER BY l.account_code
                """).param("b", id).query((rs, i) -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("accountCode", rs.getString("account_code"));
            m.put("accountName", rs.getString("account_name"));
            m.put("type", rs.getString("type"));
            BigDecimal[] months = (BigDecimal[]) rs.getArray("months").getArray();
            m.put("months", List.of(months));
            m.put("total", rs.getBigDecimal("total"));
            return m;
        }).list();
        out.put("lines", rows);
        return out;
    }

    /** Budget against actual for each account and month in a range (default: the approved budget's year to date). */
    public Map<String, Object> variance(Integer year, String toPeriod) {
        int y = year != null ? year : clock.today().getYear();
        UUID id = jdbc.sql("""
                SELECT id FROM budgets.budgets WHERE fiscal_year = :y AND status = 'APPROVED' ORDER BY version DESC LIMIT 1
                """).param("y", y).query(UUID.class).optional().orElseThrow(() -> new BusinessRuleException("NO_BUDGET",
                "There is no approved budget for " + y + "."));
        YearMonth last = toPeriod != null ? YearMonth.parse(toPeriod) : YearMonth.from(clock.today());
        if (last.getYear() != y) {
            last = YearMonth.of(y, 12);
        }
        LocalDate from = LocalDate.of(y, 1, 1);
        Map<String, BigDecimal> actual = ledger.movements(from, last.atEndOfMonth());
        List<Map<String, Object>> rows = new ArrayList<>();
        BigDecimal totalBudget = Amounts.ZERO;
        BigDecimal totalActual = Amounts.ZERO;
        for (Map<String, Object> r : jdbc.sql("""
                SELECT l.account_code, a.name, a.type, sum(l.amount) AS budget
                FROM budgets.lines l JOIN ledger.accounts a ON a.code = l.account_code
                WHERE l.budget_id = :b AND l.period <= :p GROUP BY l.account_code, a.name, a.type ORDER BY l.account_code
                """).param("b", id).param("p", last.toString()).query().listOfRows()) {
            BigDecimal budget = (BigDecimal) r.get("budget");
            BigDecimal act = actual.getOrDefault((String) r.get("account_code"), Amounts.ZERO);
            BigDecimal variance = act.subtract(budget);
            boolean favourable = "REVENUE".equals(r.get("type")) ? variance.signum() >= 0 : variance.signum() <= 0;
            Map<String, Object> m = new LinkedHashMap<>(r);
            m.put("actual", act);
            m.put("variance", variance);
            m.put("variancePct", budget.signum() != 0 ? variance.multiply(BigDecimal.valueOf(100)).divide(budget.abs(), 1, RoundingMode.HALF_UP) : null);
            m.put("favourable", favourable);
            rows.add(m);
            totalBudget = totalBudget.add(budget);
            totalActual = totalActual.add(act);
        }
        return Map.of("budgetId", id, "year", y, "through", last.toString(), "rows", rows, "budget", totalBudget, "actual", totalActual);
    }

    public record LineInput(String accountCode, List<BigDecimal> months) {
    }

    public record CreateInput(int fiscalYear, String name, UUID copyFrom) {
    }

    @Tag(name = "Budgets")
    @RestController
    @RequestMapping("/api/v1/budgets")
    @PreAuthorize("hasAuthority('PERM_FINANCE_VIEW')")
    static class BudgetController {

        private final BudgetService s;

        BudgetController(BudgetService s) {
            this.s = s;
        }

        @GetMapping
        public List<Map<String, Object>> list() {
            return s.budgets();
        }

        @PostMapping
        @PreAuthorize("hasAuthority('PERM_BUDGETS_EDIT')")
        public Map<String, Object> create(@RequestBody CreateInput in) {
            return s.detail(s.create(in.fiscalYear(), in.name(), in.copyFrom()));
        }

        @GetMapping("/{id}")
        public Map<String, Object> detail(@PathVariable UUID id) {
            return s.detail(id);
        }

        @PutMapping("/{id}/lines")
        @PreAuthorize("hasAuthority('PERM_BUDGETS_EDIT')")
        public Map<String, Object> setLines(@PathVariable UUID id, @RequestBody List<LineInput> lines) {
            s.setLines(id, lines);
            return s.detail(id);
        }

        @PostMapping("/{id}/submit")
        @PreAuthorize("hasAuthority('PERM_BUDGETS_EDIT')")
        public ApprovalsApi.Ticket submit(@PathVariable UUID id) {
            return s.submit(id);
        }

        @GetMapping("/variance")
        public Map<String, Object> variance(@RequestParam(required = false) Integer year,
                                            @RequestParam(required = false) String through) {
            return s.variance(year, through);
        }
    }
}
