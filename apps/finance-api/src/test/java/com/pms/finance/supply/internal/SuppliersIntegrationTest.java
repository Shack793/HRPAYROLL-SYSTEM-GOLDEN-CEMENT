// Raw material suppliers kept by the system administrator: checked input, no duplicates, and blocked ones leave the booking choices.
package com.pms.finance.supply.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.platform.security.RoleGrants;
import com.pms.finance.platform.security.Roles;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest
@ActiveProfiles("test")
class SuppliersIntegrationTest {

    static final CurrentUser ADMIN = person("t-sysadmin", "Yaa Asantewaa", Roles.SYSTEM_ADMIN);
    static final CurrentUser RAW = person("t-raw", "Akosua Boateng", Roles.RAW_MATERIAL_OFFICER);

    @Autowired Suppliers suppliers;
    @Autowired Discharges discharges;

    @Test
    void theAdministratorKeepsTheSuppliersOfferedInBookingsAndDischarges() {
        String name = "Keta Gypsum Works " + System.nanoTime() % 100000;
        assertRule(() -> as(RAW, () -> suppliers.add(new Suppliers.SupplierProfileInput(name, "RAW_MATERIAL", null, null, null, null))), "FORBIDDEN");
        assertRule(() -> as(ADMIN, () -> suppliers.add(new Suppliers.SupplierProfileInput("<script>alert(1)</script>", "RAW_MATERIAL", null, null, null, null))), "BAD_NAME");
        assertRule(() -> as(ADMIN, () -> suppliers.add(new Suppliers.SupplierProfileInput(name, "ENERGY", null, null, null, null))), "BAD_CHOICE");
        assertRule(() -> as(ADMIN, () -> suppliers.add(new Suppliers.SupplierProfileInput(name, "RAW_MATERIAL", "12", null, null, null))), "BAD_TIN");
        assertRule(() -> as(ADMIN, () -> suppliers.add(new Suppliers.SupplierProfileInput(name, "RAW_MATERIAL", null, "call me", null, null))), "BAD_PHONE");
        var added = as(ADMIN, () -> suppliers.add(new Suppliers.SupplierProfileInput(name, "RAW_MATERIAL", "c0012345678", "030 221 7740", "Sales@Keta.example", "Keta, Volta Region")));
        assertThat(added.code()).startsWith("SUP-");
        assertThat(added.tin()).isEqualTo("C0012345678");
        assertThat(added.email()).isEqualTo("sales@keta.example");
        assertThat(added.status()).isEqualTo("ACTIVE");
        assertRule(() -> as(ADMIN, () -> suppliers.add(new Suppliers.SupplierProfileInput(name.toUpperCase(), "LOGISTICS", null, null, null, null))), "DUPLICATE");
        assertThat(offered()).contains(added.id());

        var blocked = as(ADMIN, () -> suppliers.setStatus(added.id(), "BLOCKED"));
        assertThat(blocked.status()).isEqualTo("BLOCKED");
        assertThat(offered()).doesNotContain(added.id());
        as(ADMIN, () -> suppliers.setStatus(added.id(), "ACTIVE"));
        assertThat(offered()).contains(added.id());
        var changed = as(ADMIN, () -> suppliers.change(added.id(), new Suppliers.SupplierProfileInput(name + " Ltd", "RAW_MATERIAL", null, "+233 24 318 6620", null, null)));
        assertThat(changed.name()).endsWith(" Ltd");
        assertThat(changed.tin()).isEqualTo("C0012345678");
    }

    @SuppressWarnings("unchecked")
    private List<Object> offered() {
        Map<String, Object> options = as(RAW, discharges::options);
        return ((List<Map<String, Object>>) options.get("suppliers")).stream().map(s -> s.get("id")).toList();
    }

    static CurrentUser person(String id, String name, String role) {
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
