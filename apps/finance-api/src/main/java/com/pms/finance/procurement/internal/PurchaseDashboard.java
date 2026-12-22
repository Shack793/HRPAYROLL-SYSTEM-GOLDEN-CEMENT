// The numbers procurement shows: the badge counts per role, the dashboard, the options for the forms and the orders register as CSV.
package com.pms.finance.procurement.internal;

import com.pms.finance.inventory.InventoryApi;
import com.pms.finance.operations.OperationsAccess;
import com.pms.finance.payables.PayablesApi;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.Permission;
import com.pms.finance.procurement.ProcurementViews.PurchaseSummaryView;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;


@Service
@Transactional(readOnly = true)
class PurchaseDashboard {

    private static final int REPORT_MAX_ROWS = 5000;

    private final JdbcClient jdbc;
    private final OperationsAccess access;
    private final FinanceClock clock;
    private final PurchaseSettings settings;
    private final InventoryApi inventory;

    PurchaseDashboard(JdbcClient jdbc, OperationsAccess access, FinanceClock clock, PurchaseSettings settings, InventoryApi inventory) {
        this.inventory = inventory;
        this.jdbc = jdbc;
        this.access = access;
        this.clock = clock;
        this.settings = settings;
    }

    Map<String, Object> options() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("departments", PurchaseRules.DEPARTMENTS.entrySet().stream().map(e -> Map.of("code", e.getKey(), "name", e.getValue())).toList());
        out.put("categories", PurchaseRules.CATEGORIES.stream().map(c -> Map.of("code", c.code(), "name", c.label(), "supplierCategory", c.supplierCategory(),
                "receive", c.receive())).toList());
        out.put("units", PurchaseRules.UNITS);
        out.put("currencies", PurchaseRules.CURRENCIES);
        out.put("incoterms", PurchaseRules.INCOTERMS);
        out.put("urgencies", PurchaseRules.URGENCIES);
        out.put("sourceTypes", PurchaseRules.SOURCES);
        out.put("supplierCategories", PayablesApi.SUPPLIER_CATEGORIES);
        out.put("documentKinds", PurchaseRules.FILE_KINDS);
        out.put("defaultSite", PurchaseRules.DEFAULT_SITE);
        out.put("vatRatePct", PurchaseRules.VAT_PCT);
        PurchaseSettings.Limits l = settings.limits();
        out.put("smallPurchaseLimit", l.smallPurchaseLimit());
        out.put("quotesRequired", l.quotesRequired());
        out.put("requisitionStatuses", PurchaseRules.REQUISITION_WORDS);
        out.put("orderStatuses", PurchaseRules.ORDER_WORDS);
        out.put("quoteRequestStatuses", PurchaseRules.QUOTE_REQUEST_WORDS);
        out.put("quoteStatuses", PurchaseRules.QUOTE_WORDS);
        out.put("items", inventory.purchasable().stream().map(i -> Map.of("id", i.id(), "code", i.code(), "name", i.name(), "uom", i.uom(), "kind", i.kind())).toList());
        return out;
    }

    PurchaseSummaryView summary() {
        CurrentUser me = access.user();
        boolean view = me.has(Permission.PROCUREMENT_VIEW);
        long toApprove = me.has(Permission.PROCUREMENT_APPROVE)
                ? count("SELECT (SELECT count(*) FROM procurement.requisitions WHERE status = 'SUBMITTED') + (SELECT count(*) FROM procurement.orders WHERE status = 'AWAITING_APPROVAL')")
                : 0;
        long toBuy = me.has(Permission.PROCUREMENT_MANAGE) ? count("""
                SELECT count(*) FROM procurement.requisitions r WHERE r.status = 'APPROVED'
                  AND NOT EXISTS (SELECT 1 FROM procurement.quote_requests q WHERE q.requisition_id = r.id AND q.status = 'OPEN')
                  AND NOT EXISTS (SELECT 1 FROM procurement.orders o WHERE o.requisition_id = r.id AND o.status NOT IN ('REJECTED','CANCELLED'))
                """) : 0;
        long quotesOpen = view ? count("SELECT count(*) FROM procurement.quote_requests WHERE status = 'OPEN'") : 0;
        long toIssue = me.has(Permission.PROCUREMENT_MANAGE) ? count("SELECT count(*) FROM procurement.orders WHERE status = 'APPROVED'") : 0;
        long late = view ? jdbc.sql("SELECT count(*) FROM procurement.orders WHERE status IN ('ISSUED','PART_RECEIVED') AND deliver_by < :today")
                .param("today", clock.today()).query(Long.class).single() : 0;
        long toReceive = me.has(Permission.PROCUREMENT_MANAGE) ? count("""
                SELECT count(*) FROM procurement.orders o WHERE o.status IN ('ISSUED','PART_RECEIVED')
                  AND EXISTS (SELECT 1 FROM procurement.order_lines l WHERE l.order_id = o.id AND l.receive_method IN ('STORE','SERVICE'))
                """) : 0;
        long toInvoice = me.has(Permission.PAYABLES_EDIT) ? count("""
                SELECT count(DISTINCT r.order_id) FROM procurement.receipt_lines rl JOIN procurement.receipts r ON r.id = rl.receipt_id
                JOIN procurement.orders o ON o.id = r.order_id
                WHERE r.voided_at IS NULL AND rl.invoice_id IS NULL AND o.status IN ('ISSUED','PART_RECEIVED','RECEIVED','CLOSED')
                  AND %s > 0
                """.formatted(PurchaseRules.ACCEPTED_QTY)) : 0;
        long mine = jdbc.sql("SELECT count(*) FROM procurement.requisitions WHERE requester_id = :me AND status = 'RETURNED'").param("me", me.id())
                .query(Long.class).single();
        return new PurchaseSummaryView(toApprove, toBuy, quotesOpen, toIssue, late, toReceive, toInvoice, mine);
    }

    Map<String, Object> overview() {
        access.require(Permission.PROCUREMENT_VIEW, "see the procurement dashboard");
        LocalDate today = clock.today();
        int year = today.getYear();
        LocalDate from = LocalDate.of(year, 1, 1);
        Map<String, Object> out = new LinkedHashMap<>();
        PurchaseSummaryView s = summary();
        out.put("tiles", s);
        out.put("late", jdbc.sql("""
                SELECT o.id, o.po_no, p.name AS supplier_name, o.deliver_by, o.total_ghs FROM procurement.orders o JOIN payables.suppliers p ON p.id = o.supplier_id
                WHERE o.status IN ('ISSUED','PART_RECEIVED') AND o.deliver_by < :today ORDER BY o.deliver_by LIMIT 20
                """).param("today", today).query().listOfRows());
        out.put("toBuy", jdbc.sql("""
                SELECT r.id, r.req_no, r.title, r.department, r.urgency, r.needed_by, r.estimated_total FROM procurement.requisitions r WHERE r.status = 'APPROVED'
                ORDER BY (r.urgency = 'URGENT') DESC, r.needed_by LIMIT 20
                """).query().listOfRows());
        out.put("toOrder", inventory.belowReorder(50).stream().map(i -> Map.of("id", i.id(), "code", i.code(), "name", i.name(), "kind", i.kind(), "uom", i.uom(),
                "onHand", i.onHand(), "reorderLevel", i.reorderLevel())).toList());
        out.put("spentThisMonth", spentThisMonth(today));
        out.put("spentThisYear", jdbc.sql("""
                SELECT coalesce(sum(o.total_ghs), 0) FROM procurement.orders o
                WHERE o.status NOT IN ('AWAITING_APPROVAL','REJECTED','CANCELLED') AND o.created_at::date >= :from
                """).param("from", from).query(BigDecimal.class).single());
        List<Map<String, Object>> budgets = new ArrayList<>();
        PurchaseRules.DEPARTMENTS.forEach((code, name) -> {
            BigDecimal budget = settings.budget(code, year);
            if (budget.signum() > 0) {
                BigDecimal committed = settings.committed(code, year, null);
                Map<String, Object> b = new LinkedHashMap<>();
                b.put("department", code);
                b.put("departmentName", name);
                b.put("budget", budget);
                b.put("committed", committed);
                b.put("usedPct", committed.multiply(new BigDecimal("100")).divide(budget, 0, java.math.RoundingMode.HALF_UP));
                budgets.add(b);
            }
        });
        out.put("budgets", budgets);
        out.put("year", year);
        return out;
    }

    private Map<String, Object> spentThisMonth(LocalDate today) {
        LocalDate first = today.withDayOfMonth(1);
        var start = first.atStartOfDay(clock.zone()).toOffsetDateTime();
        var end = first.plusMonths(1).atStartOfDay(clock.zone()).toOffsetDateTime();
        List<Map<String, Object>> byDepartment = jdbc.sql("""
                SELECT r.department AS key, sum(o.total_ghs) AS "totalGhs", count(*) AS orders FROM procurement.orders o JOIN procurement.requisitions r ON r.id = o.requisition_id
                WHERE o.status NOT IN ('AWAITING_APPROVAL','REJECTED','CANCELLED') AND o.created_at >= :start AND o.created_at < :end GROUP BY 1 ORDER BY 2 DESC
                """).param("start", start).param("end", end).query().listOfRows();
        BigDecimal total = byDepartment.stream().map(r -> (BigDecimal) r.get("totalGhs")).reduce(BigDecimal.ZERO, BigDecimal::add);
        long orders = byDepartment.stream().mapToLong(r -> ((Number) r.get("orders")).longValue()).sum();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("month", first.toString().substring(0, 7));
        out.put("totalGhs", total);
        out.put("orders", orders);
        out.put("byDepartment", byDepartment);
        return out;
    }

    String report(String kind, LocalDate from, LocalDate to) {
        String k = kind == null || kind.isBlank() ? "orders" : kind;
        boolean billing = List.of("uninvoiced", "onhold").contains(k);
        if (!List.of("orders", "open", "deliveries").contains(k) && !billing) {
            throw new BusinessRuleException("BAD_CHOICE", "Choose orders, open orders, deliveries, delivered not invoiced or invoices on hold.");
        }
        if (billing && access.user().has(Permission.PAYABLES_EDIT)) {
            return other(k, from, to);
        }
        access.require(Permission.PROCUREMENT_VIEW, "download this report");
        return "orders".equals(k) ? report(from, to) : other(k, from, to);
    }

    private String other(String kind, LocalDate from, LocalDate to) {
        LocalDate[] range = range(from, to);
        String acc = PurchaseRules.ACCEPTED_QTY;
        String rej = PurchaseRules.REJECTED_QTY;
        String head;
        List<Map<String, Object>> rows;
        String[] keys;
        switch (kind) {
            case "open" -> {
                head = "Order,Ordered on,Supplier,Deliver by,Currency,Ordered,Delivered,Still to come,Value still to come\n";
                keys = new String[]{"po_no", "ordered_on", "supplier", "deliver_by", "currency", "ordered", "delivered", "to_come", "value_open"};
                rows = jdbc.sql("""
                        SELECT x.*, greatest(x.ordered - x.delivered, 0) AS to_come FROM (
                          SELECT o.po_no, (o.created_at AT TIME ZONE 'Africa/Accra')::date AS ordered_on, p.name AS supplier, o.deliver_by, o.currency,
                                 (SELECT coalesce(sum(ol.quantity), 0) FROM procurement.order_lines ol WHERE ol.order_id = o.id) AS ordered,
                                 (SELECT coalesce(sum(%1$s), 0) FROM procurement.receipt_lines rl JOIN procurement.receipts r ON r.id = rl.receipt_id
                                   WHERE r.order_id = o.id AND r.voided_at IS NULL) AS delivered,
                                 (SELECT coalesce(sum(ol.unit_price * greatest(ol.quantity - coalesce((SELECT sum(%1$s) FROM procurement.receipt_lines rl
                                      JOIN procurement.receipts r ON r.id = rl.receipt_id WHERE rl.order_line_id = ol.id AND r.voided_at IS NULL), 0), 0)), 0)
                                   FROM procurement.order_lines ol WHERE ol.order_id = o.id) AS value_open
                          FROM procurement.orders o JOIN payables.suppliers p ON p.id = o.supplier_id
                          WHERE o.status IN ('ISSUED','PART_RECEIVED') AND (o.created_at AT TIME ZONE 'Africa/Accra')::date BETWEEN :from AND :to
                        ) x ORDER BY x.ordered_on, x.po_no LIMIT :max
                        """.formatted(acc)).param("from", range[0]).param("to", range[1]).param("max", REPORT_MAX_ROWS).query().listOfRows();
            }
            case "deliveries" -> {
                head = "Delivery,Delivered on,Order,Supplier,Delivery note,Weighbridge ticket,Net weight (tonnes),Item,Accepted,Not accepted,Currency,Value\n";
                keys = new String[]{"grn_no", "received_on", "po_no", "supplier", "delivery_note", "ticket_no", "net_weight", "description", "accepted", "not_accepted", "currency", "value"};
                rows = jdbc.sql("""
                        SELECT r.grn_no, r.received_on, o.po_no, p.name AS supplier, r.delivery_note, r.ticket_no,
                               CASE WHEN r.ticket_no IS NOT NULL THEN rl.received END AS net_weight, ol.description, %s AS accepted, %s AS not_accepted, o.currency,
                               round(%s * ol.unit_price, 2) AS value
                        FROM procurement.receipt_lines rl JOIN procurement.receipts r ON r.id = rl.receipt_id JOIN procurement.orders o ON o.id = r.order_id
                        JOIN payables.suppliers p ON p.id = o.supplier_id JOIN procurement.order_lines ol ON ol.id = rl.order_line_id
                        WHERE r.voided_at IS NULL AND r.received_on BETWEEN :from AND :to ORDER BY r.received_on, r.grn_no, ol.line_no LIMIT :max
                        """.formatted(acc, rej, acc)).param("from", range[0]).param("to", range[1]).param("max", REPORT_MAX_ROWS).query().listOfRows();
            }
            case "uninvoiced" -> {
                head = "Delivery,Delivered on,Order,Supplier,Item,Accepted,Currency,Value,Days since delivery,0-30 days,31-60 days,Over 60 days\n";
                keys = new String[]{"grn_no", "received_on", "po_no", "supplier", "description", "accepted", "currency", "value", "age", "b1", "b2", "b3"};
                rows = jdbc.sql("""
                        SELECT y.*, CASE WHEN age <= 30 THEN value END AS b1, CASE WHEN age BETWEEN 31 AND 60 THEN value END AS b2, CASE WHEN age > 60 THEN value END AS b3 FROM (
                          SELECT r.grn_no, r.received_on, o.po_no, p.name AS supplier, ol.description, %s AS accepted, o.currency, round(%s * ol.unit_price, 2) AS value,
                                 (:today - r.received_on) AS age
                          FROM procurement.receipt_lines rl JOIN procurement.receipts r ON r.id = rl.receipt_id JOIN procurement.orders o ON o.id = r.order_id
                          JOIN payables.suppliers p ON p.id = o.supplier_id JOIN procurement.order_lines ol ON ol.id = rl.order_line_id
                          WHERE r.voided_at IS NULL AND rl.invoice_id IS NULL AND %s > 0 AND o.status IN ('ISSUED','PART_RECEIVED','RECEIVED','CLOSED')
                            AND r.received_on BETWEEN :from AND :to
                        ) y ORDER BY y.received_on, y.grn_no LIMIT :max
                        """.formatted(acc, acc, acc)).param("today", clock.today()).param("from", range[0]).param("to", range[1]).param("max", REPORT_MAX_ROWS).query().listOfRows();
            }
            default -> {
                head = "Invoice,Invoice date,Order,Supplier,Currency,Printed total,On hold since,Why it is on hold\n";
                keys = new String[]{"invoice_no", "invoice_date", "po_no", "supplier", "currency", "printed_total", "held_on", "hold_reasons"};
                rows = jdbc.sql("""
                        SELECT i.invoice_no, i.invoice_date, o.po_no, p.name AS supplier, o.currency, i.printed_total, (i.created_at AT TIME ZONE 'Africa/Accra')::date AS held_on, i.hold_reasons
                        FROM procurement.invoices i JOIN procurement.orders o ON o.id = i.order_id JOIN payables.suppliers p ON p.id = i.supplier_id
                        WHERE i.status = 'ON_HOLD' AND (i.created_at AT TIME ZONE 'Africa/Accra')::date BETWEEN :from AND :to ORDER BY i.created_at LIMIT :max
                        """).param("from", range[0]).param("to", range[1]).param("max", REPORT_MAX_ROWS).query().listOfRows();
            }
        }
        StringBuilder csv = new StringBuilder(head);
        for (Map<String, Object> r : rows) {
            for (int i = 0; i < keys.length; i++) {
                csv.append(i == 0 ? "" : ",").append(cell(r.get(keys[i])));
            }
            csv.append('\n');
        }
        return csv.toString();
    }

    private LocalDate[] range(LocalDate from, LocalDate to) {
        LocalDate today = clock.today();
        LocalDate start = from == null ? LocalDate.of(today.getYear(), 1, 1) : from;
        LocalDate end = to == null ? today : to;
        if (end.isBefore(start) || start.plusDays(731).isBefore(end)) {
            throw new BusinessRuleException("BAD_DATE", "Choose a period of up to two years, with the end after the start.");
        }
        return new LocalDate[]{start, end};
    }

    private String report(LocalDate from, LocalDate to) {
        LocalDate[] range = range(from, to);
        LocalDate start = range[0];
        LocalDate end = range[1];
        List<Map<String, Object>> rows = jdbc.sql("""
                SELECT o.po_no, (o.created_at AT TIME ZONE 'Africa/Accra')::date AS ordered_on, r.req_no, r.department, r.category, p.name AS supplier, o.status,
                       o.currency, o.subtotal, o.vat_amount, o.total, o.total_ghs, o.estimate_ghs, o.deliver_by, o.created_name
                FROM procurement.orders o JOIN procurement.requisitions r ON r.id = o.requisition_id JOIN payables.suppliers p ON p.id = o.supplier_id
                WHERE (o.created_at AT TIME ZONE 'Africa/Accra')::date BETWEEN :from AND :to ORDER BY o.created_at LIMIT :max
                """).param("from", start).param("to", end).param("max", REPORT_MAX_ROWS).query().listOfRows();
        StringBuilder csv = new StringBuilder("Order,Ordered on,Requisition,Department,Category,Supplier,Status,Currency,Subtotal,VAT,Total,Total in GHS,Approved estimate in GHS,Deliver by,Created by\n");
        for (Map<String, Object> r : rows) {
            csv.append(cell(r.get("po_no"))).append(',').append(cell(r.get("ordered_on"))).append(',').append(cell(r.get("req_no"))).append(',')
                    .append(cell(PurchaseRules.DEPARTMENTS.get(String.valueOf(r.get("department"))))).append(',')
                    .append(cell(PurchaseRules.category(String.valueOf(r.get("category"))).label())).append(',').append(cell(r.get("supplier"))).append(',')
                    .append(cell(PurchaseRules.words(PurchaseRules.ORDER_WORDS, String.valueOf(r.get("status"))))).append(',').append(cell(r.get("currency"))).append(',')
                    .append(r.get("subtotal")).append(',').append(r.get("vat_amount")).append(',').append(r.get("total")).append(',').append(r.get("total_ghs")).append(',')
                    .append(r.get("estimate_ghs")).append(',').append(cell(r.get("deliver_by"))).append(',').append(cell(r.get("created_name"))).append('\n');
        }
        return csv.toString();
    }

    static String cell(Object value) {
        String v = value == null ? "" : String.valueOf(value).replace("\r", " ").replace("\n", " ");
        if (!v.isEmpty() && "=+-@\t".indexOf(v.charAt(0)) >= 0) {
            v = "'" + v;
        }
        return '"' + v.replace("\"", "\"\"") + '"';
    }

    private long count(String sql) {
        return jdbc.sql(sql).query(Long.class).single();
    }
}
