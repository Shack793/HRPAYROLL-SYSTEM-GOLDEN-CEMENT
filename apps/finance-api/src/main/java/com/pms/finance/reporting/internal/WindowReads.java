package com.pms.finance.reporting.internal;

import static com.pms.finance.reporting.internal.Detail.date;
import static com.pms.finance.reporting.internal.Detail.event;
import static com.pms.finance.reporting.internal.Detail.money;
import static com.pms.finance.reporting.internal.Detail.table;
import static com.pms.finance.reporting.internal.Detail.text;
import static com.pms.finance.reporting.internal.Detail.timeline;

import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.platform.security.Permission;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** What every report window reads the same way: the record itself, its ledger postings, its history and its documents. */
@Component
class WindowReads {

    /** The report's period, passed on to windows that show a period (a customer's, a product's, an account's). */
    record Period(LocalDate from, LocalDate to, LocalDate asAt) {
        LocalDate end() {
            return asAt != null ? asAt : to;
        }

        LocalDate start() {
            return asAt != null && from == null ? asAt.withDayOfMonth(1) : from;
        }
    }

    final JdbcClient jdbc;
    final FinanceClock clock;

    WindowReads(JdbcClient jdbc, FinanceClock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    Map<String, Object> one(String what, Object id, String sql, Map<String, ?> params) {
        return rows(sql, params).stream().findFirst().orElseThrow(() -> NotFoundException.of(what, id));
    }

    Optional<Map<String, Object>> maybe(String sql, Map<String, ?> params) {
        return rows(sql, params).stream().findFirst();
    }

    List<Map<String, Object>> list(String sql, Map<String, ?> params) {
        return rows(sql, params);
    }

    /** Rows with plain dates and zoned times, so the window shows 20 Nov, not midnight UTC. */
    private List<Map<String, Object>> rows(String sql, Map<String, ?> params) {
        List<Map<String, Object>> out = jdbc.sql(sql).params(params).query().listOfRows();
        for (Map<String, Object> row : out) {
            row.replaceAll((k, v) -> v instanceof java.sql.Date d ? d.toLocalDate()
                    : v instanceof java.sql.Timestamp t ? t.toInstant().atZone(clock.zone()).toOffsetDateTime() : v);
        }
        return out;
    }

    static boolean margins() {
        return CurrentUserProvider.current().has(Permission.MARGINS_VIEW);
    }

    /* ------------------------------------------------------------------ ledger */

    /** Every line of the given journal entries: each opens its entry, each account its account. */
    Map<String, Object> ledger(String title, Collection<UUID> entries) {
        List<UUID> ids = entries.stream().filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) {
            return null;
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        BigDecimal dr = BigDecimal.ZERO;
        BigDecimal cr = BigDecimal.ZERO;
        for (Map<String, Object> l : jdbc.sql("""
                SELECT e.id AS entry_id, e.entry_no, l.entry_date, l.account_code, a.name AS account_name, coalesce(l.memo, e.memo) AS memo,
                       l.debit, l.credit, e.reversal_of
                FROM ledger.journal_lines l JOIN ledger.journal_entries e ON e.id = l.entry_id LEFT JOIN ledger.accounts a ON a.code = l.account_code
                WHERE l.entry_id IN (:ids) ORDER BY e.entry_date, e.entry_no, l.line_no
                """).param("ids", ids).query().listOfRows()) {
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("entry_date", l.get("entry_date"));
            r.put("entry_no", l.get("entry_no"));
            r.put("account", l.get("account_code") + " " + (l.get("account_name") == null ? "" : l.get("account_name")));
            r.put("memo", l.get("memo"));
            r.put("debit", nz((BigDecimal) l.get("debit")));
            r.put("credit", nz((BigDecimal) l.get("credit")));
            r.put("_open", "journal:" + l.get("entry_id"));
            rows.add(r);
            dr = dr.add((BigDecimal) l.get("debit"));
            cr = cr.add((BigDecimal) l.get("credit"));
        }
        Map<String, Object> totals = new LinkedHashMap<>();
        totals.put("debit", dr);
        totals.put("credit", cr);
        return table(title, List.of(date("entry_date", "Date"), text("entry_no", "Entry"), text("account", "Account"), text("memo", "Memo"),
                money("debit", "Debit"), money("credit", "Credit")), rows, totals);
    }

    /* ------------------------------------------------------------------ history */

    /** The audit trail of a record, newest first, in plain words. */
    Map<String, Object> history(Collection<String> entityTypes, Object id) {
        if (id == null) {
            return null;
        }
        List<Map<String, Object>> items = new ArrayList<>();
        for (Map<String, Object> a : jdbc.sql("""
                SELECT at, actor_name, action FROM platform.audit_log WHERE entity_type IN (:t) AND entity_id = :id ORDER BY at DESC, id DESC LIMIT 60
                """).param("t", entityTypes).param("id", String.valueOf(id)).query().listOfRows()) {
            String action = (String) a.get("action");
            items.add(event(a.get("at"), (String) a.get("actor_name"), words(action), tone(action)));
        }
        return timeline("History", items);
    }

    static String words(String action) {
        if (action == null) {
            return "";
        }
        String verb = action.contains(".") ? action.substring(action.indexOf('.') + 1) : action;
        String subject = action.contains(".") ? action.substring(0, action.indexOf('.')) : "";
        String s = switch (action) {
            case "invoice.draft_created" -> "Invoice drafted";
            case "invoice.issued" -> "Invoice issued";
            case "receipt.recorded" -> "Receipt recorded";
            case "supplier.paid" -> "Payment made";
            case "bill.posted" -> "Bill posted to the ledger";
            case "credit.applied" -> "Credit applied to an invoice";
            default -> null;
        };
        if (s != null) {
            return s;
        }
        String text = (subject.isEmpty() ? "" : subject.replace('_', ' ') + " ") + verb.replace('_', ' ');
        return Character.toUpperCase(text.charAt(0)) + text.substring(1);
    }

    private static String tone(String action) {
        if (action == null) {
            return "neutral";
        }
        if (action.matches(".*(reject|void|revers|cancel|expired|held|refused|declined|hold_placed).*")) {
            return "bad";
        }
        if (action.matches(".*(approv|issued|paid|posted|recorded|confirmed|released|applied|loaded).*")) {
            return "good";
        }
        return "neutral";
    }

    /* ------------------------------------------------------------------ documents */

    /** The latest stored version of a printed document. */
    Detail.Doc stored(String docType, UUID subjectId, String name, String kind) {
        if (subjectId == null) {
            return null;
        }
        return jdbc.sql("""
                SELECT id, doc_no, size_bytes, content_type, created_at FROM documents.documents WHERE doc_type = :t AND subject_id = :s
                ORDER BY version DESC LIMIT 1
                """).param("t", docType).param("s", subjectId).query().listOfRows().stream().findFirst()
                .map(d -> new Detail.Doc(name != null ? name : (String) d.get("doc_no"), kind, "/api/v1/documents/" + d.get("id") + "/pdf",
                        (String) d.get("content_type"), ((Number) d.get("size_bytes")).longValue(), "Printed by the system", ts(d.get("created_at"))))
                .orElseGet(() -> DRAWN_ON_OPEN.contains(docType) && name != null
                        ? file("doc", docType + "~" + subjectId, name, kind, "application/pdf", null, "Drawn when opened", null) : null);
    }

    /** Documents whose module can draw them again, so a record printed before PDFs were kept still shows one. */
    private static final java.util.Set<String> DRAWN_ON_OPEN = java.util.Set.of("INVOICE", "RECEIPT", "CREDIT_NOTE");

    Detail.Doc storedByNo(String docType, String docNo, String kind) {
        if (docNo == null) {
            return null;
        }
        return jdbc.sql("SELECT subject_id FROM documents.documents WHERE doc_type = :t AND doc_no = :n ORDER BY version DESC LIMIT 1")
                .param("t", docType).param("n", docNo).query(UUID.class).optional().map(s -> stored(docType, s, docNo, kind)).orElse(null);
    }

    /** A file the report windows serve themselves (uploads kept with a record, and documents drawn when opened). */
    static Detail.Doc file(String source, Object id, String name, String kind, String contentType, Object size, String by, Object at) {
        return new Detail.Doc(name, kind, "/api/v1/reports/files/" + source + "/" + id, contentType,
                size instanceof Number n ? n.longValue() : null, by, at instanceof OffsetDateTime o ? o : at instanceof java.sql.Timestamp t
                ? t.toInstant().atOffset(java.time.ZoneOffset.UTC) : null);
    }

    /** The weighbridge ticket of a weighing, and its waybill once one has been printed. */
    List<Detail.Doc> ticketDocs(String ticketNo) {
        List<Detail.Doc> out = new ArrayList<>();
        if (ticketNo == null) {
            return out;
        }
        jdbc.sql("SELECT id, ticket_no, weighed_at FROM weighbridge.tickets WHERE ticket_no = :n AND voided_at IS NULL LIMIT 1")
                .param("n", ticketNo).query().listOfRows().stream().findFirst().ifPresent(t -> {
                    out.add(file("ticket", t.get("id"), "Weighbridge ticket " + t.get("ticket_no"), "Weighbridge ticket", "application/pdf", null,
                            "Weighbridge", t.get("weighed_at")));
                    Detail.Doc waybill = stored("WAYBILL", (UUID) t.get("id"), null, "Waybill");
                    if (waybill != null) {
                        out.add(waybill);
                    }
                });
        return out;
    }

    /** The loading slip: the stored print if there is one, otherwise printed when it's opened. */
    Detail.Doc slipDoc(UUID slipId, String slipNo) {
        Detail.Doc d = stored("LOADING_SLIP", slipId, "Loading slip " + slipNo, "Loading slip");
        return d != null ? d : file("slip", slipId, "Loading slip " + slipNo, "Loading slip", "application/pdf", null, null, null);
    }

    /* ------------------------------------------------------------------ values */

    static BigDecimal nz(BigDecimal b) {
        return b == null || b.signum() == 0 ? null : b;
    }

    static BigDecimal dec(Object o) {
        if (o instanceof BigDecimal b) {
            return b;
        }
        if (o instanceof Number n) {
            return BigDecimal.valueOf(n.doubleValue());
        }
        return BigDecimal.ZERO;
    }

    OffsetDateTime ts(Object o) {
        if (o instanceof java.sql.Timestamp t) {
            return t.toInstant().atZone(clock.zone()).toOffsetDateTime();
        }
        return o instanceof OffsetDateTime d ? d : null;
    }

    static LocalDate day(Object o) {
        if (o instanceof java.sql.Date d) {
            return d.toLocalDate();
        }
        return o instanceof LocalDate d ? d : null;
    }

    static String str(Object o) {
        return o == null ? null : String.valueOf(o);
    }

    static String words(Object status, Map<String, String> names) {
        String s = str(status);
        if (s == null) {
            return null;
        }
        return names.getOrDefault(s, Character.toUpperCase(s.charAt(0)) + s.substring(1).toLowerCase().replace('_', ' '));
    }

    /** The tone of a status word, for the header badge. */
    static String toneOf(String status) {
        if (status == null) {
            return "neutral";
        }
        return switch (status) {
            case "PAID", "POSTED", "APPROVED", "COMPLETED", "DISPATCHED", "MATCHED", "SIGNED", "ACTIVE", "INVOICED", "RECEIVED" -> "good";
            case "PART_PAID", "PENDING_APPROVAL", "PROCESSING", "ON_HOLD", "ISSUED", "PENDING", "UNBILLED", "ON_DRAFT", "DRAFT", "SUBMITTED",
                 "LOADED", "WEIGHED_IN" -> "warn";
            case "VOID", "REVERSED", "REJECTED", "CANCELLED", "DISCARDED", "WRITTEN_OFF", "FAILED", "EXPIRED", "BLOCKED" -> "bad";
            default -> "neutral";
        };
    }
}
