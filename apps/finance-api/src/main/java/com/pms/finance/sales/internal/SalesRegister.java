package com.pms.finance.sales.internal;

import com.pms.finance.documents.DocumentsApi;
import com.pms.finance.documents.TablePdf;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.Permission;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Every sale, one per tax invoice for cement: a truck invoiced as it leaves, or a Golden Cement truck invoiced when the
 * distributor confirms delivery. Figures here are invoiced figures, so they agree with Finance's revenue. The sales
 * manager and the executive see every sale; a sales officer sees only the sales of the distributors assigned to them.
 */
@Service
@Transactional(readOnly = true)
public class SalesRegister {

    /** What the list and the figures are narrowed to. Every field is optional except the dates. */
    public record Filter(LocalDate from, LocalDate to, String q, String product, String region, String officer, String payment,
                         String transport, String paid, UUID customerId, Integer hour, String sort) {
        Filter withDates(LocalDate f, LocalDate t) {
            return new Filter(f, t, q, product, region, officer, payment, transport, paid, customerId, hour, sort);
        }

        Filter withoutHour() {
            return new Filter(from, to, q, product, region, officer, payment, transport, paid, customerId, null, sort);
        }
    }

    static final int MAX_DAYS = 400;
    static final int EXPORT_LIMIT = 50_000;

    /** One row per invoice; %s is the condition that picks the invoices. */
    private static final String BASE = """
            WITH base AS (
              SELECT i.id, i.invoice_no, i.invoice_date, coalesce(i.issued_at, i.created_at) AS at,
                     i.customer_id, c.name AS customer_name, c.code AS customer_code, c.region,
                     coalesce(i.order_ref, cl.order_ref) AS order_no, o.id AS order_id, o.collection,
                     coalesce(o.payment_method, CASE c.account_type WHEN 'ACCOUNT' THEN 'CREDIT' WHEN 'PREPAID' THEN 'PREPAID' ELSE 'CASH' END) AS payment,
                     CASE WHEN coalesce(sl.company_truck, false) OR o.transport_source = 'COMPANY' THEN 'COMPANY' ELSE 'OWN' END AS transport,
                     cl.sku, coalesce(cl.product, 'Delivery') AS product, cl.uom, cl.quantity, cl.bags, coalesce(cl.tonnes, 0) AS tonnes,
                     coalesce(cl.products, 0) AS products,
                     coalesce(sl.vehicle_reg, cl.vehicle) AS vehicle, sl.driver_name AS driver, sl.id AS slip_id, sl.slip_no,
                     a.officer_id, a.officer_name,
                     i.subtotal AS net, i.tax_total AS tax, i.total, i.paid_total AS paid, i.credited_total AS credited,
                     greatest(i.total - i.paid_total - i.credited_total - i.written_off_total, 0) AS owed,
                     CASE WHEN i.total - i.paid_total - i.credited_total - i.written_off_total <= 0.005 THEN 'PAID'
                          WHEN i.paid_total > 0 OR i.credited_total > 0 THEN 'PART_PAID' ELSE 'OWED' END AS paid_state,
                     i.document_id, i.issued_name
              FROM billing.invoices i
              JOIN customers.customers c ON c.id = i.customer_id
              LEFT JOIN LATERAL (
                SELECT (array_agg(l.sku ORDER BY l.tonnes DESC NULLS LAST, l.line_no))[1] AS sku,
                       (array_agg(split_part(l.description, ' · ', 1) ORDER BY l.tonnes DESC NULLS LAST, l.line_no))[1] AS product,
                       (array_agg(l.uom ORDER BY l.tonnes DESC NULLS LAST, l.line_no))[1] AS uom,
                       sum(l.quantity) AS quantity, sum(l.quantity) FILTER (WHERE l.uom = 'BAG') AS bags, sum(l.tonnes) AS tonnes,
                       count(DISTINCT l.sku) AS products, max(b.vehicle) AS vehicle, max(l.order_ref) AS order_ref
                FROM billing.invoice_lines l LEFT JOIN billing.billable_items b ON b.id = l.billable_item_id
                WHERE l.invoice_id = i.id AND l.sku NOT LIKE 'SVC-%%'
              ) cl ON true
              LEFT JOIN sales.orders o ON o.order_no = coalesce(i.order_ref, cl.order_ref)
              LEFT JOIN LATERAL (
                SELECT s.id, s.slip_no, s.vehicle_reg, s.driver_name, s.company_truck FROM sales.loading_slips s
                WHERE s.invoice_id = i.id ORDER BY s.created_at LIMIT 1
              ) sl ON true
              LEFT JOIN sales.assignments a ON a.customer_id = i.customer_id
              WHERE i.kind = 'INVOICE' AND i.status IN ('ISSUED','PART_PAID','PAID','CREDITED','WRITTEN_OFF') AND %s
            )
            """;

    private static final String ROW = """
            s.id, s.invoice_no, s.invoice_date, s.at, s.customer_id, s.customer_name, s.customer_code, s.region, s.order_no, s.order_id,
            s.collection, s.payment, s.transport, s.sku, s.product, s.uom, s.quantity, s.bags, s.tonnes, s.products, s.vehicle, s.driver,
            s.slip_id, s.slip_no, s.officer_id, s.officer_name, s.net, s.tax, s.total, s.paid, s.credited, s.owed, s.paid_state,
            s.document_id IS NOT NULL AS has_pdf
            """;

    private final JdbcClient jdbc;
    private final SalesAccess access;
    private final FinanceClock clock;
    private final DocumentsApi documents;
    private final ObjectProvider<DocumentsApi.Reprinter> reprinters;

    public SalesRegister(JdbcClient jdbc, SalesAccess access, FinanceClock clock, DocumentsApi documents,
                         ObjectProvider<DocumentsApi.Reprinter> reprinters) {
        this.jdbc = jdbc;
        this.access = access;
        this.clock = clock;
        this.documents = documents;
        this.reprinters = reprinters;
    }

    /* ================================================================ the list */

    public Map<String, Object> list(Filter raw, int page, int size) {
        Filter f = normalise(raw);
        int s = Math.max(1, Math.min(size, 200));
        int p = Math.max(0, page);
        Where w = where(f, "s");
        String order = switch (f.sort() == null ? "" : f.sort()) {
            case "oldest" -> "s.at ASC, s.invoice_no ASC";
            case "value" -> "s.total DESC, s.at DESC";
            case "tonnes" -> "s.tonnes DESC, s.at DESC";
            default -> "s.at DESC, s.invoice_no DESC";
        };
        List<Map<String, Object>> rows = jdbc.sql(base(f) + "SELECT " + ROW + " FROM base s WHERE " + w.sql
                        + " ORDER BY " + order + " LIMIT :size OFFSET :off")
                .params(w.params).param("size", s).param("off", (long) p * s).query().listOfRows();
        Map<String, Object> totals = jdbc.sql(base(f) + """
                SELECT count(*) AS sales, coalesce(sum(s.tonnes), 0) AS tonnes, coalesce(sum(s.total), 0) AS value,
                       coalesce(sum(s.owed), 0) AS owed
                FROM base s WHERE\s""" + w.sql).params(w.params).query().singleRow();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", rows);
        out.put("total", ((Number) totals.get("sales")).longValue());
        out.put("page", p);
        out.put("size", s);
        out.put("totals", totals);
        return out;
    }

    /* ================================================================ the figures */

    public Map<String, Object> summary(Filter raw) {
        Filter f = normalise(raw);
        LocalDate today = clock.today();
        Map<String, Object> out = new LinkedHashMap<>();
        Period prev = previous(f.from(), f.to(), today);
        out.put("period", Map.of("from", f.from(), "to", f.to(), "previousFrom", prev.from, "previousTo", prev.to,
                "partial", prev.cutoff != null, "hourly", f.from().equals(f.to()), "today", today, "scope", allSales() ? "ALL" : "MINE"));
        out.put("kpis", kpis(f, null));
        out.put("previous", kpis(f.withDates(prev.from, prev.to), prev.cutoff));
        out.put("returns", returns(f));
        out.put("series", series(f.withoutHour()));
        if (f.from().equals(f.to())) {
            out.put("averageDay", averageDay(f.withoutHour()));
        }
        Where w = where(f, "s");
        out.put("byProduct", group(f, w, "s.sku", "max(s.product)"));
        out.put("byRegion", group(f, w, "coalesce(s.region, 'NONE')", "coalesce(max(s.region), 'No region')"));
        out.put("byOfficer", group(f, w, "coalesce(s.officer_id, 'NONE')", "coalesce(max(s.officer_name), 'No officer')"));
        out.put("byPayment", group(f, w, "s.payment", "s.payment"));
        out.put("byTransport", group(f, w, "s.transport", "s.transport"));
        out.put("byPaid", group(f, w, "s.paid_state", "s.paid_state"));
        out.put("month", month(today));
        out.put("latest", latest(today));
        out.put("choices", choices());
        return out;
    }

    private Map<String, Object> kpis(Filter f, OffsetDateTime cutoff) {
        Where w = where(f, "s");
        String extra = cutoff == null ? "" : " AND (s.invoice_date < :prevTo OR s.at < :cutoff)";
        var q = jdbc.sql(base(f) + """
                SELECT count(*) AS sales, count(DISTINCT s.customer_id) AS distributors,
                       coalesce(sum(s.tonnes), 0) AS tonnes,
                       coalesce(sum(s.tonnes) FILTER (WHERE s.uom = 'BAG'), 0) AS bag_tonnes,
                       coalesce(sum(s.tonnes) FILTER (WHERE s.uom IS DISTINCT FROM 'BAG'), 0) AS bulk_tonnes,
                       coalesce(sum(s.bags), 0) AS bags,
                       coalesce(sum(s.total), 0) AS value, coalesce(sum(s.net), 0) AS net, coalesce(sum(s.tax), 0) AS tax,
                       coalesce(sum(s.paid), 0) AS paid, coalesce(sum(s.owed), 0) AS owed,
                       count(*) FILTER (WHERE s.transport = 'COMPANY') AS company_trucks,
                       count(*) FILTER (WHERE s.paid_state = 'PAID') AS paid_sales,
                       CASE WHEN count(*) > 0 THEN round(sum(s.total) / count(*), 2) ELSE 0 END AS average_value
                FROM base s WHERE\s""" + w.sql + extra).params(w.params);
        if (cutoff != null) {
            q = q.param("prevTo", f.to()).param("cutoff", cutoff);
        }
        return q.query().singleRow();
    }

    /** Credit notes approved in the period, for the same distributors. */
    private Map<String, Object> returns(Filter f) {
        List<String> and = new ArrayList<>(List.of("cn.status = 'APPROVED'",
                "(cn.decided_at AT TIME ZONE :tz)::date BETWEEN :from AND :to"));
        Map<String, Object> p = new LinkedHashMap<>(Map.of("tz", clock.zone().getId(), "from", f.from(), "to", f.to()));
        if (!allSales()) {
            and.add("a.officer_id = :me");
            p.put("me", access.user().id());
        }
        if (f.customerId() != null) {
            and.add("cn.customer_id = :customer");
            p.put("customer", f.customerId());
        }
        if (f.region() != null) {
            and.add("NONE".equals(f.region()) ? "c.region IS NULL" : "c.region = :region");
            if (!"NONE".equals(f.region())) p.put("region", f.region());
        }
        if (f.officer() != null) {
            and.add("NONE".equals(f.officer()) ? "a.officer_id IS NULL" : "a.officer_id = :officer");
            if (!"NONE".equals(f.officer())) p.put("officer", f.officer());
        }
        return jdbc.sql("""
                SELECT count(*) AS notes, coalesce(sum(cn.total), 0) AS value
                FROM receivables.credit_notes cn
                JOIN customers.customers c ON c.id = cn.customer_id
                LEFT JOIN sales.assignments a ON a.customer_id = cn.customer_id
                WHERE\s""" + String.join(" AND ", and)).params(p).query().singleRow();
    }

    /** Hour by hour for one day; day by day up to three months; week by week beyond that. */
    private List<Map<String, Object>> series(Filter f) {
        Where w = where(f, "s");
        if (f.from().equals(f.to())) {
            return jdbc.sql(base(f) + """
                    , agg AS (SELECT extract(hour FROM s.at AT TIME ZONE :tz)::int AS h, count(*) AS sales,
                                     coalesce(sum(s.tonnes), 0) AS tonnes, coalesce(sum(s.total), 0) AS value
                              FROM base s WHERE\s""" + w.sql + """
                               GROUP BY 1)
                    SELECT g AS bucket, coalesce(a.sales, 0) AS sales, coalesce(a.tonnes, 0) AS tonnes, coalesce(a.value, 0) AS value
                    FROM generate_series(0, 23) g LEFT JOIN agg a ON a.h = g ORDER BY g
                    """).params(w.params).param("tz", clock.zone().getId()).query().listOfRows();
        }
        long days = ChronoUnit.DAYS.between(f.from(), f.to()) + 1;
        String unit = days <= 92 ? "day" : "week";
        return jdbc.sql(base(f) + """
                , agg AS (SELECT date_trunc(:unit, s.invoice_date)::date AS d, count(*) AS sales,
                                 coalesce(sum(s.tonnes), 0) AS tonnes, coalesce(sum(s.total), 0) AS value
                          FROM base s WHERE\s""" + w.sql + """
                           GROUP BY 1)
                SELECT g::date AS bucket, coalesce(a.sales, 0) AS sales, coalesce(a.tonnes, 0) AS tonnes, coalesce(a.value, 0) AS value
                FROM generate_series(date_trunc(:unit, CAST(:from AS timestamp)), CAST(:to AS timestamp), CAST(:step AS interval)) g
                LEFT JOIN agg a ON a.d = g::date ORDER BY g
                """).params(w.params).param("unit", unit).param("step", "1 " + unit).query().listOfRows();
    }

    /** An average day over the 28 days before: sales per hour, divided by 28. */
    private List<Map<String, Object>> averageDay(Filter f) {
        Filter span = f.withDates(f.from().minusDays(28), f.from().minusDays(1));
        Where w = where(span, "s");
        return jdbc.sql(base(span) + """
                , agg AS (SELECT extract(hour FROM s.at AT TIME ZONE :tz)::int AS h, count(*) AS sales,
                                 coalesce(sum(s.tonnes), 0) AS tonnes, coalesce(sum(s.total), 0) AS value
                          FROM base s WHERE\s""" + w.sql + """
                           GROUP BY 1)
                SELECT g AS bucket, round(coalesce(a.sales, 0) / 28.0, 2) AS sales, round(coalesce(a.tonnes, 0) / 28.0, 2) AS tonnes,
                       round(coalesce(a.value, 0) / 28.0, 2) AS value
                FROM generate_series(0, 23) g LEFT JOIN agg a ON a.h = g ORDER BY g
                """).params(w.params).param("tz", clock.zone().getId()).query().listOfRows();
    }

    private List<Map<String, Object>> group(Filter f, Where w, String key, String label) {
        return jdbc.sql(base(f) + "SELECT " + key + " AS key, " + label + """
                 AS label, count(*) AS sales, coalesce(sum(s.tonnes), 0) AS tonnes, coalesce(sum(s.total), 0) AS value
                FROM base s WHERE\s""" + w.sql + " GROUP BY " + key + " ORDER BY value DESC, sales DESC LIMIT 12")
                .params(w.params).query().listOfRows();
    }

    /** Month so far, invoiced, against the month's target: everyone's, or the officer's own. */
    private Map<String, Object> month(LocalDate today) {
        LocalDate m = today.withDayOfMonth(1);
        Filter f = new Filter(m, today, null, null, null, null, null, null, null, null, null, null);
        Where w = where(f, "s");
        Map<String, Object> out = new LinkedHashMap<>(jdbc.sql(base(f) + """
                SELECT coalesce(sum(s.tonnes), 0) AS tonnes, coalesce(sum(s.total), 0) AS value FROM base s WHERE\s""" + w.sql)
                .params(w.params).query().singleRow());
        out.put("target", allSales()
                ? jdbc.sql("SELECT coalesce(sum(tonnes), 0) FROM sales.targets WHERE month = :m").param("m", m).query(BigDecimal.class).single()
                : jdbc.sql("SELECT coalesce(sum(tonnes), 0) FROM sales.targets WHERE month = :m AND officer_id = :me")
                        .param("m", m).param("me", access.user().id()).query(BigDecimal.class).single());
        out.put("month", m);
        return out;
    }

    /** The newest sales, whatever the period, for the live feed. */
    private List<Map<String, Object>> latest(LocalDate today) {
        Filter f = new Filter(today.minusDays(30), today, null, null, null, null, null, null, null, null, null, null);
        Where w = where(f, "s");
        return jdbc.sql(base(f) + "SELECT " + ROW + " FROM base s WHERE " + w.sql + " ORDER BY s.at DESC, s.invoice_no DESC LIMIT 8")
                .params(w.params).query().listOfRows();
    }

    /** What the filters can be set to. */
    private Map<String, Object> choices() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("products", jdbc.sql("""
                SELECT p.sku, p.name FROM pricing.products p WHERE p.active AND p.sku NOT LIKE 'SVC-%' ORDER BY p.name
                """).query().listOfRows());
        out.put("regions", jdbc.sql("SELECT DISTINCT region FROM customers.customers WHERE region IS NOT NULL ORDER BY region")
                .query(String.class).list());
        out.put("officers", allSales()
                ? jdbc.sql("SELECT officer_id AS id, max(officer_name) AS name FROM sales.assignments GROUP BY officer_id ORDER BY 2")
                        .query().listOfRows()
                : List.of());
        return out;
    }

    /* ================================================================ one sale */

    public Map<String, Object> sale(UUID id) {
        Where w = where(new Filter(null, null, null, null, null, null, null, null, null, null, null, null), "s");
        Map<String, Object> row = jdbc.sql(BASE.formatted("i.id = :id") + "SELECT " + ROW + ", s.issued_name FROM base s WHERE " + w.sql)
                .params(w.params).param("id", id).query().listOfRows().stream().findFirst()
                .orElseThrow(() -> NotFoundException.of("Sale", id));
        Map<String, Object> out = new LinkedHashMap<>(row);
        out.put("lines", jdbc.sql("""
                SELECT line_no, sku, description, quantity, uom, tonnes, unit_price, net_amount, tax_amount, line_total
                FROM billing.invoice_lines WHERE invoice_id = :id ORDER BY line_no
                """).param("id", id).query().listOfRows());
        Map<String, Object> journey = new LinkedHashMap<>();
        if (row.get("order_id") != null) {
            journey.put("order", jdbc.sql("""
                    SELECT order_no, channel, created_name, created_at, submitted_at, decided_at, decided_name, collection, transport_source
                    FROM sales.orders WHERE id = :o
                    """).param("o", row.get("order_id")).query().singleRow());
        }
        if (row.get("slip_id") != null) {
            journey.put("truck", jdbc.sql("""
                    SELECT slip_no, vehicle_reg, driver_name, driver_phone, company_truck, entered_at, weighed_in_at, loaded_at,
                           coalesce(left_at, dispatched_at) AS left_at, driver_delivered_at, delivery_confirmed_at, delivery_auto_confirmed,
                           tare_kg, gross_kg, net_kg, bags_loaded, weighbridge_ticket, loaded_by_name
                    FROM sales.loading_slips WHERE id = :s
                    """).param("s", row.get("slip_id")).query().singleRow());
        }
        journey.put("paidAt", "PAID".equals(row.get("paid_state"))
                ? jdbc.sql("SELECT max(created_at) FROM receivables.allocations WHERE invoice_id = :id AND reversed_at IS NULL")
                        .param("id", id).query(OffsetDateTime.class).optional().orElse(null)
                : null);
        journey.put("payments", jdbc.sql("""
                SELECT count(*) AS count, coalesce(sum(amount), 0) AS amount FROM receivables.allocations
                WHERE invoice_id = :id AND reversed_at IS NULL
                """).param("id", id).query().singleRow());
        out.put("journey", journey);
        return out;
    }

    /** The invoice PDF; printed now if it never was (invoices made before printing existed). */
    @Transactional
    public Optional<byte[]> invoicePdf(UUID id) {
        sale(id); // the same scope as the list
        Optional<DocumentsApi.StoredDocument> doc = documents.latest("INVOICE", id);
        if (doc.isEmpty()) {
            reprinters.orderedStream().filter(r -> r.reprints("INVOICE")).findFirst().ifPresent(r -> r.reprint("INVOICE", id));
            doc = documents.latest("INVOICE", id);
        }
        return doc.map(d -> documents.content(d.id()));
    }

    public String invoiceNo(UUID id) {
        return jdbc.sql("SELECT invoice_no FROM billing.invoices WHERE id = :id").param("id", id).query(String.class).single();
    }

    /* ================================================================ export */

    private static final String[] HEAD = {"Date", "Time", "Invoice", "Order", "Distributor", "Code", "Region", "Sales officer",
            "Product", "Bags", "Tonnes", "Truck", "Driver", "Payment", "Transport", "Net (GHS)", "VAT and levies (GHS)",
            "Total (GHS)", "Paid (GHS)", "Owed (GHS)", "Status"};

    public byte[] export(Filter raw, boolean csv) {
        Filter f = normalise(raw);
        Where w = where(f, "s");
        List<Map<String, Object>> rows = jdbc.sql(base(f) + "SELECT " + ROW + " FROM base s WHERE " + w.sql
                + " ORDER BY s.at DESC, s.invoice_no DESC LIMIT " + EXPORT_LIMIT).params(w.params).query().listOfRows();
        List<Object[]> data = rows.stream().map(this::cells).toList();
        return csv ? csv(data) : xlsx(data);
    }

    /** The filtered sales as a Golden Cement PDF: the first {@link TablePdf#MAX_ROWS}, with totals for them all. */
    public byte[] exportPdf(Filter raw) {
        Filter f = normalise(raw);
        Where w = where(f, "s");
        boolean all = allSales();
        List<Map<String, Object>> rows = jdbc.sql(base(f) + "SELECT " + ROW + " FROM base s WHERE " + w.sql
                + " ORDER BY s.at DESC, s.invoice_no DESC LIMIT " + TablePdf.MAX_ROWS).params(w.params).query().listOfRows();
        Map<String, Object> t = jdbc.sql(base(f) + """
                SELECT count(*) AS sales, coalesce(sum(s.bags), 0) AS bags, coalesce(sum(s.tonnes), 0) AS tonnes,
                       coalesce(sum(s.total), 0) AS value, coalesce(sum(s.owed), 0) AS owed
                FROM base s WHERE\s""" + w.sql).params(w.params).query().singleRow();
        java.text.DecimalFormat money = new java.text.DecimalFormat("#,##0.00");
        java.text.DecimalFormat whole = new java.text.DecimalFormat("#,##0");
        java.text.DecimalFormat tonnes = new java.text.DecimalFormat("#,##0.0");
        java.time.format.DateTimeFormatter when = java.time.format.DateTimeFormatter.ofPattern("d MMM HH:mm");
        List<TablePdf.Col> cols = new ArrayList<>(List.of(new TablePdf.Col("Sold", false, true), new TablePdf.Col("Invoice", false, true),
                new TablePdf.Col("Distributor", false, false)));
        if (all) cols.add(new TablePdf.Col("Officer", false, false));
        cols.addAll(List.of(new TablePdf.Col("Cement", false, true), new TablePdf.Col("Bags", true), new TablePdf.Col("Tonnes", true),
                new TablePdf.Col("Truck", false, true), new TablePdf.Col("Payment", false, false), new TablePdf.Col("Value (GHS)", true),
                new TablePdf.Col("Owed (GHS)", true), new TablePdf.Col("Status", false, true)));
        List<TablePdf.Line> lines = new ArrayList<>();
        for (Map<String, Object> r : rows) {
            Object at = r.get("at");
            java.time.Instant instant = at instanceof java.sql.Timestamp ts ? ts.toInstant() : at instanceof OffsetDateTime o ? o.toInstant() : null;
            List<String> c = new ArrayList<>(List.of(instant == null ? "" : when.format(instant.atZone(clock.zone())), str(r.get("invoice_no")),
                    str(r.get("customer_name"))));
            if (all) c.add(r.get("officer_name") == null ? "" : str(r.get("officer_name")));
            c.addAll(List.of(shortProduct(str(r.get("product"))) + (r.get("products") instanceof Number n && n.intValue() > 1 ? " +" + (n.intValue() - 1) : ""),
                    r.get("bags") == null ? "" : whole.format(r.get("bags")), tonnes.format(r.get("tonnes")),
                    (r.get("vehicle") == null ? "" : str(r.get("vehicle"))) + ("COMPANY".equals(r.get("transport")) ? " · GC" : ""),
                    "CREDIT".equals(r.get("payment")) ? "On account" : PAYMENT.getOrDefault(str(r.get("payment")), str(r.get("payment"))), money.format(r.get("total")),
                    money.format(r.get("owed")), PAID.getOrDefault(str(r.get("paid_state")), str(r.get("paid_state")))));
            lines.add(TablePdf.Line.of(c));
        }
        List<String> totals = new ArrayList<>();
        for (TablePdf.Col c : cols) {
            totals.add(switch (c.label()) {
                case "Bags" -> whole.format(t.get("bags"));
                case "Tonnes" -> tonnes.format(t.get("tonnes"));
                case "Value (GHS)" -> money.format(t.get("value"));
                case "Owed (GHS)" -> money.format(t.get("owed"));
                default -> "";
            });
        }
        java.time.format.DateTimeFormatter day = java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy");
        String scope = f.from().equals(f.to()) ? day.format(f.from()) : day.format(f.from()) + " – " + day.format(f.to());
        List<String> facts = new ArrayList<>(filterFacts(f, all));
        facts.add("Printed " + java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm").format(clock.now().atZoneSameInstant(clock.zone()))
                + (access.user() != null && access.user().displayName() != null ? " by " + access.user().displayName() : ""));
        int count = ((Number) t.get("sales")).intValue();
        return documents.preview("report", TablePdf.model("Sales register", scope, facts, cols, lines, totals, count), null);
    }

    private List<String> filterFacts(Filter f, boolean all) {
        List<String> out = new ArrayList<>();
        out.add(all ? "Every sale: invoiced as a truck leaves, or on delivery confirmation" : "Your distributors' sales");
        if (f.product() != null) out.add(jdbc.sql("SELECT coalesce(max(name), :sku) FROM pricing.products WHERE sku = :sku")
                .param("sku", f.product()).query(String.class).single());
        if (f.region() != null) out.add("NONE".equals(f.region()) ? "No region" : f.region());
        if (f.officer() != null) out.add("NONE".equals(f.officer()) ? "No officer" : jdbc.sql(
                "SELECT coalesce(max(officer_name), 'One officer') FROM sales.assignments WHERE officer_id = :o").param("o", f.officer()).query(String.class).single());
        if (f.payment() != null) out.add(PAYMENT.getOrDefault(f.payment(), f.payment()));
        if (f.transport() != null) out.add("COMPANY".equals(f.transport()) ? "Golden Cement trucks" : "Own trucks");
        if (f.paid() != null) out.add(PAID.getOrDefault(f.paid(), f.paid()));
        if (f.hour() != null) out.add("%02d:00–%02d:00".formatted(f.hour(), (f.hour() + 1) % 24));
        if (f.q() != null && !f.q().isBlank()) out.add("Search: " + f.q());
        return out;
    }

    private static String str(Object v) {
        return v == null ? "" : String.valueOf(v);
    }

    /** "Cement CEM II/B-L 32.5R, 50 kg bag" reads as "CEM II/B-L 32.5R". */
    static String shortProduct(String name) {
        String s = name.startsWith("Cement ") ? name.substring(7) : name;
        int comma = s.indexOf(", ");
        return comma > 0 ? s.substring(0, comma) : s;
    }

    private Object[] cells(Map<String, Object> r) {
        Object at = r.get("at");
        java.time.Instant instant = at instanceof java.sql.Timestamp ts ? ts.toInstant()
                : at instanceof OffsetDateTime o ? o.toInstant() : null;
        Object day = r.get("invoice_date") instanceof java.sql.Date d ? d.toLocalDate() : r.get("invoice_date");
        return new Object[]{day, instant == null ? "" : instant.atZone(clock.zone()).toLocalTime().truncatedTo(ChronoUnit.MINUTES),
                r.get("invoice_no"), r.get("order_no"), r.get("customer_name"), r.get("customer_code"), r.get("region"),
                r.get("officer_name"), r.get("product"), r.get("bags"), r.get("tonnes"), r.get("vehicle"), r.get("driver"),
                PAYMENT.getOrDefault(String.valueOf(r.get("payment")), String.valueOf(r.get("payment"))),
                "COMPANY".equals(r.get("transport")) ? "Golden Cement truck" : "Own truck",
                r.get("net"), r.get("tax"), r.get("total"), r.get("paid"), r.get("owed"),
                PAID.getOrDefault(String.valueOf(r.get("paid_state")), String.valueOf(r.get("paid_state")))};
    }

    static final Map<String, String> PAYMENT = Map.of("CREDIT", "On account (credit)", "WALLET", "Wallet", "BANK_TRANSFER", "Bank transfer",
            "MOMO", "Mobile money", "CASH", "Cash", "PREPAID", "Paid in advance");
    static final Map<String, String> PAID = Map.of("PAID", "Paid", "PART_PAID", "Part paid", "OWED", "Owed");

    private static byte[] csv(List<Object[]> data) {
        StringBuilder b = new StringBuilder(String.join(",", HEAD)).append("\r\n");
        for (Object[] r : data) {
            for (int i = 0; i < r.length; i++) {
                if (i > 0) b.append(',');
                String v = r[i] == null ? "" : String.valueOf(r[i]);
                if (!v.isEmpty() && "=+-@".indexOf(v.charAt(0)) >= 0 && !(r[i] instanceof Number)) v = "'" + v;
                b.append(v.contains(",") || v.contains("\"") || v.contains("\n") ? '"' + v.replace("\"", "\"\"") + '"' : v);
            }
            b.append("\r\n");
        }
        return ("\uFEFF" + b).getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] xlsx(List<Object[]> data) {
        try (SXSSFWorkbook wb = new SXSSFWorkbook(200); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = wb.createSheet("Sales");
            CellStyle head = wb.createCellStyle();
            Font bold = wb.createFont();
            bold.setBold(true);
            head.setFont(bold);
            CellStyle money = wb.createCellStyle();
            money.setDataFormat(wb.createDataFormat().getFormat("#,##0.00"));
            CellStyle date = wb.createCellStyle();
            date.setDataFormat(wb.createDataFormat().getFormat("yyyy-mm-dd"));
            Row h = sheet.createRow(0);
            for (int i = 0; i < HEAD.length; i++) {
                var c = h.createCell(i);
                c.setCellValue(HEAD[i]);
                c.setCellStyle(head);
            }
            int n = 1;
            for (Object[] r : data) {
                Row row = sheet.createRow(n++);
                for (int i = 0; i < r.length; i++) {
                    var c = row.createCell(i);
                    Object v = r[i];
                    if (v instanceof Number num) {
                        c.setCellValue(num.doubleValue());
                        if (i >= 15) c.setCellStyle(money);
                    } else if (v instanceof LocalDate d) {
                        c.setCellValue(d);
                        c.setCellStyle(date);
                    } else if (v instanceof LocalTime t) {
                        c.setCellValue(t.toString());
                    } else {
                        c.setCellValue(v == null ? "" : String.valueOf(v));
                    }
                }
            }
            sheet.createFreezePane(0, 1);
            wb.write(out);
            wb.dispose();
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /* ================================================================ helpers */

    boolean allSales() {
        CurrentUser u = access.user();
        return u.has(Permission.SALES_APPROVE) || u.has(Permission.EXECUTIVE_VIEW);
    }

    private Filter normalise(Filter f) {
        LocalDate today = clock.today();
        LocalDate to = f.to() == null ? today : f.to();
        LocalDate from = f.from() == null ? to : f.from();
        if (from.isAfter(to)) {
            LocalDate t = from;
            from = to;
            to = t;
        }
        if (ChronoUnit.DAYS.between(from, to) >= MAX_DAYS) {
            from = to.minusDays(MAX_DAYS - 1);
        }
        Integer hour = f.hour() != null && f.hour() >= 0 && f.hour() <= 23 ? f.hour() : null;
        return new Filter(from, to, blank(f.q()), blank(f.product()), blank(f.region()), blank(f.officer()), blank(f.payment()),
                blank(f.transport()), blank(f.paid()), f.customerId(), hour, blank(f.sort()));
    }

    private static String blank(String v) {
        return v == null || v.isBlank() || "ALL".equals(v) ? null : v.trim();
    }

    private String base(Filter f) {
        return BASE.formatted("i.invoice_date BETWEEN CAST(:from AS date) AND CAST(:to AS date)");
    }

    record Where(String sql, Map<String, Object> params) {}

    private Where where(Filter f, String a) {
        List<String> and = new ArrayList<>();
        Map<String, Object> p = new LinkedHashMap<>();
        and.add("true");
        if (f.from() != null) {
            p.put("from", f.from());
            p.put("to", f.to());
        }
        if (!allSales()) {
            and.add(a + ".officer_id = :me");
            p.put("me", access.user().id());
        }
        if (f.q() != null) {
            and.add("(" + a + ".invoice_no ILIKE :q OR " + a + ".order_no ILIKE :q OR " + a + ".customer_name ILIKE :q OR "
                    + a + ".customer_code ILIKE :q OR " + a + ".vehicle ILIKE :q OR " + a + ".driver ILIKE :q OR "
                    + "replace(" + a + ".vehicle, ' ', '') ILIKE :qs)");
            p.put("q", "%" + f.q() + "%");
            p.put("qs", "%" + f.q().replace(" ", "") + "%");
        }
        if (f.product() != null) {
            and.add(a + ".sku = :product");
            p.put("product", f.product());
        }
        if (f.region() != null) {
            if ("NONE".equals(f.region())) and.add(a + ".region IS NULL");
            else {
                and.add(a + ".region = :region");
                p.put("region", f.region());
            }
        }
        if (f.officer() != null) {
            if ("NONE".equals(f.officer())) and.add(a + ".officer_id IS NULL");
            else {
                and.add(a + ".officer_id = :officer");
                p.put("officer", f.officer());
            }
        }
        if (f.payment() != null) {
            and.add(a + ".payment = :payment");
            p.put("payment", f.payment());
        }
        if (f.transport() != null) {
            and.add(a + ".transport = :transport");
            p.put("transport", f.transport());
        }
        if (f.paid() != null) {
            and.add(a + ".paid_state = :paid");
            p.put("paid", f.paid());
        }
        if (f.customerId() != null) {
            and.add(a + ".customer_id = :customer");
            p.put("customer", f.customerId());
        }
        if (f.hour() != null) {
            and.add("extract(hour FROM " + a + ".at AT TIME ZONE :tzh)::int = :hour");
            p.put("tzh", clock.zone().getId());
            p.put("hour", f.hour());
        }
        return new Where(String.join(" AND ", and), p);
    }

    /** The stretch to compare with: the same days last month for a month so far, else the same number of days before. */
    record Period(LocalDate from, LocalDate to, OffsetDateTime cutoff) {}

    Period previous(LocalDate from, LocalDate to, LocalDate today) {
        LocalDate pf;
        LocalDate pt;
        if (from.getDayOfMonth() == 1 && from.getMonth() == to.getMonth() && from.getYear() == to.getYear() && !from.equals(to)) {
            pf = from.minusMonths(1);
            pt = to.minusMonths(1);
        } else {
            long n = ChronoUnit.DAYS.between(from, to) + 1;
            pf = from.minusDays(n);
            pt = to.minusDays(n);
        }
        OffsetDateTime cutoff = null;
        if (to.equals(today)) {
            LocalTime now = clock.now().atZoneSameInstant(clock.zone()).toLocalTime();
            cutoff = pt.atTime(now).atZone(clock.zone()).toOffsetDateTime();
        }
        return new Period(pf, pt, cutoff);
    }
}
