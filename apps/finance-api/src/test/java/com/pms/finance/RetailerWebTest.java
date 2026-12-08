package com.pms.finance;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.pms.finance.customers.CustomersApi.CustomerView;
import com.pms.finance.customers.internal.CustomerService;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.platform.security.RoleGrants;
import com.pms.finance.platform.security.Roles;
import com.pms.finance.pricing.internal.PricingService;
import com.pms.finance.sales.internal.OrderService;
import com.pms.finance.sales.internal.Sales;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/** Through the real web layer: retailers never reach the account's money, and see prices only when the distributor shows them. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class RetailerWebTest {

    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;
    @Autowired CustomerService customers;
    @Autowired PricingService pricing;
    @Autowired OrderService orders;

    @Test
    void retailersSeeTheirOrdersWithoutPricesOrTheAccount() throws Exception {
        CustomerView c = distributor();
        String retailerId = "t-retailer-" + Ids.newToken().substring(0, 8);
        jdbc.sql("""
                INSERT INTO sales.distributor_users (user_id, customer_id, name, email, access, needs_approval, retailer_role_at)
                VALUES (:u, :c, 'Abena Retail', :e, 'BUYER', true, now())
                """).param("u", retailerId).param("c", c.id()).param("e", retailerId + "@test.invalid").update();
        Sales.OrderView o = CurrentUserProvider.runAs(user("t-owner-legacy", c, Roles.DISTRIBUTOR), () -> orders.create(new Sales.OrderInput(c.id(),
                List.of(new Sales.LineInput("CEM-SALES-50", new BigDecimal("200"))), "PICKUP", null, LocalDate.now().plusDays(1), null, null, true)));

        // An earlier order remains readable, but new retailer orders use the distributor's store.
        jdbc.sql("UPDATE sales.orders SET created_by = :u, review_status = 'PENDING' WHERE id = :id")
                .param("u", retailerId).param("id", o.id()).update();

        // their order: quantities and status, no prices or values
        mvc.perform(get("/api/v1/portal/orders/" + o.id()).with(token(retailerId, c, Roles.RETAILER)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.order.reviewStatus").value("PENDING"))
                .andExpect(jsonPath("$.order.tonnes").value("10.000"))
                .andExpect(jsonPath("$.order.total").isEmpty())
                .andExpect(jsonPath("$.order.net").isEmpty())
                .andExpect(jsonPath("$.lines[0].quantity").exists())
                .andExpect(jsonPath("$.lines[0].unitPrice").isEmpty())
                .andExpect(jsonPath("$.invoices.length()").value(0));
        mvc.perform(get("/api/v1/portal/orders").with(token(retailerId, c, Roles.RETAILER)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1)) // a page's count stays
                .andExpect(jsonPath("$.items[0].total").isEmpty());
        mvc.perform(get("/api/v1/portal/catalog").with(token(retailerId, c, Roles.RETAILER)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].unitPrice").isEmpty());
        mvc.perform(get("/api/v1/portal/orders/" + o.id() + "/pdf").with(token(retailerId, c, Roles.RETAILER)))
                .andExpect(status().is4xxClientError());

        // the account's money is the owner's
        mvc.perform(get("/api/v1/portal/summary").with(token(retailerId, c, Roles.RETAILER))).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/portal/statement").with(token(retailerId, c, Roles.RETAILER))).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/portal/expenses").with(token(retailerId, c, Roles.RETAILER))).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/portal/team").with(token(retailerId, c, Roles.RETAILER))).andExpect(status().is4xxClientError());

        // the owner sees the same order with its prices, and can choose to show them
        String ownerId = "t-owner-" + Ids.newToken().substring(0, 8);
        mvc.perform(get("/api/v1/portal/orders/" + o.id()).with(token(ownerId, c, Roles.DISTRIBUTOR)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.order.net").value("15000.00"))
                .andExpect(jsonPath("$.order.total").isNotEmpty());
        mvc.perform(get("/api/v1/portal/summary").with(token(ownerId, c, Roles.DISTRIBUTOR))).andExpect(status().isOk());
        jdbc.sql("INSERT INTO sales.distributor_settings (customer_id, show_prices_to_retailers) VALUES (:c, true)").param("c", c.id()).update();
        mvc.perform(get("/api/v1/portal/orders/" + o.id()).with(token(retailerId, c, Roles.RETAILER)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.order.net").value("15000.00"))
                .andExpect(jsonPath("$.order.creditMessage").isEmpty());
        mvc.perform(get("/api/v1/portal/retailer/home").with(token(retailerId, c, Roles.RETAILER)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.earlier").value(1))
                .andExpect(jsonPath("$.open.length()").value(0));

        mvc.perform(get("/api/v1/portal/stock").with(token(retailerId, c, Roles.RETAILER)))
                .andExpect(status().is4xxClientError());
        mvc.perform(post("/api/v1/portal/orders").with(token(retailerId, c, Roles.RETAILER))
                .contentType("application/json").content("""
                    {"lines":[{"sku":"CEM-SALES-50","quantity":10}],"collection":"PICKUP","requestedDate":"2026-12-09"}
                    """))
                .andExpect(status().is4xxClientError());
    }

    private CustomerView distributor() {
        CurrentUser finance = new CurrentUser("t-fin", "t-fin", "Test Finance", null, Set.of(Roles.FINANCE_OFFICER),
                RoleGrants.permissionsFor(Set.of(Roles.FINANCE_OFFICER)), Set.of(), null, "test", "2", false);
        return CurrentUserProvider.runAs(finance, () -> {
            pricing.upsertProduct(new PricingService.ProductInput("CEM-SALES-50", "Test cement 42.5R, 50 kg", "CEMENT_BAGGED", "BAG",
                    new BigDecimal("50"), null, "STD", true, "LOCAL"));
            UUID list = jdbc.sql("SELECT id FROM pricing.price_lists WHERE code = 'TEST-SALES'").query(UUID.class).optional().orElseGet(() -> {
                UUID id = Ids.newId();
                jdbc.sql("INSERT INTO pricing.price_lists (id, code, name) VALUES (:id, 'TEST-SALES', 'Test sales prices')").param("id", id).update();
                jdbc.sql("""
                        INSERT INTO pricing.price_list_items (id, price_list_id, sku, uom, min_qty, unit_price, valid_from)
                        VALUES (:i, :l, 'CEM-SALES-50', 'BAG', 0, 75.00, '2025-01-01')
                        """).param("i", Ids.newId()).param("l", id).update();
                return id;
            });
            return customers.create(new CustomerService.CustomerInput(null, "Web retail distributor " + Ids.newToken().substring(0, 6),
                    null, "DISTRIBUTOR", "ACCOUNT", 30, new BigDecimal("1000000"), "PER_DELIVERY", list, true, false, false, null, null, null,
                    "Greater Accra", null, null, null));
        });
    }

    private static CurrentUser user(String id, CustomerView c, String role) {
        Set<String> roles = Set.of(role);
        return new CurrentUser(id, id, "Abena Retail", null, roles, RoleGrants.permissionsFor(roles), Set.of(), c.id(), "finance-web", "1", false);
    }

    private static RequestPostProcessor token(String id, CustomerView c, String role) {
        return jwt().jwt(j -> j.subject(id).claim("preferred_username", id).claim("name", "Test " + role)
                        .claim("customer_id", c.id().toString()).claim("realm_access", Map.of("roles", List.of(role))))
                .authorities(RoleGrants.permissionsFor(Set.of(role)).stream()
                        .map(p -> (org.springframework.security.core.GrantedAuthority) new SimpleGrantedAuthority("PERM_" + p.name())).toList());
    }
}
