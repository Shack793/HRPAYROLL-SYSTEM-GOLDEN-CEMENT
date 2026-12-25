package com.pms.finance.sales.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import com.pms.finance.billing.BillableEvent;
import com.pms.finance.billing.BillingApi;
import com.pms.finance.billing.internal.BillingRunService;
import com.pms.finance.billing.internal.InvoiceService;
import com.pms.finance.customers.CustomersApi.CustomerView;
import com.pms.finance.customers.internal.CustomerService;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.platform.security.RoleGrants;
import com.pms.finance.platform.security.Roles;
import com.pms.finance.pricing.internal.PricingService;
import com.pms.finance.receivables.ReceivablesApi;
import com.pms.finance.staff.StaffApi;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * The sales overview's record of every sale: one row per tax invoice for cement, with the figures, the comparison, the
 * breakdowns and the export, and a sales officer limited to the distributors assigned to them.
 */
@SpringBootTest
@ActiveProfiles("test")
class SalesRegisterIntegrationTest {

    static final CurrentUser FINANCE = person("t-reg-fin", "Register Finance Officer", Roles.FINANCE_OFFICER);
    static final CurrentUser MANAGER = person("t-reg-sm", "Register Sales Manager", Roles.SALES_MANAGER);
    static final CurrentUser OFFICER = person("t-reg-so", "Register Sales Officer", Roles.SALES_OFFICER);

    @Autowired JdbcClient jdbc;
    @Autowired CustomerService customers;
    @Autowired PricingService pricing;
    @Autowired BillingApi billing;
    @Autowired BillingRunService runs;
    @Autowired InvoiceService invoices;
    @Autowired ReceivablesApi receivables;
    @Autowired SalesRegister register;
    @MockitoBean StaffApi staff;

    UUID priceList;
    final LocalDate today = LocalDate.now();

    @BeforeEach
    void setUp() {
        as(FINANCE, () -> {
            pricing.upsertProduct(new PricingService.ProductInput("CEM-REG-50", "Register cement 50 kg", "CEMENT_BAGGED", "BAG",
                    new BigDecimal("50"), null, "STD", true, "LOCAL"));
            return null;
        });
        priceList = jdbc.sql("SELECT id FROM pricing.price_lists WHERE code = 'REG-STD'").query(UUID.class).optional().orElseGet(() -> {
            UUID id = Ids.newId();
            jdbc.sql("INSERT INTO pricing.price_lists (id, code, name) VALUES (:id, 'REG-STD', 'Register prices')").param("id", id).update();
            jdbc.sql("""
                    INSERT INTO pricing.price_list_items (id, price_list_id, sku, uom, min_qty, unit_price, valid_from)
                    VALUES (:i, :l, 'CEM-REG-50', 'BAG', 0, 100.00, '2025-01-01')
                    """).param("i", Ids.newId()).param("l", id).update();
            return id;
        });
        when(staff.withRole(anyString())).thenReturn(List.of());
    }

    @Test
    void everyInvoiceIsASaleWithItsProductBagsTonnesPaymentAndPaidState() {
        CustomerView c = distributor("Accra");
        InvoiceService.Issued issued = invoice(c, 40, "REG-A");
        LocalDate day = invoiceDate(issued.invoiceId());

        Map<String, Object> list = as(MANAGER, () -> register.list(filter(day, day).customer(c.id()).build(), 0, 25));
        assertThat(list.get("total")).isEqualTo(1L);
        Map<String, Object> row = items(list).getFirst();
        assertThat(row.get("invoice_no")).isEqualTo(issued.invoiceNo());
        assertThat(row.get("sku")).isEqualTo("CEM-REG-50");
        assertThat((BigDecimal) row.get("bags")).isEqualByComparingTo("40");
        assertThat((BigDecimal) row.get("tonnes")).isEqualByComparingTo("2");
        assertThat(row.get("payment")).isEqualTo("CREDIT");
        assertThat(row.get("transport")).isEqualTo("OWN");
        assertThat(row.get("paid_state")).isEqualTo("OWED");
        @SuppressWarnings("unchecked") Map<String, Object> totals = (Map<String, Object>) list.get("totals");
        assertThat((BigDecimal) totals.get("value")).isEqualByComparingTo((BigDecimal) row.get("total"));

        // search by invoice number, distributor name and code
        assertThat(as(MANAGER, () -> register.list(filter(day, day).q(issued.invoiceNo()).build(), 0, 25)).get("total")).isEqualTo(1L);
        assertThat(as(MANAGER, () -> register.list(filter(day, day).q(c.code()).build(), 0, 25)).get("total")).isEqualTo(1L);
        // the paid filter follows payment
        assertThat(as(MANAGER, () -> register.list(filter(day, day).customer(c.id()).paid("PAID").build(), 0, 25)).get("total")).isEqualTo(0L);
        pay(c, (BigDecimal) row.get("total"));
        Map<String, Object> paid = as(MANAGER, () -> register.list(filter(day, day).customer(c.id()).paid("PAID").build(), 0, 25));
        assertThat(paid.get("total")).isEqualTo(1L);
        assertThat(items(paid).getFirst().get("paid_state")).isEqualTo("PAID");
    }

    @Test
    void theFiguresCountCompareChartAndBreakDownTheSales() {
        CustomerView c = distributor("Volta");
        InvoiceService.Issued a = invoice(c, 20, "REG-B1");
        invoice(c, 60, "REG-B2");
        LocalDate day = invoiceDate(a.invoiceId());

        Map<String, Object> s = as(MANAGER, () -> register.summary(filter(day, day).customer(c.id()).build()));
        @SuppressWarnings("unchecked") Map<String, Object> k = (Map<String, Object>) s.get("kpis");
        assertThat(((Number) k.get("sales")).longValue()).isEqualTo(2);
        assertThat(((Number) k.get("distributors")).longValue()).isEqualTo(1);
        assertThat((BigDecimal) k.get("tonnes")).isEqualByComparingTo("4");
        assertThat((BigDecimal) k.get("bags")).isEqualByComparingTo("80");
        assertThat((BigDecimal) k.get("owed")).isEqualByComparingTo((BigDecimal) k.get("value"));
        // one day: hour by hour, with an average day to compare against
        assertThat(rows(s.get("series"))).hasSize(24);
        assertThat(rows(s.get("averageDay"))).hasSize(24);
        assertThat(rows(s.get("series")).stream().mapToLong(r -> ((Number) r.get("sales")).longValue()).sum()).isEqualTo(2);
        // breakdowns
        assertThat(rows(s.get("byProduct"))).singleElement().satisfies(r -> {
            assertThat(r.get("key")).isEqualTo("CEM-REG-50");
            assertThat(((Number) r.get("sales")).longValue()).isEqualTo(2);
        });
        assertThat(rows(s.get("byRegion"))).singleElement().satisfies(r -> assertThat(r.get("key")).isEqualTo("Volta"));
        assertThat(rows(s.get("byPaid"))).singleElement().satisfies(r -> assertThat(r.get("key")).isEqualTo("OWED"));
        // a range: day by day
        Map<String, Object> week = as(MANAGER, () -> register.summary(filter(day.minusDays(6), day).customer(c.id()).build()));
        assertThat(rows(week.get("series"))).hasSize(7);
        assertThat(week).doesNotContainKey("averageDay");
        // the hour filter narrows the list but not the chart
        int hour = ((Number) rows(s.get("series")).stream().filter(r -> ((Number) r.get("sales")).longValue() > 0).findFirst()
                .orElseThrow().get("bucket")).intValue();
        Map<String, Object> inHour = as(MANAGER, () -> register.summary(filter(day, day).customer(c.id()).hour(hour).build()));
        assertThat(rows(inHour.get("series"))).hasSize(24);
        assertThat(as(MANAGER, () -> register.list(filter(day, day).customer(c.id()).hour((hour + 12) % 24).build(), 0, 25)).get("total"))
                .isEqualTo(0L);
    }

    @Test
    void aSalesOfficerSeesOnlyTheSalesOfTheirOwnDistributors() {
        CustomerView mine = distributor("Ashanti");
        CustomerView theirs = distributor("Ashanti");
        jdbc.sql("""
                INSERT INTO sales.assignments (customer_id, officer_id, officer_name, territory, assigned_by, assigned_at)
                VALUES (:c, :o, 'Register Sales Officer', 'Kumasi', 'test', now())
                """).param("c", mine.id()).param("o", OFFICER.id()).update();
        InvoiceService.Issued own = invoice(mine, 10, "REG-C1");
        InvoiceService.Issued other = invoice(theirs, 10, "REG-C2");
        LocalDate day = invoiceDate(own.invoiceId());

        Map<String, Object> list = as(OFFICER, () -> register.list(filter(day, day).build(), 0, 200));
        assertThat(items(list)).isNotEmpty().allSatisfy(r -> assertThat(r.get("officer_id")).isEqualTo(OFFICER.id()));
        assertThat(items(list)).extracting(r -> r.get("id")).contains(own.invoiceId()).doesNotContain(other.invoiceId());
        assertThat(as(OFFICER, () -> register.sale(own.invoiceId()))).containsEntry("invoice_no", own.invoiceNo());
        assertThatThrownBy(() -> as(OFFICER, () -> register.sale(other.invoiceId()))).isInstanceOf(NotFoundException.class);
        assertThat(as(OFFICER, () -> register.summary(filter(day, day).build())).get("period"))
                .satisfies(p -> assertThat(((Map<?, ?>) p).get("scope")).isEqualTo("MINE"));
        // the manager sees both
        Map<String, Object> all = as(MANAGER, () -> register.list(filter(day, day).build(), 0, 200));
        assertThat(items(all)).extracting(r -> r.get("id")).contains(own.invoiceId(), other.invoiceId());
    }

    @Test
    void oneSaleShowsItsLinesAndJourneyAndTheListExports() {
        CustomerView c = distributor("Central");
        InvoiceService.Issued issued = invoice(c, 30, "REG-D");
        LocalDate day = invoiceDate(issued.invoiceId());

        Map<String, Object> sale = as(MANAGER, () -> register.sale(issued.invoiceId()));
        assertThat(rows(sale.get("lines"))).isNotEmpty();
        assertThat(sale.get("journey")).isInstanceOf(Map.class);

        String csv = new String(as(MANAGER, () -> register.export(filter(day, day).customer(c.id()).build(), true)), StandardCharsets.UTF_8);
        assertThat(csv).contains("Invoice").contains(issued.invoiceNo()).contains(c.name());
        byte[] xlsx = as(MANAGER, () -> register.export(filter(day, day).customer(c.id()).build(), false));
        assertThat(xlsx).startsWith((byte) 'P', (byte) 'K');
        byte[] pdf = as(MANAGER, () -> register.exportPdf(filter(day, day).customer(c.id()).build()));
        assertThat(pdf).startsWith((byte) '%', (byte) 'P', (byte) 'D', (byte) 'F');
        try (var parsed = org.apache.pdfbox.Loader.loadPDF(pdf)) {
            String text = new org.apache.pdfbox.text.PDFTextStripper().getText(parsed);
            assertThat(text).contains("Sales register").contains(issued.invoiceNo()).contains(c.name()).contains("Total");
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    @Test
    void aMonthSoFarComparesWithTheSameDaysLastMonthAndOtherStretchesWithTheDaysBefore() {
        LocalDate dec25 = LocalDate.of(2026, 12, 25);
        var month = register.previous(LocalDate.of(2026, 12, 1), dec25, LocalDate.of(2027, 1, 10));
        assertThat(month.from()).isEqualTo(LocalDate.of(2026, 11, 1));
        assertThat(month.to()).isEqualTo(LocalDate.of(2026, 11, 25));
        assertThat(month.cutoff()).isNull();
        var week = register.previous(LocalDate.of(2026, 12, 21), dec25, LocalDate.of(2027, 1, 10));
        assertThat(week.from()).isEqualTo(LocalDate.of(2026, 12, 16));
        assertThat(week.to()).isEqualTo(LocalDate.of(2026, 12, 20));
        var todayOnly = register.previous(dec25, dec25, dec25);
        assertThat(todayOnly.from()).isEqualTo(LocalDate.of(2026, 12, 24));
        assertThat(todayOnly.cutoff()).isNotNull();
        assertThat(todayOnly.cutoff().toLocalDate()).isEqualTo(LocalDate.of(2026, 12, 24));
    }

    /* ================================================================ helpers */

    static final class F {
        LocalDate from, to; String q, paid; UUID customer; Integer hour;
        F customer(UUID c) { customer = c; return this; }
        F q(String v) { q = v; return this; }
        F paid(String v) { paid = v; return this; }
        F hour(int h) { hour = h; return this; }
        SalesRegister.Filter build() { return new SalesRegister.Filter(from, to, q, null, null, null, null, null, paid, customer, hour, null); }
    }

    private static F filter(LocalDate from, LocalDate to) {
        F f = new F();
        f.from = from;
        f.to = to;
        return f;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> items(Map<String, Object> list) {
        return (List<Map<String, Object>>) list.get("items");
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> rows(Object o) {
        return (List<Map<String, Object>>) o;
    }

    private LocalDate invoiceDate(UUID id) {
        return jdbc.sql("SELECT invoice_date FROM billing.invoices WHERE id = :i").param("i", id).query(LocalDate.class).single();
    }

    private CustomerView distributor(String region) {
        return as(FINANCE, () -> customers.create(new CustomerService.CustomerInput(null, "Register distributor " + Ids.newToken().substring(0, 6),
                "C00" + String.format("%08d", (long) (Math.random() * 100_000_000L)), "DISTRIBUTOR", "ACCOUNT", 30, new BigDecimal("500000"),
                "PER_DELIVERY", priceList, true, false, false, null, null, null, region, null, null, null)));
    }

    private InvoiceService.Issued invoice(CustomerView c, int bags, String ref) {
        BillableEvent event = new BillableEvent(new BillableEvent.Source("inventory", "DELIVERY_NOTE", ref + "-" + c.code()),
                OffsetDateTime.now(), c.id().toString(), null,
                List.of(new BillableEvent.DeliveryLine("CEM-REG-50", BigDecimal.valueOf(bags), "BAG", null, null)), null, Map.of());
        as(FINANCE, () -> billing.ingest(event));
        var run = as(FINANCE, () -> runs.run(new BillingRunService.RunScope(null, today.plusDays(1), List.of(c.id()), null)));
        return as(FINANCE, () -> invoices.issue(run.invoiceIds().getFirst()));
    }

    private void pay(CustomerView c, BigDecimal amount) {
        as(FINANCE, () -> receivables.recordReceipt(new ReceivablesApi.RecordReceipt(c.id(), "BANK_TRANSFER", amount, BigDecimal.ZERO,
                null, null, null, "TRF-" + Ids.newToken().substring(0, 8), null, OffsetDateTime.now(), null, null, null, null)));
    }

    static CurrentUser person(String id, String name, String role) {
        Set<String> roles = Set.of(role);
        return new CurrentUser(id, id, name, null, roles, RoleGrants.permissionsFor(roles), Set.of(), null, "test", "2", false);
    }

    private static <T> T as(CurrentUser user, Supplier<T> work) {
        return CurrentUserProvider.runAs(user, work);
    }
}
