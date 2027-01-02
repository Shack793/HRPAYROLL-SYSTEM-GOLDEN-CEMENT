package com.pms.finance.allocation.internal;

import com.pms.finance.creditcontrol.CreditControlApi;
import com.pms.finance.customers.CustomersApi;
import com.pms.finance.customers.CustomersApi.CustomerView;
import com.pms.finance.platform.Amounts;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.PageResult;
import com.pms.finance.platform.settings.SettingKey;
import com.pms.finance.platform.settings.SettingsService;
import com.pms.finance.receivables.ReceivablesApi;
import com.pms.finance.receivables.ReceivablesApi.CreditSource;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * What the cash allocation desk shows: the worklist ranked by what applying each distributor's credit would do, one
 * distributor's workbench, the settle-all plan, the log and the money with no known owner. Reads only.
 */
@Service
@Transactional(readOnly = true)
public class AllocationDesk {

    /** Open invoices, oldest due first, with any open delivery claim on their order (those are never paid automatically). */
    static final String OPEN_INVOICES = """
            SELECT i.id, i.customer_id, i.invoice_no, i.invoice_date, i.due_date, i.total,
                   i.paid_total + i.credited_total + i.written_off_total AS settled,
                   i.total - i.paid_total - i.credited_total - i.written_off_total AS balance, i.status, i.order_ref,
                   (SELECT string_agg(DISTINCT l.order_ref, ',') FROM billing.invoice_lines l
                     WHERE l.invoice_id = i.id AND l.order_ref IS NOT NULL) AS line_orders,
                   (SELECT min(cl.claim_no) FROM sales.claims cl JOIN sales.orders o ON o.id = cl.order_id
                     WHERE cl.status = 'OPEN' AND o.customer_id = i.customer_id
                       AND (o.order_no = i.order_ref OR EXISTS (SELECT 1 FROM billing.invoice_lines l
                            WHERE l.invoice_id = i.id AND l.order_ref = o.order_no))) AS claim_no
            FROM billing.invoices i
            WHERE i.customer_id IN (:ids) AND i.status IN ('ISSUED','PART_PAID') AND i.kind IN ('INVOICE','DEBIT_NOTE')
              AND i.total - i.paid_total - i.credited_total - i.written_off_total > 0
            ORDER BY i.due_date, i.invoice_date, i.invoice_no
            """;

    private final JdbcClient jdbc;
    private final ReceivablesApi receivables;
    private final CreditControlApi credit;
    private final CustomersApi customers;
    private final SettingsService settings;
    private final FinanceClock clock;

    public AllocationDesk(JdbcClient jdbc, ReceivablesApi receivables, CreditControlApi credit, CustomersApi customers,
                          SettingsService settings, FinanceClock clock) {
        this.jdbc = jdbc;
        this.receivables = receivables;
        this.credit = credit;
        this.customers = customers;
        this.settings = settings;
        this.clock = clock;
    }

    /* ================================================================ worklist */

    record Inv(UUID id, UUID customerId, String invoiceNo, LocalDate invoiceDate, LocalDate dueDate, BigDecimal total,
               BigDecimal settled, BigDecimal balance, String status, List<String> orders, String claimNo) {
    }

    record PlanLine(UUID invoiceId, String invoiceNo, BigDecimal amount, boolean closes) {
    }

    record Plan(List<PlanLine> lines, BigDecimal applied, int closes, BigDecimal overdueCleared, int oldestOverdueAfter,
                int skippedClaims) {
    }

    record HeldOrder(UUID id, UUID customerId, String orderNo, BigDecimal total, boolean prepayment, OffsetDateTime submittedAt) {
    }

    /** Oldest due first, skipping invoices under an open claim, up to {@code available}. */
    Plan oldestFirst(List<Inv> invoices, BigDecimal available) {
        LocalDate today = clock.today();
        BigDecimal left = Amounts.money(available);
        List<PlanLine> lines = new ArrayList<>();
        BigDecimal overdueCleared = BigDecimal.ZERO;
        int closes = 0;
        int skipped = 0;
        int oldestAfter = 0;
        for (Inv i : invoices) {
            if (i.claimNo() != null) {
                skipped++;
                oldestAfter = Math.max(oldestAfter, overdueDays(i, today));
                continue;
            }
            BigDecimal take = left.signum() > 0 ? Amounts.min(left, i.balance()) : BigDecimal.ZERO;
            if (take.signum() > 0) {
                boolean full = take.compareTo(i.balance()) == 0;
                lines.add(new PlanLine(i.id(), i.invoiceNo(), take, full));
                left = left.subtract(take);
                if (full) {
                    closes++;
                }
                if (i.dueDate() != null && i.dueDate().isBefore(today)) {
                    overdueCleared = overdueCleared.add(take);
                }
                if (!full) {
                    oldestAfter = Math.max(oldestAfter, overdueDays(i, today));
                }
            } else {
                oldestAfter = Math.max(oldestAfter, overdueDays(i, today));
            }
        }
        return new Plan(lines, Amounts.money(available).subtract(left), closes, overdueCleared, oldestAfter, skipped);
    }

    private static int overdueDays(Inv i, LocalDate today) {
        return i.dueDate() != null && i.dueDate().isBefore(today) ? (int) ChronoUnit.DAYS.between(i.dueDate(), today) : 0;
    }

    Map<UUID, List<Inv>> openInvoices(Collection<UUID> customerIds) {
        if (customerIds.isEmpty()) {
            return Map.of();
        }
        Map<UUID, List<Inv>> out = new LinkedHashMap<>();
        for (Map<String, Object> r : jdbc.sql(OPEN_INVOICES).param("ids", customerIds).query().listOfRows()) {
            List<String> orders = new ArrayList<>();
            if (r.get("order_ref") != null) {
                orders.add((String) r.get("order_ref"));
            }
            if (r.get("line_orders") != null) {
                for (String o : ((String) r.get("line_orders")).split(",")) {
                    if (!o.isBlank() && !orders.contains(o.trim())) {
                        orders.add(o.trim());
                    }
                }
            }
            Inv inv = new Inv((UUID) r.get("id"), (UUID) r.get("customer_id"), (String) r.get("invoice_no"), date(r.get("invoice_date")),
                    date(r.get("due_date")), money(r.get("total")), money(r.get("settled")), money(r.get("balance")),
                    (String) r.get("status"), orders, (String) r.get("claim_no"));
            out.computeIfAbsent(inv.customerId(), k -> new ArrayList<>()).add(inv);
        }
        return out;
    }

    Map<UUID, List<HeldOrder>> heldOrders(Collection<UUID> customerIds) {
        if (customerIds.isEmpty()) {
            return Map.of();
        }
        Map<UUID, List<HeldOrder>> out = new HashMap<>();
        jdbc.sql("""
                SELECT o.id, o.customer_id, o.order_no, o.total, o.payment_method, c.account_type, o.submitted_at
                FROM sales.orders o JOIN customers.customers c ON c.id = o.customer_id
                WHERE o.status = 'CREDIT_HOLD' AND o.customer_id IN (:ids) ORDER BY o.submitted_at, o.order_no
                """).param("ids", customerIds).query().listOfRows().forEach(r -> {
            boolean prepayment = !"CREDIT".equals(r.get("payment_method")) || !"ACCOUNT".equals(r.get("account_type"));
            HeldOrder h = new HeldOrder((UUID) r.get("id"), (UUID) r.get("customer_id"), (String) r.get("order_no"), money(r.get("total")),
                    prepayment, odt(r.get("submitted_at")));
            out.computeIfAbsent(h.customerId(), k -> new ArrayList<>()).add(h);
        });
        return out;
    }

    /**
     * Held credit orders that would pass the credit check once {@code applied} is off the account's balance: applying
     * credit lowers what the account owes (its exposure) and can clear the overdue that holds it.
     */
    List<HeldOrder> wouldRelease(Map<String, Object> account, List<HeldOrder> held, BigDecimal applied, int oldestOverdueAfter) {
        if (held == null || held.isEmpty() || !"ACCOUNT".equals(account.get("account_type")) || !"ACTIVE".equals(account.get("status"))
                || account.get("hold_reasons") != null) {
            return List.of();
        }
        int maxOverdue = settings.integer(SettingKey.CREDIT_AUTO_HOLD_OVERDUE_DAYS);
        if (maxOverdue > 0 && oldestOverdueAfter > maxOverdue) {
            return List.of();
        }
        BigDecimal limit = money(account.get("credit_limit"));
        BigDecimal exposureAfter = money(account.get("exposure")).subtract(applied);
        BigDecimal room = limit.subtract(exposureAfter);
        List<HeldOrder> out = new ArrayList<>();
        for (HeldOrder h : held) {
            if (!h.prepayment() && h.total().compareTo(room) <= 0) {
                out.add(h);
                room = room.subtract(h.total());
            }
        }
        return out;
    }

    /** Every distributor with credit free to apply and invoices open, ranked by what applying it would do. */
    public Map<String, Object> queue() {
        LocalDate today = clock.today();
        List<Map<String, Object>> accounts = jdbc.sql("""
                WITH inv AS (
                  SELECT customer_id,
                         sum(total - paid_total - credited_total - written_off_total) AS open_balance,
                         sum(total - paid_total - credited_total - written_off_total) FILTER (WHERE due_date < :today) AS overdue,
                         max(:today - due_date) FILTER (WHERE due_date < :today) AS oldest_overdue_days,
                         count(*) AS open_invoices
                  FROM billing.invoices WHERE status IN ('ISSUED','PART_PAID') AND kind IN ('INVOICE','DEBIT_NOTE')
                    AND total - paid_total - credited_total - written_off_total > 0
                  GROUP BY customer_id),
                dep AS (SELECT customer_id, sum(credit) - sum(debit) AS deposits FROM ledger.journal_lines
                        WHERE account_code = (SELECT code FROM ledger.accounts WHERE purpose = 'customer_deposits') AND customer_id IS NOT NULL
                        GROUP BY customer_id),
                res AS (SELECT customer_id, sum(remaining) FILTER (WHERE funding = 'DEPOSIT') AS held,
                               sum(remaining) FILTER (WHERE funding = 'CREDIT') AS reserved_credit
                        FROM creditcontrol.reservations WHERE status = 'ACTIVE' AND expires_at > now() GROUP BY customer_id),
                unb AS (SELECT customer_id, sum(estimated_total) AS unbilled FROM billing.billable_items
                        WHERE status IN ('UNBILLED','ON_DRAFT') GROUP BY customer_id),
                hold AS (SELECT customer_id, string_agg(reason, ',') AS hold_reasons FROM creditcontrol.holds WHERE active GROUP BY customer_id),
                auto AS (SELECT customer_id FROM receivables.auto_apply WHERE enabled)
                SELECT c.id, c.code, c.name, c.account_type, c.credit_limit, c.status, c.region,
                       inv.open_balance, coalesce(inv.overdue, 0) AS overdue, coalesce(inv.oldest_overdue_days, 0) AS oldest_overdue_days,
                       inv.open_invoices, dep.deposits, coalesce(res.held, 0) AS held,
                       inv.open_balance + coalesce(unb.unbilled, 0) + coalesce(res.reserved_credit, 0) AS exposure,
                       hold.hold_reasons, auto.customer_id IS NOT NULL AS auto_apply
                FROM customers.customers c
                JOIN inv ON inv.customer_id = c.id JOIN dep ON dep.customer_id = c.id
                LEFT JOIN res ON res.customer_id = c.id LEFT JOIN unb ON unb.customer_id = c.id
                LEFT JOIN hold ON hold.customer_id = c.id LEFT JOIN auto ON auto.customer_id = c.id
                WHERE c.status <> 'CLOSED' AND dep.deposits - coalesce(res.held, 0) > 0.004 AND inv.open_balance > 0.004
                """).param("today", today).query().listOfRows();
        List<UUID> ids = accounts.stream().map(r -> (UUID) r.get("id")).toList();
        Map<UUID, List<Inv>> invoices = openInvoices(ids);
        Map<UUID, List<HeldOrder>> held = heldOrders(ids);

        List<Map<String, Object>> rows = new ArrayList<>();
        BigDecimal waiting = BigDecimal.ZERO;
        BigDecimal heldTotal = BigDecimal.ZERO;
        BigDecimal owed = BigDecimal.ZERO;
        BigDecimal overdue = BigDecimal.ZERO;
        BigDecimal releasable = BigDecimal.ZERO;
        int releasableOrders = 0;
        int oldestCreditDays = 0;
        for (Map<String, Object> a : accounts) {
            UUID id = (UUID) a.get("id");
            BigDecimal deposits = money(a.get("deposits"));
            BigDecimal heldMoney = money(a.get("held"));
            BigDecimal available = deposits.subtract(heldMoney);
            Plan plan = oldestFirst(invoices.getOrDefault(id, List.of()), available);
            List<HeldOrder> h = held.getOrDefault(id, List.of());
            List<HeldOrder> releases = wouldRelease(a, h, plan.applied(), plan.oldestOverdueAfter());
            List<HeldOrder> competing = h.stream().filter(HeldOrder::prepayment).toList();
            List<CreditSource> sources = receivables.creditSources(id);
            int creditDays = sources.stream().filter(s -> s.receivedAt() != null)
                    .mapToInt(s -> (int) ChronoUnit.DAYS.between(s.receivedAt().atZoneSameInstant(clock.zone()).toLocalDate(), today))
                    .max().orElse(0);

            List<Map<String, Object>> reasons = new ArrayList<>();
            BigDecimal released = releases.stream().map(HeldOrder::total).reduce(BigDecimal.ZERO, BigDecimal::add);
            if (!releases.isEmpty()) {
                reasons.add(reason("release", "good", "Releases " + releases.get(0).orderNo() + (releases.size() > 1 ? " and " + (releases.size() - 1) + " more" : "")
                        + " held for payment", released));
            }
            if (plan.overdueCleared().signum() > 0) {
                reasons.add(reason("overdue", "bad", "Clears overdue", plan.overdueCleared()));
            }
            if (creditDays >= 3) {
                reasons.add(reason("age", "warn", "Credit unused for " + creditDays + " days", null));
            }
            if (!competing.isEmpty()) {
                reasons.add(reason("competing", "violet", competing.get(0).orderNo() + " is waiting for this money", competing.get(0).total()));
            }
            if (plan.skippedClaims() > 0) {
                reasons.add(reason("claims", "neutral", plan.skippedClaims() + " invoice" + (plan.skippedClaims() == 1 ? "" : "s") + " under a claim, skipped", null));
            }
            if (plan.closes() > 0) {
                reasons.add(reason("closes", "accent", "Pays " + plan.closes() + " invoice" + (plan.closes() == 1 ? "" : "s") + " in full", null));
            } else if (plan.applied().signum() > 0) {
                reasons.add(reason("part", "accent", "Part-pays the oldest invoice", plan.applied()));
            }
            if (heldMoney.signum() > 0) {
                reasons.add(reason("held", "neutral", "Held for trucks being loaded", heldMoney));
            }
            // Released orders first, then overdue cleared, then how long the credit has waited, then the amount.
            double score = released.doubleValue() * 1.0 + plan.overdueCleared().doubleValue() * 0.6 + plan.applied().doubleValue() * 0.1
                    + creditDays * 2_000d;

            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", id);
            row.put("code", a.get("code"));
            row.put("name", a.get("name"));
            row.put("accountType", a.get("account_type"));
            row.put("region", a.get("region"));
            row.put("credit", deposits);
            row.put("held", heldMoney);
            row.put("available", available);
            row.put("openBalance", money(a.get("open_balance")));
            row.put("overdue", money(a.get("overdue")));
            row.put("oldestOverdueDays", toInt(a.get("oldest_overdue_days")));
            row.put("openInvoices", toInt(a.get("open_invoices")));
            row.put("applies", plan.applied());
            row.put("closes", plan.closes());
            row.put("overdueCleared", plan.overdueCleared());
            row.put("creditDays", creditDays);
            row.put("releases", releases.stream().map(o -> Map.of("id", o.id(), "orderNo", o.orderNo(), "total", o.total())).toList());
            row.put("releasesValue", released);
            row.put("competing", competing.stream().map(o -> Map.of("id", o.id(), "orderNo", o.orderNo(), "total", o.total())).toList());
            row.put("autoApply", a.get("auto_apply"));
            row.put("reasons", reasons);
            // The oldest-first split, so the worklist can apply it in one click.
            row.put("lines", plan.lines());
            row.put("skippedClaims", plan.skippedClaims());
            row.put("score", Math.round(score));
            rows.add(row);

            waiting = waiting.add(available);
            heldTotal = heldTotal.add(heldMoney);
            owed = owed.add(money(a.get("open_balance")));
            overdue = overdue.add(money(a.get("overdue")));
            releasable = releasable.add(released);
            releasableOrders += releases.size();
            oldestCreditDays = Math.max(oldestCreditDays, creditDays);
        }
        rows.sort(Comparator.comparingLong((Map<String, Object> r) -> (Long) r.get("score")).reversed());

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("waiting", waiting);
        summary.put("held", heldTotal);
        summary.put("owed", owed);
        summary.put("overdue", overdue);
        summary.put("distributors", rows.size());
        summary.put("oldestCreditDays", oldestCreditDays);
        summary.put("releasableOrders", releasableOrders);
        summary.put("releasableValue", releasable);
        summary.putAll(day(today));
        return Map.of("rows", rows, "summary", summary);
    }

    private static Map<String, Object> reason(String kind, String tone, String text, BigDecimal amount) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("kind", kind);
        m.put("tone", tone);
        m.put("text", text);
        m.put("amount", amount);
        return m;
    }

    /** What the desk applied on a day (undone applications left out), for the cards and the close-out. */
    Map<String, Object> day(LocalDate date) {
        Map<String, Object> r = jdbc.sql("""
                SELECT count(*) FILTER (WHERE undone_at IS NULL) AS applied_count,
                       coalesce(sum(amount) FILTER (WHERE undone_at IS NULL), 0) AS applied_amount,
                       count(*) FILTER (WHERE undone_at IS NULL AND auto) AS auto_count,
                       count(*) FILTER (WHERE undone_at IS NOT NULL) AS undone_count,
                       coalesce(sum(amount) FILTER (WHERE undone_at IS NOT NULL), 0) AS undone_amount,
                       coalesce(sum(invoices) FILTER (WHERE undone_at IS NULL), 0) AS invoices
                FROM receivables.allocation_batches
                WHERE created_at >= :from AND created_at < :to
                """).param("from", start(date)).param("to", start(date.plusDays(1))).query().singleRow();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("appliedCount", toInt(r.get("applied_count")));
        out.put("appliedAmount", money(r.get("applied_amount")));
        out.put("autoCount", toInt(r.get("auto_count")));
        out.put("undoneCount", toInt(r.get("undone_count")));
        out.put("undoneAmount", money(r.get("undone_amount")));
        out.put("invoicesSettled", toInt(r.get("invoices")));
        return out;
    }

    /* ================================================================ one distributor */

    public Map<String, Object> workbench(UUID customerId) {
        CustomerView c = customers.get(customerId);
        LocalDate today = clock.today();
        BigDecimal deposits = receivables.depositBalance(customerId);
        BigDecimal held = credit.reservedDeposits(customerId);
        BigDecimal available = deposits.subtract(held).max(BigDecimal.ZERO);
        List<CreditSource> sources = receivables.creditSources(customerId);
        List<Inv> invoices = openInvoices(List.of(customerId)).getOrDefault(customerId, List.of());

        // Receipts whose reference or note names an invoice or its order: the "by reference" split.
        Map<UUID, String> texts = new HashMap<>();
        List<UUID> sourceIds = sources.stream().map(CreditSource::receiptId).filter(java.util.Objects::nonNull).toList();
        if (!sourceIds.isEmpty()) {
            jdbc.sql("SELECT id, coalesce(reference,'') || ' ' || coalesce(note,'') || ' ' || coalesce(payer_name,'') AS t FROM receivables.receipts WHERE id IN (:ids)")
                    .param("ids", sourceIds).query().listOfRows().forEach(r -> texts.put((UUID) r.get("id"), norm((String) r.get("t"))));
        }
        List<Map<String, Object>> invoiceRows = new ArrayList<>();
        for (Inv i : invoices) {
            List<String> keys = new ArrayList<>();
            keys.add(norm(i.invoiceNo()));
            i.orders().forEach(o -> keys.add(norm(o)));
            List<UUID> matches = texts.entrySet().stream()
                    .filter(e -> keys.stream().anyMatch(k -> k.length() >= 6 && e.getValue().contains(k)))
                    .map(Map.Entry::getKey).toList();
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", i.id());
            m.put("invoiceNo", i.invoiceNo());
            m.put("invoiceDate", i.invoiceDate());
            m.put("dueDate", i.dueDate());
            m.put("total", i.total());
            m.put("settled", i.settled());
            m.put("balance", i.balance());
            m.put("status", i.status());
            m.put("daysOverdue", overdueDays(i, today));
            m.put("orders", i.orders());
            m.put("claimNo", i.claimNo());
            m.put("referencedBy", matches);
            invoiceRows.add(m);
        }

        CreditControlApi.Position p = credit.position(customerId);
        List<String> holdReasons = jdbc.sql("SELECT reason FROM creditcontrol.holds WHERE customer_id = :c AND active")
                .param("c", customerId).query(String.class).list();
        Map<String, Object> position = new LinkedHashMap<>();
        position.put("limit", p.limit());
        position.put("exposure", p.exposure());
        position.put("available", p.available());
        position.put("overdue", p.overdue());
        position.put("oldestOverdueDays", p.oldestOverdueDays());
        position.put("onHold", p.onHold());
        position.put("holdReasons", holdReasons);
        position.put("active", p.active());
        position.put("maxOverdueDays", settings.integer(SettingKey.CREDIT_AUTO_HOLD_OVERDUE_DAYS));

        List<HeldOrder> heldOrders = heldOrders(List.of(customerId)).getOrDefault(customerId, List.of());

        Map<String, Object> out = new LinkedHashMap<>();
        Map<String, Object> customer = new LinkedHashMap<>();
        customer.put("id", c.id());
        customer.put("code", c.code());
        customer.put("name", c.name());
        customer.put("accountType", c.accountType());
        customer.put("status", c.status());
        customer.put("termsDays", c.termsDays());
        customer.put("whtAgent", c.whtAgent());
        customer.put("vatWithholdingAgent", c.vatWithholdingAgent());
        customer.put("hasEmail", c.email() != null && !c.email().isBlank());
        customer.put("hasPhone", c.phone() != null && !c.phone().isBlank());
        out.put("customer", customer);
        out.put("credit", deposits);
        out.put("held", held);
        out.put("available", available);
        out.put("sources", sources.stream().map(s -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("receiptId", s.receiptId());
            m.put("receiptNo", s.receiptNo());
            m.put("receivedAt", s.receivedAt());
            m.put("method", s.method());
            m.put("reference", s.reference());
            m.put("amount", s.amount());
            m.put("ageDays", s.receivedAt() == null ? null
                    : ChronoUnit.DAYS.between(s.receivedAt().atZoneSameInstant(clock.zone()).toLocalDate(), today));
            return m;
        }).toList());
        out.put("invoices", invoiceRows);
        out.put("openTotal", invoices.stream().map(Inv::balance).reduce(BigDecimal.ZERO, BigDecimal::add));
        out.put("position", position);
        out.put("heldOrders", heldOrders.stream().map(h -> Map.of("id", h.id(), "orderNo", h.orderNo(), "total", h.total(),
                "prepayment", h.prepayment())).toList());
        out.put("autoApply", Boolean.TRUE.equals(jdbc.sql("SELECT enabled FROM receivables.auto_apply WHERE customer_id = :c")
                .param("c", customerId).query(Boolean.class).optional().orElse(false)));
        out.put("tolerance", settings.decimal(SettingKey.ALLOCATION_DIFFERENCE_TOLERANCE));
        out.put("whtRate", settings.decimal(SettingKey.TAX_WHT_GOODS_RATE));
        out.put("vatWithholdingRate", settings.decimal(SettingKey.TAX_VAT_WITHHOLDING_RATE));
        out.put("recent", batches(null, null, customerId, null, 0, 6).items());
        return out;
    }

    private static String norm(String s) {
        return s == null ? "" : s.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "");
    }

    /* ================================================================ settle all */

    /** Oldest first for every distributor in the worklist, skipping invoices under a claim. Nothing is applied. */
    public Map<String, Object> settleAllPlan() {
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> rows = (List<Map<String, Object>>) queue().get("rows");
        List<UUID> ids = rows.stream().map(r -> (UUID) r.get("id")).toList();
        Map<UUID, List<Inv>> invoices = openInvoices(ids);
        List<Map<String, Object>> out = new ArrayList<>();
        BigDecimal total = BigDecimal.ZERO;
        int closes = 0;
        for (Map<String, Object> r : rows) {
            UUID id = (UUID) r.get("id");
            Plan plan = oldestFirst(invoices.getOrDefault(id, List.of()), (BigDecimal) r.get("available"));
            if (plan.lines().isEmpty()) {
                continue;
            }
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("customerId", id);
            m.put("code", r.get("code"));
            m.put("name", r.get("name"));
            m.put("available", r.get("available"));
            m.put("applying", plan.applied());
            m.put("closes", plan.closes());
            m.put("overdueCleared", plan.overdueCleared());
            m.put("skippedClaims", plan.skippedClaims());
            m.put("releases", r.get("releases"));
            m.put("lines", plan.lines());
            out.add(m);
            total = total.add(plan.applied());
            closes += plan.closes();
        }
        return Map.of("customers", out, "total", total, "closes", closes);
    }

    /* ================================================================ log */

    public PageResult<Map<String, Object>> batches(LocalDate from, LocalDate to, UUID customerId, String q, Integer page, Integer size) {
        String where = """
                WHERE (CAST(:from AS timestamptz) IS NULL OR b.created_at >= :from)
                  AND (CAST(:to AS timestamptz) IS NULL OR b.created_at < :to)
                  AND (CAST(:c AS uuid) IS NULL OR b.customer_id = :c)
                  AND (CAST(:q AS text) IS NULL OR b.batch_no ILIKE :q OR c.name ILIKE :q OR c.code ILIKE :q OR b.created_name ILIKE :q
                       OR EXISTS (SELECT 1 FROM receivables.allocations a JOIN billing.invoices i ON i.id = a.invoice_id
                                  WHERE a.batch_id = b.id AND i.invoice_no ILIKE :q))
                """;
        String like = q == null || q.isBlank() ? null : "%" + q.trim() + "%";
        OffsetDateTime f = from == null ? null : start(from);
        OffsetDateTime t = to == null ? null : start(to.plusDays(1));
        long total = jdbc.sql("SELECT count(*) FROM receivables.allocation_batches b JOIN customers.customers c ON c.id = b.customer_id " + where)
                .param("from", f).param("to", t).param("c", customerId).param("q", like).query(Long.class).single();
        List<Map<String, Object>> rows = jdbc.sql("""
                SELECT b.id, b.batch_no, b.customer_id, c.code AS customer_code, c.name AS customer_name, b.amount, b.invoices, b.strategy,
                       b.auto, b.created_at, b.created_name, b.undone_at, b.undone_name, b.undo_reason, b.document_id,
                       (SELECT r.request_no FROM approvals.requests r WHERE r.subject_id = b.id AND r.action_type = 'CREDIT_UNAPPLY'
                         AND r.status = 'PENDING' LIMIT 1) AS undo_request_no
                FROM receivables.allocation_batches b JOIN customers.customers c ON c.id = b.customer_id
                """ + where + " ORDER BY b.created_at DESC, b.batch_no DESC LIMIT :lim OFFSET :off")
                .param("from", f).param("to", t).param("c", customerId).param("q", like)
                .param("lim", PageResult.limit(size)).param("off", PageResult.offset(page, size)).query().listOfRows();
        attachLines(rows);
        LocalDate today = clock.today();
        rows.forEach(r -> r.put("today", odt(r.get("created_at")).atZoneSameInstant(clock.zone()).toLocalDate().equals(today)));
        return new PageResult<>(rows, page == null ? 0 : page, PageResult.limit(size), total);
    }

    void attachLines(List<Map<String, Object>> batches) {
        if (batches.isEmpty()) {
            return;
        }
        List<UUID> ids = batches.stream().map(b -> (UUID) b.get("id")).toList();
        Map<UUID, List<Map<String, Object>>> lines = jdbc.sql("""
                SELECT a.batch_id, a.invoice_id, i.invoice_no, i.invoice_date, a.amount, r.receipt_no AS source_receipt_no,
                       a.reversed_at IS NOT NULL AS reversed
                FROM receivables.allocations a JOIN billing.invoices i ON i.id = a.invoice_id
                LEFT JOIN receivables.receipts r ON r.id = a.source_receipt_id
                WHERE a.batch_id IN (:ids) ORDER BY i.invoice_date, i.invoice_no
                """).param("ids", ids).query().listOfRows().stream()
                .collect(Collectors.groupingBy(r -> (UUID) r.get("batch_id"), LinkedHashMap::new, Collectors.toList()));
        batches.forEach(b -> b.put("lines", lines.getOrDefault((UUID) b.get("id"), List.of())));
    }

    /** Everything the close-out sheet for a day needs: the day's totals, by person, and every application. */
    public Map<String, Object> closeOut(LocalDate date) {
        Map<String, Object> out = new LinkedHashMap<>(day(date));
        out.put("date", date);
        List<Map<String, Object>> rows = batches(date, date, null, null, 0, 500).items();
        out.put("batches", rows);
        Map<String, Map<String, Object>> byPerson = new LinkedHashMap<>();
        for (Map<String, Object> b : rows) {
            if (b.get("undone_at") != null) {
                continue;
            }
            String who = Boolean.TRUE.equals(b.get("auto")) ? "Nightly auto-apply" : String.valueOf(b.get("created_name"));
            Map<String, Object> m = byPerson.computeIfAbsent(who, k -> new LinkedHashMap<>(Map.of("name", k, "count", 0, "amount", BigDecimal.ZERO)));
            m.put("count", (Integer) m.get("count") + 1);
            m.put("amount", ((BigDecimal) m.get("amount")).add(money(b.get("amount"))));
        }
        out.put("byPerson", new ArrayList<>(byPerson.values()));
        if (date.equals(clock.today())) {
            @SuppressWarnings("unchecked")
            Map<String, Object> s = (Map<String, Object>) queue().get("summary");
            out.put("stillWaiting", s.get("waiting"));
            out.put("stillWaitingDistributors", s.get("distributors"));
        }
        return out;
    }

    /* ================================================================ money with no known owner */

    public Map<String, Object> unclaimed() {
        Map<String, Object> bank = jdbc.sql("""
                SELECT count(*) AS lines, coalesce(sum(amount), 0) AS amount, min(line_date) AS oldest
                FROM banking.statement_lines WHERE direction = 'IN' AND status IN ('UNMATCHED','SUGGESTED')
                """).query().singleRow();
        List<Map<String, Object>> lines = jdbc.sql("""
                SELECT l.id, l.line_date, l.description, l.reference, l.amount, l.status, l.confidence, l.match_reason,
                       l.suggested_customer_id, c.name AS suggested_customer_name, c.code AS suggested_customer_code
                FROM banking.statement_lines l LEFT JOIN customers.customers c ON c.id = l.suggested_customer_id
                WHERE l.direction = 'IN' AND l.status IN ('UNMATCHED','SUGGESTED')
                ORDER BY l.line_date DESC, l.amount DESC LIMIT 60
                """).query().listOfRows();
        List<Map<String, Object>> noticeRows = jdbc.sql("""
                SELECT n.id, n.amount, n.method, n.reference, n.paid_on, n.created_at, n.raised_name, o.order_no,
                       c.id AS customer_id, c.name AS customer_name, c.code AS customer_code
                FROM sales.payment_notices n LEFT JOIN sales.orders o ON o.id = n.order_id
                LEFT JOIN customers.customers c ON c.id = coalesce(n.customer_id, o.customer_id)
                WHERE n.status = 'NEW' ORDER BY n.created_at DESC LIMIT 60
                """).query().listOfRows();
        Map<String, Object> notices = jdbc.sql("""
                SELECT count(*) AS notices, coalesce(sum(amount), 0) AS amount, min(created_at) AS oldest
                FROM sales.payment_notices WHERE status = 'NEW'
                """).query().singleRow();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("bankLines", toInt(bank.get("lines")));
        out.put("bankAmount", money(bank.get("amount")));
        out.put("bankOldest", bank.get("oldest") == null ? null : date(bank.get("oldest")));
        out.put("lines", lines);
        out.put("notices", toInt(notices.get("notices")));
        out.put("noticesAmount", money(notices.get("amount")));
        out.put("noticesOldest", notices.get("oldest"));
        out.put("noticeRows", noticeRows);
        return out;
    }

    /* ================================================================ helpers */

    OffsetDateTime start(LocalDate d) {
        return d.atStartOfDay(clock.zone()).toOffsetDateTime();
    }

    static BigDecimal money(Object o) {
        if (o == null) {
            return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        }
        BigDecimal b = o instanceof BigDecimal bd ? bd : new BigDecimal(String.valueOf(o));
        return b.setScale(2, RoundingMode.HALF_UP);
    }

    static int toInt(Object o) {
        return o == null ? 0 : ((Number) o).intValue();
    }

    static LocalDate date(Object o) {
        if (o == null) {
            return null;
        }
        if (o instanceof LocalDate d) {
            return d;
        }
        if (o instanceof java.sql.Date d) {
            return d.toLocalDate();
        }
        return LocalDate.parse(String.valueOf(o));
    }

    static final Set<String> STRATEGIES = Set.of("OLDEST", "OVERDUE", "EXACT", "REFERENCE", "MOST", "MANUAL", "SETTLE_ALL", "AUTO");

    /** A timestamptz column as the driver returns it (java.sql.Timestamp), as an OffsetDateTime. */
    static OffsetDateTime odt(Object o) {
        if (o == null) {
            return null;
        }
        if (o instanceof OffsetDateTime t) {
            return t;
        }
        if (o instanceof java.sql.Timestamp t) {
            return t.toInstant().atOffset(java.time.ZoneOffset.UTC);
        }
        if (o instanceof java.time.Instant i) {
            return i.atOffset(java.time.ZoneOffset.UTC);
        }
        return OffsetDateTime.parse(String.valueOf(o));
    }
}
