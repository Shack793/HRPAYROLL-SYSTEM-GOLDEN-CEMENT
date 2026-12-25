package com.pms.finance.reporting.internal;

import com.pms.finance.documents.DocumentsApi;
import com.pms.finance.documents.TablePdf;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.reporting.internal.ReportsService.Column;
import com.pms.finance.reporting.internal.ReportsService.Report;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalAccessor;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/** Any report from the library as a Golden Cement PDF, formatted the way the report page shows it. */
@Component
public class ReportPdfs {

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMM yyyy");
    private static final DateTimeFormatter PRINTED = DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm");

    private final DocumentsApi documents;
    private final FinanceClock clock;

    ReportPdfs(DocumentsApi documents, FinanceClock clock) {
        this.documents = documents;
        this.clock = clock;
    }

    public byte[] pdf(Report r, LocalDate from, LocalDate to, LocalDate asAt) {
        List<TablePdf.Col> cols = r.columns().stream().map(c -> new TablePdf.Col(c.label(), numeric(c.type()))).toList();
        List<TablePdf.Line> lines = new ArrayList<>();
        int data = 0;
        for (Map<String, Object> row : r.rows()) {
            Object style = row.get("_style");
            if (style == null) data++;
            List<String> cells = new ArrayList<>();
            for (Column c : r.columns()) cells.add(cell(row.get(c.key()), c.type()));
            lines.add(new TablePdf.Line(cells, style == null ? null : String.valueOf(style)));
        }
        List<String> totals = null;
        if (r.totals() != null && !r.totals().isEmpty()) {
            totals = new ArrayList<>();
            for (Column c : r.columns()) totals.add(cell(r.totals().get(c.key()), c.type()));
        }
        String scope = asAt != null ? "As at " + DAY.format(asAt)
                : from != null && to != null ? (from.equals(to) ? DAY.format(from) : DAY.format(from) + " – " + DAY.format(to))
                : r.subtitle() != null ? r.subtitle() : DAY.format(clock.today());
        List<String> facts = new ArrayList<>();
        if (r.subtitle() != null) {
            // The subtitle often restates the period; keep only what it adds.
            for (String part : r.subtitle().split(" · ")) {
                boolean dates = (from != null && part.contains(DAY.format(from))) || (to != null && part.contains(DAY.format(to)))
                        || (asAt != null && part.contains(DAY.format(asAt))) || part.equals(scope);
                if (!part.isBlank() && !dates) facts.add(part.trim());
            }
        }
        facts.add("Printed " + PRINTED.format(clock.now().atZoneSameInstant(clock.zone())) + by());
        return documents.preview("report", TablePdf.model(r.title(), scope, facts, cols, lines, totals, data), null);
    }

    static boolean numeric(String type) {
        return switch (type) {
            case "money", "number", "tonnes", "percent" -> true;
            default -> false;
        };
    }

    static String cell(Object v, String type) {
        if (v == null) return "";
        if (v instanceof String s && s.isBlank()) return "";
        try {
            return switch (type) {
                case "money" -> new DecimalFormat("#,##0.00").format(decimal(v));
                case "number" -> new DecimalFormat("#,##0.##").format(decimal(v));
                case "tonnes" -> new DecimalFormat("#,##0.0").format(decimal(v)) + " t";
                case "percent" -> new DecimalFormat("#,##0.0").format(decimal(v)) + "%";
                case "date" -> day(v);
                default -> String.valueOf(v);
            };
        } catch (NumberFormatException e) {
            return String.valueOf(v);
        }
    }

    private static BigDecimal decimal(Object v) {
        return v instanceof BigDecimal b ? b : new BigDecimal(String.valueOf(v)).setScale(4, RoundingMode.HALF_UP);
    }

    private static String day(Object v) {
        if (v instanceof java.sql.Date d) return DAY.format(d.toLocalDate());
        if (v instanceof TemporalAccessor t) {
            try {
                return DAY.format(t);
            } catch (RuntimeException ignored) {
                return String.valueOf(v);
            }
        }
        String s = String.valueOf(v);
        try {
            return DAY.format(LocalDate.parse(s.length() >= 10 ? s.substring(0, 10) : s));
        } catch (RuntimeException e) {
            return s;
        }
    }

    private static String by() {
        try {
            CurrentUser u = CurrentUserProvider.current();
            return u == null || u.displayName() == null ? "" : " by " + u.displayName();
        } catch (RuntimeException e) {
            return "";
        }
    }
}
