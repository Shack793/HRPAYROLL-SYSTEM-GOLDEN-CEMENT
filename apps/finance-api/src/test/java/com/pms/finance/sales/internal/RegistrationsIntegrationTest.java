// Distributor self-registration refuses names and addresses carrying links or markup, and stores the same work whether or not the email is known.
package com.pms.finance.sales.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.pms.finance.platform.error.BusinessRuleException;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest
@ActiveProfiles("test")
class RegistrationsIntegrationTest {

    @Autowired Registrations registrations;
    @Autowired JdbcClient jdbc;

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

    private static void assertRule(Runnable r, String code) {
        assertThatThrownBy(r::run).isInstanceOf(BusinessRuleException.class)
                .satisfies(e -> assertThat(((BusinessRuleException) e).code()).isEqualTo(code));
    }
}
