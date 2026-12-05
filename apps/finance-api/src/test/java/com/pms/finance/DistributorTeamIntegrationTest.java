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

/** The distributor's team, run by its owners: add, promote, suspend, resume, rename, delete, and who may touch whom. */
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

    @Test
    void ownersRunTheirTeamAndTheMainOwnerIsOutOfEveryCoOwnersReach() {
        CustomerView c = distributor();
        CurrentUser main = portalUser(c, "Ama Main");
        when(staff.createDistributorLogin(any(), anyString(), anyString(), anyString(), any()))
                .thenAnswer(i -> new StaffApi.PortalLogin("t-member-" + Ids.newToken().substring(0, 8), i.getArgument(3), null, false));

        // an owner from before teams had rows gets one, as the main owner
        Map<String, Object> first = as(main, team::overview);
        assertThat(first.get("mainOwner")).isEqualTo(true);
        assertThat(people(first)).singleElement().satisfies(p -> {
            assertThat(p.get("user_id")).isEqualTo(main.id());
            assertThat(p.get("access")).isEqualTo("OWNER");
            assertThat(p.get("status")).isEqualTo("ACTIVE");
        });
        assertThat(as(main, reads::portalHome).get("teamMember")).isEqualTo(false); // owners keep the owner's home

        String kofi = (String) as(main, () -> team.invite(new DistributorTeam.TeamInput("Kofi", "Boateng", "kofi-" + c.code() + "@test.invalid", "RETAILER", "Cement#Kofi2026"))).get("userId");
        String esi = (String) as(main, () -> team.invite(new DistributorTeam.TeamInput("Esi", "Mensah", "esi-" + c.code() + "@test.invalid", "ACCOUNTS", "Cement#Esi20266"))).get("userId");
        assertThat(jdbc.sql("SELECT access FROM sales.distributor_users WHERE user_id = :u").param("u", kofi).query(String.class).single()).isEqualTo("BUYER");
        assertRule(() -> as(main, () -> team.invite(new DistributorTeam.TeamInput("K", "B", "KOFI-" + c.code() + "@test.invalid", "VIEWER", "Cement#Kofi2027"))), "ALREADY_ON_TEAM");

        // the sign-in service says Esi hasn't chosen her own password yet
        when(staff.distributorLoginStates(any())).thenReturn(Map.of(esi, new StaffApi.LoginState(true, true, 0, null)));
        Map<String, Object> listed = as(main, team::overview);
        assertThat(((Map<?, ?>) listed.get("seats")).get("used")).isEqualTo(3);
        assertThat(people(listed)).filteredOn(p -> esi.equals(p.get("user_id"))).singleElement().satisfies(p -> assertThat(p.get("status")).isEqualTo("INVITED"));

        // promote Kofi to co-owner: he runs the team but can't touch the main owner, or himself
        as(main, () -> team.changeAccess(kofi, "OWNER"));
        CurrentUser kofiUser = portalUser(c, "Kofi Boateng", kofi);
        assertThat(as(kofiUser, team::overview).get("mainOwner")).isEqualTo(false);
        assertRule(() -> as(kofiUser, () -> { team.suspend(main.id(), "take over"); return null; }), "MAIN_OWNER");
        assertRule(() -> as(kofiUser, () -> { team.delete(main.id(), main.id()); return null; }), "MAIN_OWNER");
        assertRule(() -> as(kofiUser, () -> team.changeAccess(main.id(), "VIEWER")), "MAIN_OWNER");
        assertRule(() -> as(kofiUser, () -> { team.setPassword(main.id(), "Cement#Grab2026"); return null; }), "MAIN_OWNER");
        assertRule(() -> as(kofiUser, () -> { team.signOut(main.id()); return null; }), "MAIN_OWNER");
        assertRule(() -> as(kofiUser, () -> { team.suspend(kofi, null); return null; }), "SELF");
        as(kofiUser, () -> { team.rename(esi, "Esi", "Mensah-Owusu"); return null; });
        verify(staff).renameDistributorLogin(esi, "Esi", "Mensah-Owusu");

        // Esi (accounts) can't run the team
        CurrentUser esiUser = portalUser(c, "Esi Mensah-Owusu", esi);
        assertRule(() -> as(esiUser, () -> { team.suspend(kofi, null); return null; }), "PORTAL_ACCESS");

        // suspend and resume, with the reason kept
        as(main, () -> { team.suspend(kofi, "On leave until January"); return null; });
        verify(staff).setDistributorLoginEnabled(kofi, false);
        assertThat(people(as(main, team::overview))).filteredOn(p -> kofi.equals(p.get("user_id"))).singleElement().satisfies(p -> {
            assertThat(p.get("status")).isEqualTo("SUSPENDED");
            assertThat(p.get("suspend_reason")).isEqualTo("On leave until January");
            assertThat(p.get("suspended_by_name")).isEqualTo("Ama Main");
        });
        assertRule(() -> as(kofiUser, team::overview), "PORTAL_ACCESS"); // a suspended owner has no access at all
        assertRule(() -> as(main, () -> { team.setPassword(kofi, "Cement#Kofi2028"); return null; }), "SUSPENDED");
        as(main, () -> { team.resume(kofi); return null; });
        verify(staff).setDistributorLoginEnabled(kofi, true);

        // delete: typed email required; afterwards the row stays, inactive, and never reads as an owner
        assertRule(() -> as(main, () -> { team.delete(esi, "someone@else.gh"); return null; }), "CONFIRM");
        as(main, () -> { team.delete(esi, "ESI-" + c.code() + "@test.invalid"); return null; });
        verify(staff).deleteDistributorLogin(esi);
        assertThat(people(as(main, team::overview))).extracting(p -> p.get("user_id")).containsExactlyInAnyOrder(main.id(), kofi);
        assertRule(() -> as(esiUser, team::overview), "PORTAL_ACCESS");

        // the history says what happened, newest first
        List<?> history = (List<?>) as(main, () -> team.member(kofi)).get("history");
        assertThat(history.stream().map(h -> (Object) ((Map<?, ?>) h).get("action")).toList())
                .containsSubsequence((Object) "sales.team_resumed", "sales.team_suspended", "sales.team_access", "sales.team_invited");
        assertThat(history).anySatisfy(h -> assertThat(((Map<?, ?>) h).get("reason")).isEqualTo("On leave until January"));
        assertThat(history).anySatisfy(h -> assertThat(((Map<?, ?>) h).get("after_access")).isEqualTo("OWNER"));
        verify(staff, org.mockito.Mockito.never()).setDistributorPassword(eq(main.id()), any());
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
