package com.pms.finance.notifications.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.pms.finance.platform.FinanceProperties;
import com.pms.finance.platform.settings.SettingKey;
import com.pms.finance.platform.settings.SettingsService;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.templatemode.TemplateMode;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;

/**
 * Every e-mail design renders with real-looking data, with its styles written onto the elements and nothing left
 * unfilled. The pages are also written to target/email-preview, to look at in a browser.
 */
class EmailTemplatesTest {

    static EmailRenderer renderer;
    static final Path OUT = Path.of("target", "email-preview");

    @BeforeAll
    static void setUp() throws IOException {
        ClassLoaderTemplateResolver resolver = new ClassLoaderTemplateResolver();
        resolver.setPrefix("templates/");
        resolver.setSuffix(".html");
        resolver.setTemplateMode(TemplateMode.HTML);
        resolver.setCharacterEncoding("UTF-8");
        SpringTemplateEngine engine = new SpringTemplateEngine();
        engine.setTemplateResolver(resolver);
        SettingsService settings = mock(SettingsService.class);
        when(settings.text(any())).thenAnswer(a -> switch ((SettingKey) a.getArgument(0)) {
            case COMPANY_NAME -> "Golden Cement Ghana Ltd.";
            case COMPANY_ADDRESS -> "Tsopoli Manufacturing Plant, Ghana";
            case COMPANY_PHONE -> "+233 30 000 0000";
            case COMPANY_EMAIL -> "accounts@goldencementghana.com";
            case COMPANY_TIN -> "C0012345678";
            case COMPANY_VAT_NUMBER -> "V0012345678";
            case COMPANY_BANK_DETAILS -> "GCB Bank, Tema Main · 1021130001234 · Golden Cement Ghana Ltd.";
            case COMPANY_MOMO_DETAILS -> "MTN MoMo merchant 123456 · Golden Cement";
            default -> "";
        });
        FinanceProperties properties = mock(FinanceProperties.class);
        when(properties.publicBaseUrl()).thenReturn("https://gc3.example.test");
        when(properties.timeZone()).thenReturn("Africa/Accra");
        renderer = new EmailRenderer(engine, settings, properties);
        Files.createDirectories(OUT);
    }

    static void check(String name, EmailRenderer.Rendered r) throws IOException {
        assertThat(r.html()).doesNotContain("${").doesNotContainPattern("\\sth:[a-z]").contains("<h1").contains("style=\"");
        assertThat(r.html()).contains("Golden Cement Ghana Ltd.").contains("Stay safe.");
        assertThat(r.text()).isNotBlank().doesNotContain("${");
        String logo;
        try (InputStream in = new ClassPathResource("brand/email-logo.png").getInputStream()) {
            logo = "data:image/png;base64," + Base64.getEncoder().encodeToString(in.readAllBytes());
        }
        Files.writeString(OUT.resolve(name + ".html"), r.html().replace("cid:logo", logo));
        Files.writeString(OUT.resolve(name + ".txt"), r.text());
    }

    @Test
    void anOrdinaryMessageKeepsItsWordsInTheDesign() throws IOException {
        String body = """
                Order ORD-2027-000123 is confirmed for Tuesday 5 January at loading point A.

                  2 × Cement 42.5R, 50 kg bag: 1,200 bags
                  Total: GHS 93,600.00

                2 loading slips have been issued, one per truck.
                Add your trucks and drivers here, and each driver gets their slip by text: https://gc3.example.test/portal/orders/1

                Bring the loading slip (printed or on a phone) to the gate at Tsopoli.

                Golden Cement Ghana Ltd.""";
        EmailRenderer.Rendered r = renderer.notice("Order ORD-2027-000123 confirmed for Tuesday 5 January", body, "order");
        check("notice-order", r);
        assertThat(r.html()).contains("t-green").contains("Open the portal").contains("1,200 bags");
        assertThat(r.text()).isEqualTo(body);
    }

    @Test
    void securityNoticesWarn() throws IOException {
        EmailRenderer.Rendered r = renderer.notice("Your two-step sign-in was reset", """
                Hello Ama Mensah,

                Kwame Boateng at Golden Cement Ghana Ltd. removed the authenticator app and passkeys from your portal sign-in.

                The next time you pay from your wallet or send an order, you'll set up your authenticator app again: keep your phone with you.

                If you didn't ask for this, call your sales officer at once.

                Adom Building Supplies""", "customer");
        check("notice-security", r);
        assertThat(r.html()).contains("t-warn").contains("Hello Ama Mensah,");
    }

    @Test
    void labelAndValueLinesBecomeFacts() throws IOException {
        EmailRenderer.Rendered r = renderer.notice("Statement of account, 1 Dec 2026 to 31 Dec 2026", """
                Dear Adom Building Supplies,

                Your statement with Golden Cement Ghana Ltd. for 1 Dec 2026 to 31 Dec 2026:

                Opening balance: GHS 12,000.00
                Invoiced: GHS 93,600.00
                Payments and credits: GHS 80,000.00
                Closing balance: GHS 25,600.00

                Thank you.""", "customer");
        check("notice-facts", r);
        assertThat(r.html()).contains("class=\"facts\"").contains("Closing balance");
    }

    static Map<String, Object> customer(Object... kv) {
        Map<String, Object> m = map(kv);
        m.putIfAbsent("audience", "customer");
        m.putIfAbsent("account", "Adom Building Supplies");
        m.putIfAbsent("accountUrl", "https://gc3.example.test/portal/account");
        return m;
    }

    static List<Map<String, Object>> orderLines() {
        return List.of(map("description", "Cement 42.5R, 50 kg bag", "detail", "1,200 bags × GH₵ 78.00", "amount", TOTAL));
    }

    @Test
    void invoice() throws IOException {
        check("invoice", renderer.render("invoice", "Invoice GCGL-INV-2027-000412 for GH₵ 46,800.00", customer(
                "pill", "Invoice", "kind", "INVOICE", "invoiceNo", "GCGL-INV-2027-000412", "orderNo", "ORD-2027-000123",
                "truck", "GT-4821-24", "loaded", "600 bags", "delivered", false, "total", new BigDecimal("46800.00"),
                "balance", new BigDecimal("46800.00"), "subtotal", new BigDecimal("39659.32"), "settled", false, "dueDate", DAY.plusDays(30),
                "lines", List.of(map("description", "Cement 42.5R, 50 kg bag", "detail", "600 bags × GH₵ 66.10", "amount", new BigDecimal("39659.32"))),
                "taxes", List.of(map("label", "NHIL 2.5%", "amount", new BigDecimal("991.48")), map("label", "VAT 15%", "amount", new BigDecimal("6149.20"))),
                "facts", List.of(new String[] {"Invoice", "GCGL-INV-2027-000412"}, new String[] {"Date", "Tue 5 Jan 2027"},
                        new String[] {"Order", "ORD-2027-000123"}, new String[] {"Loading slip", "LS-2027-000881"}),
                "attachment", "GCGL-INV-2027-000412.pdf", "verifyUrl", "https://gc3.example.test/verify/abc")));
    }

    @Test
    void receipt() throws IOException {
        check("receipt", renderer.render("receipt", "Receipt GCGL-RCT-2027-000169: GH₵ 93,600.00 received", customer(
                "tone", "green", "pill", "Receipt", "receiptNo", "GCGL-RCT-2027-000169", "amount", TOTAL, "method", "bank transfer",
                "receivedOn", DAY, "onAccount", new BigDecimal("0.00"),
                "applied", List.of(map("label", "Order ORD-2027-000123", "detail", "Paid in full", "amount", TOTAL)),
                "facts", List.of(new String[] {"Receipt", "GCGL-RCT-2027-000169"}, new String[] {"Reference", "GCB 88213"}),
                "attachment", "GCGL-RCT-2027-000169.pdf", "next", "Order ORD-2027-000123 is confirmed: your loading slips follow in a separate email.")));
    }

    @Test
    void proforma() throws IOException {
        check("proforma", renderer.render("proforma", "Order ORD-2027-000123 is approved: pay GH₵ 93,600.00", customer(
                "tone", "green", "pill", "Pro-forma", "orderNo", "ORD-2027-000123", "toPay", TOTAL, "total", TOTAL, "lines", orderLines(),
                "delivery", false, "attachment", "Pro-forma ORD-2027-000123.pdf", "orderUrl", "https://gc3.example.test/portal/orders/1")));
    }

    @Test
    void confirmed() throws IOException {
        check("confirmed", renderer.render("confirmed", "Order ORD-2027-000123 confirmed for Tue 5 Jan", customer(
                "tone", "green", "pill", "Order confirmed", "orderNo", "ORD-2027-000123", "company", false, "paid", true, "from", DAY,
                "trucks", List.of(map("plate", "GT-4821-24", "quantity", "600 bags", "day", DAY, "slipNo", "LS-2027-000881", "site", null),
                        map("plate", null, "quantity", "600 bags", "day", DAY.plusDays(2), "slipNo", "LS-2027-000882", "site", null)),
                "deadline", DAY.plusDays(4), "orderUrl", "https://gc3.example.test/portal/orders/1")));
    }

    @Test
    void delivery() throws IOException {
        check("delivery", renderer.render("delivery", "Please confirm: 600 bags delivered for ORD-2027-000123", customer(
                "tone", "blue", "pill", "Delivery", "truck", "GC-0042-22", "loaded", "600 bags", "orderNo", "ORD-2027-000123",
                "receivedBy", "Kofi Asante", "invoiceBy", "Thu 7 Jan 2027, 17:00",
                "facts", List.of(new String[] {"Order", "ORD-2027-000123"}, new String[] {"Truck", "GC-0042-22"}, new String[] {"Site", "Kasoa yard"}),
                "orderUrl", "https://gc3.example.test/portal/orders/1")));
    }

    @Test
    void statement() throws IOException {
        check("statement", renderer.render("statement", "Statement of account, 1 Dec 2026 to 31 Dec 2026", customer(
                "pill", "Statement", "period", "1 Dec 2026 to 31 Dec 2026", "opening", new BigDecimal("12000.00"), "invoiced", TOTAL,
                "received", new BigDecimal("80000.00"), "closing", new BigDecimal("25600.00"), "overdue", new BigDecimal("4000.00"),
                "ageing", List.of(map("label", "Current", "amount", new BigDecimal("21600.00"), "percent", 84, "color", "#2f8a5a"),
                        map("label", "1–30 days", "amount", new BigDecimal("4000.00"), "percent", 16, "color", "#d29f45")),
                "attachment", "Statement ADOM 2026-12.pdf", "portal", true, "accountCode", "ADOM-001")));
    }

    @Test
    void reminder() throws IOException {
        check("reminder", renderer.render("reminder", "Payment reminder: GCGL-INV-2026-000377", customer(
                "tone", "warn", "pill", "Reminder", "invoiceNo", "GCGL-INV-2026-000377", "paragraphs", List.of("Dear Adom Building Supplies,",
                        "Our records show GHS 4,000.00 on invoice GCGL-INV-2026-000377 was due on 2026-12-20."),
                "balance", new BigDecimal("4000.00"), "dueDate", LocalDate.of(2026, 12, 20), "daysOverdue", 12,
                "attachment", "GCGL-INV-2026-000377.pdf")));
    }

    @Test
    void aReminderBeforeTheDueDateSaysSoInsteadOfOverdue() throws IOException {
        EmailRenderer.Rendered early = renderer.render("reminder", "Payment reminder: GCGL-INV-2027-000021", customer(
                "tone", "gold", "pill", "Reminder", "invoiceNo", "GCGL-INV-2027-000021",
                "paragraphs", List.of("Golden Cement: invoice GCGL-INV-2027-000021 for GHS 9,000.00 is due on 2027-01-04."),
                "balance", new BigDecimal("9000.00"), "dueDate", LocalDate.of(2027, 1, 4), "daysOverdue", -3L,
                "attachment", "GCGL-INV-2027-000021.pdf"));
        check("reminder-early", early);
        assertThat(early.html()).contains("is due soon").contains("Due in 3 days").doesNotContain("overdue");
        EmailRenderer.Rendered today = renderer.render("reminder", "Payment reminder", customer(
                "invoiceNo", "GCGL-INV-2027-000022", "paragraphs", List.of("Due today."), "balance", new BigDecimal("10.00"),
                "dueDate", LocalDate.of(2027, 1, 1), "daysOverdue", 0L, "attachment", "x.pdf"));
        assertThat(today.html()).contains("is due today").contains("Due today");
    }

    @Test
    void creditNote() throws IOException {
        check("credit", renderer.render("credit", "Credit note GCGL-CN-2027-000011 for GH₵ 780.00", customer(
                "tone", "green", "pill", "Credit note", "creditNoteNo", "GCGL-CN-2027-000011", "invoiceNo", "GCGL-INV-2027-000412",
                "total", new BigDecimal("780.00"), "reason", "Short delivery",
                "facts", List.of(new String[] {"Credit note", "GCGL-CN-2027-000011"}, new String[] {"Against invoice", "GCGL-INV-2027-000412"}),
                "attachment", "GCGL-CN-2027-000011.pdf")));
    }

    @Test
    void supplierRemittance() throws IOException {
        check("remit", renderer.render("remit", "Remittance advice: GH₵ 118,750.00 paid", map(
                "tone", "green", "pill", "Remittance", "audience", "supplier", "account", "Volta Gypsum Ltd.", "paid", new BigDecimal("118750.00"),
                "withheld", new BigDecimal("6250.00"), "method", "bank transfer", "paidOn", DAY,
                "lines", List.of(map("label", "Bill SB-2027-000021", "detail", "Your invoice VG-5512 · GH₵ 125,000.00 less 5% tax", "amount", new BigDecimal("125000.00"))),
                "facts", List.of(new String[] {"Payment run", "PR-2027-000004"}, new String[] {"Bank reference", "GCB TRX 99120"}))));
    }

    static Map<String, Object> map(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            m.put((String) kv[i], kv[i + 1]);
        }
        return m;
    }

    static final BigDecimal TOTAL = new BigDecimal("93600.00");
    static final LocalDate DAY = LocalDate.of(2027, 1, 5);
    static final List<Object> NONE = List.of();
}
