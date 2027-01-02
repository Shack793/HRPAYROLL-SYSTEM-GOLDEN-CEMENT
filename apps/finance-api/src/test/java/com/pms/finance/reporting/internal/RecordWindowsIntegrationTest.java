package com.pms.finance.reporting.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.platform.security.Permission;
import com.pms.finance.platform.security.RoleGrants;
import com.pms.finance.platform.security.Roles;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Supplier;
import org.flywaydb.core.Flyway;
import com.pms.finance.platform.SeedFlag;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * The Finance reports' record windows, on the demo data: every row of all the reports opens a window, every document listed
 * in a window opens, margins stay with those allowed to see them, and only report viewers get in. Also the payment vouchers
 * and the certificates attached to a receipt.
 */
@SpringBootTest(properties = {"finance.seed.demo-data=true", "finance.seed.live-traffic=false"})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class RecordWindowsIntegrationTest {

    @TestConfiguration
    static class CleanDatabase {
        @Bean
        FlywayMigrationStrategy cleanThenMigrate() {
            return (Flyway flyway) -> {
                flyway.clean();
                flyway.migrate();
            };
        }
    }

    static final CurrentUser MANAGER = person("rw-fm", "Test Finance Manager", RoleGrants.permissionsFor(Set.of(Roles.FINANCE_MANAGER)));

    /** Sees the reports, not the margins. */
    static final CurrentUser NO_MARGINS = person("rw-nm", "Test Report Viewer", without(RoleGrants.permissionsFor(Set.of(Roles.FINANCE_MANAGER)),
            Permission.MARGINS_VIEW));

    @Autowired ReportsService reports;
    @Autowired RecordDetails details;
    @Autowired RecordFiles files;
    @Autowired FinanceClock clock;
    @Autowired JdbcClient jdbc;
    @Autowired MockMvc mvc;

    private static volatile boolean seeded;

    /** The demo seeders run one after another in the background; the fleet's is last. */
    @BeforeEach
    void awaitDemoData() throws InterruptedException {
        if (seeded) {
            return;
        }
        long started = System.currentTimeMillis();
        long until = started + 25 * 60_000L;
        int quiet = 0;
        while (System.currentTimeMillis() < until) {
            if (System.currentTimeMillis() - started > 3 * 60_000L
                    && jdbc.sql("SELECT count(*) FROM customers.customers").query(Long.class).single() == 0) {
                throw new AssertionError("the demo data stopped seeding before the first customer: see \"Demo data seeding stopped\" in the log");
            }
            boolean done = jdbc.sql("SELECT count(*) FROM fleet.places").query(Long.class).single() > 0;
            quiet = done && !SeedFlag.active() ? quiet + 1 : 0;
            if (quiet >= 3) {
                seeded = true;
                return;
            }
            Thread.sleep(2_000);
        }
        throw new AssertionError("the demo data didn't finish seeding");
    }

    @Test
    void everyReportRowOpensAWindowAndEveryDocumentInItOpens() {
        LocalDate today = clock.today();
        LocalDate from = today.minusYears(2);
        Map<String, List<String>> refs = new TreeMap<>();
        List<String> missing = new ArrayList<>();
        int reportsRun = 0;
        for (ReportsService.Definition def : as(MANAGER, reports::catalog)) {
            ReportsService.Report r = run(def, from, today);
            reportsRun++;
            for (Map<String, Object> row : r.rows()) {
                Object ref = row.get("_open");
                if (ref == null) {
                    if (row.get("_style") == null) {
                        missing.add(def.key());
                    }
                    continue;
                }
                String s = ref.toString();
                List<String> of = refs.computeIfAbsent(s.substring(0, s.indexOf(':')), k -> new ArrayList<>());
                if (of.size() < 8 && !of.contains(s)) {
                    of.add(s);
                }
            }
        }
        assertThat(reportsRun).as("the whole catalogue").isGreaterThanOrEqualTo(35);
        assertThat(missing).as("report rows that open nothing").isEmpty();
        assertThat(refs.keySet()).as("window types the report rows reach")
                .contains("invoice", "receipt", "customer", "slip", "bill", "supplier", "account", "check", "earnings");

        Map<String, String> failed = new LinkedHashMap<>();
        Set<String> docKinds = new LinkedHashSet<>();
        int windows = 0, docs = 0;
        for (List<String> of : refs.values()) {
            for (String ref : of) {
                Detail d;
                try {
                    d = as(MANAGER, () -> details.open(ref, new WindowReads.Period(from, today, today)));
                } catch (RuntimeException e) {
                    failed.put(ref, e.getClass().getSimpleName() + ": " + e.getMessage());
                    continue;
                }
                windows++;
                assertThat(d.type()).as(ref).isEqualTo(ref.substring(0, ref.indexOf(':')));
                assertThat(d.number()).as(ref + " number").isNotBlank();
                assertThat(d.kind()).as(ref + " kind").isNotBlank();
                assertThat(d.tabs()).as(ref + " tabs").isNotEmpty()
                        .allSatisfy(t -> assertThat(t.blocks()).as(ref + " tab " + t.key()).isNotEmpty().doesNotContainNull());
                for (Detail.Doc doc : d.documents()) {
                    if (!docKinds.add(doc.kind()) && docs > 40) {
                        continue; // one of each kind is enough past the first few
                    }
                    byte[] body = open(doc.url());
                    docs++;
                    assertThat(body).as(ref + " " + doc.kind()).isNotEmpty();
                    if ("application/pdf".equals(doc.contentType())) {
                        assertThat(new String(body, 0, 5, StandardCharsets.ISO_8859_1)).as(ref + " " + doc.kind()).isEqualTo("%PDF-");
                    }
                }
            }
        }
        // One step further: the links inside the windows (a ledger line to its journal entry, a bill to its supplier).
        Map<String, List<String>> inner = new TreeMap<>();
        for (List<String> of : refs.values()) {
            for (String ref : of.subList(0, Math.min(2, of.size()))) {
                Detail d;
                try {
                    d = as(MANAGER, () -> details.open(ref, new WindowReads.Period(from, today, today)));
                } catch (RuntimeException e) {
                    continue; // reported above
                }
                for (Detail.Tab t : d.tabs()) {
                    for (Map<String, Object> block : t.blocks()) {
                        if (block.get("rows") instanceof List<?> rows) {
                            for (Object row : rows) {
                                if (row instanceof Map<?, ?> m && m.get("_open") instanceof String s && s.contains(":")) {
                                    List<String> list = inner.computeIfAbsent(s.substring(0, s.indexOf(':')), k -> new ArrayList<>());
                                    if (list.size() < 3 && !list.contains(s)) {
                                        list.add(s);
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        assertThat(inner.keySet()).as("window types reached from inside windows").contains("journal");
        for (List<String> of : inner.values()) {
            for (String ref : of) {
                try {
                    Detail d = as(MANAGER, () -> details.open(ref, new WindowReads.Period(from, today, today)));
                    windows++;
                    assertThat(d.number()).as(ref + " number").isNotBlank();
                    assertThat(d.tabs()).as(ref + " tabs").isNotEmpty();
                } catch (RuntimeException e) {
                    failed.put(ref, e.getClass().getSimpleName() + ": " + e.getMessage());
                }
            }
        }
        assertThat(failed).as("windows that wouldn't open").isEmpty();
        assertThat(windows).isGreaterThan(60);
        assertThat(docs).isGreaterThan(5);
    }

    @Test
    void marginsStayWithThoseAllowedToSeeThem() {
        String customer = firstRef("customer");
        LocalDate today = clock.today();
        WindowReads.Period year = new WindowReads.Period(today.minusYears(1), today, null);
        assertThat(as(MANAGER, () -> details.open(customer, year)).tabs()).anyMatch(t -> "profit".equals(t.key()));
        assertThat(as(NO_MARGINS, () -> details.open(customer, year)).tabs()).noneMatch(t -> "profit".equals(t.key()));
    }

    @Test
    void onlyReportViewersOpenWindowsAndABadReferenceIsRefused() throws Exception {
        String invoice = firstRef("invoice");
        mvc.perform(get("/api/v1/reports/details").param("ref", invoice).with(asRole(Roles.FINANCE_MANAGER))).andExpect(status().isOk());
        mvc.perform(get("/api/v1/reports/details").param("ref", invoice).with(asRole(Roles.WEIGHBRIDGE_OPERATOR))).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/reports/details").param("ref", "invoice:" + UUID.randomUUID()).with(asRole(Roles.FINANCE_MANAGER)))
                .andExpect(status().isNotFound());
        for (String bad : List.of("nothing", "invoice:", "spaceship:1", "invoice:not-a-uuid")) {
            assertThat(as(MANAGER, () -> {
                try {
                    details.open(bad, new WindowReads.Period(null, null, null));
                    return null;
                } catch (BusinessRuleException e) {
                    return e.code();
                }
            })).as(bad).isEqualTo("BAD_REFERENCE");
        }
    }

    @Test
    void aPaymentRunPrintsOneVoucherPerSupplierWithTheSameNumberEachTime() throws Exception {
        UUID run = jdbc.sql("SELECT id FROM payables.payment_runs WHERE status IN ('APPROVED','PROCESSING','COMPLETED') ORDER BY created_at LIMIT 1")
                .query(UUID.class).optional().orElseThrow(() -> new AssertionError("the demo data has an approved payment run"));
        String list = mvc.perform(get("/api/v1/payables/runs/" + run + "/vouchers").with(asRole(Roles.FINANCE_MANAGER)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(list).contains("GCGL-PV-");
        List<UUID> suppliers = jdbc.sql("""
                SELECT DISTINCT supplier_id FROM payables.payment_run_items WHERE run_id = :r
                """).param("r", run).query(UUID.class).list();
        assertThat(suppliers).isNotEmpty();
        UUID supplier = suppliers.getFirst();
        byte[] first = pdf("/api/v1/payables/runs/" + run + "/vouchers/" + supplier + ".pdf");
        byte[] again = pdf("/api/v1/payables/runs/" + run + "/vouchers/" + supplier + ".pdf");
        assertThat(first).isNotEmpty();
        assertThat(again).isNotEmpty();
        assertThat(jdbc.sql("SELECT count(*) FROM payables.payment_vouchers WHERE run_id = :r AND supplier_id = :s")
                .param("r", run).param("s", supplier).query(Long.class).single()).as("one number, printed twice").isEqualTo(1L);
        byte[] pack = pdf("/api/v1/payables/runs/" + run + "/vouchers/" + supplier + ".pdf?pack=true");
        assertThat(pack.length).as("the voucher with its bills").isGreaterThanOrEqualTo(first.length);
        assertThat(pdf("/api/v1/payables/runs/" + run + "/vouchers.pdf")).isNotEmpty();
        // The voucher is the finance office's, not the plant's.
        mvc.perform(get("/api/v1/payables/runs/" + run + "/vouchers").with(asRole(Roles.WEIGHBRIDGE_OPERATOR))).andExpect(status().isForbidden());
    }

    @Test
    void aVoucherOpensInItsOwnWindowAtEveryStageWithItsPdf() throws Exception {
        List<Map<String, Object>> any = jdbc.sql("""
                SELECT DISTINCT ON (status) voucher_id, voucher_no, status FROM payables.payment_voucher_status ORDER BY status, created_at
                """).query().listOfRows();
        assertThat(any).as("the demo data has vouchers").isNotEmpty();
        for (Map<String, Object> v : any) {
            Detail d = as(MANAGER, () -> details.open("voucher:" + v.get("voucher_id"), new WindowReads.Period(null, null, null)));
            assertThat(d.number()).isEqualTo(v.get("voucher_no"));
            assertThat(d.tabs()).extracting(Detail.Tab::key).contains("overview", "payments", "history");
            assertThat(d.documents()).as(v.get("status") + " voucher").isNotEmpty();
            byte[] body = open(d.documents().getFirst().url());
            assertThat(new String(body, 0, 5, StandardCharsets.ISO_8859_1)).isEqualTo("%PDF-");
        }
        String register = mvc.perform(get("/api/v1/payables/vouchers?status=PAID,RECONCILED&size=5").with(asRole(Roles.FINANCE_MANAGER)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(register).contains("\"rows\"").contains("\"counts\"");
    }

    @Test
    void aReceiptTakesItsWithholdingCertificateAndAReversedOneDoesNot() throws Exception {
        UUID receipt = jdbc.sql("SELECT id FROM receivables.receipts WHERE status <> 'REVERSED' ORDER BY created_at LIMIT 1").query(UUID.class).single();
        byte[] pdf = "%PDF-1.4\n1 0 obj<<>>endobj\ntrailer<<>>\n%%EOF".getBytes(StandardCharsets.ISO_8859_1);
        String added = mvc.perform(multipart("/api/v1/receivables/receipts/" + receipt + "/files").file(new MockMultipartFile("file", "wht.pdf", "application/pdf", pdf))
                        .param("kind", "WHT_CERTIFICATE").with(asRole(Roles.FINANCE_OFFICER)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String fileId = jdbc.sql("SELECT id::text FROM receivables.receipt_files WHERE receipt_id = :r ORDER BY uploaded_at DESC LIMIT 1")
                .param("r", receipt).query(String.class).single();
        assertThat(added).contains("WHT_CERTIFICATE");
        MvcResult got = mvc.perform(get("/api/v1/receivables/receipts/" + receipt + "/files/" + fileId).with(asRole(Roles.FINANCE_OFFICER)))
                .andExpect(status().isOk()).andReturn();
        assertThat(got.getResponse().getContentAsByteArray()).isEqualTo(pdf);
        // Only PDFs and pictures; a wrong kind is refused.
        mvc.perform(multipart("/api/v1/receivables/receipts/" + receipt + "/files").file(new MockMultipartFile("file", "x.exe", "application/pdf",
                "MZ not a pdf".getBytes(StandardCharsets.ISO_8859_1))).with(asRole(Roles.FINANCE_OFFICER))).andExpect(status().is4xxClientError());
        mvc.perform(multipart("/api/v1/receivables/receipts/" + receipt + "/files").file(new MockMultipartFile("file", "wht.pdf", "application/pdf", pdf))
                .param("kind", "LOVE_LETTER").with(asRole(Roles.FINANCE_OFFICER))).andExpect(status().is4xxClientError());
        // The plant can't attach one.
        mvc.perform(multipart("/api/v1/receivables/receipts/" + receipt + "/files").file(new MockMultipartFile("file", "wht.pdf", "application/pdf", pdf))
                .with(asRole(Roles.WEIGHBRIDGE_OPERATOR))).andExpect(status().isForbidden());
        // It shows in the receipt's report window, and opens from there.
        Detail d = as(MANAGER, () -> details.open("receipt:" + receipt, new WindowReads.Period(null, null, null)));
        assertThat(d.documents()).anyMatch(doc -> doc.url() != null && doc.url().contains(fileId));
        mvc.perform(delete("/api/v1/receivables/receipts/" + receipt + "/files/" + fileId).with(asRole(Roles.FINANCE_OFFICER)))
                .andExpect(status().is2xxSuccessful());
        assertThat(jdbc.sql("SELECT count(*) FROM receivables.receipt_files WHERE id = :f::uuid").param("f", fileId).query(Long.class).single()).isZero();

        jdbc.sql("SELECT id FROM receivables.receipts WHERE status = 'REVERSED' LIMIT 1").query(UUID.class).optional().ifPresent(reversed -> {
            try {
                mvc.perform(multipart("/api/v1/receivables/receipts/" + reversed + "/files").file(new MockMultipartFile("file", "wht.pdf", "application/pdf", pdf))
                        .with(asRole(Roles.FINANCE_OFFICER))).andExpect(status().is4xxClientError());
            } catch (Exception e) {
                throw new AssertionError(e);
            }
        });
    }

    /* ---------------------------------------------------------------- helpers */

    private String firstRef(String type) {
        LocalDate today = clock.today();
        for (ReportsService.Definition def : as(MANAGER, reports::catalog)) {
            for (Map<String, Object> row : run(def, today.minusYears(2), today).rows()) {
                Object ref = row.get("_open");
                if (ref != null && ref.toString().startsWith(type + ":")) {
                    return ref.toString();
                }
            }
        }
        throw new AssertionError("no " + type + " in the demo data");
    }

    /** A report over the period; one for a single supplier is run for the first supplier with bills. */
    private ReportsService.Report run(ReportsService.Definition def, LocalDate from, LocalDate to) {
        UUID supplier = def.params().contains("supplier")
                ? jdbc.sql("SELECT supplier_id FROM payables.bills GROUP BY supplier_id ORDER BY count(*) DESC LIMIT 1").query(UUID.class).single() : null;
        return as(MANAGER, () -> reports.run(def.key(), from, to, to, supplier));
    }

    /** A document a window lists: report files through the window's own reader, stored documents through the API. */
    private byte[] open(String url) {
        String path = url.contains("?") ? url.substring(0, url.indexOf('?')) : url;
        if (path.startsWith("/api/v1/reports/files/")) {
            String[] parts = path.substring("/api/v1/reports/files/".length()).split("/", 2);
            return as(MANAGER, () -> files.open(parts[0], java.net.URLDecoder.decode(parts[1], StandardCharsets.UTF_8), null, null)).bytes();
        }
        try {
            return mvc.perform(get(path).with(asRole(Roles.FINANCE_MANAGER))).andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        } catch (Exception e) {
            throw new AssertionError(url, e);
        }
    }

    private byte[] pdf(String path) throws Exception {
        byte[] b = mvc.perform(get(path).with(asRole(Roles.FINANCE_MANAGER))).andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        assertThat(new String(b, 0, 5, StandardCharsets.ISO_8859_1)).as(path).isEqualTo("%PDF-");
        return b;
    }

    private static JwtRequestPostProcessor asRole(String role) {
        List<GrantedAuthority> authorities = RoleGrants.permissionsFor(Set.of(role)).stream()
                .<GrantedAuthority>map(p -> new SimpleGrantedAuthority(p.authority())).toList();
        return jwt().jwt(j -> j.subject("t-" + role).claim("realm_access", Map.of("roles", List.of(role)))).authorities(authorities);
    }

    private static CurrentUser person(String id, String name, Set<Permission> permissions) {
        return new CurrentUser(id, id, name, null, Set.of(Roles.FINANCE_MANAGER), permissions, Set.of(), null, "test", "2", false);
    }

    private static Set<Permission> without(Set<Permission> all, Permission p) {
        EnumSet<Permission> s = EnumSet.copyOf(all);
        s.remove(p);
        return s;
    }

    private static <T> T as(CurrentUser user, Supplier<T> work) {
        return CurrentUserProvider.runAs(user, work);
    }
}
