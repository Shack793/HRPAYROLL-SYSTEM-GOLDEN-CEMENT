package com.pms.finance.sales.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import com.pms.finance.customers.CustomersApi.CustomerView;
import com.pms.finance.customers.internal.CustomerService;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.platform.security.RoleGrants;
import com.pms.finance.platform.security.Roles;
import com.pms.finance.staff.StaffApi;
import java.math.BigDecimal;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * A distributor's e-mails go to the address typed on the customer record and to each owner's profile e-mail,
 * not the copy of it taken when their sign-in was made.
 */
@SpringBootTest
@ActiveProfiles("test")
class PortalEmailsIntegrationTest {

    static final CurrentUser OFFICER = new CurrentUser("t-officer", "t-officer", "Test Officer", null, java.util.Set.of(Roles.FINANCE_OFFICER),
            RoleGrants.permissionsFor(java.util.Set.of(Roles.FINANCE_OFFICER)), java.util.Set.of(), null, "test", "2", false);

    @Autowired JdbcClient jdbc;
    @Autowired CustomerService customers;
    @Autowired CustomerMail mail;
    @MockitoBean StaffApi staff;

    @Test
    void ownersGetMailAtTheirProfileEmailAndTheAccountAtItsOwn() {
        String tag = Ids.newToken().substring(0, 6).toLowerCase();
        String account = "accounts@shop-" + tag + ".example";
        java.util.UUID prices = jdbc.sql("SELECT id FROM pricing.price_lists ORDER BY code LIMIT 1").query(java.util.UUID.class).single();
        CustomerView c = CurrentUserProvider.runAs(OFFICER, () -> customers.create(new CustomerService.CustomerInput(null, "Profile test " + tag,
                null, "DISTRIBUTOR", "ACCOUNT", 30, new BigDecimal("1000000"), "DAILY", prices, true, false, false, account, null, null, null, null, null, null)));
        String owner = "owner-" + tag;
        String buyer = "buyer-" + tag;
        jdbc.sql("""
                INSERT INTO sales.distributor_users (user_id, customer_id, name, email, access, primary_owner)
                VALUES (:o, :c, 'Owner', :oe, 'OWNER', true), (:b, :c, 'Buyer', :be, 'BUYER', false)
                """).param("o", owner).param("b", buyer).param("c", c.id())
                .param("oe", "old-" + tag + "@signup.example").param("be", "buyer-" + tag + "@signup.example").update();

        String profile = "New.Address-" + tag + "@Gmail.com";
        when(staff.member(anyString())).thenReturn(Optional.empty());
        when(staff.member(owner)).thenReturn(Optional.of(new StaffApi.Member(owner, "owner", "Owner", profile, true)));

        assertThat(mail.recipients(c.id())).containsExactly(account, profile.toLowerCase());
        // The stored copy catches up, so lists and the team page show the same address.
        assertThat(jdbc.sql("SELECT email FROM sales.distributor_users WHERE user_id = :u").param("u", owner).query(String.class).single())
                .isEqualTo(profile.toLowerCase());

        // If the profile can't be read, the copy is still used rather than sending nothing.
        when(staff.member(owner)).thenThrow(new RuntimeException("Keycloak is down"));
        assertThat(mail.recipients(c.id())).containsExactly(account, profile.toLowerCase());
    }
}
