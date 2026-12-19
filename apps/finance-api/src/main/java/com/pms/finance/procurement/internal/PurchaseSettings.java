// The purchasing limits the general manager sets, the department budgets and the ledger account each category is billed to.
package com.pms.finance.procurement.internal;

import com.pms.finance.operations.OperationsAccess;
import com.pms.finance.operations.Values;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.Permission;
import com.pms.finance.procurement.ProcurementInputs.PurchaseAccountInput;
import com.pms.finance.procurement.ProcurementInputs.PurchaseBudgetInput;
import com.pms.finance.procurement.ProcurementInputs.PurchaseSettingsInput;
import com.pms.finance.procurement.ProcurementViews.PurchaseAccountView;
import com.pms.finance.procurement.ProcurementViews.PurchaseBudgetView;
import com.pms.finance.procurement.ProcurementViews.PurchaseSettingsView;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
class PurchaseSettings {

    record Limits(BigDecimal smallPurchaseLimit, int quotesRequired, BigDecimal poTolerancePct, BigDecimal priceTolerancePct) {
    }

    private final JdbcClient jdbc;
    private final AuditService audit;
    private final OperationsAccess access;
    private final FinanceClock clock;

    PurchaseSettings(JdbcClient jdbc, AuditService audit, OperationsAccess access, FinanceClock clock) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.access = access;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    Limits limits() {
        return jdbc.sql("SELECT small_purchase_limit, quotes_required, po_tolerance_pct, price_tolerance_pct FROM procurement.settings WHERE id = 1")
                .query(Limits.class).single();
    }

    @Transactional(readOnly = true)
    PurchaseSettingsView view() {
        boolean full = access.user().has(Permission.PROCUREMENT_VIEW);
        boolean ledger = access.user().has(Permission.LEDGER_ADMIN);
        if (!full && !ledger && !access.user().has(Permission.PAYABLES_EDIT)) {
            throw new BusinessRuleException("FORBIDDEN", "Your role does not allow you to see the purchasing settings.");
        }
        Limits l = limits();
        int year = clock.today().getYear();
        List<PurchaseBudgetView> budgets = new ArrayList<>();
        Map<String, BigDecimal> set = new java.util.HashMap<>();
        jdbc.sql("SELECT department, amount FROM procurement.budgets WHERE year = :y").param("y", year).query().listOfRows()
                .forEach(r -> set.put((String) r.get("department"), (BigDecimal) r.get("amount")));
        PurchaseRules.DEPARTMENTS.forEach((code, name) -> budgets.add(new PurchaseBudgetView(code, name, year, set.getOrDefault(code, BigDecimal.ZERO),
                committed(code, year, null))));
        List<PurchaseAccountView> accounts = jdbc.sql("""
                SELECT c.category, c.supplier_cat, c.account_code, a.name AS account_name
                FROM procurement.category_accounts c LEFT JOIN ledger.accounts a ON a.code = c.account_code
                """).query((rs, i) -> new PurchaseAccountView(rs.getString("category"), PurchaseRules.category(rs.getString("category")).label(),
                rs.getString("supplier_cat"), rs.getString("account_code"), rs.getString("account_name"))).list().stream()
                .sorted(java.util.Comparator.comparingInt(a -> PurchaseRules.CATEGORIES.indexOf(PurchaseRules.category(a.category())))).toList();
        return new PurchaseSettingsView(l.smallPurchaseLimit(), l.quotesRequired(), l.poTolerancePct(), l.priceTolerancePct(), PurchaseRules.VAT_PCT, year,
                full ? budgets : List.of(), full || ledger ? accounts : List.of());
    }

    PurchaseSettingsView update(PurchaseSettingsInput in) {
        access.require(Permission.PROCUREMENT_APPROVE, "change the purchasing limits");
        if (in == null) {
            throw new BusinessRuleException("REQUIRED", "Enter the limits.");
        }
        Limits before = limits();
        BigDecimal small = Values.decimal(in.smallPurchaseLimit(), BigDecimal.ZERO, new BigDecimal("10000000"), 2, "The small-purchase limit is between 0 and 10,000,000.");
        int quotes = Values.whole(in.quotesRequired(), 1, 10, "Quotes required is between 1 and 10.");
        BigDecimal po = Values.decimal(in.poTolerancePct(), BigDecimal.ZERO, new BigDecimal("100"), 2, "The order tolerance is between 0 and 100 percent.");
        BigDecimal price = Values.decimal(in.priceTolerancePct(), BigDecimal.ZERO, new BigDecimal("20"), 2, "The invoice price tolerance is between 0 and 20 percent.");
        CurrentUser me = access.user();
        jdbc.sql("""
                UPDATE procurement.settings SET small_purchase_limit = :s, quotes_required = :q, po_tolerance_pct = :p, price_tolerance_pct = :t,
                    updated_by = :by, updated_name = :name, updated_at = :now WHERE id = 1
                """).param("s", small).param("q", quotes).param("p", po).param("t", price).param("by", me.id()).param("name", me.label())
                .param("now", clock.now()).update();
        audit.record("procurement.settings_changed", "procurement_settings", 1, before, limits());
        return view();
    }

    PurchaseSettingsView setBudget(PurchaseBudgetInput in) {
        access.require(Permission.PROCUREMENT_APPROVE, "set a department budget");
        if (in == null) {
            throw new BusinessRuleException("REQUIRED", "Enter the budget.");
        }
        String department = Values.oneOf(in.department(), PurchaseRules.DEPARTMENTS.keySet(), "Choose the department.");
        int thisYear = clock.today().getYear();
        int year = Values.whole(in.year(), thisYear - 1, thisYear + 1, "Choose last year, this year or next year.");
        BigDecimal amount = Values.decimal(in.amount(), BigDecimal.ZERO, new BigDecimal("100000000000"), 2, "Enter the budget in cedis, 0 for none.");
        CurrentUser me = access.user();
        BigDecimal before = jdbc.sql("SELECT amount FROM procurement.budgets WHERE department = :d AND year = :y").param("d", department).param("y", year)
                .query(BigDecimal.class).optional().orElse(null);
        jdbc.sql("""
                INSERT INTO procurement.budgets (department, year, amount, updated_by, updated_name, updated_at)
                VALUES (:d, :y, :a, :by, :name, :now)
                ON CONFLICT (department, year) DO UPDATE SET amount = :a, updated_by = :by, updated_name = :name, updated_at = :now
                """).param("d", department).param("y", year).param("a", amount).param("by", me.id()).param("name", me.label()).param("now", clock.now())
                .update();
        audit.record("procurement.budget_set", "procurement_budget", department + "/" + year, before, amount);
        return view();
    }

    PurchaseSettingsView setAccount(String category, PurchaseAccountInput in) {
        access.require(Permission.LEDGER_ADMIN, "change the ledger accounts of purchases");
        String code = Values.oneOf(category, PurchaseRules.CATEGORIES.stream().map(PurchaseRules.Category::code).toList(), "Choose the category.");
        String account = OperationsAccess.text(in == null ? null : in.accountCode(), 8, "The account");
        if (account != null && jdbc.sql("SELECT count(*) FROM ledger.accounts WHERE code = :c AND is_active").param("c", account).query(Long.class).single() == 0) {
            throw new BusinessRuleException("UNKNOWN_ACCOUNT", "Account " + account + " is not in the chart of accounts.");
        }
        CurrentUser me = access.user();
        String before = accountFor(code);
        jdbc.sql("UPDATE procurement.category_accounts SET account_code = :a, updated_by = :by, updated_name = :name, updated_at = :now WHERE category = :c")
                .param("a", account).param("by", me.id()).param("name", me.label()).param("now", clock.now()).param("c", code).update();
        audit.record("procurement.account_set", "procurement_category", code, before, account);
        return view();
    }

    @Transactional(readOnly = true)
    String accountFor(String category) {
        return jdbc.sql("SELECT account_code FROM procurement.category_accounts WHERE category = :c").param("c", category).query(String.class).optional()
                .orElse(null);
    }

    @Transactional(readOnly = true)
    BigDecimal budget(String department, int year) {
        return jdbc.sql("SELECT amount FROM procurement.budgets WHERE department = :d AND year = :y").param("d", department).param("y", year)
                .query(BigDecimal.class).optional().orElse(BigDecimal.ZERO);
    }

    @Transactional(readOnly = true)
    BigDecimal committed(String department, int year, java.util.UUID except) {
        return jdbc.sql("""
                SELECT coalesce(sum(coalesce((SELECT sum(o.subtotal_ghs) FROM procurement.orders o
                                              WHERE o.requisition_id = r.id AND o.status NOT IN ('REJECTED','CANCELLED')), r.estimated_total)), 0)
                FROM procurement.requisitions r
                WHERE r.department = :d AND r.status IN ('APPROVED','ORDERED','DONE')
                  AND (r.decided_at AT TIME ZONE 'Africa/Accra')::date BETWEEN :from AND :to
                  AND r.id <> :except
                """).param("d", department).param("from", LocalDate.of(year, 1, 1)).param("to", LocalDate.of(year, 12, 31))
                .param("except", except == null ? new java.util.UUID(0, 0) : except).query(BigDecimal.class).single();
    }
}
