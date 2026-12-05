package com.pms.finance.staff.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.pms.finance.customers.CustomersApi;
import com.pms.finance.customers.CustomersApi.CustomerView;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.security.Roles;
import com.pms.finance.staff.StaffApi.PortalLogin;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Distributor sign-ins made from the portal: with the owner's password (no e-mail yet) or by e-mailed link. */
class StaffApiAdapterTest {

    private final StaffServiceTest.FakeDirectory directory = new StaffServiceTest.FakeDirectory();
    private final CustomersApi customers = mock(CustomersApi.class);
    private final StaffApiAdapter adapter = new StaffApiAdapter(directory, customers, mock(AuditService.class));
    private final UUID customerId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        CustomerView c = mock(CustomerView.class);
        when(c.name()).thenReturn("Tema Depot Distributors");
        when(c.code()).thenReturn("CUS-00001");
        when(c.status()).thenReturn("ACTIVE");
        when(c.active()).thenReturn(true);
        when(customers.find(customerId)).thenReturn(Optional.of(c));
    }

    @Test
    void theOwnersPasswordStartsTheSignInAndNoEmailIsSent() {
        PortalLogin login = adapter.createDistributorLogin(customerId, "Kofi", "Boateng", "Kofi@Tema.gh", "Cement#Kofi2026");
        var e = directory.entries.get(login.id());
        assertThat(e.password).isEqualTo("Cement#Kofi2026");
        assertThat(e.temporary).isTrue(); // they choose their own at first sign-in
        assertThat(e.person.requiredActions()).contains("UPDATE_PASSWORD");
        assertThat(e.roles).containsExactly(Roles.DISTRIBUTOR);
        assertThat(login.username()).isEqualTo("kofi@tema.gh");
        assertThat(login.invitationSent()).isFalse();
        assertThat(login.temporaryPassword()).isNull(); // never echoed back
        assertThat(directory.emailed).isEmpty();
    }

    @Test
    void withoutAPasswordTheyAreEmailedALink() {
        PortalLogin login = adapter.createDistributorLogin(customerId, "Esi", "Mensah", "esi@tema.gh", null);
        assertThat(directory.emailed).containsExactly(login.id());
        assertThat(login.invitationSent()).isTrue();
        assertThat(directory.entries.get(login.id()).password).isNull();
    }

    @Test
    void weakPasswordsAreRefusedInPlainWordsBeforeAnyoneIsCreated() {
        assertWeak(() -> adapter.createDistributorLogin(customerId, "Kofi", "Boateng", "kofi@tema.gh", "short1!A"), "at least 12 characters");
        assertWeak(() -> adapter.createDistributorLogin(customerId, "Kofi", "Boateng", "kofi@tema.gh", "alllowercase12!"), "a capital letter");
        assertWeak(() -> adapter.createDistributorLogin(customerId, "Kofi", "Boateng", "kofi@tema.gh", "NoSymbolsHere123"), "a symbol");
        assertWeak(() -> adapter.createDistributorLogin(customerId, "Kofi", "Boateng", "kofi@tema.gh", "NoNumbersHere!!"), "a number");
        assertWeak(() -> adapter.createDistributorLogin(customerId, "Kofi", "Boateng", "kofi1@tema.gh", "Kofi1@Tema.gh"), "same as the email");
        assertThat(directory.entries).isEmpty();
    }

    @Test
    void theOwnerCanSetANewPasswordOnlyForDistributorSignIns() {
        String member = adapter.createDistributorLogin(customerId, "Esi", "Mensah", "esi@tema.gh", null).id();
        adapter.setDistributorPassword(member, "Fresh!Start2026");
        assertThat(directory.entries.get(member).password).isEqualTo("Fresh!Start2026");
        assertThat(directory.entries.get(member).temporary).isTrue();
        assertThat(directory.signedOut).contains(member);

        String cashier = directory.add("cashier", Set.of(Roles.CASHIER), true);
        assertThatThrownBy(() -> adapter.setDistributorPassword(cashier, "Fresh!Start2026"))
                .isInstanceOf(BusinessRuleException.class).extracting("code").isEqualTo("NOT_DISTRIBUTOR_LOGIN");
        assertThat(directory.entries.get(cashier).password).isNull();
        assertWeak(() -> adapter.setDistributorPassword(member, "weak"), "at least 12 characters");
    }

    private static void assertWeak(Runnable call, String says) {
        assertThatThrownBy(call::run).isInstanceOf(BusinessRuleException.class).hasMessageContaining(says)
                .extracting("code").isEqualTo("PASSWORD_WEAK");
    }

    private interface Runnable {
        void run();
    }
}
