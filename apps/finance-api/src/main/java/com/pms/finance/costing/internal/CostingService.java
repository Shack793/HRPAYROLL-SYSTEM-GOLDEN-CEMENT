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
                ON CONFLICT (period, sku) DO UPDATE SET tonnes = EXCLUDED.tonnes, source_ref = EXCLUDED.source_ref, overhead_in_cost = false,
                  updated_at = now()
                """).param("p", r.period()).param("s", r.sku()).param("t", r.tonnesProduced()).param("src", source).update();
        UUID id = recompute(r.period(), r.sku());
        absorb(r.period(), r.sku());
        audit.record("costing.production_recorded", "standard_cost", r.period() + ":" + r.sku(), null,
                Map.of("tonnes", r.tonnesProduced().toPlainString(), "inputs", r.inputs().size()));
        return id;
    }

    /**
     * Capitalises the month's production into finished goods at its direct cost: Dr Finished cement, Cr raw materials and
     * packaging consumed, Cr energy and labour absorbed. Factory overhead stays a cost of the month: cost of sales is the
     * direct cost of the cement sold (sales controls, notes). A corrected report reverses the earlier entry.
     */
    void absorb(String period, String sku) {
        jdbc.sql("SELECT entry_id FROM costing.production_output WHERE period = :p AND sku = :s AND entry_id IS NOT NULL")
                .param("p", period).param("s", sku).query(UUID.class).optional()
                .ifPresent(previous -> ledger.reverse(previous, clock.today(), "Production report for " + period + " " + sku + " replaced"));
        Map<String, BigDecimal> byType = new LinkedHashMap<>();
        jdbc.sql("""
                SELECT input_type, sum(amount) AS amount FROM costing.production_inputs
                WHERE period = :p AND sku = :s AND input_type <> 'OVERHEAD' GROUP BY input_type
                """).param("p", period).param("s", sku).query((rs, i) -> byType.put(rs.getString(1), rs.getBigDecimal(2))).list();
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
                "ENERGY", "5200", "LABOUR", "5400");
        byType.forEach((type, amount) -> j.credit(credit.get(type), amount).sku(sku));
        LedgerApi.PostedEntry e = ledger.post(j.build());
        jdbc.sql("UPDATE costing.production_output SET entry_id = :e WHERE period = :p AND sku = :s")
                .param("e", e.id()).param("p", period).param("s", sku).update();
    }

    UUID recompute(String period, String sku) {
        BigDecimal tonnes = jdbc.sql("SELECT tonnes FROM costing.production_output WHERE period = :p AND sku = :s")
                .param("p", period).param("s", sku).query(BigDecimal.class).single();
        List<Map<String, Object>> parts = jdbc.sql("""
                SELECT input_type, sum(amount) AS amount FROM costing.production_inputs
                WHERE period = :p AND sku = :s AND input_type <> 'OVERHEAD' GROUP BY input_type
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

    /**
     * Cost of sales for each cement product on the invoice, at the weighted average cost of a tonne in the store (item 14);
     * the standard cost when the store's average can't be worked out yet (nothing produced is on hand).
     */
    @Transactional
    public void postCogs(BillingEvents.InvoiceIssued e) {
        if (jdbc.sql("SELECT count(*) FROM costing.cogs_postings WHERE invoice_id = :i").param("i", e.invoiceId())
                .query(Long.class).single() > 0) {
            return;
        }
        BigDecimal total = Amounts.ZERO;
        BigDecimal tonnes = BigDecimal.ZERO;
        List<String> missing = new ArrayList<>();
        Map<String, Optional<BigDecimal>> average = new LinkedHashMap<>();
        List<Object[]> rows = new ArrayList<>();
        JournalRequest.Builder j = JournalRequest.on(e.invoiceDate()).source("cogs", e.invoiceId(), e.invoiceNo())
                .memo("Cost of sales · " + e.invoiceNo());
        for (BillingEvents.InvoiceIssued.InvoicedLine l : e.lines()) {
            boolean cement = pricing.product(l.sku()).map(p -> p.category().startsWith("CEMENT")).orElse(false);
            if (!cement || l.tonnes() == null || l.tonnes().signum() == 0) {
                continue;
            }
            Optional<BigDecimal> avg = average.computeIfAbsent(l.sku(), this::averageCost);
            Optional<BigDecimal> std = costPerTonne(l.sku(), e.invoiceDate());
            Optional<BigDecimal> cpt = avg.isPresent() ? avg : std;
            if (cpt.isEmpty()) {
                missing.add(l.sku());
                continue;
            }
            BigDecimal cost = Amounts.money(l.tonnes().multiply(cpt.get()));
            j.debit(AccountPurpose.COST_OF_SALES, cost).sku(l.sku()).customer(e.customerId());
            j.credit(AccountPurpose.INVENTORY_FINISHED, cost).sku(l.sku());
            total = total.add(cost);
            tonnes = tonnes.add(l.tonnes());
            rows.add(new Object[] {l.sku(), l.tonnes(), l.quantity(), l.uom(), cpt.get(), std.orElse(null), cost,
                    avg.isPresent() ? "WEIGHTED_AVERAGE" : "STANDARD"});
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
        for (Object[] r : rows) {
            jdbc.sql("""
                    INSERT INTO costing.cogs_lines (id, kind, on_date, invoice_id, invoice_no, customer_id, sku, tonnes, quantity, uom,
                        cost_per_tonne, standard_cost_per_tonne, amount, method, entry_id)
                    VALUES (:id, 'SALE', :d, :i, :no, :c, :sku, :t, :q, :u, :cpt, :std, :a, :m, :e)
                    """).param("id", Ids.newId()).param("d", e.invoiceDate()).param("i", e.invoiceId()).param("no", e.invoiceNo())
                    .param("c", e.customerId()).param("sku", r[0]).param("t", r[1]).param("q", r[2]).param("u", r[3]).param("cpt", r[4])
                    .param("std", r[5]).param("a", r[6]).param("m", r[7]).param("e", entryId).update();
        }
    }

    /**
     * The weighted average cost of a tonne of the product in the store now: what the production reports put in, less what
     * left at cost on invoices, plus returns taken back. Empty when nothing produced is on hand.
     */
    Optional<BigDecimal> averageCost(String sku) {
        Map<String, Object> r = jdbc.sql("""
                WITH made AS (
                  SELECT coalesce(sum(o.tonnes), 0) AS tonnes,
                         coalesce(sum((SELECT sum(i.amount) FROM costing.production_inputs i WHERE i.period = o.period AND i.sku = o.sku
                                        AND (i.input_type <> 'OVERHEAD' OR o.overhead_in_cost))), 0) AS value
                  FROM costing.production_output o WHERE o.sku = :s AND o.entry_id IS NOT NULL),
                moved AS (
                  SELECT coalesce(sum(CASE kind WHEN 'RETURN' THEN tonnes ELSE -tonnes END), 0) AS tonnes,
                         coalesce(sum(CASE kind WHEN 'RETURN' THEN amount ELSE -amount END), 0) AS value
                  FROM costing.cogs_lines WHERE sku = :s AND NOT reversed)
                SELECT made.tonnes + moved.tonnes AS tonnes, made.value + moved.value AS value FROM made, moved
                """).param("s", sku).query().singleRow();
        BigDecimal t = (BigDecimal) r.get("tonnes");
        BigDecimal v = (BigDecimal) r.get("value");
        if (t == null || v == null || t.compareTo(new BigDecimal("0.001")) < 0 || v.signum() <= 0) {
            return Optional.empty();
        }
        return Optional.of(v.divide(t, 4, RoundingMode.HALF_UP));
    }

    /** The store's cement on hand by product, its value and average cost per tonne, as costing sees it. */
    public List<Map<String, Object>> onHand() {
        return jdbc.sql("""
                WITH made AS (
                  SELECT o.sku, sum(o.tonnes) AS tonnes,
                         sum((SELECT sum(i.amount) FROM costing.production_inputs i WHERE i.period = o.period AND i.sku = o.sku
                                        AND (i.input_type <> 'OVERHEAD' OR o.overhead_in_cost))) AS value
                  FROM costing.production_output o WHERE o.entry_id IS NOT NULL GROUP BY o.sku),
                moved AS (
                  SELECT sku, sum(CASE kind WHEN 'RETURN' THEN tonnes ELSE -tonnes END) AS tonnes,
                         sum(CASE kind WHEN 'RETURN' THEN amount ELSE -amount END) AS value
                  FROM costing.cogs_lines WHERE NOT reversed GROUP BY sku)
                SELECT coalesce(made.sku, moved.sku) AS sku, p.name AS product_name,
                       coalesce(made.tonnes, 0) + coalesce(moved.tonnes, 0) AS tonnes,
                       coalesce(made.value, 0) + coalesce(moved.value, 0) AS value
                FROM made FULL JOIN moved ON moved.sku = made.sku LEFT JOIN pricing.products p ON p.sku = coalesce(made.sku, moved.sku)
                ORDER BY 1
                """).query().listOfRows().stream().map(r -> {
            Map<String, Object> m = new LinkedHashMap<>(r);
            BigDecimal t = (BigDecimal) r.get("tonnes");
            BigDecimal v = (BigDecimal) r.get("value");
            m.put("average_cost_per_tonne", t != null && t.compareTo(new BigDecimal("0.001")) >= 0 && v != null && v.signum() > 0
                    ? v.divide(t, 2, RoundingMode.HALF_UP) : null);
            m.put("standard_cost_per_tonne", costPerTonne((String) r.get("sku"), clock.today()).orElse(null));
            return (Map<String, Object>) m;
        }).toList();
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
                    jdbc.sql("UPDATE costing.cogs_lines SET reversed = true WHERE invoice_id = :i AND kind = 'SALE'")
                            .param("i", invoiceId).update();
                });
    }

    @Override
    @Transactional
    public ReturnCost returnToStock(ReturnToStock r) {
        if (r.tonnes() == null || r.tonnes().signum() <= 0) {
            return new ReturnCost(null, Amounts.ZERO, null);
        }
        Optional<BigDecimal> cpt = invoiceCostPerTonne(r.invoiceId(), r.sku());
        String method = "INVOICE";
        if (cpt.isEmpty()) {
            cpt = averageCost(r.sku());
            method = "WEIGHTED_AVERAGE";
        }
        if (cpt.isEmpty()) {
            cpt = costPerTonne(r.sku(), clock.today());
            method = "STANDARD";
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
        Map<String, Object> sold = jdbc.sql("""
                SELECT min(uom) AS uom, sum(quantity) AS quantity, sum(tonnes) AS tonnes FROM costing.cogs_lines
                WHERE invoice_id = :i AND sku = :s AND kind = 'SALE'
                """).param("i", r.invoiceId()).param("s", r.sku()).query().singleRow();
        BigDecimal soldTonnes = (BigDecimal) sold.get("tonnes");
        BigDecimal soldQty = (BigDecimal) sold.get("quantity");
        BigDecimal qty = soldTonnes != null && soldTonnes.signum() > 0 && soldQty != null
                ? soldQty.multiply(r.tonnes()).divide(soldTonnes, 3, RoundingMode.HALF_UP) : null;
        jdbc.sql("""
                INSERT INTO costing.cogs_lines (id, kind, on_date, invoice_id, invoice_no, customer_id, credit_note_id, sku, tonnes, quantity, uom,
                    cost_per_tonne, standard_cost_per_tonne, amount, method, entry_id)
                VALUES (:id, 'RETURN', :d, :i, :no, :c, :cn, :sku, :t, :q, :u, :cpt, :std, :a, :m, :e)
                """).param("id", Ids.newId()).param("d", clock.today()).param("i", r.invoiceId()).param("no", r.invoiceNo())
                .param("c", r.customerId()).param("cn", r.creditNoteId()).param("sku", r.sku()).param("t", r.tonnes()).param("q", qty)
                .param("u", sold.get("uom")).param("cpt", cpt.get()).param("std", costPerTonne(r.sku(), clock.today()).orElse(null))
                .param("a", cost).param("m", method).param("e", entry).update();
        audit.record("costing.return_to_stock", "credit_note", r.creditNoteId(), null,
                Map.of("sku", r.sku(), "tonnes", r.tonnes().toPlainString(), "cost", cost.toPlainString()));
        return new ReturnCost(cpt.get(), cost, entry);
    }

    /** What a tonne of the product cost on this invoice's cost of sales entry. */
    Optional<BigDecimal> invoiceCostPerTonne(UUID invoiceId, String sku) {
        Map<String, Object> line = jdbc.sql("""
                SELECT sum(amount) AS amount, sum(tonnes) AS tonnes FROM costing.cogs_lines
                WHERE invoice_id = :i AND sku = :s AND kind = 'SALE' AND NOT reversed
                """).param("i", invoiceId).param("s", sku).query().singleRow();
        if (line.get("tonnes") instanceof BigDecimal t && t.signum() > 0 && line.get("amount") instanceof BigDecimal a && a.signum() > 0) {
            return Optional.of(a.divide(t, 4, RoundingMode.HALF_UP));
        }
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

    /**
     * Profit per bag and per tonne for cement, by product and by customer, for the dates in the range (item 15). Sales are
     * invoices dated in the range, less approved credit notes decided in it (a part credit spread over its invoice's lines);
     * cost is cost of sales at the cost each invoice took, less returns taken back. Haulage is left out, and so are volume
     * rebates, which have their own account and are shown as one total.
     */
    @Override
    public Map<String, Object> margins(LocalDate from, LocalDate to) {
        String base = """
                WITH cement AS (SELECT sku, name, category, base_uom, kg_per_unit FROM pricing.products WHERE category LIKE 'CEMENT%'),
                sold AS (
                  SELECT l.sku, i.customer_id, sum(l.net_amount) AS sales, sum(coalesce(l.tonnes, 0)) AS tonnes,
                         sum(CASE WHEN l.uom = 'BAG' THEN l.quantity ELSE 0 END) AS bags
                  FROM billing.invoice_lines l JOIN billing.invoices i ON i.id = l.invoice_id JOIN cement p ON p.sku = l.sku
                  WHERE i.kind = 'INVOICE' AND i.status NOT IN ('DRAFT','DISCARDED','VOID') AND i.invoice_date BETWEEN :f AND :t
                  GROUP BY l.sku, i.customer_id),
                credits AS (
                  SELECT l.sku, n.customer_id, sum(n.net_amount * l.net_amount / nullif(x.net, 0)) AS net, 0::numeric AS tonnes, 0::numeric AS bags
                  FROM receivables.credit_notes n
                  JOIN billing.invoice_lines l ON l.invoice_id = n.invoice_id JOIN cement p ON p.sku = l.sku
                  JOIN (SELECT invoice_id, sum(net_amount) AS net FROM billing.invoice_lines GROUP BY invoice_id) x ON x.invoice_id = n.invoice_id
                  WHERE n.status = 'APPROVED' AND n.kind IN ('PARTIAL','FULL') AND (n.decided_at AT TIME ZONE 'Africa/Accra')::date BETWEEN :f AND :t
                  GROUP BY l.sku, n.customer_id
                  UNION ALL
                  SELECT n.return_sku, n.customer_id, sum(n.net_amount), sum(coalesce(n.return_tonnes, 0)),
                         sum(CASE WHEN n.return_uom = 'BAG' THEN n.return_quantity ELSE 0 END)
                  FROM receivables.credit_notes n JOIN cement p ON p.sku = n.return_sku
                  WHERE n.status = 'APPROVED' AND n.kind = 'RETURN' AND (n.decided_at AT TIME ZONE 'Africa/Accra')::date BETWEEN :f AND :t
                  GROUP BY n.return_sku, n.customer_id),
                cost AS (
                  SELECT sku, customer_id, sum(CASE kind WHEN 'SALE' THEN amount ELSE -amount END) AS cost
                  FROM costing.cogs_lines WHERE NOT reversed AND on_date BETWEEN :f AND :t GROUP BY sku, customer_id),
                keys AS (SELECT sku, customer_id FROM sold UNION SELECT sku, customer_id FROM credits UNION SELECT sku, customer_id FROM cost),
                facts AS (
                  SELECT k.sku, k.customer_id, coalesce(s.sales, 0) AS sales, coalesce(c.net, 0) AS credits,
                         coalesce(s.tonnes, 0) - coalesce(c.tonnes, 0) AS tonnes, coalesce(s.bags, 0) - coalesce(c.bags, 0) AS bags,
                         coalesce(g.cost, 0) AS cost
                  FROM keys k
                  LEFT JOIN sold s ON s.sku = k.sku AND s.customer_id = k.customer_id
                  LEFT JOIN (SELECT sku, customer_id, sum(net) AS net, sum(tonnes) AS tonnes, sum(bags) AS bags FROM credits GROUP BY 1, 2) c
                         ON c.sku = k.sku AND c.customer_id = k.customer_id
                  LEFT JOIN cost g ON g.sku = k.sku AND g.customer_id = k.customer_id)
                """;
        String measures = """
                       sum(tonnes) AS tonnes, sum(bags) AS bags, sum(sales) AS gross_revenue, round(sum(credits), 2) AS credits,
                       round(sum(sales) - sum(credits), 2) AS revenue, sum(cost) AS cost, round(sum(sales) - sum(credits) - sum(cost), 2) AS margin,
                       CASE WHEN sum(sales) - sum(credits) > 0 THEN round((sum(sales) - sum(credits) - sum(cost)) * 100 / (sum(sales) - sum(credits)), 1) END AS margin_pct,
                       CASE WHEN sum(tonnes) > 0 THEN round((sum(sales) - sum(credits)) / sum(tonnes), 2) END AS revenue_per_tonne,
                       CASE WHEN sum(tonnes) > 0 THEN round(sum(cost) / sum(tonnes), 2) END AS cost_per_tonne,
                       CASE WHEN sum(tonnes) > 0 THEN round((sum(sales) - sum(credits) - sum(cost)) / sum(tonnes), 2) END AS profit_per_tonne,
                       CASE WHEN sum(bags) > 0 THEN round((sum(sales) - sum(credits) - sum(cost)) / sum(bags), 2) END AS profit_per_bag
                """;
        List<Map<String, Object>> byProduct = jdbc.sql(base + """
                SELECT f.sku, p.name AS product_name, p.category, p.kg_per_unit,
                """ + measures + """
                FROM facts f JOIN cement p ON p.sku = f.sku GROUP BY f.sku, p.name, p.category, p.kg_per_unit
                ORDER BY sum(sales) - sum(credits) DESC
                """).param("f", from).param("t", to).query().listOfRows();
        List<Map<String, Object>> byCustomer = jdbc.sql(base + """
                SELECT c.id, c.code, c.name, c.segment,
                """ + measures + """
                FROM facts f JOIN customers.customers c ON c.id = f.customer_id GROUP BY c.id, c.code, c.name, c.segment
                ORDER BY sum(sales) - sum(credits) DESC LIMIT 200
                """).param("f", from).param("t", to).query().listOfRows();
        long missing = jdbc.sql("""
                SELECT count(*) FROM costing.cogs_postings c JOIN billing.invoices i ON i.id = c.invoice_id
                WHERE c.missing_costs IS NOT NULL AND i.invoice_date BETWEEN :f AND :t
                """).param("f", from).param("t", to).query(Long.class).single();
        BigDecimal rebates = jdbc.sql("""
                SELECT coalesce(sum(net_amount), 0) FROM receivables.credit_notes
                WHERE kind = 'REBATE' AND status = 'APPROVED' AND (decided_at AT TIME ZONE 'Africa/Accra')::date BETWEEN :f AND :t
                """).param("f", from).param("t", to).query(BigDecimal.class).single();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("from", from);
        out.put("to", to);
        out.put("byProduct", byProduct);
        out.put("byCustomer", byCustomer);
        out.put("invoicesMissingCosts", missing);
        out.put("rebates", rebates);
        return out;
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

        @GetMapping("/on-hand")
        @PreAuthorize("hasAuthority('PERM_MARGINS_VIEW') or hasAuthority('PERM_COSTING_EDIT')")
        public List<Map<String, Object>> onHand() {
            return s.onHand();
        }

        /** Profit is for finance, the sales manager, the general manager and the executive only. */
        @GetMapping("/margins")
        @PreAuthorize("hasAuthority('PERM_MARGINS_VIEW')")
        public Map<String, Object> margins(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                           @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
            LocalDate t = to != null ? to : clock.today();
            return s.margins(from != null ? from : t.withDayOfMonth(1), t);
        }
    }
}
