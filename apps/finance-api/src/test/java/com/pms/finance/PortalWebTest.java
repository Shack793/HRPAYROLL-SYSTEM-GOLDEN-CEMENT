package com.pms.finance;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.pms.finance.customers.CustomersApi.CustomerView;
import com.pms.finance.customers.internal.CustomerService;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.platform.security.RoleGrants;
import com.pms.finance.platform.security.Roles;
import com.pms.finance.portal.internal.PortalService;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/**
 * The customer portal and the read-only account link, through the real web layer: a customer sees
 * their own statement and documents, never someone else's.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class PortalWebTest {

    @Autowired MockMvc mvc;
    @Autowired CustomerService customers;
    @Autowired PortalService portal;

    @Test
    void aCustomerReadsTheirOwnStatement() throws Exception {
        CustomerView c = newCustomer();
        mvc.perform(get("/api/v1/portal/statement").with(customerUser(c)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.customer.id").value(c.id().toString()))
                .andExpect(jsonPath("$.closing").exists());
        mvc.perform(get("/api/v1/portal/summary").with(customerUser(c)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.customer.code").value(c.code()));
    }

    @Test
    void aCustomerSeesTwelveMonthsAndTheirAgeing() throws Exception {
        CustomerView c = newCustomer();
        mvc.perform(get("/api/v1/portal/overview").with(customerUser(c)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.monthly.length()").value(12))
                .andExpect(jsonPath("$.monthly[0].billed").exists())
                .andExpect(jsonPath("$.monthly[0].paid").exists())
                .andExpect(jsonPath("$.ageing.current").exists())
                .andExpect(jsonPath("$.ageing.oldest_days").value(0))
                .andExpect(jsonPath("$.timeline.length()").value(0));
    }

    @Test
    void anotherCustomersDocumentIsNotFound() throws Exception {
        CustomerView c = newCustomer();
        mvc.perform(get("/api/v1/portal/documents/" + Ids.newId()).with(customerUser(c)))
                .andExpect(status().isNotFound());
    }

    @Test
    void anAccountLinkShowsTheStatementWithoutSigningIn() throws Exception {
        CustomerView c = newCustomer();
        Map<String, Object> link = CurrentUserProvider.runAs(officer(), () -> portal.createLink(c.id(), null, 7));
        String url = String.valueOf(link.get("url"));
        String token = url.substring(url.lastIndexOf('/') + 1);
        mvc.perform(get("/api/v1/public/account/" + token + "/statement"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.customer.name").value(c.name()));
        mvc.perform(get("/api/v1/public/account/not-a-real-token/statement"))
                .andExpect(status().is4xxClientError());
    }

    private CustomerView newCustomer() {
        return CurrentUserProvider.runAs(officer(), () -> customers.create(new CustomerService.CustomerInput(null,
                "Portal customer " + Ids.newToken().substring(0, 6), null, "RETAILER", "ACCOUNT", 30, new BigDecimal("100000"),
                "DAILY", null, true, false, false, null, null, null, null, null, null, null)));
    }

    private static RequestPostProcessor customerUser(CustomerView c) {
        return jwt().jwt(j -> j.subject("portal-" + c.code()).claim("preferred_username", "portal-" + c.code())
                        .claim("customer_id", c.id().toString()).claim("realm_access", Map.of("roles", List.of(Roles.CUSTOMER))))
                .authorities(new SimpleGrantedAuthority("PERM_PORTAL_SELF"), new SimpleGrantedAuthority("PERM_PORTAL_ACCOUNT"),
                        new SimpleGrantedAuthority("ROLE_customer"));
    }

    private static CurrentUser officer() {
        Set<String> roles = Set.of(Roles.FINANCE_OFFICER);
        return new CurrentUser("t-officer", "t-officer", "Test Officer", null, roles, RoleGrants.permissionsFor(roles), Set.of(), null, "test", "2", false);
    }
}
