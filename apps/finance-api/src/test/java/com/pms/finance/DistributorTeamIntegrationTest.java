package com.pms.finance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.pms.finance.customers.CustomersApi.CustomerView;
import com.pms.finance.customers.internal.CustomerService;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.platform.security.RoleGrants;
import com.pms.finance.platform.security.Roles;
import com.pms.finance.sales.internal.DistributorTeam;
import com.pms.finance.sales.internal.OrderReads;
import com.pms.finance.staff.StaffApi;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** The distributor's retailers, run by its owner: add (retailers only), rules, suspend, resume, rename, delete, and who may touch whom. */
@SpringBootTest
@ActiveProfiles("test")
class DistributorTeamIntegrationTest {

    static final CurrentUser FINANCE = new CurrentUser("t-fin", "t-fin", "Test Finance", null, Set.of(Roles.FINANCE_OFFICER),
            RoleGrants.permissionsFor(Set.of(Roles.FINANCE_OFFICER)), Set.of(), null, "test", "2", false);

    @Autowired JdbcClient jdbc;
    @Autowired CustomerService customers;
    @Autowired DistributorTeam team;
    @Autowired OrderReads reads;
    @MockitoBean StaffApi staff;

    @Autowired com.pms.finance.sales.internal.RetailerSignIns signIns;

    @Test
    void ownersAddRetailersOnlyAndRunThem() {
        CustomerView c = distributor();
        CurrentUser main = portalUser(c, "Ama Main");
        when(staff.createRetailerLogin(any(), anyString(), anyString(), anyString(), any()))
                .thenAnswer(i -> new StaffApi.PortalLogin("t-member-" + Ids.newToken().substring(0, 8), i.getArgument(3), null, false));

        // an owner from before teams had rows gets one, as the main owner
        Map<String, Object> first = as(main, team::overview);
        assertThat(first.get("mainOwner")).isEqualTo(true);
        assertThat(first.get("showPrices")).isEqualTo(false);
        assertThat(people(first)).singleElement().satisfies(p -> {
            assertThat(p.get("user_id")).isEqualTo(main.id());
            assertThat(p.get("access")).isEqualTo("OWNER");
            assertThat(p.get("status")).isEqualTo("ACTIVE");
        });
        assertThat(as(main, reads::portalHome).get("teamMember")).isEqualTo(false); // owners keep the owner's home

        // everyone added is a retailer, with a retailer's sign-in, and every order of theirs waits for approval
        String kofi = (String) as(main, () -> team.invite(new DistributorTeam.TeamInput("Kofi", "Boateng", "kofi-" + c.code() + "@test.invalid", "RETAILER", "Cement#Kofi2026"))).get("userId");
        String esi = (String) as(main, () -> team.invite(new DistributorTeam.TeamInput("Esi", "Mensah", "esi-" + c.code() + "@test.invalid", null, "Cement#Esi20266",
                new BigDecimal("40"), "tonnes"))).get("userId");
        verify(staff, org.mockito.Mockito.never()).createDistributorLogin(any(), anyString(), anyString(), anyString(), any());
        assertThat(jdbc.sql("SELECT access || ' ' || needs_approval FROM sales.distributor_users WHERE user_id = :u").param("u", kofi).query(String.class).single())
                .isEqualTo("BUYER true");
        assertThat(jdbc.sql("SELECT needs_approval::text || ' ' || monthly_limit::text || ' ' || limit_unit || ' ' || (retailer_role_at IS NOT NULL)::text FROM sales.distributor_users WHERE user_id = :u")
                .param("u", esi).query(String.class).single()).isEqualTo("true 40.00 TONNES true");
        assertRule(() -> as(main, () -> team.invite(new DistributorTeam.TeamInput("O", "W", "owner2-" + c.code() + "@test.invalid", "OWNER", "Cement#Own2026"))), "RETAILERS_ONLY");
        assertRule(() -> as(main, () -> team.invite(new DistributorTeam.TeamInput("V", "W", "viewer-" + c.code() + "@test.invalid", "VIEWER", "Cement#View2026"))), "RETAILERS_ONLY");
        assertRule(() -> as(main, () -> team.invite(new DistributorTeam.TeamInput("K", "B", "KOFI-" + c.code() + "@test.invalid", "RETAILER", "Cement#Kofi2027"))), "ALREADY_ON_TEAM");
        assertRule(() -> as(main, () -> team.changeAccess(kofi, "OWNER")), "RETAILERS_ONLY");

        // the sign-in service says Esi hasn't chosen her own password yet
        when(staff.distributorLoginStates(any())).thenReturn(Map.of(esi, new StaffApi.LoginState(true, true, 0, null)));
        Map<String, Object> listed = as(main, team::overview);
        assertThat(((Map<?, ?>) listed.get("seats")).get("used")).isEqualTo(3);
        assertThat(people(listed)).filteredOn(p -> esi.equals(p.get("user_id"))).singleElement().satisfies(p -> {
            assertThat(p.get("status")).isEqualTo("INVITED");
            assertThat(p.get("limit_unit")).isEqualTo("TONNES");
            assertThat(p).doesNotContainKey("needs_approval"); // no longer a choice
        });

        // rules: a monthly limit in tonnes or cedis, or none (approval is never switched off)
        as(main, () -> team.rules(kofi, new DistributorTeam.RulesInput(new BigDecimal("250000"), "GHS")));
        assertThat(people(as(main, team::overview))).filteredOn(p -> kofi.equals(p.get("user_id"))).singleElement()
                .satisfies(p -> assertThat(p.get("limit_unit")).isEqualTo("GHS"));
        assertRule(() -> as(main, () -> team.rules(kofi, new DistributorTeam.RulesInput(new BigDecimal("-1"), "TONNES"))), "LIMIT_AMOUNT");
        assertRule(() -> as(main, () -> team.rules(kofi, new DistributorTeam.RulesInput(new BigDecimal("5"), "BAGS"))), "LIMIT_UNIT");
        assertRule(() -> as(main, () -> team.rules(main.id(), new DistributorTeam.RulesInput(null, null))), "SELF");
        as(main, () -> team.rules(kofi, new DistributorTeam.RulesInput(null, "NONE")));
        assertThat(people(as(main, team::overview))).filteredOn(p -> kofi.equals(p.get("user_id"))).singleElement()
                .satisfies(p -> assertThat(p.get("monthly_limit")).isNull());
        assertThat(jdbc.sql("SELECT needs_approval FROM sales.distributor_users WHERE user_id = :u").param("u", kofi).query(Boolean.class).single()).isTrue();
        assertThatThrownBy(() -> jdbc.sql("UPDATE sales.distributor_users SET needs_approval = false WHERE user_id = :u").param("u", kofi).update())
                .hasMessageContaining("ck_distributor_users_approval");

        // retailers don't see or run the team
        CurrentUser kofiUser = retailerUser(c, "Kofi Boateng", kofi);
        assertRule(() -> as(kofiUser, team::overview), "PORTAL_ACCESS");
        assertRule(() -> as(kofiUser, () -> team.member(esi)), "PORTAL_ACCESS");
        assertRule(() -> as(kofiUser, () -> { team.suspend(esi, null); return null; }), "PORTAL_ACCESS");
        assertRule(() -> as(kofiUser, () -> team.invite(new DistributorTeam.TeamInput("X", "Y", "x-" + c.code() + "@test.invalid", null, "Cement#Xyz2026"))), "PORTAL_ACCESS");
        assertRule(() -> as(main, () -> { team.suspend(main.id(), null); return null; }), "SELF");
        as(main, () -> { team.rename(esi, "Esi", "Mensah-Owusu"); return null; });
        verify(staff).renameDistributorLogin(esi, "Esi", "Mensah-Owusu");

        // suspend and resume, with the reason kept
        as(main, () -> { team.suspend(kofi, "On leave until January"); return null; });
        verify(staff).setDistributorLoginEnabled(kofi, false);
        assertThat(people(as(main, team::overview))).filteredOn(p -> kofi.equals(p.get("user_id"))).singleElement().satisfies(p -> {
            assertThat(p.get("status")).isEqualTo("SUSPENDED");
            assertThat(p.get("suspend_reason")).isEqualTo("On leave until January");
            assertThat(p.get("suspended_by_name")).isEqualTo("Ama Main");
        });
        assertRule(() -> as(main, () -> { team.setPassword(kofi, "Cement#Kofi2028"); return null; }), "SUSPENDED");
        as(main, () -> { team.resume(kofi); return null; });
        verify(staff).setDistributorLoginEnabled(kofi, true);

        // delete: typed email required; afterwards the row stays, inactive, and never reads as an owner
        assertRule(() -> as(main, () -> { team.delete(esi, "someone@else.gh"); return null; }), "CONFIRM");
        as(main, () -> { team.delete(esi, "ESI-" + c.code() + "@test.invalid"); return null; });
        verify(staff).deleteDistributorLogin(esi);
        assertThat(people(as(main, team::overview))).extracting(p -> p.get("user_id")).containsExactlyInAnyOrder(main.id(), kofi);
        CurrentUser esiUser = retailerUser(c, "Esi Mensah-Owusu", esi);
        assertRule(() -> as(esiUser, () -> reads.list(null, null, null, null, null, null, 0, 10)), "PORTAL_ACCESS");

        // the history says what happened, newest first
        List<?> history = (List<?>) as(main, () -> team.member(kofi)).get("history");
        assertThat(history.stream().map(h -> (Object) ((Map<?, ?>) h).get("action")).toList())
                .containsSubsequence((Object) "sales.team_resumed", "sales.team_suspended", "sales.team_rules", "sales.team_invited");
        assertThat(history).anySatisfy(h -> assertThat(((Map<?, ?>) h).get("reason")).isEqualTo("On leave until January"));
        verify(staff, org.mockito.Mockito.never()).setDistributorPassword(eq(main.id()), any());
    }

    @Test
    void teamMembersFromBeforeRetailersGetTheRetailerSignIn() {
        CustomerView c = distributor();
        String old = "t-old-" + Ids.newToken().substring(0, 8);
        jdbc.sql("""
                INSERT INTO sales.distributor_users (user_id, customer_id, name, email, access) VALUES (:u, :c, 'Old Member', :e, 'BUYER')
                """).param("u", old).param("c", c.id()).param("e", old + "@test.invalid").update();
        when(staff.makeRetailer(anyString())).thenReturn(true);
        signIns.run();
        verify(staff).makeRetailer(old);
        assertThat(jdbc.sql("SELECT retailer_role_at IS NOT NULL FROM sales.distributor_users WHERE user_id = :u").param("u", old)
                .query(Boolean.class).single()).isTrue();
    }

    @Test
    void anOwnerFromBeforeRetailersIsMadeARetailerAtOnce() {
        CustomerView c = distributor();
        CurrentUser main = portalUser(c, "Ama Main");
        as(main, team::overview); // the main owner's row
        String co = "t-co-" + Ids.newToken().substring(0, 8);
        String later = "t-co-" + Ids.newToken().substring(0, 8);
        for (String id : List.of(co, later)) {
            jdbc.sql("""
                    INSERT INTO sales.distributor_users (user_id, customer_id, name, email, access) VALUES (:u, :c, 'Co Owner', :e, 'OWNER')
                    """).param("u", id).param("c", c.id()).param("e", id + "@test.invalid").update();
        }
        when(staff.makeRetailer(co)).thenReturn(true);
        as(main, () -> team.changeAccess(co, "RETAILER"));
        verify(staff).makeRetailer(co);
        Map<String, Object> row = jdbc.sql("SELECT access, needs_approval, retailer_role_at IS NOT NULL AS switched FROM sales.distributor_users WHERE user_id = :u")
                .param("u", co).query().singleRow();
        assertThat(row).containsEntry("access", "BUYER").containsEntry("needs_approval", true).containsEntry("switched", true);

        // the sign-in service is down: the change still stands, and the catch-up job switches the sign-in later
        when(staff.makeRetailer(later)).thenThrow(new IllegalStateException("sign-in service unreachable"));
        as(main, () -> team.changeAccess(later, "RETAILER"));
        assertThat(jdbc.sql("SELECT access FROM sales.distributor_users WHERE user_id = :u").param("u", later).query(String.class).single()).isEqualTo("BUYER");
        assertThat(jdbc.sql("SELECT retailer_role_at IS NULL FROM sales.distributor_users WHERE user_id = :u").param("u", later).query(Boolean.class).single()).isTrue();
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> people(Map<String, Object> overview) {
        return (List<Map<String, Object>>) overview.get("people");
    }

    private CustomerView distributor() {
        return as(FINANCE, () -> customers.create(new CustomerService.CustomerInput(null, "Team distributor " + Ids.newToken().substring(0, 6),
                null, "DISTRIBUTOR", "CASH", 0, BigDecimal.ZERO, "PER_DELIVERY", null, true, false, false, null, null, null, "Greater Accra",
                null, null, null)));
    }

    private static CurrentUser portalUser(CustomerView c, String name) {
        return portalUser(c, name, "t-owner-" + Ids.newToken().substring(0, 8));
    }

    private static CurrentUser retailerUser(CustomerView c, String name, String id) {
        Set<String> roles = Set.of(Roles.RETAILER);
        return new CurrentUser(id, id, name, id + "@test.invalid", roles, RoleGrants.permissionsFor(roles), Set.of(), c.id(), "finance-web", "1", false);
    }

    private static CurrentUser portalUser(CustomerView c, String name, String id) {
        Set<String> roles = Set.of(Roles.DISTRIBUTOR);
        return new CurrentUser(id, id, name, id + "@test.invalid", roles, RoleGrants.permissionsFor(roles), Set.of(), c.id(), "finance-web", "1", false);
    }

    private static <T> T as(CurrentUser user, Supplier<T> work) {
        return CurrentUserProvider.runAs(user, work);
    }

    private static void assertRule(Runnable call, String code) {
        assertThatThrownBy(call::run).isInstanceOf(BusinessRuleException.class).extracting("code").isEqualTo(code);
    }

    private interface Runnable {
        void run();
    }
}
