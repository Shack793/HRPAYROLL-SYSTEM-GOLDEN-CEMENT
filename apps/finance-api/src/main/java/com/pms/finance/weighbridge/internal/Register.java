package com.pms.finance.weighbridge.internal;

import com.pms.finance.documents.DocumentsApi;
import com.pms.finance.documents.TablePdf;
import com.pms.finance.platform.FinanceClock;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The weighbridge register for a day: every ticket, what left and came in, how long trucks stayed, and
 * each dispatched truck checked against what was billed for it.
 */
@Service
@Transactional(readOnly = true)
public class Register {

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm");

    private final JdbcClient jdbc;
    private final FinanceClock clock;
    private final DocumentsApi documents;

    Register(JdbcClient jdbc, FinanceClock clock, DocumentsApi documents) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.documents = documents;
    }

    LocalDate today() {
        return clock.today();
    }

    public Map<String, Object> day(LocalDate day) {
        LocalDate d = day != null ? day : clock.today();
        OffsetDateTime from = d.atStartOfDay(clock.zone()).toOffsetDateTime();
        OffsetDateTime to = d.plusDays(1).atStartOfDay(clock.zone()).toOffsetDateTime();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("date", d);
        out.put("tickets", tickets(from, to));
        out.put("dispatched", jdbc.sql("""
                SELECT coalesce(product, 'Cement') AS name, count(*) AS trucks, sum(net_kg) AS kg FROM weighbridge.tickets
                WHERE operation = 'DISPATCH' AND outcome = 'DISPATCHED' AND voided_at IS NULL AND weighed_at >= :from AND weighed_at < :to
                GROUP BY 1 ORDER BY 1
                """).param("from", from).param("to", to).query().listOfRows());
        out.put("received", jdbc.sql("""
                SELECT coalesce(i.name, t.material, 'Material') AS name, count(*) AS trucks, sum(t.received_kg) AS kg
                FROM weighbridge.tickets t LEFT JOIN inventory.items i ON i.id = t.item_id
                WHERE t.operation = 'RECEIPT' AND t.outcome = 'RECEIVED' AND t.voided_at IS NULL AND t.weighed_at >= :from AND t.weighed_at < :to
                GROUP BY 1 ORDER BY 1
                """).param("from", from).param("to", to).query().listOfRows());
        out.put("bySource", jdbc.sql("""
                SELECT source, count(*) AS tickets FROM weighbridge.tickets
                WHERE voided_at IS NULL AND weighed_at >= :from AND weighed_at < :to GROUP BY source ORDER BY source
                """).param("from", from).param("to", to).query().listOfRows());
        out.put("onSite", jdbc.sql("""
                SELECT count(*) FROM weighbridge.tickets WHERE voided_at IS NULL AND (gross_kg IS NULL) <> (tare_kg IS NULL) AND refused_at IS NULL
                  AND weighed_at > now() - interval '2 days'
                """).query(Long.class).single());
        out.put("turnaround", jdbc.sql("""
                SELECT purpose, count(*) AS trucks, round(avg(extract(epoch FROM exited_at - entered_at) / 60)) AS avg_minutes,
                       round(max(extract(epoch FROM exited_at - entered_at) / 60)) AS max_minutes
                FROM weighbridge.gate_passes WHERE status = 'LEFT' AND exited_at >= :from AND exited_at < :to GROUP BY purpose ORDER BY purpose
                """).param("from", from).param("to", to).query().listOfRows());
        out.put("reconciliation", reconciliation(from, to));
        // The last earlier day with a weighing, so a quiet day can step straight back to it.
        List<LocalDate> last = jdbc.sql("SELECT max(CAST(weighed_at AT TIME ZONE :zone AS date)) FROM weighbridge.tickets WHERE weighed_at < :from")
                .param("zone", clock.zone().getId()).param("from", from).query((rs, n) -> rs.getObject(1, LocalDate.class)).list();
        out.put("lastDay", last.isEmpty() ? null : last.get(0));
        return out;
    }

    /** Raw-material suppliers a receipt can name. */
    public List<Map<String, Object>> suppliers() {
        return jdbc.sql("""
                SELECT id, code, name, category FROM payables.suppliers WHERE status = 'ACTIVE' AND category IN ('RAW_MATERIAL', 'LOGISTICS', 'OTHER')
                ORDER BY (category = 'RAW_MATERIAL') DESC, name
                """).query().listOfRows();
    }

    private List<Map<String, Object>> tickets(OffsetDateTime from, OffsetDateTime to) {
        return jdbc.sql("""
                SELECT t.id, t.ticket_no, t.source, t.operation, t.outcome, t.status, t.vehicle_reg,
                       coalesce(t.customer_name, t.supplier_name) AS party, coalesce(t.product, i.name, t.material) AS item_name,
                       t.slip_no, t.order_no, t.waybill_no, t.weighed_at, t.gross_kg, t.tare_kg, t.net_kg, t.received_kg, t.dispatched_at,
                       coalesce(t.invoice_no, l.invoice_no) AS invoice_no, t.outcome_note, t.operator_name, t.reason, t.review_status, t.voided_at
                FROM weighbridge.tickets t
                LEFT JOIN inventory.items i ON i.id = t.item_id
                LEFT JOIN sales.loading_slips l ON l.id = t.slip_id
                WHERE t.weighed_at >= :from AND t.weighed_at < :to
                ORDER BY t.weighed_at
                """).param("from", from).param("to", to).query().listOfRows();
    }

    /** Each truck that left with cement, against its billing line: billed, the same quantity, invoiced. */
    private List<Map<String, Object>> reconciliation(OffsetDateTime from, OffsetDateTime to) {
        List<Map<String, Object>> rows = jdbc.sql("""
                SELECT t.ticket_no, t.source, t.slip_no, t.order_no, t.customer_name, t.vehicle_reg, t.net_kg, l.uom, l.bags_loaded,
                       b.quantity AS billed_quantity, b.status AS billing_status, inv.invoice_no
                FROM weighbridge.tickets t
                JOIN sales.loading_slips l ON l.id = t.slip_id
                LEFT JOIN billing.billable_items b ON b.source_module = 'sales' AND b.source_ref = t.slip_no AND b.sku = l.sku
                LEFT JOIN billing.invoices inv ON inv.id = b.invoice_id
                WHERE t.operation = 'DISPATCH' AND t.outcome = 'DISPATCHED' AND t.voided_at IS NULL AND t.weighed_at >= :from AND t.weighed_at < :to
                ORDER BY t.weighed_at
                """).param("from", from).param("to", to).query().listOfRows();
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> r : rows) {
            Map<String, Object> m = new LinkedHashMap<>(r);
            BigDecimal billed = (BigDecimal) r.get("billed_quantity");
            BigDecimal loaded = "TONNE".equals(r.get("uom"))
                    ? ((BigDecimal) r.get("net_kg")).divide(new BigDecimal("1000"), 3, RoundingMode.HALF_UP)
                    : (BigDecimal) r.get("bags_loaded");
            m.put("loaded_quantity", loaded);
            String check;
            if (billed == null) {
                check = "NOT_BILLED";
            } else if (loaded != null && billed.compareTo(loaded) != 0) {
                check = "QUANTITY_DIFFERS";
            } else if (!"INVOICED".equals(r.get("billing_status"))) {
                check = "AWAITING_INVOICE";
            } else {
                check = "OK";
            }
            m.put("check", check);
            out.add(m);
        }
        return out;
    }

    /** The day's tickets as a CSV file for the plant records or a spreadsheet. */
    public String csv(LocalDate day) {
        LocalDate d = day != null ? day : clock.today();
        List<Map<String, Object>> rows = tickets(d.atStartOfDay(clock.zone()).toOffsetDateTime(), d.plusDays(1).atStartOfDay(clock.zone()).toOffsetDateTime());
        StringBuilder b = new StringBuilder("Ticket,Source,Operation,Weighed,Truck,Customer or supplier,Product or material,Loading slip,Order,Waybill,"
                + "Gross (kg),Tare (kg),Net (kg),Outcome,Invoice,Logged by,Manual reason,Review,Voided\n");
        for (Map<String, Object> r : rows) {
            b.append(String.join(",", cell(r.get("ticket_no")), cell(r.get("source")), cell(r.get("operation")), cell(time(r.get("weighed_at"))),
                    cell(r.get("vehicle_reg")), cell(r.get("party")), cell(r.get("item_name")), cell(r.get("slip_no")), cell(r.get("order_no")),
                    cell(r.get("waybill_no")), cell(r.get("gross_kg")), cell(r.get("tare_kg")), cell(r.get("net_kg")), cell(r.get("outcome")),
                    cell(r.get("invoice_no")), cell(r.get("operator_name")), cell(r.get("reason")), cell(r.get("review_status")),
                    cell(r.get("voided_at") == null ? null : "Voided"))).append('\n');
        }
        return b.toString();
    }

    /** The day's weighings as a Golden Cement PDF, with the net weight added up. */
    public byte[] pdf(LocalDate day) {
        LocalDate d = day != null ? day : clock.today();
        List<Map<String, Object>> rows = tickets(d.atStartOfDay(clock.zone()).toOffsetDateTime(), d.plusDays(1).atStartOfDay(clock.zone()).toOffsetDateTime());
        java.text.DecimalFormat kg = new java.text.DecimalFormat("#,##0");
        List<TablePdf.Col> cols = List.of(new TablePdf.Col("Ticket", false), new TablePdf.Col("Weighed", false), new TablePdf.Col("Operation", false),
                new TablePdf.Col("Truck", false), new TablePdf.Col("Customer or supplier", false), new TablePdf.Col("Product or material", false),
                new TablePdf.Col("Gross (kg)", true), new TablePdf.Col("Tare (kg)", true), new TablePdf.Col("Net (kg)", true),
                new TablePdf.Col("Outcome", false), new TablePdf.Col("Logged by", false));
        List<TablePdf.Line> lines = new java.util.ArrayList<>();
        BigDecimal net = BigDecimal.ZERO;
        int counted = 0;
        for (Map<String, Object> r : rows) {
            boolean voided = r.get("voided_at") != null;
            if (!voided && r.get("net_kg") instanceof BigDecimal n) {
                net = net.add(n);
                counted++;
            }
            lines.add(TablePdf.Line.of(java.util.Arrays.asList(text(r.get("ticket_no")), text(time(r.get("weighed_at"))),
                    text(r.get("operation")) + ("MANUAL".equals(r.get("source")) ? " (typed)" : ""), text(r.get("vehicle_reg")), text(r.get("party")),
                    text(r.get("item_name")), weight(kg, r.get("gross_kg")), weight(kg, r.get("tare_kg")), weight(kg, r.get("net_kg")),
                    voided ? "Voided" : text(r.get("outcome")), text(r.get("operator_name")))));
        }
        List<String> totals = java.util.Arrays.asList(counted + " weighed", "", "", "", "", "", "", "", kg.format(net), "", "");
        String printed = "Printed " + clock.now().atZoneSameInstant(clock.zone()).format(java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm"));
        return documents.preview("report", TablePdf.model("Weighbridge register",
                d.format(java.time.format.DateTimeFormatter.ofPattern("EEEE d MMMM yyyy")), List.of("Voided weighings are listed but not added up", printed),
                cols, lines, totals, rows.size()), null);
    }

    private static String text(Object v) {
        return v == null ? "" : v.toString();
    }

    private static String weight(java.text.DecimalFormat f, Object v) {
        return v instanceof BigDecimal n ? f.format(n) : v == null ? "" : v.toString();
    }

    private String time(Object v) {
        if (v instanceof java.sql.Timestamp t) {
            return t.toInstant().atZone(clock.zone()).format(TIME);
        }
        if (v instanceof OffsetDateTime t) {
            return t.atZoneSameInstant(clock.zone()).format(TIME);
        }
        return v == null ? null : v.toString();
    }

    /** A CSV cell: quoted when needed, and never read as a formula by a spreadsheet. */
    private static String cell(Object v) {
        if (v == null) {
            return "";
        }
        String s = v instanceof BigDecimal n ? n.stripTrailingZeros().toPlainString() : v.toString();
        if (!s.isEmpty() && "=+-@".indexOf(s.charAt(0)) >= 0 && !(v instanceof BigDecimal)) {
            s = "'" + s;
        }
        return s.contains(",") || s.contains("\"") || s.contains("\n") ? "\"" + s.replace("\"", "\"\"") + "\"" : s;
    }
}
