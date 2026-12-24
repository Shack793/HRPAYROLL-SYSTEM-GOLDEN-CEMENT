// Customer registration: links and markup are refused, institutions send an authority letter, a TIN opens one account, and an approved contractor becomes a withholding customer.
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
import com.pms.finance.staff.StaffApi;
import java.util.List;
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

    @Autowired Registrations registrations;
    @Autowired DistributorService distributors;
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
