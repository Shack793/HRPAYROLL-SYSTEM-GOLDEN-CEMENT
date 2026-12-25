package com.pms.finance.documents;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A report as a Golden Cement PDF: the header band, what it covers, a table that repeats its headings on every page,
 * a totals row and the page count. Callers format the cells; {@link DocumentsApi#preview} renders {@code report}.
 */
public final class TablePdf {

    /** Rows past this go to the CSV: a PDF of tens of thousands of rows helps nobody and takes minutes to draw. */
    public static final int MAX_ROWS = 3000;

    private TablePdf() {
    }

    /** A column: its heading, whether its figures line up on the right, and whether it stays on one line (null: decided from its values). */
    public record Col(String label, boolean numeric, Boolean nowrap) {
        public Col(String label, boolean numeric) {
            this(label, numeric, null);
        }
    }

    /** A row of formatted cells; {@code style} is null, "heading" or "total". */
    public record Line(List<String> cells, String style) {
        public static Line of(List<String> cells) {
            return new Line(cells, null);
        }
    }

    /**
     * @param title    the report's name, at the top right
     * @param scope    what it covers ("1 Dec 2026 – 24 Dec 2026", "As at 24 Dec 2026")
     * @param facts    short lines under the band (filters, who printed it)
     * @param totals   the totals row, or null
     * @param total    how many rows the report has in all; more than {@link #MAX_ROWS} adds a note
     */
    public static Map<String, Object> model(String title, String scope, List<String> facts, List<Col> cols, List<Line> lines,
                                            List<String> totals, int total) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("title", title);
        m.put("scope", scope);
        m.put("facts", facts == null ? List.of() : facts);
        List<Map<String, Object>> c = new ArrayList<>();
        for (Col col : cols) {
            c.add(Map.of("label", col.label(), "numeric", col.numeric()));
        }
        m.put("cols", c);
        List<Line> shown = lines.subList(0, Math.min(lines.size(), MAX_ROWS));
        // Short values (codes, invoice numbers, plates, times) stay on one line; names and descriptions wrap.
        boolean[] keep = new boolean[cols.size()];
        for (int i = 0; i < cols.size(); i++) {
            int longest = 0;
            boolean spaces = false;
            for (Line l : shown) {
                if (l.style() != null || i >= l.cells().size() || l.cells().get(i) == null) continue;
                String v = l.cells().get(i);
                longest = Math.max(longest, v.length());
                spaces |= v.contains(" ");
            }
            Boolean asked = cols.get(i).nowrap();
            int code = cols.size() > 12 ? 20 : 22;
            keep[i] = asked != null ? asked : cols.get(i).numeric() || longest <= (cols.size() > 12 ? 10 : 12) || (!spaces && longest <= code);
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Line l : shown) {
            List<Map<String, Object>> cells = new ArrayList<>();
            for (int i = 0; i < l.cells().size(); i++) {
                String v = l.cells().get(i);
                cells.add(Map.of("text", v == null ? "" : v, "numeric", i < cols.size() && cols.get(i).numeric(),
                        "nowrap", l.style() == null && i < keep.length && keep[i]));
            }
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("cells", cells);
            row.put("style", l.style() == null ? "" : l.style());
            rows.add(row);
        }
        m.put("rows", rows);
        if (totals != null) {
            List<Map<String, Object>> t = new ArrayList<>();
            for (int i = 0; i < cols.size(); i++) {
                String v = i < totals.size() ? totals.get(i) : "";
                t.add(Map.of("text", v == null ? "" : v, "numeric", cols.get(i).numeric()));
            }
            m.put("totals", t);
        }
        m.put("shown", rows.size());
        m.put("total", total);
        m.put("truncated", total > rows.size());
        m.put("landscape", cols.size() > 6);
        m.put("dense", cols.size() > 9);
        m.put("xdense", cols.size() > 12);
        return m;
    }
}
