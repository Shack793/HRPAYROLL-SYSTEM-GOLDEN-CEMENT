package com.pms.finance.billing.internal;

import com.pms.finance.billing.internal.BillingIntake.ItemRow;
import com.pms.finance.customers.CustomersApi;
import com.pms.finance.customers.CustomersApi.CustomerView;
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
import com.pms.finance.platform.settings.SettingKey;
import com.pms.finance.platform.settings.SettingsService;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.temporal.IsoFields;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Billing runs: unbilled items in a date range become draft invoices, grouped by each customer's
 * billing policy. A preview prices everything without writing; the run locks the items it takes
 * ({@code FOR UPDATE SKIP LOCKED}), and a unique index on live invoice lines makes double billing
 * impossible even if two runs overlap.
 */
@Service
public class BillingRunService {

    private final JdbcClient jdbc;
    private final InvoiceService invoices;
    private final CustomersApi customers;
    private final SettingsService settings;
    private final NumberSeries numbers;
    private final AuditService audit;
    private final FinanceClock clock;
    private final Json json;

    public BillingRunService(JdbcClient jdbc, InvoiceService invoices, CustomersApi customers, SettingsService settings,
                             NumberSeries numbers, AuditService audit, FinanceClock clock, Json json) {
        this.jdbc = jdbc;
        this.invoices = invoices;
        this.customers = customers;
        this.settings = settings;
        this.numbers = numbers;
        this.audit = audit;
        this.clock = clock;
        this.json = json;
    }

    public RunPreview preview(RunScope scope) {
        return plan(scope, false, null);
    }

    @Transactional
    public RunResult run(RunScope scope) {
        UUID runId = Ids.newId();
        String runNo = numbers.next("BR", clock.today().getYear());
        CurrentUser u = CurrentUserProvider.current();
        jdbc.sql("""
                INSERT INTO billing.billing_runs (id, run_no, date_from, date_to, scope, status, created_by, created_name)
                VALUES (:id, :no, :from, :to, CAST(:scope AS jsonb), 'RUNNING', :by, :name)
                """).param("id", runId).param("no", runNo).param("from", scope.from()).param("to", effectiveTo(scope))
                .param("scope", json.write(scope)).param("by", u.id()).param("name", u.label()).update();
        RunPreview plan = plan(scope, true, runId);
        jdbc.sql("""
                UPDATE billing.billing_runs SET status = 'COMPLETED', drafts_created = :d, items_billed = :i, total = :t,
                  exceptions = CAST(:ex AS jsonb), finished_at = now() WHERE id = :id
                """).param("d", plan.groups().size()).param("i", plan.items()).param("t", plan.total())
                .param("ex", json.write(plan.exceptions())).param("id", runId).update();
        audit.record("billing.run", "billing_run", runId, null,
                Map.of("runNo", runNo, "drafts", plan.groups().size(), "items", plan.items(), "total", plan.total().toPlainString(),
                        "exceptions", plan.exceptions().size()));
        return new RunResult(runId, runNo, plan.groups().size(), plan.items(), plan.total(),
                plan.groups().stream().map(Group::invoiceId).toList(), plan.exceptions());
    }

    private RunPreview plan(RunScope scope, boolean write, UUID runId) {
        LocalDate to = effectiveTo(scope);
        LocalDate from = scope.from();
        LocalDate start = settings.date(SettingKey.BILLING_START_DATE).orElse(null);
        if (from != null && to.isBefore(from)) {
            throw new BusinessRuleException("BAD_RANGE", "The end date is before the start date.");
        }
        StringBuilder where = new StringBuilder(" WHERE status = 'UNBILLED' AND delivery_date <= :to");
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("to", to);
        if (from != null) {
            where.append(" AND delivery_date >= :from");
            args.put("from", from);
        }
        if (start != null) {
            where.append(" AND delivery_date >= :start");
            args.put("start", start);
        }
        if (scope.customerIds() != null && !scope.customerIds().isEmpty()) {
            where.append(" AND customer_id IN (:custs)");
            args.put("custs", scope.customerIds());
        }
        String sql = BillingIntake.ITEM_SELECT + where + " ORDER BY customer_id, delivery_date, source_ref, line_no"
                + (write ? " FOR UPDATE SKIP LOCKED" : "");
        List<ItemRow> items = jdbc.sql(sql).params(args).query(ItemRow.class).list();

        Map<UUID, CustomerView> byId = customers.byIds(items.stream().map(ItemRow::customerId).collect(Collectors.toSet()))
                .stream().collect(Collectors.toMap(CustomerView::id, Function.identity()));
        Map<String, List<ItemRow>> grouped = new LinkedHashMap<>();
        Map<String, String> policyOf = new LinkedHashMap<>();
        List<RunException> exceptions = new ArrayList<>();
        for (ItemRow item : items) {
            CustomerView c = byId.get(item.customerId());
            if (c == null || !c.active()) {
                exceptions.add(new RunException(item.id(), item.sourceRef(), c == null ? "?" : c.name(),
                        "CUSTOMER_NOT_ACTIVE", "The customer account is " + (c == null ? "missing" : c.status().toLowerCase())));
                continue;
            }
            String policy = scope.policyOverride() != null && !scope.policyOverride().isBlank() ? scope.policyOverride() : c.billingPolicy();
            String key = c.id() + "|" + groupKey(policy, item);
            grouped.computeIfAbsent(key, k -> new ArrayList<>()).add(item);
            policyOf.put(key, policy);
        }

        List<Group> groups = new ArrayList<>();
        int billedItems = 0;
        BigDecimal total = Amounts.ZERO;
        for (Map.Entry<String, List<ItemRow>> g : grouped.entrySet()) {
            CustomerView c = byId.get(g.getValue().getFirst().customerId());
            List<InvoiceService.PricedLine> lines = new ArrayList<>();
            for (ItemRow item : g.getValue()) {
                try {
                    lines.add(invoices.price(item));
                } catch (BusinessRuleException e) {
                    exceptions.add(new RunException(item.id(), item.sourceRef(), c.name(), e.code(), e.getMessage()));
                    if (write) {
                        jdbc.sql("UPDATE billing.billable_items SET price_error = :e WHERE id = :id")
                                .param("e", e.getMessage()).param("id", item.id()).update();
                    }
                }
            }
            if (lines.isEmpty()) {
                continue;
            }
            String policy = policyOf.get(g.getKey());
            String key = g.getKey().substring(g.getKey().indexOf('|') + 1);
            String orderRef = key.startsWith("SO:") ? key.substring(3) : null;
            LocalDate billDate = lines.stream().map(InvoiceService.PricedLine::deliveryDate).max(LocalDate::compareTo).orElse(to);
            BigDecimal net = Amounts.sum(lines, InvoiceService.PricedLine::net);
            BigDecimal tax = Amounts.sum(lines, l -> l.tax().totalTax());
            BigDecimal tonnes = lines.stream().map(l -> l.tonnes() == null ? BigDecimal.ZERO : l.tonnes())
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            UUID invoiceId = write ? invoices.createDraft(c, "INVOICE", policy, key, orderRef, billDate, lines, runId, null) : null;
            long deliveries = lines.stream().map(InvoiceService.PricedLine::sourceRef).distinct().count();
            groups.add(new Group(c.id(), c.code(), c.name(), policy, label(key), deliveries, lines.size(), tonnes, net, tax,
                    net.add(tax), invoiceId));
            billedItems += lines.size();
            total = total.add(net).add(tax);
        }
        return new RunPreview(from, to, groups, exceptions, billedItems, Amounts.money(total));
    }

    static String groupKey(String policy, ItemRow i) {
        String delivery = "DN:" + i.sourceRef();
        String day = "DAY:" + i.deliveryDate();
        return switch (policy) {
            case "PER_DELIVERY" -> delivery;
            case "PER_ORDER" -> i.orderRef() != null ? "SO:" + i.orderRef() : delivery;
            case "ORDER_ELSE_DAILY" -> i.orderRef() != null ? "SO:" + i.orderRef() : day;
            case "DAILY" -> day;
            case "WEEKLY" -> "WEEK:" + i.deliveryDate().get(IsoFields.WEEK_BASED_YEAR) + "-W"
                    + "%02d".formatted(i.deliveryDate().get(IsoFields.WEEK_OF_WEEK_BASED_YEAR));
            case "MONTHLY" -> "MONTH:" + i.deliveryDate().toString().substring(0, 7);
            default -> day;
        };
    }

    private static String label(String key) {
        return switch (key.substring(0, key.indexOf(':'))) {
            case "DN" -> "Delivery " + key.substring(3);
            case "SO" -> "Order " + key.substring(3);
            case "DAY" -> "Day " + key.substring(4);
            case "WEEK" -> "Week " + key.substring(5);
            case "MONTH" -> "Month " + key.substring(6);
            default -> key;
        };
    }

    private LocalDate effectiveTo(RunScope scope) {
        return scope.to() != null ? scope.to() : clock.today();
    }

    public List<RunSummary> runs() {
        return jdbc.sql("""
                SELECT id, run_no, date_from, date_to, status, drafts_created, items_billed, total, created_name, created_at,
                       finished_at, jsonb_array_length(coalesce(exceptions, '[]'::jsonb)) AS exception_count
                FROM billing.billing_runs ORDER BY created_at DESC, id DESC LIMIT 100
                """).query(RunSummary.class).list();
    }

    public Map<String, Object> runDetail(UUID id) {
        RunSummary s = runs().stream().filter(r -> r.id().equals(id)).findFirst()
                .orElseThrow(() -> NotFoundException.of("Billing run", id));
        String exceptions = jdbc.sql("SELECT coalesce(exceptions, '[]'::jsonb)::text FROM billing.billing_runs WHERE id = :id")
                .param("id", id).query(String.class).single();
        List<Map<String, Object>> drafts = jdbc.sql("""
                SELECT i.id, i.invoice_no, i.status, i.total, i.group_key, c.name AS customer_name, c.code AS customer_code
                FROM billing.invoices i JOIN customers.customers c ON c.id = i.customer_id
                WHERE i.billing_run_id = :id ORDER BY i.created_at DESC, i.id DESC
                """).param("id", id).query().listOfRows();
        return Map.of("run", s, "exceptions", json.readList(exceptions), "invoices", drafts);
    }

    public record RunScope(LocalDate from, LocalDate to, List<UUID> customerIds, String policyOverride) {

        static final Set<String> POLICIES = Set.of("PER_DELIVERY", "PER_ORDER", "ORDER_ELSE_DAILY", "DAILY", "WEEKLY", "MONTHLY");
    }

    public record Group(UUID customerId, String customerCode, String customerName, String policy, String label,
                        long deliveries, int items, BigDecimal tonnes, BigDecimal net, BigDecimal tax, BigDecimal total,
                        UUID invoiceId) {
    }

    public record RunException(UUID itemId, String sourceRef, String customerName, String code, String message) {
    }

    public record RunPreview(LocalDate from, LocalDate to, List<Group> groups, List<RunException> exceptions, int items,
                             BigDecimal total) {
    }

    public record RunResult(UUID runId, String runNo, int drafts, int items, BigDecimal total, List<UUID> invoiceIds,
                            List<RunException> exceptions) {
    }

    public record RunSummary(UUID id, String runNo, LocalDate dateFrom, LocalDate dateTo, String status,
                             Integer draftsCreated, Integer itemsBilled, BigDecimal total, String createdName,
                             OffsetDateTime createdAt, OffsetDateTime finishedAt, int exceptionCount) {
    }
}
