package com.pms.finance.reporting.internal;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * What a report row opens: one record, drawn the same way for every kind. The header says what it is, its
 * number and status; the figures are the three or four numbers that matter; each tab holds blocks (fields,
 * tables, notes, bands, steps, a timeline, a comparison or bars) the web app draws without knowing the record
 * type. A table row, or a field, that carries {@code open} opens another record in the same window.
 */
public record Detail(String ref, String type, String kind, String number, String status, String tone, String subtitle,
                     List<Figure> figures, List<Tab> tabs, List<Doc> documents, Link page, Note notice) {

    public record Figure(String label, Object value, String format, String tone, String hint, String open) {
    }

    public record Tab(String key, String label, Integer count, List<Map<String, Object>> blocks) {
    }

    public record Doc(String name, String kind, String url, String contentType, Long size, String addedBy, OffsetDateTime addedAt) {
    }

    public record Link(String label, String href) {
    }

    public record Note(String tone, String text) {
    }

    /** Builds a {@link Detail}; tabs without any block are left out, so a window only shows what it has. */
    static final class Builder {
        private final String ref;
        private final String type;
        private String kind;
        private String number;
        private String status;
        private String tone = "neutral";
        private String subtitle;
        private final List<Figure> figures = new ArrayList<>();
        private final List<Tab> tabs = new ArrayList<>();
        private final List<Doc> documents = new ArrayList<>();
        private Link page;
        private Note notice;

        Builder(String type, String id) {
            this.type = type;
            this.ref = type + ":" + id;
        }

        Builder head(String kind, String number, String status, String tone) {
            this.kind = kind;
            this.number = number;
            this.status = status;
            this.tone = tone == null ? "neutral" : tone;
            return this;
        }

        Builder subtitle(String s) {
            this.subtitle = s;
            return this;
        }

        Builder figure(String label, Object value, String format) {
            return figure(label, value, format, null, null, null);
        }

        Builder figure(String label, Object value, String format, String tone, String hint, String open) {
            figures.add(new Figure(label, value, format, tone, hint, open));
            return this;
        }

        Builder tab(String key, String label, Integer count, List<Map<String, Object>> blocks) {
            List<Map<String, Object>> kept = blocks.stream().filter(b -> b != null).toList();
            if (!kept.isEmpty()) {
                tabs.add(new Tab(key, label, count, kept));
            }
            return this;
        }

        Builder doc(Doc d) {
            if (d != null && documents.stream().noneMatch(x -> x.url().equals(d.url()))) {
                documents.add(d);
            }
            return this;
        }

        Builder docs(List<Doc> ds) {
            ds.forEach(this::doc);
            return this;
        }

        Builder page(String label, String href) {
            this.page = href == null ? null : new Link(label, href);
            return this;
        }

        Builder notice(String tone, String text) {
            this.notice = text == null ? null : new Note(tone, text);
            return this;
        }

        Detail build() {
            return new Detail(ref, type, kind, number, status, tone, subtitle, figures, tabs, documents, page, notice);
        }
    }

    /* ------------------------------------------------------------------ blocks */

    /** A tab's blocks; a block with nothing to show comes back null and is dropped. */
    @SafeVarargs
    static List<Map<String, Object>> blocks(Map<String, Object>... items) {
        List<Map<String, Object>> out = new java.util.ArrayList<>(items.length);
        for (Map<String, Object> i : items) {
            if (i != null) {
                out.add(i);
            }
        }
        return out;
    }

    /** A table's totals row; blank totals are left out. */
    static Map<String, Object> totals(Object... keyValues) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < keyValues.length; i += 2) {
            if (keyValues[i + 1] != null) {
                m.put((String) keyValues[i], keyValues[i + 1]);
            }
        }
        return m;
    }

    static Map<String, Object> fields(String title, List<Map<String, Object>> items) {
        List<Map<String, Object>> kept = items.stream().filter(i -> i != null && i.get("value") != null && !"".equals(i.get("value"))).toList();
        if (kept.isEmpty()) {
            return null;
        }
        return block("fields", title, "items", kept);
    }

    static Map<String, Object> f(String label, Object value) {
        return f(label, value, "text");
    }

    static Map<String, Object> f(String label, Object value, String format) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("label", label);
        m.put("value", value);
        m.put("format", format);
        return m;
    }

    /** A field that opens another record in the window. */
    static Map<String, Object> f(String label, Object value, String format, String open) {
        Map<String, Object> m = f(label, value, format);
        if (open != null && value != null) {
            m.put("open", open);
        }
        return m;
    }

    static Map<String, Object> toned(Map<String, Object> field, String tone) {
        if (field != null && tone != null) {
            field.put("tone", tone);
        }
        return field;
    }

    /** A field that links to a page of the app (outside the window). */
    static Map<String, Object> link(String label, Object value, String href) {
        Map<String, Object> m = f(label, value, "text");
        if (href != null && value != null) {
            m.put("href", href);
        }
        return m;
    }

    static Map<String, Object> table(String title, List<ReportsService.Column> columns, List<Map<String, Object>> rows) {
        return table(title, columns, rows, null);
    }

    static Map<String, Object> table(String title, List<ReportsService.Column> columns, List<Map<String, Object>> rows,
                                     Map<String, Object> totals) {
        if (rows == null || rows.isEmpty()) {
            return null;
        }
        Map<String, Object> m = block("table", title, "columns", columns);
        m.put("rows", rows);
        if (totals != null && !totals.isEmpty()) {
            m.put("totals", totals);
        }
        return m;
    }

    /** A table that says so when it's empty, for sections whose emptiness is itself the answer. */
    static Map<String, Object> tableOrNote(String title, List<ReportsService.Column> columns, List<Map<String, Object>> rows, String empty) {
        Map<String, Object> t = table(title, columns, rows);
        return t != null ? t : note("neutral", empty, title);
    }

    static Map<String, Object> note(String tone, String text) {
        return note(tone, text, null);
    }

    static Map<String, Object> note(String tone, String text, String title) {
        if (text == null || text.isBlank()) {
            return null;
        }
        Map<String, Object> m = block("note", title, "text", text);
        m.put("tone", tone);
        return m;
    }

    /** A stacked bar of parts of a whole (paid, credited, still owed; or age bands). */
    static Map<String, Object> bands(String title, String format, List<Map<String, Object>> items) {
        List<Map<String, Object>> kept = items.stream().filter(i -> i.get("value") instanceof Number n && n.doubleValue() != 0).toList();
        if (kept.isEmpty()) {
            return null;
        }
        Map<String, Object> m = block("bands", title, "items", kept);
        m.put("format", format);
        return m;
    }

    static Map<String, Object> band(String label, Object value, String tone) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("label", label);
        m.put("value", value);
        m.put("tone", tone);
        return m;
    }

    /** The journey of a record: each step done, current, waiting or gone wrong. */
    static Map<String, Object> steps(String title, List<Map<String, Object>> items) {
        return items.isEmpty() ? null : block("steps", title, "items", items);
    }

    static Map<String, Object> step(String label, Object at, String state, String detail) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("label", label);
        m.put("at", at);
        m.put("state", state);
        m.put("detail", detail);
        return m;
    }

    static Map<String, Object> timeline(String title, List<Map<String, Object>> items) {
        return items.isEmpty() ? null : block("timeline", title, "items", items);
    }

    static Map<String, Object> event(Object at, String who, String text, String tone) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("at", at);
        m.put("who", who);
        m.put("text", text);
        m.put("tone", tone);
        return m;
    }

    /** Two totals side by side and what separates them. */
    static Map<String, Object> compare(String title, String leftLabel, Object left, String rightLabel, Object right, Object difference,
                                       String tone, String verdict) {
        Map<String, Object> l = new LinkedHashMap<>();
        l.put("label", leftLabel);
        l.put("value", left);
        Map<String, Object> rt = new LinkedHashMap<>();
        rt.put("label", rightLabel);
        rt.put("value", right);
        Map<String, Object> m = block("compare", title, "left", l);
        m.put("right", rt);
        m.put("difference", difference);
        m.put("tone", tone);
        m.put("verdict", verdict);
        return m;
    }

    /** Bars per period (month or day), one or two series. */
    static Map<String, Object> bars(String title, String format, List<String> series, List<Map<String, Object>> items) {
        if (items.isEmpty() || items.stream().allMatch(i -> isZero(i.get("a")) && isZero(i.get("b")))) {
            return null;
        }
        Map<String, Object> m = block("bars", title, "items", items);
        m.put("format", format);
        m.put("series", series);
        return m;
    }

    static Map<String, Object> bar(String label, Object a, Object b) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("label", label);
        m.put("a", a);
        m.put("b", b);
        return m;
    }

    private static boolean isZero(Object o) {
        return o == null || (o instanceof Number n && n.doubleValue() == 0);
    }

    private static Map<String, Object> block(String kind, String title, String key, Object value) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("kind", kind);
        if (title != null) {
            m.put("title", title);
        }
        m.put(key, value);
        return m;
    }

    /* ------------------------------------------------------------------ columns */

    static ReportsService.Column text(String key, String label) {
        return new ReportsService.Column(key, label, "text");
    }

    static ReportsService.Column money(String key, String label) {
        return new ReportsService.Column(key, label, "money");
    }

    static ReportsService.Column num(String key, String label) {
        return new ReportsService.Column(key, label, "number");
    }

    static ReportsService.Column tonnes(String key, String label) {
        return new ReportsService.Column(key, label, "tonnes");
    }

    static ReportsService.Column date(String key, String label) {
        return new ReportsService.Column(key, label, "date");
    }

    static ReportsService.Column when(String key, String label) {
        return new ReportsService.Column(key, label, "datetime");
    }

    static ReportsService.Column pct(String key, String label) {
        return new ReportsService.Column(key, label, "percent");
    }

    static ReportsService.Column status(String key, String label) {
        return new ReportsService.Column(key, label, "status");
    }
}
