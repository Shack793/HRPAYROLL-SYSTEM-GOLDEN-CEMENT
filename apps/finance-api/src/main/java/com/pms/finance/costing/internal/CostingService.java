package com.pms.finance.costing.internal;

import com.pms.finance.billing.BillingEvents;
import com.pms.finance.costing.CostingApi;
import com.pms.finance.ledger.AccountPurpose;
import com.pms.finance.ledger.JournalRequest;
import com.pms.finance.ledger.LedgerApi;
import com.pms.finance.platform.Amounts;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.Json;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.platform.settings.SettingKey;
import com.pms.finance.platform.settings.SettingsService;
import com.pms.finance.pricing.PricingApi;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Service
public class CostingService implements CostingApi {

    static final Set<String> TYPES = Set.of("MATERIAL", "ENERGY", "PACKAGING", "LABOUR", "OVERHEAD");

    private final JdbcClient jdbc;
    private final LedgerApi ledger;
    private final PricingApi pricing;
    private final SettingsService settings;
    private final AuditService audit;
    private final FinanceClock clock;
    private final Json json;

    public CostingService(JdbcClient jdbc, LedgerApi ledger, PricingApi pricing, SettingsService settings, AuditService audit,
                          FinanceClock clock, Json json) {
        this.jdbc = jdbc;
        this.ledger = ledger;
        this.pricing = pricing;
        this.settings = settings;
        this.audit = audit;
        this.clock = clock;
        this.json = json;
    }

    @Override
    @Transactional
    public UUID recordProduction(ProductionReport r) {
        try {
            YearMonth.parse(r.period());
        } catch (RuntimeException e) {
            throw new BusinessRuleException("BAD_PERIOD", "The period is written YYYY-MM.");
        }
        pricing.product(r.sku()).orElseThrow(() -> new BusinessRuleException("UNKNOWN_PRODUCT", "Unknown product " + r.sku()));
        if (r.tonnesProduced() == null || r.tonnesProduced().signum() <= 0) {
            throw new BusinessRuleException("TONNES_REQUIRED", "Enter the tonnes produced.");
        }
        for (ProductionReport.Input i : r.inputs()) {
            if (!TYPES.contains(i.type())) {
                throw new BusinessRuleException("BAD_TYPE", "Cost types are " + TYPES);
            }
        }
        String source = r.sourceRef() != null ? r.sourceRef() : r.period() + ":" + r.sku();
        jdbc.sql("DELETE FROM costing.production_inputs WHERE period = :p AND sku = :s AND source_ref = :src")
                .param("p", r.period()).param("s", r.sku()).param("src", source).update();
        CurrentUser u = CurrentUserProvider.current();
        for (ProductionReport.Input i : r.inputs()) {
            jdbc.sql("""
                    INSERT INTO costing.production_inputs (id, period, sku, input_type, description, quantity, uom, amount, source_ref, created_by)
                    VALUES (:id, :p, :s, :t, :d, :q, :u, :a, :src, :by)
                    """).param("id", Ids.newId()).param("p", r.period()).param("s", r.sku()).param("t", i.type())
                    .param("d", i.description()).param("q", i.quantity()).param("u", i.uom()).param("a", Amounts.money(i.amount()))
                    .param("src", source).param("by", u.label()).update();
        }
        jdbc.sql("""
                INSERT INTO costing.production_output (period, sku, tonnes, source_ref) VALUES (:p, :s, :t, :src)
                ON CONFLICT (period, sku) DO UPDATE SET tonnes = EXCLUDED.tonnes, source_ref = EXCLUDED.source_ref, updated_at = now()
                """).param("p", r.period()).param("s", r.sku()).param("t", r.tonnesProduced()).param("src", source).update();
        UUID id = recompute(r.period(), r.sku());
        absorb(r.period(), r.sku());
        audit.record("costing.production_recorded", "standard_cost", r.period() + ":" + r.sku(), null,
                Map.of("tonnes", r.tonnesProduced().toPlainString(), "inputs", r.inputs().size()));
        return id;
    }

    /**
     * Capitalises the month's production into finished goods: Dr Finished cement, Cr raw materials and
     * packaging consumed, Cr energy, labour and overhead absorbed. A corrected report reverses the earlier entry.
     */
    void absorb(String period, String sku) {
        jdbc.sql("SELECT entry_id FROM costing.production_output WHERE period = :p AND sku = :s AND entry_id IS NOT NULL")
                .param("p", period).param("s", sku).query(UUID.class).optional()
                .ifPresent(previous -> ledger.reverse(previous, clock.today(), "Production report for " + period + " " + sku + " replaced"));
        Map<String, BigDecimal> byType = new LinkedHashMap<>();
        jdbc.sql("SELECT input_type, sum(amount) AS amount FROM costing.production_inputs WHERE period = :p AND sku = :s GROUP BY input_type")
                .param("p", period).param("s", sku).query((rs, i) -> byType.put(rs.getString(1), rs.getBigDecimal(2))).list();
        BigDecimal total = byType.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        if (total.signum() <= 0) {
            return;
        }
        YearMonth ym = YearMonth.parse(period);
        LocalDate date = ym.atEndOfMonth().isAfter(clock.today()) ? clock.today() : ym.atEndOfMonth();
        if ("CLOSED".equals(ledger.periodStatus(date))) {
            date = clock.today();
        }
        JournalRequest.Builder j = JournalRequest.on(date).source("production", null, period + " " + sku)
                .memo("Production " + period + " · " + sku + " capitalised to finished goods")
                .debit(AccountPurpose.INVENTORY_FINISHED, total).sku(sku);
        Map<String, String> credit = Map.of("MATERIAL", AccountPurpose.INVENTORY_RAW, "PACKAGING", AccountPurpose.INVENTORY_PACKAGING,
                "ENERGY", "5200", "LABOUR", "5400", "OVERHEAD", "5500");
        byType.forEach((type, amount) -> j.credit(credit.get(type), amount).sku(sku));
        LedgerApi.PostedEntry e = ledger.post(j.build());
        jdbc.sql("UPDATE costing.production_output SET entry_id = :e WHERE period = :p AND sku = :s")
                .param("e", e.id()).param("p", period).param("s", sku).update();
    }

    UUID recompute(String period, String sku) {
        BigDecimal tonnes = jdbc.sql("SELECT tonnes FROM costing.production_output WHERE period = :p AND sku = :s")
                .param("p", period).param("s", sku).query(BigDecimal.class).single();
        List<Map<String, Object>> parts = jdbc.sql("""
                SELECT input_type, sum(amount) AS amount FROM costing.production_inputs WHERE period = :p AND sku = :s GROUP BY input_type
                """).param("p", period).param("s", sku).query().listOfRows();
        BigDecimal total = parts.stream().map(m -> (BigDecimal) m.get("amount")).reduce(BigDecimal.ZERO, BigDecimal::add);
        Map<String, Object> components = new LinkedHashMap<>();
        for (Map<String, Object> p : parts) {
            components.put((String) p.get("input_type"), ((BigDecimal) p.get("amount")).divide(tonnes, 2, RoundingMode.HALF_UP));
        }
        BigDecimal perTonne = total.divide(tonnes, 2, RoundingMode.HALF_UP);
        UUID id = Ids.newId();
        jdbc.sql("""
                INSERT INTO costing.standard_costs (id, period, sku, tonnes, total_cost, cost_per_tonne, components)
                VALUES (:id, :p, :s, :t, :tc, :cpt, CAST(:c AS jsonb))
                ON CONFLICT (period, sku) DO UPDATE SET tonnes = EXCLUDED.tonnes, total_cost = EXCLUDED.total_cost,
                  cost_per_tonne = EXCLUDED.cost_per_tonne, components = EXCLUDED.components, computed_at = now()
                """).param("id", id).param("p", period).param("s", sku).param("t", tonnes).param("tc", Amounts.money(total))
                .param("cpt", perTonne).param("c", json.write(components)).update();
        return id;
    }

    /** The standard cost per tonne in force on a date: that month's, else the latest earlier month. */
    Optional<BigDecimal> costPerTonne(String sku, LocalDate date) {
        return jdbc.sql("""
                SELECT cost_per_tonne FROM costing.standard_costs WHERE sku = :s AND period <= :p ORDER BY period DESC LIMIT 1
                """).param("s", sku).param("p", YearMonth.from(date).toString()).query(BigDecimal.class).optional();
    }

    /** Cost of sales for each cement delivery invoiced: Dr Cost of sales, Cr Finished goods. */
    @ApplicationModuleListener
    void onInvoiceIssued(BillingEvents.InvoiceIssued e) {
        if (!"INVOICE".equals(e.kind()) || !settings.flag(SettingKey.COSTING_POST_COGS)) {
            return;
        }
        CurrentUserProvider.runAs(CurrentUser.system("Cost of sales"), () -> postCogs(e));
    }

    @Transactional
    public void postCogs(BillingEvents.InvoiceIssued e) {
        if (jdbc.sql("SELECT count(*) FROM costing.cogs_postings WHERE invoice_id = :i").param("i", e.invoiceId())
                .query(Long.class).single() > 0) {
            return;
        }
        BigDecimal total = Amounts.ZERO;
        BigDecimal tonnes = BigDecimal.ZERO;
        List<String> missing = new ArrayList<>();
        JournalRequest.Builder j = JournalRequest.on(e.invoiceDate()).source("cogs", e.invoiceId(), e.invoiceNo())
                .memo("Cost of sales · " + e.invoiceNo());
        for (BillingEvents.InvoiceIssued.InvoicedLine l : e.lines()) {
            boolean cement = pricing.product(l.sku()).map(p -> p.category().startsWith("CEMENT")).orElse(false);
            if (!cement || l.tonnes() == null || l.tonnes().signum() == 0) {
                continue;
            }
            Optional<BigDecimal> cpt = costPerTonne(l.sku(), e.invoiceDate());
            if (cpt.isEmpty()) {
                missing.add(l.sku());
                continue;
            }
            BigDecimal cost = Amounts.money(l.tonnes().multiply(cpt.get()));
            j.debit(AccountPurpose.COST_OF_SALES, cost).sku(l.sku()).customer(e.customerId());
            j.credit(AccountPurpose.INVENTORY_FINISHED, cost).sku(l.sku());
            total = total.add(cost);
            tonnes = tonnes.add(l.tonnes());
        }
        UUID entryId = null;
        if (total.signum() > 0) {
            LocalDate date = "CLOSED".equals(ledger.periodStatus(e.invoiceDate())) ? clock.today() : e.invoiceDate();
            entryId = ledger.post(rebuild(j.build(), date)).id();
        }
        jdbc.sql("""
                INSERT INTO costing.cogs_postings (invoice_id, invoice_no, customer_id, entry_id, tonnes, amount, missing_costs)
                VALUES (:i, :no, :c, :e, :t, :a, :m)
                """).param("i", e.invoiceId()).param("no", e.invoiceNo()).param("c", e.customerId()).param("e", entryId)
                .param("t", tonnes).param("a", total).param("m", missing.isEmpty() ? null : String.join(",", missing)).update();
    }

    private static JournalRequest rebuild(JournalRequest r, LocalDate date) {
        return new JournalRequest(date, r.sourceType(), r.sourceId(), r.sourceNo(), r.memo(), r.lines(), r.reversalOf());
    }

    /** A voided invoice reverses its cost of sales. */
    @ApplicationModuleListener
    void onVoided(BillingEvents.InvoiceVoided e) {
        CurrentUserProvider.runAs(CurrentUser.system("Cost of sales"), () -> reverseCogs(e.invoiceId()));
    }

    @Transactional
    public void reverseCogs(UUID invoiceId) {
        jdbc.sql("SELECT entry_id FROM costing.cogs_postings WHERE invoice_id = :i AND entry_id IS NOT NULL AND reversed_entry_id IS NULL FOR UPDATE")
                .param("i", invoiceId).query(UUID.class).optional().ifPresent(entry -> {
                    LedgerApi.PostedEntry r = ledger.reverse(entry, clock.today(), "Cost of sales reversed: invoice voided");
                    jdbc.sql("UPDATE costing.cogs_postings SET reversed_entry_id = :r WHERE invoice_id = :i")
                            .param("r", r.id()).param("i", invoiceId).update();
                });
    }

    @Override
    @Transactional
    public ReturnCost returnToStock(ReturnToStock r) {
        if (r.tonnes() == null || r.tonnes().signum() <= 0) {
            return new ReturnCost(null, Amounts.ZERO, null);
        }
        Optional<BigDecimal> cpt = invoiceCostPerTonne(r.invoiceId(), r.sku());
        if (cpt.isEmpty()) {
            cpt = costPerTonne(r.sku(), clock.today());
        }
        if (cpt.isEmpty()) {
            return new ReturnCost(null, Amounts.ZERO, null);
        }
        BigDecimal cost = Amounts.money(r.tonnes().multiply(cpt.get()));
        if (cost.signum() <= 0) {
            return new ReturnCost(cpt.get(), Amounts.ZERO, null);
        }
        JournalRequest j = JournalRequest.on(clock.today()).source("cogs_return", r.creditNoteId(), r.creditNoteNo())
                .memo("Cement returned to the store · " + r.creditNoteNo() + " on " + r.invoiceNo())
                .debit(AccountPurpose.INVENTORY_FINISHED, cost).sku(r.sku())
                .credit(AccountPurpose.COST_OF_SALES, cost).sku(r.sku()).customer(r.customerId())
                .build();
        UUID entry = ledger.post(j).id();
        audit.record("costing.return_to_stock", "credit_note", r.creditNoteId(), null,
                Map.of("sku", r.sku(), "tonnes", r.tonnes().toPlainString(), "cost", cost.toPlainString()));
        return new ReturnCost(cpt.get(), cost, entry);
    }

    /** What a tonne of the product cost on this invoice's cost of sales entry. */
    Optional<BigDecimal> invoiceCostPerTonne(UUID invoiceId, String sku) {
        Optional<UUID> entry = jdbc.sql("""
                SELECT entry_id FROM costing.cogs_postings WHERE invoice_id = :i AND entry_id IS NOT NULL AND reversed_entry_id IS NULL
                """).param("i", invoiceId).query(UUID.class).optional();
        if (entry.isEmpty()) {
            return Optional.empty();
        }
        BigDecimal cost = jdbc.sql("""
                SELECT coalesce(sum(debit), 0) FROM ledger.journal_lines
                WHERE entry_id = :e AND sku = :s AND account_code = (SELECT code FROM ledger.accounts WHERE purpose = 'cost_of_sales')
                """).param("e", entry.get()).param("s", sku).query(BigDecimal.class).single();
        BigDecimal tonnes = jdbc.sql("SELECT coalesce(sum(tonnes), 0) FROM billing.invoice_lines WHERE invoice_id = :i AND sku = :s")
                .param("i", invoiceId).param("s", sku).query(BigDecimal.class).single();
        if (cost.signum() <= 0 || tonnes.signum() <= 0) {
            return Optional.empty();
        }
        return Optional.of(cost.divide(tonnes, 4, RoundingMode.HALF_UP));
    }

    /* ---------------------------------------------------------------- reads */

    public List<Map<String, Object>> standardCosts(String sku) {
        return jdbc.sql("""
                SELECT s.period, s.sku, p.name AS product_name, s.tonnes, s.total_cost, s.cost_per_tonne, s.components::text AS components,
                       s.computed_at
                FROM costing.standard_costs s LEFT JOIN pricing.products p ON p.sku = s.sku
                WHERE (CAST(:s AS text) IS NULL OR s.sku = :s) ORDER BY s.period DESC, s.sku LIMIT 240
                """).param("s", sku).query().listOfRows();
    }

    public List<Map<String, Object>> inputs(String period, String sku) {
        return jdbc.sql("""
                SELECT id, period, sku, input_type, description, quantity, uom, amount, source_ref, created_by, created_at
                FROM costing.production_inputs WHERE period = :p AND (CAST(:s AS text) IS NULL OR sku = :s) ORDER BY input_type, amount DESC
                """).param("p", period).param("s", sku).query().listOfRows();
    }

    /** Revenue, cost of sales and margin by product (and by customer) for invoices dated in the range. */
    public Map<String, Object> margins(LocalDate from, LocalDate to) {
        List<Map<String, Object>> byProduct = jdbc.sql("""
                WITH rev AS (
                  SELECT l.sku, sum(l.net_amount) AS revenue, sum(coalesce(l.tonnes, 0)) AS tonnes
                  FROM billing.invoice_lines l JOIN billing.invoices i ON i.id = l.invoice_id
                  WHERE i.kind = 'INVOICE' AND i.status NOT IN ('DRAFT','DISCARDED','VOID') AND i.invoice_date BETWEEN :f AND :t
                  GROUP BY l.sku),
                cogs AS (
                  SELECT jl.sku, sum(jl.debit) - sum(jl.credit) AS cost FROM ledger.journal_lines jl
                  WHERE jl.account_code = (SELECT code FROM ledger.accounts WHERE purpose = 'cost_of_sales') AND jl.entry_date BETWEEN :f AND :t
                  GROUP BY jl.sku)
                SELECT rev.sku, p.name AS product_name, p.category, rev.tonnes, rev.revenue, coalesce(cogs.cost, 0) AS cost,
                       rev.revenue - coalesce(cogs.cost, 0) AS margin,
                       CASE WHEN rev.revenue > 0 THEN round((rev.revenue - coalesce(cogs.cost, 0)) * 100 / rev.revenue, 1) END AS margin_pct,
                       CASE WHEN rev.tonnes > 0 THEN round(rev.revenue / rev.tonnes, 2) END AS revenue_per_tonne,
                       CASE WHEN rev.tonnes > 0 THEN round(coalesce(cogs.cost, 0) / rev.tonnes, 2) END AS cost_per_tonne
                FROM rev LEFT JOIN cogs ON cogs.sku = rev.sku LEFT JOIN pricing.products p ON p.sku = rev.sku
                ORDER BY rev.revenue DESC
                """).param("f", from).param("t", to).query().listOfRows();
        List<Map<String, Object>> byCustomer = jdbc.sql("""
                WITH rev AS (
                  SELECT i.customer_id, sum(l.net_amount) AS revenue, sum(coalesce(l.tonnes, 0)) AS tonnes
                  FROM billing.invoice_lines l JOIN billing.invoices i ON i.id = l.invoice_id
                  WHERE i.kind = 'INVOICE' AND i.status NOT IN ('DRAFT','DISCARDED','VOID') AND i.invoice_date BETWEEN :f AND :t
                  GROUP BY i.customer_id),
                cogs AS (
                  SELECT jl.customer_id, sum(jl.debit) - sum(jl.credit) AS cost FROM ledger.journal_lines jl
                  WHERE jl.account_code = (SELECT code FROM ledger.accounts WHERE purpose = 'cost_of_sales') AND jl.entry_date BETWEEN :f AND :t
                  GROUP BY jl.customer_id)
                SELECT c.id, c.code, c.name, c.segment, rev.tonnes, rev.revenue, coalesce(cogs.cost, 0) AS cost,
                       rev.revenue - coalesce(cogs.cost, 0) AS margin,
                       CASE WHEN rev.revenue > 0 THEN round((rev.revenue - coalesce(cogs.cost, 0)) * 100 / rev.revenue, 1) END AS margin_pct
                FROM rev JOIN customers.customers c ON c.id = rev.customer_id LEFT JOIN cogs ON cogs.customer_id = rev.customer_id
                ORDER BY rev.revenue DESC LIMIT 50
                """).param("f", from).param("t", to).query().listOfRows();
        long missing = jdbc.sql("""
                SELECT count(*) FROM costing.cogs_postings c JOIN billing.invoices i ON i.id = c.invoice_id
                WHERE c.missing_costs IS NOT NULL AND i.invoice_date BETWEEN :f AND :t
                """).param("f", from).param("t", to).query(Long.class).single();
        return Map.of("from", from, "to", to, "byProduct", byProduct, "byCustomer", byCustomer, "invoicesMissingCosts", missing);
    }

    @Tag(name = "Costing")
    @RestController
    @RequestMapping("/api/v1/costing")
    @PreAuthorize("hasAuthority('PERM_FINANCE_VIEW')")
    static class CostingController {

        private final CostingService s;
        private final FinanceClock clock;

        CostingController(CostingService s, FinanceClock clock) {
            this.s = s;
            this.clock = clock;
        }

        @GetMapping("/standard-costs")
        public List<Map<String, Object>> standardCosts(@RequestParam(required = false) String sku) {
            return s.standardCosts(sku);
        }

        @GetMapping("/inputs")
        public List<Map<String, Object>> inputs(@RequestParam String period, @RequestParam(required = false) String sku) {
            return s.inputs(period, sku);
        }

        @PostMapping("/production")
        @PreAuthorize("hasAuthority('PERM_COSTING_EDIT')")
        public Map<String, Object> record(@RequestBody ProductionReport in) {
            return Map.of("id", s.recordProduction(in));
        }

        @GetMapping("/margins")
        public Map<String, Object> margins(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                           @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
            LocalDate t = to != null ? to : clock.today();
            return s.margins(from != null ? from : t.withDayOfMonth(1), t);
        }
    }
}
