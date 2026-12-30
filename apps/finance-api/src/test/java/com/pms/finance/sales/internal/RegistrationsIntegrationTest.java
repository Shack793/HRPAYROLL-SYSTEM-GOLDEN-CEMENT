// Customer registration: links and markup are refused, institutions send an authority letter, a TIN opens one account, an approved contractor withholds tax, and every kind of customer orders like a distributor.
package com.pms.finance.sales.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import com.pms.finance.platform.Ids;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.platform.security.RoleGrants;
import com.pms.finance.platform.security.Roles;
import com.pms.finance.platform.settings.SettingKey;
import com.pms.finance.platform.settings.SettingsService;
import com.pms.finance.pricing.internal.PricingService;
import com.pms.finance.staff.StaffApi;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@SpringBootTest
@ActiveProfiles("test")
class RegistrationsIntegrationTest {

    static final CurrentUser OFFICER = person("t-reg-officer", "Efua Owusu", Roles.SALES_OFFICER);
    static final CurrentUser MANAGER = person("t-reg-manager", "Kwaku Mensah", Roles.SALES_MANAGER);
    static final CurrentUser FINANCE = person("t-reg-finance", "Test Finance", Roles.FINANCE_OFFICER);

    @Autowired Registrations registrations;
    @Autowired DistributorService distributors;
    @Autowired OrderService orders;
    @Autowired PricingService pricing;
    @Autowired SettingsService settings;
    @Autowired JdbcClient jdbc;
    @MockitoBean StaffApi staff;

    @Test
    void anInstitutionSendsItsAuthorityLetterAndATinOpensOneAccount() {
        String ip = "198.51.100." + (int) (System.nanoTime() % 200 + 1);
        String email = "ministry" + System.nanoTime() + "@example.com";
        String tin = tin();
        Registrations.SignUp ministry = new Registrations.SignUp("Ministry of Roads and Highways", tin, "Kofi", "Asante", email, "024 412 3456",
                "Greater Accra", "Ring Road West, Accra", "GA-123-4567", null, "GOVERNMENT", "Roads Ministry", "STANDARD");
        assertRule(() -> registrations.register(ministry, files(), ip), "DOCUMENTS_REQUIRED");
        assertRule(() -> registrations.register(new Registrations.SignUp("Ministry of Roads and Highways", tin, "Kofi", "Asante", email,
                "024 412 3456", "Greater Accra", "Ring Road West, Accra", null, null, "SCHOOL", null, null), letter(), ip), "BAD_CATEGORY");
        registrations.register(ministry, letter(), ip);
        UUID registration = jdbc.sql("SELECT id FROM sales.registrations WHERE email = :e").param("e", email).query(UUID.class).single();
        String token = Ids.newSecret();
        jdbc.sql("UPDATE sales.registrations SET token_hash = :h WHERE id = :id").param("h", Ids.sha256Hex(token)).param("id", registration).update();
        registrations.confirm(token);
        Map<String, Object> app = jdbc.sql("SELECT category, segment, trade_name, tax_class FROM sales.applications WHERE email = :e")
                .param("e", email).query().singleRow();
        assertThat(app).containsEntry("category", "GOVERNMENT").containsEntry("segment", "INSTITUTION")
                .containsEntry("trade_name", "Roads Ministry").containsEntry("tax_class", "STANDARD");
        assertRule(() -> registrations.register(new Registrations.SignUp("Another Office", tin, "Ama", "Serwaa", "other" + email, "024 412 3456",
                "Greater Accra", "Plot 4, Spintex Road", null, null, "NGO", null, null), letter(), ip), "TIN_TAKEN");
    }

    @Test
    void anApprovedContractorBecomesAPendingCustomerThatWithholdsTax() {
        when(staff.createDistributorLogin(any(), any(), any(), any())).thenReturn(new StaffApi.PortalLogin("kc-" + System.nanoTime(), "builder", null, true));
        String email = "builder" + System.nanoTime() + "@example.com";
        Registrations.SignUp builder = new Registrations.SignUp("Asante Builders Limited", tin(), "Yaw", "Asante", email, "024 412 3456",
                "Ashanti", "Adum, Kumasi", "AK-123-4567", null, "CONSTRUCTION", "Asante Builders", "STANDARD");
        UUID id = UUID.fromString(String.valueOf(as(OFFICER, () -> distributors.registerApplication(null, builder, "PREPAID", files())).get("id")));
        as(MANAGER, () -> distributors.decideApplication(id, true, null, null));
        Map<String, Object> customer = jdbc.sql("""
                SELECT c.category, c.segment, c.trade_name, c.wht_agent, c.status FROM customers.customers c
                JOIN sales.applications a ON a.customer_id = c.id WHERE a.id = :id
                """).param("id", id).query().singleRow();
        assertThat(customer).containsEntry("category", "CONSTRUCTION").containsEntry("segment", "CONTRACTOR")
                .containsEntry("trade_name", "Asante Builders").containsEntry("wht_agent", true).containsEntry("status", "PENDING");
    }

    @Test
    void everyKindOfApprovedCustomerOrdersOnThePortalLikeADistributor() {
        String sku = "CEM-KINDS-50";
        as(FINANCE, () -> pricing.upsertProduct(new PricingService.ProductInput(sku, "Test cement 42.5R, 50 kg (every kind of customer)",
                "CEMENT_BAGGED", "BAG", new BigDecimal("50"), null, "STD", true, "LOCAL")));
        priceList("TEST-KINDS-EVERYONE", null, sku, "90.00");
        priceList("TEST-KINDS-CONTRACTOR", "CONTRACTOR", sku, "80.00");
        BigDecimal truck = BigDecimal.valueOf(settings.integer(SettingKey.SALES_TRUCK_MAX_BAGS));
        Map<String, String> businesses = Map.of("CONSTRUCTION", "Boateng Builders Limited", "FACTORY", "Boateng Blocks Factory",
                "GOVERNMENT", "Ministry of Works and Housing", "RETAILER", "Boateng Cement Shop");
        Map<String, String> prices = Map.of("CONSTRUCTION", "80.00", "FACTORY", "80.00", "GOVERNMENT", "90.00", "RETAILER", "90.00");
        // This test is about who may order and at what price, so every order waits for the sales manager here.
        as(CurrentUser.system("Manager approval test"), () -> settings.update(SettingKey.SALES_AUTO_APPROVE_OWN_ORDERS.key(), "false"));
        try {
        businesses.forEach((category, business) -> {
            String login = "kc-" + category.toLowerCase(Locale.ROOT) + "-" + System.nanoTime();
            when(staff.createDistributorLogin(any(), any(), any(), any())).thenReturn(new StaffApi.PortalLogin(login, "owner", null, true));
            Registrations.SignUp s = new Registrations.SignUp(business, tin(), "Akua", "Boateng", "kind" + System.nanoTime() + "@example.com",
                    "024 412 3456", "Greater Accra", "Plot 9, Community 1, Tema", null, null, category, null, "STANDARD");
            List<Registrations.Upload> docs = Registrations.INSTITUTIONS.contains(category) ? letter() : files();
            UUID id = UUID.fromString(String.valueOf(as(OFFICER, () -> distributors.registerApplication(null, s, "PREPAID", docs)).get("id")));
            as(MANAGER, () -> distributors.decideApplication(id, true, null, null));
            UUID customer = jdbc.sql("SELECT customer_id FROM sales.applications WHERE id = :id").param("id", id).query(UUID.class).single();
            jdbc.sql("UPDATE customers.customers SET status = 'ACTIVE' WHERE id = :c").param("c", customer).update();
            Sales.OrderView o = as(owner(login, customer), () -> orders.create(new Sales.OrderInput(null, List.of(new Sales.LineInput(sku, truck)),
                    "PICKUP", null, LocalDate.now(ZoneId.of("Africa/Accra")).plusDays(1), "BANK_TRANSFER", null, true)));
            assertThat(o.status()).as(category).isEqualTo("SUBMITTED");
            assertThat(orders.lines(o.id())).filteredOn(l -> sku.equals(l.sku())).singleElement()
                    .satisfies(l -> assertThat(l.unitPrice()).as(category).isEqualByComparingTo(prices.get(category)));
        });
        } finally {
            as(CurrentUser.system("Test cleanup"), () -> settings.update(SettingKey.SALES_AUTO_APPROVE_OWN_ORDERS.key(), "false"));
        }
    }

    @Test
    void namesAndAddressesWithLinksOrMarkupAreRefusedAndAGoodSignUpIsKept() {
        String ip = "198.51.100." + (int) (System.nanoTime() % 200 + 1);
        String email = "signup" + System.nanoTime() + "@example.com";
        assertRule(() -> registrations.register(signUp("Ama", "<script>alert(1)</script>", email, "Plot 4, Spintex Road"), files(), ip), "BAD_TEXT");
        assertRule(() -> registrations.register(signUp("Click http://evil.example to claim", "Serwaa", email, "Plot 4"), files(), ip), "BAD_TEXT");
        assertRule(() -> registrations.register(new Registrations.SignUp("Win at www.evil.com", tin(), "Ama", "Serwaa", email, "024 412 3456",
                "Greater Accra", "Plot 4, Spintex Road", null, null), files(), ip), "BAD_TEXT");
        registrations.register(signUp("Ama", "Serwaa-Mensah", email, "Plot 4, Spintex Road, Accra"), files(), ip);
        assertThat(jdbc.sql("SELECT count(*) FROM sales.registrations WHERE email = :e").param("e", email).query(Long.class).single()).isEqualTo(1);
        assertThat(jdbc.sql("""
                SELECT count(*) FROM sales.registration_files f JOIN sales.registrations r ON r.id = f.registration_id WHERE r.email = :e
                """).param("e", email).query(Long.class).single()).isEqualTo(2);
    }

    private static Registrations.SignUp signUp(String first, String last, String email, String address) {
        return new Registrations.SignUp("Serwaa Building Supplies", tin(), first, last, email, "024 412 3456", "Greater Accra", address, null, null);
    }

    /** A TIN in the GRA's format, new each run. */
    private static String tin() {
        return "C" + String.format("%010d", java.util.concurrent.ThreadLocalRandom.current().nextLong(10_000_000_000L));
    }

    private static List<Registrations.Upload> files() {
        byte[] pdf = "%PDF-1.4\n%sign-up test\n".getBytes();
        return List.of(new Registrations.Upload("REGISTRATION", "certificate.pdf", "application/pdf", pdf),
                new Registrations.Upload("GHANA_CARD", "card.pdf", "application/pdf", pdf));
    }

    private static List<Registrations.Upload> letter() {
        byte[] pdf = "%PDF-1.4\n%authority letter\n".getBytes();
        return List.of(new Registrations.Upload("AUTHORITY_LETTER", "letter.pdf", "application/pdf", pdf),
                new Registrations.Upload("GHANA_CARD", "card.pdf", "application/pdf", pdf));
    }

    private void priceList(String code, String segment, String sku, String price) {
        UUID list = jdbc.sql("SELECT id FROM pricing.price_lists WHERE code = :c").param("c", code).query(UUID.class).optional().orElseGet(() -> {
            UUID id = Ids.newId();
            jdbc.sql("INSERT INTO pricing.price_lists (id, code, name, segment) VALUES (:id, :c, :c, :s)")
                    .param("id", id).param("c", code).param("s", segment).update();
            return id;
        });
        jdbc.sql("""
                INSERT INTO pricing.price_list_items (id, price_list_id, sku, uom, min_qty, unit_price, valid_from)
                SELECT :i, :l, :sku, 'BAG', 0, :p, '2025-01-01'
                WHERE NOT EXISTS (SELECT 1 FROM pricing.price_list_items WHERE price_list_id = :l AND sku = :sku)
                """).param("i", Ids.newId()).param("l", list).param("sku", sku).param("p", new BigDecimal(price)).update();
    }

    private static CurrentUser owner(String login, UUID customer) {
        Set<String> roles = Set.of(Roles.DISTRIBUTOR);
        return new CurrentUser(login, login, "Akua Boateng", null, roles, RoleGrants.permissionsFor(roles), Set.of(), customer,
                "finance-web", "1", false);
    }

    private static CurrentUser person(String id, String name, String role) {
        Set<String> roles = Set.of(role);
        return new CurrentUser(id, id, name, null, roles, RoleGrants.permissionsFor(roles), Set.of(), null, "test", "2", false);
    }

    private static <T> T as(CurrentUser user, Supplier<T> work) {
        return CurrentUserProvider.runAs(user, work);
    }

    private static void assertRule(Runnable r, String code) {
        assertThatThrownBy(r::run).isInstanceOf(BusinessRuleException.class)
                .satisfies(e -> assertThat(((BusinessRuleException) e).code()).isEqualTo(code));
    }
}
