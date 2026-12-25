package com.pms.finance.weighbridge.internal;

import com.pms.finance.platform.Amounts;
import com.pms.finance.documents.DocumentsApi;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.settings.SettingKey;
import com.pms.finance.platform.settings.SettingsService;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The waybill a weighed truck leaves with: four labelled copies of one document (customer or supplier, driver, gate or
 * stores, office). It is built around the weighing, as a weighbridge ticket is: each weight with its bridge, time and
 * operator, the net in figures and spelled out digit by digit, and the net against the slip or the supplier's own
 * waybill. The seals on a bulk load and the driver's licence are entered before it is first printed; after that the
 * waybill is stored and every print returns the same document.
 */
@Service
@Transactional
public class Waybills implements DocumentsApi.StatusSource, DocumentsApi.Reprinter {
    private static final Pattern SEAL_SPLIT = Pattern.compile("[\\s,;/]+");

    private final Tickets tickets;
    private final DocumentsApi documents;
    private final JdbcClient jdbc;
    private final AuditService audit;
    private final SettingsService settings;
    public Waybills(Tickets tickets, DocumentsApi documents, JdbcClient jdbc, AuditService audit, SettingsService settings) {
        this.tickets=tickets; this.documents=documents; this.jdbc=jdbc; this.audit=audit; this.settings=settings;
    }

    /** Whether the truck's waybill can be printed, whether it has been, and the seals and licence it carries. */
    @Transactional(readOnly = true)
    public WaybillState state(UUID id) {
        var t=tickets.get(id);
        var printed=documents.latest("WAYBILL", id);
        return new WaybillState(ready(t), printed.isPresent(), printed.map(DocumentsApi.StoredDocument::createdAt).orElse(null), bulk(t),
                t.sealNos(), t.driverLicence());
    }

    /** Records the seals and the driver's licence; refused once the waybill has been printed with other values. */
    public WaybillState details(UUID id, WaybillDetails in) {
        lock(id);
        var t=tickets.get(id);
        requireReady(t);
        String seals=seals(in == null ? null : in.sealNos());
        String licence=licence(in == null ? null : in.driverLicence());
        if (documents.latest("WAYBILL", id).isPresent()) {
            if (!Objects.equals(seals, t.sealNos()) || !Objects.equals(licence, t.driverLicence())) {
                throw new BusinessRuleException("WAYBILL_PRINTED", "This waybill has already been printed, so its seals and licence can't change.");
            }
            return state(id);
        }
        tickets.waybillDetails(id, seals, licence);
        return state(id);
    }

    public byte[] pdf(UUID id) {
        lock(id);
        var t=tickets.get(id);
        requireReady(t);
        var previous=documents.latest("WAYBILL", id);
        if(previous.isPresent()) return documents.content(previous.get().id());
        var doc=print(t, java.util.Optional.empty());
        audit.record("weighbridge.waybill_printed","weighbridge_ticket",id,null,Map.of("documentId",doc.id()));
        return documents.content(doc.id());
    }

    @Override public boolean reprints(String type) {return supports(type);}

    /** The waybill in the current design, as a new version keeping its check code; the earlier file stays as issued. */
    @Override
    @org.springframework.transaction.annotation.Transactional
    public void reprint(String type, UUID id) {
        lock(id);
        var t=tickets.get(id);
        requireReady(t);
        print(t, documents.latest("WAYBILL", id));
    }

    private DocumentsApi.StoredDocument print(Tickets.TicketView t, java.util.Optional<DocumentsApi.StoredDocument> previous) {
        UUID id=t.id();
        boolean dispatch="DISPATCH".equals(t.operation());
        Map<String,Object> model=new HashMap<>();
        model.put("title", dispatch ? "Delivery waybill" : "Material receipt waybill");
        model.put("number", "WB-"+t.ticketNo());model.put("ticket",t);
        model.put("origin", dispatch ? "Golden Cement Ghana Ltd. · Tsopoli plant" : t.supplierName());
        model.put("consignee", dispatch ? t.customerName() : "Golden Cement Ghana Ltd. · Tsopoli plant");
        model.put("destination", dispatch ? "Customer collection" : "Tsopoli plant");
        model.put("quantity", "Measured net weight");
        model.put("bulk", bulk(t));
        model.put("copies", dispatch ? List.of("Customer copy", "Driver copy", "Gate copy", "Office copy")
                : List.of("Supplier copy", "Driver copy", "Stores copy", "Office copy"));
        // In the order the truck met the bridges: a cement truck comes in empty and leaves loaded, a supplier's the other way.
        var tare=weighing("Empty", "Tare", t.tareKg(), t.tareBridge(), t.tareAt(), t.tareBy(), t.tareSource(), t);
        var gross=weighing("Loaded", "Gross", t.grossKg(), t.grossBridge(), t.grossAt(), t.grossBy(), t.grossSource(), t);
        model.put("weighings", dispatch ? List.of(tare, gross) : List.of(gross, tare));
        model.put("netKg", kg(t.netKg()));
        model.put("netTonnes", Amounts.quantityText(t.netKg().divide(new BigDecimal("1000"), 3, RoundingMode.HALF_UP)) + " tonnes");
        model.put("netWords", digitsInWords(t.netKg()));
        model.put("netWhat", dispatch ? "Net cement" : "Net " + (t.material() == null ? "material" : t.material().toLowerCase(Locale.ROOT)));
        OffsetDateTime firstAt=dispatch ? t.tareAt() : t.grossAt(), secondAt=dispatch ? t.grossAt() : t.tareAt();
        model.put("between", firstAt != null && secondAt != null && !secondAt.isBefore(firstAt) ? duration(Duration.between(firstAt, secondAt)) : null);
        model.put("check", dispatch ? slipCheck(t) : supplierCheck(t));
        model.put("weighingNos", t.secondTicketNo() == null ? t.ticketNo() : t.ticketNo() + " · " + t.secondTicketNo());
        String operator=dispatch ? t.grossBy() : t.tareBy();
        model.put("operator", operator != null ? operator : t.operatorName());
        if(t.slipId()!=null) {
            jdbc.sql("SELECT s.quantity, s.bags_loaded, s.uom, s.sku, coalesce(d.address,'Customer collection') AS destination FROM sales.loading_slips s JOIN sales.orders o ON o.id=s.order_id LEFT JOIN sales.delivery_sites d ON d.id=coalesce(s.site_id, CASE WHEN o.collection='DELIVERY' THEN o.site_id END) WHERE s.id=:id")
                    .param("id", t.slipId()).query().listOfRows().forEach(r -> {
                        model.put("destination",r.get("destination"));
                        model.put("quantity",quantity((BigDecimal)(r.get("bags_loaded")!=null?r.get("bags_loaded"):r.get("quantity")),(String)r.get("uom")));
                    });
        }
        String token=previous.map(DocumentsApi.StoredDocument::verifyToken).orElseGet(Ids::newToken);
        return documents.render(new DocumentsApi.RenderRequest("WAYBILL",id,"WB-"+t.ticketNo(),"waybill",model,token,null,
                new DocumentsApi.Verification("WAYBILL","WB-"+t.ticketNo(),t.weighedAt().toLocalDate(),
                        dispatch?t.customerName():t.supplierName(),null,null),previous.isPresent()));
    }

    private static final DateTimeFormatter DAY=DateTimeFormatter.ofPattern("EEE d MMM yyyy", Locale.UK);
    private static final DateTimeFormatter CLOCK=DateTimeFormatter.ofPattern("HH:mm", Locale.UK);

    /** One weight as the certificate prints it: what the truck carried, the weight, and where, when and by whom. */
    private static Map<String,Object> weighing(String state, String term, BigDecimal weight, String bridge, OffsetDateTime at, String by,
                                               String source, Tickets.TicketView t) {
        Map<String,Object> w=new HashMap<>();
        w.put("state", state); w.put("term", term); w.put("kg", kg(weight));
        w.put("bridge", "ENTRY".equals(bridge) ? "Entry weighbridge" : "EXIT".equals(bridge) ? "Exit weighbridge" : t.scaleName() != null ? t.scaleName() : "Weighbridge");
        OffsetDateTime gmt=at == null ? null : at.withOffsetSameInstant(ZoneOffset.UTC);
        w.put("day", gmt == null ? null : DAY.format(gmt));
        w.put("time", gmt == null ? null : CLOCK.format(gmt) + " GMT");
        w.put("by", by);
        w.put("how", "MANUAL".equals(source) ? "Entered by hand" : "SCALE".equals(source) ? "From the scale" : null);
        return w;
    }

    /** The net against the slip, judged by the same tolerance that decided whether the load was billed or held. */
    private Map<String,Object> slipCheck(Tickets.TicketView t) {
        if (t.expectedKg() == null || t.expectedKg().signum() <= 0) return null;
        BigDecimal diff=t.netKg().subtract(t.expectedKg());
        BigDecimal pct=diff.abs().multiply(new BigDecimal("100")).divide(t.expectedKg(), 2, RoundingMode.HALF_UP);
        BigDecimal limit=settings.decimal(SettingKey.SALES_WEIGHT_TOLERANCE);
        String verdict=diff.signum() == 0 ? "Matches the slip"
                : pct.compareTo(limit) <= 0 ? "Within the " + plain(limit) + "% allowed"
                : "Over the " + plain(limit) + "% allowed, released by the sales manager";
        return Map.of("against", "On the loading slip", "expected", kg(t.expectedKg()), "difference", signedKg(diff) + (diff.signum() == 0 ? "" : " (" + plain(pct) + "%)"),
                "verdict", verdict, "tone", pct.compareTo(limit) <= 0 ? "good" : "warn");
    }

    /** The net against the weight on the supplier's own waybill, when the driver brought one. */
    private static Map<String,Object> supplierCheck(Tickets.TicketView t) {
        if (t.waybillKg() == null || t.waybillKg().signum() <= 0) return null;
        BigDecimal diff=t.netKg().subtract(t.waybillKg());
        BigDecimal pct=diff.abs().multiply(new BigDecimal("100")).divide(t.waybillKg(), 2, RoundingMode.HALF_UP);
        return Map.of("against", "On the supplier's waybill", "expected", kg(t.waybillKg()),
                "difference", signedKg(diff) + (diff.signum() == 0 ? "" : " (" + plain(pct) + "%)"),
                "verdict", diff.signum() == 0 ? "Matches the supplier's waybill" : diff.signum() < 0 ? "Less than the supplier declared" : "More than the supplier declared",
                "tone", diff.signum() < 0 ? "warn" : "good");
    }

    /** 30000 becomes THREE ZERO ZERO ZERO ZERO, as weighbridge tickets spell the net so it can't be altered by hand. */
    static String digitsInWords(BigDecimal kg) {
        String[] names={"ZERO", "ONE", "TWO", "THREE", "FOUR", "FIVE", "SIX", "SEVEN", "EIGHT", "NINE"};
        String digits=kg.setScale(0, RoundingMode.HALF_UP).abs().toPlainString();
        return String.join(" ", digits.chars().mapToObj(c -> names[c - '0']).toList()) + " KILOGRAMS";
    }

    /** "1 h 46 min", "2 days 3 h", "under a minute". */
    static String duration(Duration d) {
        long minutes=d.toMinutes();
        if (minutes < 1) return "under a minute";
        long days=minutes / 1440, hours=minutes % 1440 / 60, rest=minutes % 60;
        if (days > 0) return days + (days == 1 ? " day" : " days") + (hours > 0 ? " " + hours + " h" : "");
        return hours > 0 ? hours + " h" + (rest > 0 ? " " + rest + " min" : "") : rest + " min";
    }

    static String kg(BigDecimal value) {
        return value == null ? null : String.format(Locale.UK, "%,d", value.setScale(0, RoundingMode.HALF_UP).longValueExact());
    }

    private static String signedKg(BigDecimal value) {
        return (value.signum() > 0 ? "+" : value.signum() < 0 ? "-" : "") + kg(value.abs()) + " kg";
    }

    private static String plain(BigDecimal value) {
        return value.stripTrailingZeros().toPlainString();
    }

    @Override public boolean supports(String type) {return "WAYBILL".equals(type);}
    @Override public java.util.Optional<String> status(String type, UUID id) {
        return jdbc.sql("SELECT CASE WHEN voided_at IS NOT NULL THEN 'VOID' ELSE outcome END FROM weighbridge.tickets WHERE id=:id").param("id",id).query(String.class).optional();
    }

    private void lock(UUID id) {
        jdbc.sql("SELECT id FROM weighbridge.tickets WHERE id=:id FOR UPDATE").param("id", id).query(UUID.class).single();
    }

    private static boolean ready(Tickets.TicketView t) {
        return t.voidedAt()==null && t.grossKg()!=null && t.tareKg()!=null && t.netKg()!=null && t.netKg().signum()>0
                && (!"DISPATCH".equals(t.operation()) || "DISPATCHED".equals(t.outcome())) && !"REJECTED".equals(t.reviewStatus());
    }

    private static void requireReady(Tickets.TicketView t) {
        if (!ready(t)) {
            throw new BusinessRuleException("WAYBILL_NOT_READY", "Complete both weights and clear the truck before printing its waybill.");
        }
    }

    /** Cement out loose, in a tanker: the load that carries seals. */
    private boolean bulk(Tickets.TicketView t) {
        if (!"DISPATCH".equals(t.operation()) || t.slipId()==null) return false;
        return jdbc.sql("SELECT uom FROM sales.loading_slips WHERE id=:id").param("id", t.slipId()).query(String.class).optional()
                .map(u -> !"BAG".equals(u)).orElse(false);
    }

    /** One seal number per word, upper case, comma separated. */
    static String seals(String text) {
        if (text == null || text.isBlank()) return null;
        String joined=String.join(", ", SEAL_SPLIT.splitAsStream(text.strip().toUpperCase(Locale.ROOT)).filter(s -> !s.isEmpty()).distinct().toList());
        if (joined.length() > 200) throw new BusinessRuleException("SEALS_TOO_LONG", "Enter at most 200 characters of seal numbers.");
        return joined;
    }

    static String licence(String text) {
        if (text == null || text.isBlank()) return null;
        String v=text.strip().toUpperCase(Locale.ROOT).replaceAll("\\s+", " ");
        if (v.length() > 40) throw new BusinessRuleException("LICENCE_TOO_LONG", "Enter the driver's licence number as printed, at most 40 characters.");
        return v;
    }

    /** 600 bags, 30 tonnes. */
    static String quantity(BigDecimal amount, String uom) {
        if (amount == null) return "Measured net weight";
        String n=Amounts.quantityText(amount);
        return switch (uom == null ? "" : uom) {
            case "BAG" -> n + (amount.compareTo(BigDecimal.ONE)==0 ? " bag" : " bags");
            case "TONNE" -> n + (amount.compareTo(BigDecimal.ONE)==0 ? " tonne" : " tonnes");
            case "KG" -> n + " kg";
            default -> n + " " + uom.toLowerCase(Locale.ROOT);
        };
    }

    public record WaybillDetails(String sealNos, String driverLicence) {
    }

    public record WaybillState(boolean ready, boolean printed, OffsetDateTime printedAt, boolean bulk, String sealNos, String driverLicence) {
    }
}
