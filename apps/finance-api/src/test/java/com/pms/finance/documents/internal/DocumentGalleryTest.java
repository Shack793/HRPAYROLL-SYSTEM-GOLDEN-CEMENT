package com.pms.finance.documents.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.thymeleaf.context.Context;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.templatemode.TemplateMode;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;

/**
 * Every Golden Cement document template, rendered with sample data the way {@link DocumentService} renders it. Each must
 * make a PDF; the files land in target/document-gallery for a look (pdftoppm -png -r 110 file.pdf out).
 */
class DocumentGalleryTest {

    private static SpringTemplateEngine engine;
    private static final Path OUT = Path.of("target/document-gallery");

    @BeforeAll
    static void engine() throws Exception {
        ClassLoaderTemplateResolver resolver = new ClassLoaderTemplateResolver();
        resolver.setPrefix("templates/");
        resolver.setSuffix(".html");
        resolver.setTemplateMode(TemplateMode.HTML);
        resolver.setCharacterEncoding("UTF-8");
        engine = new SpringTemplateEngine();
        engine.setTemplateResolver(resolver);
        Files.createDirectories(OUT);
    }

    static List<String> templates() {
        return List.of("receipt", "invoice", "invoice-paid", "proforma", "sales-order", "loading-slip", "waybill", "credit-note",
                "remittance", "statement", "appointment-pass", "allocation-closeout");
    }

    @ParameterizedTest
    @MethodSource("templates")
    void everyDocumentPrints(String sample) throws Exception {
        Map<String, Object> model = new HashMap<>(sample(sample));
        String template = (String) model.remove("_template");
        model.put("company", company());
        model.put("words", DocumentService.WORDS);
        String url = "https://gc3.example/verify/a77440dc366cecc2ff59989b8abc1c98";
        model.put("verifyUrl", url);
        model.put("qr", DocumentService.qrDataUri(url));
        String html = engine.process("documents/" + template, new Context(Locale.UK, model));
        byte[] pdf = DocumentService.toPdf(html);
        assertThat(new String(pdf, 0, 5)).isEqualTo("%PDF-");
        Files.write(OUT.resolve(sample + ".pdf"), pdf);
    }

    private static Map<String, Object> company() {
        Map<String, Object> c = new HashMap<>();
        c.put("logo", DocumentService.pngDataUri("brand/golden-cement-letterhead.png"));
        c.put("watermark", DocumentService.WATERMARK);
        c.put("name", "Golden Cement Ghana Ltd.");
        c.put("tin", "37829400422");
        c.put("vatNumber", "83930427");
        c.put("address", "Tsopoli Manufacturing Plant, Ghana");
        c.put("phone", "+233 30 3728 38729");
        c.put("email", "accounts@goldencement.gh.com");
        c.put("bankDetails", "GCB Bank · Tema Main · 6203828402 34");
        return c;
    }

    private static BigDecimal d(String v) {
        return new BigDecimal(v);
    }

    private static Map<String, Object> m(Object... kv) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            out.put((String) kv[i], kv[i + 1]);
        }
        return out;
    }

    private static final Map<String, Object> CUSTOMER = m("name", "Sunyani Agro & Hardware", "code", "CUS-00008", "tin", "C0039088234",
            "address", "Plot 14, Kumasi Road, Sunyani", "termsDays", 30, "id", "c", "tradeName", "Sunyani Building Centre",
            "gpsAddress", "BS-0012-3456");

    private static Map<String, Object> sample(String name) {
        return switch (name) {
            case "receipt" -> m("_template", "receipt", "title", "Official receipt",
                    "receipt", m("receiptNo", "GCGL-RCT-2026-001026", "payerName", "Sunyani Agro & Hardware", "method", "BANK_TRANSFER",
                            "reference", "FT26656818886", "cashierName", "Akosua Boateng", "amount", d("150060.00"), "whtAmount", d("0"),
                            "whtCertificateNo", null, "vatWithheldAmount", d("0"), "vatWithholdingCertificateNo", null,
                            "settledAmount", d("150060.00"), "status", "POSTED"),
                    "customer", CUSTOMER,
                    "allocations", List.of(m("invoice_no", "GCGL-INV-2026-003883", "invoice_date", "2026-11-28", "order_ref", "SO-2026-003012",
                            "tonnes", d("74.96"), "amount", d("150060.00"))),
                    "unapplied", d("0"), "receiptDate", LocalDate.of(2026, 12, 9));
            case "invoice", "invoice-paid" -> {
                boolean paid = name.equals("invoice-paid");
                yield m("_template", "invoice", "title", "Tax invoice",
                        "invoice", m("invoiceNo", "GCGL-INV-2026-003883", "kind", "TAX_INVOICE", "invoiceDate", LocalDate.of(2026, 11, 28),
                                "dueDate", LocalDate.of(2026, 12, 28), "subtotal", d("125100.00"), "total", d("150060.00"),
                                "paidTotal", paid ? d("150060.00") : d("50000.00"), "creditedTotal", d("0"),
                                "balance", paid ? d("0.00") : d("100060.00")),
                        "customer", CUSTOMER, "validUntil", null, "orderRef", "SO-2026-003012", "tonnes", d("74.960"),
                        "lines", List.of(
                                m("description", "Cement CEM II/B-L 32.5R, 50 kg bag · DN-2026-000412", "sourceRef", "DN-412", "tonnes", d("30"),
                                        "quantity", d("600"), "uom", "BAG", "unitPrice", d("72.00"), "net", d("43200.00")),
                                m("description", "Cement CEM I 52.5N, bulk · DN-2026-000413", "sourceRef", "DN-413", "tonnes", d("44.96"),
                                        "quantity", d("44.960"), "uom", "TONNE", "unitPrice", d("1821.18"), "net", d("81900.00"))),
                        "weighbridge", Map.of("DN-412", "Truck GT 8812-21 · weighbridge ticket WB-2026-000731 · cement 30,010 kg net",
                                "DN-413", "Truck GR 4521-22 · weighbridge ticket WB-2026-000733 · cement 44,960 kg net"),
                        "notes", "Collected at Tsopoli.", "issuedBy", "Abena Asante", "evatReference", "SANDBOX-EVAT-2026-118822",
                        "evatSignature", "a1f9 22c0 7be1 90aa 4d12", "sandbox", true,
                        "taxes", List.of(m("component", "VAT", "rate", d("15"), "amount", d("18765.00")),
                                m("component", "NHIL", "rate", d("2.5"), "amount", d("3127.50")),
                                m("component", "GETFund levy", "rate", d("2.5"), "amount", d("3067.50"))));
            }
            case "proforma" -> m("_template", "invoice", "title", "Pro-forma invoice",
                    "invoice", m("invoiceNo", "PF-2026-000212", "kind", "PROFORMA", "invoiceDate", LocalDate.of(2026, 12, 9),
                            "dueDate", null, "subtotal", d("62650.00"), "total", d("75180.00"), "paidTotal", d("0"),
                            "creditedTotal", d("0"), "balance", d("75180.00")),
                    "customer", CUSTOMER, "validUntil", LocalDate.of(2026, 12, 16), "orderRef", null, "tonnes", d("35"),
                    "lines", List.of(m("description", "Cement CEM I 52.5N, bulk", "sourceRef", null, "tonnes", d("35"),
                            "quantity", d("35.000"), "uom", "TONNE", "unitPrice", d("1790.00"), "net", d("62650.00"))),
                    "weighbridge", Map.of(), "notes", null, "evatReference", null, "evatSignature", null, "sandbox", false,
                    "taxes", List.of(m("component", "VAT", "rate", d("15"), "amount", d("12530.00"))));
            case "sales-order" -> m("_template", "sales-order", "title", "Pro-forma invoice", "approved", true,
                    "order", m("orderNo", "SO-2026-003046", "siteName", null, "siteAddress", null, "collection", "PICKUP",
                            "loadingPoint", 2, "trucks", 2, "tonnes", d("65.000"), "priceValidUntil", LocalDate.of(2026, 12, 16),
                            "notes", "Driver collects after 2 pm.", "status", "CONFIRMED", "paymentMethod", "WALLET",
                            "net", d("106450.00"), "tax", d("21290.00"), "total", d("127740.00")),
                    "customer", m("name", "Tema Depot Distributors", "code", "CUS-00002", "tin", "C0021188410"),
                    "day", LocalDate.of(2026, 12, 9), "payment", "Wallet", "status", "Confirmed",
                    "lines", List.of(
                            m("description", "Cement CEM I 52.5N, bulk", "quantity", d("35.000"), "uom", "TONNE", "unitPrice", d("1790.00"), "net", d("62650.00")),
                            m("description", "Cement CEM II/A-L 42.5R, 50 kg bag", "quantity", d("600"), "uom", "BAG", "unitPrice", d("73.00"), "net", d("43800.00"))),
                    "plannedTrucks", List.of(),
                    "weighbridge", List.of(m("vehicleReg", "GT 8812-21", "slipNo", "LS-2026-000777", "weighbridgeTicket", "WB-2026-000731",
                            "tareKg", d("15020"), "grossKg", d("50010"), "netKg", d("34990"), "status", "DISPATCHED")));
            case "loading-slip" -> m("_template", "loading-slip", "title", "Loading slip",
                    "slip", m("slipNo", "LS-2026-000777", "tonnes", d("30.000"), "vehicleReg", "GR 4521-22", "driverName", "Kofi Asante",
                            "driverPhone", "024 412 9981", "loadingPoint", 2, "orderNo", "SO-2026-003046", "truckSeq", 1,
                            "siteName", null, "siteAddress", null),
                    "released", true, "releasedBy", null, "releasedAt", null, "automatic", true, "pickupAt", null,
                    "quantity", "600 bags", "product", "Cement CEM II/A-L 42.5R, 50 kg bag",
                    "customer", m("name", "Tema Depot Distributors", "code", "CUS-00002"), "day", LocalDate.of(2026, 12, 9), "trucks", 2);
            case "waybill" -> m("_template", "waybill", "title", "Delivery waybill", "number", "WB-WB-2026-000731",
                    "copies", List.of("Customer copy", "Driver copy", "Gate copy", "Office copy"),
                    "origin", "Golden Cement Ghana Ltd. · Tsopoli plant", "consignee", "Tema Depot Distributors",
                    "destination", "Customer collection", "bulk", false, "quantity", "600 bags",
                    "weighings", List.of(
                            m("state", "Empty", "term", "Tare", "kg", "15,020", "bridge", "Entry weighbridge", "day", "Wed 9 Dec 2026",
                                    "time", "10:44 GMT", "by", "Yaw Mensah", "how", "From the scale"),
                            m("state", "Loaded", "term", "Gross", "kg", "45,030", "bridge", "Exit weighbridge", "day", "Wed 9 Dec 2026",
                                    "time", "12:30 GMT", "by", "Yaw Mensah", "how", "From the scale")),
                    "netKg", "30,010", "netTonnes", "30.01 tonnes", "netWords", "THREE ZERO ZERO ONE ZERO KILOGRAMS", "netWhat", "Net cement",
                    "between", "1 h 46 min", "weighingNos", "WB-2026-000731", "operator", "Yaw Mensah",
                    "check", m("against", "On the loading slip", "expected", "30,000", "difference", "+10 kg (0.03%)",
                            "verdict", "Within the 0.5% allowed", "tone", "good"),
                    "ticket", m("weighedAt", LocalDateTime.of(2026, 12, 9, 10, 42), "vehicleReg", "GT 8812-21", "trailerNo", null,
                            "driverName", "Kofi Asante", "driverPhone", "024 412 9981", "driverLicence", null, "sealNos", null,
                            "orderNo", "SO-2026-003046", "slipNo", "LS-2026-000777", "ticketNo", "WB-2026-000731", "invoiceNo", "GCGL-INV-2026-003883",
                            "scaleName", "Exit bridge", "source", "SCALE", "product", "Cement CEM II/A-L 42.5R, 50 kg bag", "material", null,
                            "operation", "DISPATCH", "waybillNo", null, "apptNo", null, "gatePassNo", "GP-2026-000412",
                            "grossKg", d("45030"), "tareKg", d("15020"), "netKg", d("30010")));
            case "credit-note" -> m("_template", "credit-note", "title", "Credit note",
                    "cn", m("cn_no", "CN-2026-000044", "invoice_no", "GCGL-INV-2026-003883", "invoice_date", "2026-11-28",
                            "decided_name", "Ama Owusu", "reason", "12 bags damaged in transit, returned at the gate.",
                            "net_amount", d("864.00"), "total", d("1036.80"), "kind", "PARTIAL"),
                    "customer", CUSTOMER, "taxes", List.of(m("component", "VAT", "amount", "129.60"), m("component", "NHIL", "amount", "21.60"),
                            m("component", "GETFund levy", "amount", "21.60")), "cnDate", LocalDate.of(2026, 12, 9));
            case "remittance" -> m("_template", "remittance", "title", "Payment advice", "batch", m("undone_at", null),
                    "batchNo", "RA-2026-000118", "customer", CUSTOMER, "amount", d("88400.00"), "adviceDate", LocalDate.of(2026, 12, 9),
                    "creditLeft", d("1250.00"), "by", "Applied by Akosua Boateng",
                    "lines", List.of(
                            m("invoice_no", "INV-2026-003790", "invoice_date", "12 Nov 2026", "due_date", "12 Dec 2026", "source_receipt_no", "RCT-2026-000981",
                                    "total", d("43200.00"), "amount", d("43200.00"), "balance_now", d("0")),
                            m("invoice_no", "INV-2026-003812", "invoice_date", "18 Nov 2026", "due_date", "18 Dec 2026", "source_receipt_no", null,
                                    "total", d("75180.00"), "amount", d("45200.00"), "balance_now", d("29980.00"))));
            case "statement" -> {
                List<Map<String, Object>> lines = new ArrayList<>();
                BigDecimal balance = d("12400.00");
                BigDecimal charges = d("0"), paid = d("0"), wht = d("0"), vat = d("0");
                for (int i : IntStream.range(0, 46).toArray()) {
                    boolean charge = i % 3 != 2;
                    LocalDate on = LocalDate.of(2026, 10, 1).plusDays(i * 2L);
                    if (charge) {
                        BigDecimal amount = d("43200.00").add(d(String.valueOf(i * 115)));
                        balance = balance.add(amount);
                        charges = charges.add(amount);
                        lines.add(m("date", on, "docNo", "INV-2026-00" + (3700 + i), "description", "Invoice · 30.00 t of cement",
                                "debit", amount, "credit", d("0"), "balance", balance));
                        continue;
                    }
                    // A payment from a withholding customer: cash, then the WHT and VAT it withheld, on the same receipt.
                    String rct = "RCT-2026-000" + (900 + i);
                    for (Object[] part : new Object[][] {
                            {"Payment · bank transfer FT" + (55100 + i), d("55000.00")},
                            {"WHT deducted · certificate WHT-" + (700 + i), d("1500.00")},
                            {"VAT withheld · certificate VWH-" + (300 + i), d("3500.00")}}) {
                        BigDecimal amount = (BigDecimal) part[1];
                        balance = balance.subtract(amount);
                        lines.add(m("date", on, "docNo", rct, "description", part[0], "debit", d("0"), "credit", amount, "balance", balance));
                    }
                    paid = paid.add(d("55000.00"));
                    wht = wht.add(d("1500.00"));
                    vat = vat.add(d("3500.00"));
                }
                yield m("_template", "statement", "title", "Statement of account",
                        "s", m("from", LocalDate.of(2026, 10, 1), "to", LocalDate.of(2026, 12, 9), "customer", CUSTOMER, "opening", d("12400.00"),
                                "closing", balance, "overdue", d("43315.00"), "credit", d("0"), "lines", lines,
                                "ageing", m("current", d("88400.00"), "d30", d("43315.00"), "d60", d("0"), "d90", d("0"), "over90", d("0")),
                                "period", m("charges", charges, "paid", paid, "wht", wht, "vatWithheld", vat, "credited", d("0"))));
            }
            case "appointment-pass" -> m("_template", "appointment-pass", "title", "Truck appointment",
                    "appointment", m("apptNo", "AP-2026-000031", "vehicleReg", "GT 8812-21", "driverName", "Kofi Asante", "purpose", "DELIVERY_RUN",
                            "status", "SCHEDULED", "departAt", OffsetDateTime.of(2026, 12, 10, 7, 30, 0, 0, ZoneOffset.UTC),
                            "returnBy", OffsetDateTime.of(2026, 12, 10, 18, 0, 0, 0, ZoneOffset.UTC), "destination", "Kumasi depot", "pickupLocation", null),
                    "outboundQr", DocumentService.qrDataUri("out-token"), "inboundQr", DocumentService.qrDataUri("in-token"),
                    "tokens", m("outbound_used_at", null, "inbound_used_at", null));
            case "allocation-closeout" -> m("_template", "allocation-closeout", "title", "Cash allocation close-out", "dateLabel", "Wednesday 9 December 2026",
                    "appliedAmount", d("188400.00"), "appliedCount", 4, "autoCount", 1, "invoicesSettled", 6, "undoneAmount", d("12000.00"), "undoneCount", 1,
                    "stillWaiting", d("5300.00"), "stillWaitingDistributors", 2,
                    "byPerson", List.of(m("name", "Akosua Boateng", "count", 3, "amount", d("176400.00")), m("name", "Overnight", "count", 1, "amount", d("12000.00"))),
                    "batches", List.of(
                            m("batch_no", "RA-2026-000118", "customer_name", "Sunyani Agro & Hardware", "customer_code", "CUS-00008",
                                    "lines", List.of(m("invoice_no", "INV-2026-003790"), m("invoice_no", "INV-2026-003812")), "auto", false,
                                    "created_name", "Akosua Boateng", "amount", d("88400.00"), "undone_at", null, "undone_name", null, "undo_reason", null),
                            m("batch_no", "RA-2026-000119", "customer_name", "Ho Traders", "customer_code", "CUS-00011",
                                    "lines", List.of(m("invoice_no", "INV-2026-003801")), "auto", true,
                                    "created_name", null, "amount", d("12000.00"), "undone_at", "x", "undone_name", "Ama Owusu", "undo_reason", "wrong invoice")),
                    "printedAt", "9 Dec 2026, 17:05");
            default -> throw new IllegalArgumentException(name);
        };
    }
}
