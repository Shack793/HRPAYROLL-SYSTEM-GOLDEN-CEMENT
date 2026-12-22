package com.pms.finance.weighbridge.internal;

import com.google.zxing.oned.Code128Writer;
import com.pms.finance.documents.DocumentsApi;
import com.pms.finance.platform.Amounts;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.settings.SettingKey;
import com.pms.finance.platform.settings.SettingsService;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The weighbridge ticket: one A4 page in the company's document design, the record of a truck's weighing. Its weights, each
 * pass over a bridge, what the truck was weighed for, and a barcode of the weighing number. It is issued (stored, with a
 * check code) the first time it is asked for once the weighing is complete and settled: both weights taken, the truck
 * dispatched, sent back or received, nothing left to match. Recorded weights never change, so an issued ticket stays as it
 * is. Before then, and after a void, it is drawn as the weighing stands, marked so, and never stored.
 */
@Service
@Transactional
public class TicketDocuments implements DocumentsApi.StatusSource, DocumentsApi.Reprinter {
    static final String TYPE = "WEIGHBRIDGE_TICKET";
    private static final String TEMPLATE = "weighbridge-ticket";
    /** The width of one barcode module, in points: a weighing number fits in about 45 mm. */
    private static final double MODULE_PT = 0.9;
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("EEE d MMM yyyy", Locale.UK);
    private static final DateTimeFormatter SHORT_DAY = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.UK);
    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm", Locale.UK);

    private final Tickets tickets;
    private final DocumentsApi documents;
    private final JdbcClient jdbc;
    private final AuditService audit;
    private final SettingsService settings;

    public TicketDocuments(Tickets tickets, DocumentsApi documents, JdbcClient jdbc, AuditService audit, SettingsService settings) {
        this.tickets = tickets;
        this.documents = documents;
        this.jdbc = jdbc;
        this.audit = audit;
        this.settings = settings;
    }

    /**
     * Where the ticket stands: FINAL (issued, or issued on first opening), PROVISIONAL (with why) or VOID; when it was
     * issued, and the file's name.
     */
    @Transactional(readOnly = true)
    public State state(Tickets.TicketView t) {
        return new State(standing(t), documents.latest(TYPE, t.id()).map(DocumentsApi.StoredDocument::createdAt).orElse(null),
                pending(t), fileName(t));
    }

    /** The ticket as a PDF: the issued document once the weighing allows it, otherwise drawn as it stands. */
    public byte[] pdf(UUID id) {
        var t = tickets.get(id);
        if (!"FINAL".equals(standing(t))) {
            return documents.preview(TEMPLATE, model(t), null);
        }
        lock(id);
        var issued = documents.latest(TYPE, id);
        if (issued.isPresent()) {
            return documents.content(issued.get().id());
        }
        var doc = issue(tickets.get(id), Optional.empty());
        audit.record("weighbridge.ticket_issued", "weighbridge_ticket", id, null, Map.of("documentId", doc.id()));
        return documents.content(doc.id());
    }

    /** The ticket's page as a picture, for the weighing sheet. */
    public byte[] image(UUID id, int dpi) {
        return documents.pageImage(pdf(id), dpi);
    }

    static String fileName(Tickets.TicketView t) {
        return "Weighbridge ticket " + t.ticketNo().replaceAll("[^A-Za-z0-9._-]", "_") + ".pdf";
    }

    @Override
    public boolean reprints(String type) {
        return supports(type);
    }

    /** The ticket in the current design, as a new version keeping its check code; the earlier file stays as issued. */
    @Override
    public void reprint(String type, UUID id) {
        lock(id);
        issue(tickets.get(id), documents.latest(TYPE, id));
    }

    @Override
    public boolean supports(String type) {
        return TYPE.equals(type);
    }

    @Override
    public Optional<String> status(String type, UUID id) {
        return jdbc.sql("SELECT CASE WHEN voided_at IS NOT NULL THEN 'VOID' ELSE outcome END FROM weighbridge.tickets WHERE id = :id")
                .param("id", id).query(String.class).optional();
    }

    private DocumentsApi.StoredDocument issue(Tickets.TicketView t, Optional<DocumentsApi.StoredDocument> previous) {
        String token = previous.map(DocumentsApi.StoredDocument::verifyToken).orElseGet(Ids::newToken);
        return documents.render(new DocumentsApi.RenderRequest(TYPE, t.id(), t.ticketNo(), TEMPLATE, model(t), token, null,
                new DocumentsApi.Verification(TYPE, t.ticketNo(), t.weighedAt().toLocalDate(), party(t), null, null),
                previous.isPresent()));
    }

    private void lock(UUID id) {
        jdbc.sql("SELECT id FROM weighbridge.tickets WHERE id = :id FOR UPDATE").param("id", id).query(UUID.class).single();
    }

    /* ------------------------------------------------------------------ where it stands */

    static String standing(Tickets.TicketView t) {
        if (t.voidedAt() != null) {
            return "VOID";
        }
        return pending(t) == null ? "FINAL" : "PROVISIONAL";
    }

    /** Why the ticket can't be issued yet (or why it no longer stands); null once it can be. */
    static String pending(Tickets.TicketView t) {
        if (t.voidedAt() != null) {
            return "Voided" + (t.voidReason() != null && !t.voidReason().isBlank() ? ": " + t.voidReason().strip() : "");
        }
        if ("REJECTED".equals(t.reviewStatus())) {
            return "Rejected by the supervisor";
        }
        if (t.grossKg() == null && t.tareKg() == null) {
            return "No weight yet";
        }
        if (t.grossKg() == null || t.tareKg() == null) {
            return "Waiting for the second weight";
        }
        if (t.netKg() == null || t.netKg().signum() <= 0) {
            return "The net weight isn't above zero";
        }
        if ("PENDING".equals(t.reviewStatus())) {
            return "Waiting for the supervisor's approval";
        }
        boolean dispatch = "DISPATCH".equals(t.operation());
        return switch (t.outcome()) {
            case "DISPATCHED", "RELOADED", "RECEIVED" -> null;
            case "RECORDED" -> t.slipId() != null || t.itemId() != null ? null : "Not matched yet";
            case "UNMATCHED" -> dispatch ? "Not matched to a loading slip yet" : "Not matched to a supplier yet";
            case "NOT_CLEARED" -> "Not cleared by sales yet";
            case "SALES_HOLD" -> "Held for the sales manager";
            default -> "Not complete yet";
        };
    }

    private static String party(Tickets.TicketView t) {
        if ("DISPATCH".equals(t.operation())) {
            return t.customerName() != null ? t.customerName() : "Loading slip to match";
        }
        return t.supplierName() != null ? t.supplierName() : t.apptNo() != null ? "Company trip " + t.apptNo() : "Supplier to match";
    }

    /* ------------------------------------------------------------------ what it prints */

    private Map<String, Object> model(Tickets.TicketView t) {
        boolean dispatch = "DISPATCH".equals(t.operation());
        String standing = standing(t);
        Map<String, Object> m = new HashMap<>();
        m.put("title", "Weighbridge ticket");
        m.put("number", t.ticketNo());
        m.put("ticket", t);
        m.put("dispatch", dispatch);
        String[] badge = badge(t, standing);
        m.put("badge", badge[0]);
        m.put("badgeTone", badge[1]);
        m.put("direction", dispatch ? "Cement out" : "Material in");
        m.put("party", party(t));
        m.put("day", t.weighedAt() == null ? null : DAY.format(gmt(t.weighedAt())));
        m.put("barcode", bars(t.ticketNo()));
        m.put("barcodeWidth", barcodeWidth(t.ticketNo()));

        var tare = tile("Empty (tare)", t.tareKg(), t.tareBridge(), t.tareAt(), "tare", t);
        var gross = tile("Loaded (gross)", t.grossKg(), t.grossBridge(), t.grossAt(), "gross", t);
        m.put("tiles", dispatch ? List.of(tare, gross) : List.of(gross, tare));
        BigDecimal net = t.grossKg() != null && t.tareKg() != null ? t.netKg() : null;
        m.put("netKg", net == null ? null : Waybills.kg(net));
        m.put("netTonnes", net == null ? null
                : Amounts.quantityText(net.divide(new BigDecimal("1000"), 3, RoundingMode.HALF_UP)) + " tonnes");
        m.put("netWords", net == null || net.signum() <= 0 ? null : Waybills.digitsInWords(net));
        m.put("netWhat", dispatch ? "Net cement" : "Net " + (t.material() == null ? "material" : t.material().toLowerCase(Locale.ROOT)));
        OffsetDateTime firstAt = dispatch ? t.tareAt() : t.grossAt();
        OffsetDateTime secondAt = dispatch ? t.grossAt() : t.tareAt();
        m.put("between", firstAt != null && secondAt != null && !secondAt.isBefore(firstAt)
                ? Waybills.duration(Duration.between(firstAt, secondAt)) : null);
        m.put("check", net == null ? null : dispatch ? slipCheck(t, net) : supplierCheck(t, net));

        m.put("passes", passes(t, dispatch));
        List<Map<String, Object>> facts = facts(t, dispatch);
        int half = (facts.size() + 1) / 2;
        m.put("factsLeft", facts.subList(0, half));
        m.put("factsRight", facts.subList(half, facts.size()));
        m.put("manual", manual(t));
        String operator = dispatch ? t.grossBy() : t.tareBy();
        m.put("operator", operator != null ? operator : t.operatorName());
        m.put("notice", switch (standing) {
            case "VOID" -> pending(t) + "." + (t.correctedBy() != null ? " Replaced by " + t.correctedBy() + "." : "")
                    + " This weighing no longer stands.";
            case "PROVISIONAL" -> pending(t) + ". The ticket is issued with its check code once the weighing is complete.";
            default -> null;
        });
        m.put("noticeTitle", "VOID".equals(standing) ? "Void" : "Provisional copy");
        m.put("noticeTone", "VOID".equals(standing) ? "bad" : "warn");
        return m;
    }

    private static String[] badge(Tickets.TicketView t, String standing) {
        if ("VOID".equals(standing)) {
            return new String[] {"Void", "bad"};
        }
        if ("PROVISIONAL".equals(standing)) {
            return new String[] {"Provisional", "warn"};
        }
        return switch (t.outcome()) {
            case "DISPATCHED" -> new String[] {"Dispatched", "good"};
            case "RECEIVED" -> new String[] {"Received", "good"};
            case "RELOADED" -> new String[] {"Sent back to reload", "warn"};
            default -> new String[] {"Recorded", "gold"};
        };
    }

    /** One weight in the order the truck met the bridges: what, how much, and where and when. */
    private static Map<String, Object> tile(String what, BigDecimal kg, String bridge, OffsetDateTime at, String weight, Tickets.TicketView t) {
        Map<String, Object> w = new HashMap<>();
        w.put("what", what);
        w.put("kg", Waybills.kg(kg));
        String where = bridge(bridge, kg != null, t, weight);
        w.put("where", kg == null ? "To come at the " + where.toLowerCase(Locale.ROOT)
                : at == null ? where : where + " · " + CLOCK.format(gmt(at)) + " GMT");
        return w;
    }

    /** Each pass over a bridge, as the ticket's table lists them: when, where, what it weighed, how and by whom. */
    private static List<Map<String, Object>> passes(Tickets.TicketView t, boolean dispatch) {
        List<Map<String, Object>> out = new ArrayList<>();
        String[] order = dispatch ? new String[] {"tare", "gross"} : new String[] {"gross", "tare"};
        for (String w : order) {
            boolean gross = "gross".equals(w);
            BigDecimal kg = gross ? t.grossKg() : t.tareKg();
            if (kg == null) {
                continue;
            }
            OffsetDateTime at = gross ? t.grossAt() : t.tareAt();
            if (at == null) {
                at = t.weighedAt();
            }
            String source = gross ? t.grossSource() : t.tareSource();
            if (source == null) {
                source = t.source();
            }
            Map<String, Object> p = new HashMap<>();
            p.put("n", out.size() + 1);
            p.put("when", at == null ? "Not recorded" : SHORT_DAY.format(gmt(at)) + ", " + CLOCK.format(gmt(at)) + " GMT");
            p.put("bridge", bridge(gross ? t.grossBridge() : t.tareBridge(), true, t, w));
            p.put("what", gross ? "Loaded" : "Empty");
            p.put("kg", Waybills.kg(kg));
            p.put("how", "MANUAL".equals(source) ? "By hand" : "Scale");
            String by = gross ? t.grossBy() : t.tareBy();
            p.put("by", by != null ? by : t.operatorName() != null ? t.operatorName() : "—");
            p.put("number", out.size() == 1 && t.secondTicketNo() != null ? t.secondTicketNo() : null);
            out.add(p);
        }
        return out;
    }

    private static String bridge(String said, boolean taken, Tickets.TicketView t, String weight) {
        if ("ENTRY".equals(said)) {
            return "Entry weighbridge";
        }
        if ("EXIT".equals(said)) {
            return "Exit weighbridge";
        }
        if (taken) {
            return t.scaleName() != null ? t.scaleName() : "Weighbridge";
        }
        // A weight still to come is taken where that weight always is: a cement truck leaves loaded over the exit bridge.
        boolean exit = "DISPATCH".equals(t.operation()) == "gross".equals(weight);
        return exit ? "Exit weighbridge" : "Entry weighbridge";
    }

    /** What the truck was weighed for, as label and value pairs (mono for numbers people copy). */
    private List<Map<String, Object>> facts(Tickets.TicketView t, boolean dispatch) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (dispatch) {
            fact(out, "Customer", t.customerName(), false);
            fact(out, "Product", t.product(), false);
            fact(out, "Order", t.orderNo(), true);
            fact(out, "Loading slip", t.slipNo(), true);
            if (t.slipId() != null) {
                jdbc.sql("SELECT quantity, bags_loaded, uom FROM sales.loading_slips WHERE id = :id").param("id", t.slipId())
                        .query().listOfRows().forEach(r -> fact(out, r.get("bags_loaded") != null ? "Loaded" : "On the slip",
                                Waybills.quantity((BigDecimal) (r.get("bags_loaded") != null ? r.get("bags_loaded") : r.get("quantity")),
                                        (String) r.get("uom")), false));
            }
        } else {
            fact(out, t.apptNo() != null ? "Company trip" : "Supplier", t.apptNo() != null
                    ? t.apptNo() + (t.supplierName() != null ? " · from " + t.supplierName() : "") : t.supplierName(), false);
            fact(out, "Material", t.material(), false);
            fact(out, "Supplier's waybill", t.waybillNo() == null ? null
                    : t.waybillNo() + (t.waybillKg() != null ? " · " + Waybills.kg(t.waybillKg()) + " kg" : ""), true);
            // A void takes the material back out of the store, so a void copy doesn't say it went in.
            fact(out, "Into the store", t.receivedKg() == null || t.voidedAt() != null ? null : Waybills.kg(t.receivedKg()) + " kg", false);
        }
        fact(out, "Driver", t.driverName() == null ? null : t.driverName() + (t.driverPhone() != null ? " · " + t.driverPhone() : ""), false);
        fact(out, "Gate pass", t.gatePassNo(), true);
        return out;
    }

    private static void fact(List<Map<String, Object>> out, String k, String v, boolean mono) {
        if (v != null && !v.isBlank()) {
            out.add(Map.of("k", k, "v", v, "mono", mono));
        }
    }

    /** A weight logged by hand says so, with who, why and who authorised it. */
    private static String manual(Tickets.TicketView t) {
        if (t.reviewStatus() == null && !"MANUAL".equals(t.source())) {
            return null;
        }
        String what = !"SCALE".equals(t.source()) ? "Weights"
                : "MANUAL".equals(t.grossSource()) ? "Loaded weight" : "MANUAL".equals(t.tareSource()) ? "Empty weight" : "Weights";
        return what + " entered by hand by " + (t.operatorName() != null ? t.operatorName() : "the operator")
                + (t.reason() != null && !t.reason().isBlank() ? ": " + t.reason().strip() : "")
                + (t.supervisor() != null && !t.supervisor().isBlank() ? ". Authorised by " + t.supervisor().strip() : "") + ".";
    }

    /** The net against the slip, judged by the same tolerance that decided whether the load was billed or held. */
    private Map<String, Object> slipCheck(Tickets.TicketView t, BigDecimal net) {
        if (t.expectedKg() == null || t.expectedKg().signum() <= 0) {
            return null;
        }
        BigDecimal limit = settings.decimal(SettingKey.SALES_WEIGHT_TOLERANCE);
        return check("On the loading slip", net, t.expectedKg(), limit, "Matches the slip");
    }

    /** The net against the weight on the supplier's own waybill, when the driver brought one. */
    private Map<String, Object> supplierCheck(Tickets.TicketView t, BigDecimal net) {
        if (t.waybillKg() == null || t.waybillKg().signum() <= 0) {
            return null;
        }
        return check("On the supplier's waybill", net, t.waybillKg(), null, "Matches the supplier's waybill");
    }

    private static Map<String, Object> check(String against, BigDecimal net, BigDecimal expected, BigDecimal limit, String same) {
        BigDecimal diff = net.subtract(expected);
        BigDecimal pct = diff.abs().multiply(new BigDecimal("100")).divide(expected, 2, RoundingMode.HALF_UP);
        String sign = diff.signum() > 0 ? "+" : diff.signum() < 0 ? "-" : "";
        String verdict;
        String tone;
        if (diff.signum() == 0) {
            verdict = same;
            tone = "good";
        } else if (limit != null) {
            boolean inside = pct.compareTo(limit) <= 0;
            verdict = (inside ? "Within the " : "Outside the ") + limit.stripTrailingZeros().toPlainString() + "% allowed";
            tone = inside ? "good" : "warn";
        } else {
            verdict = diff.signum() < 0 ? "Less than declared" : "More than declared";
            tone = diff.signum() < 0 ? "warn" : "good";
        }
        return Map.of("against", against, "expected", Waybills.kg(expected) + " kg",
                "difference", sign + Waybills.kg(diff.abs()) + " kg" + (diff.signum() == 0 ? "" : " (" + pct.stripTrailingZeros().toPlainString() + "%)"),
                "verdict", verdict, "tone", tone);
    }

    /* ------------------------------------------------------------------ the barcode */

    /**
     * The weighing number as Code 128 bars, for a hand scanner at the gate or the stores: each run of bars or spaces as a
     * width in points, drawn as table cells so the bars stay sharp at any zoom. Empty when the number can't be encoded.
     */
    static List<Map<String, Object>> bars(String text) {
        boolean[] code = encode(text);
        List<Map<String, Object>> out = new ArrayList<>();
        int i = 0;
        while (i < code.length) {
            boolean on = code[i];
            int j = i;
            while (j < code.length && code[j] == on) {
                j++;
            }
            out.add(Map.of("w", pt(j - i), "on", on));
            i = j;
        }
        return out;
    }

    static String barcodeWidth(String text) {
        return pt(encode(text).length);
    }

    private static boolean[] encode(String text) {
        try {
            return text == null || text.isBlank() ? new boolean[0] : new Code128Writer().encode(text);
        } catch (IllegalArgumentException e) {
            return new boolean[0];
        }
    }

    private static String pt(int modules) {
        return String.format(Locale.ROOT, "%.2fpt", modules * MODULE_PT);
    }

    private static OffsetDateTime gmt(OffsetDateTime at) {
        return at.withOffsetSameInstant(ZoneOffset.UTC);
    }

    /** FINAL, PROVISIONAL or VOID; when the ticket was issued; why it isn't final; the file's name. */
    public record State(String standing, OffsetDateTime issuedAt, String note, String fileName) {
    }
}
