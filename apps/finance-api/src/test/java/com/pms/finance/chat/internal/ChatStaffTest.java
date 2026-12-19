// Who counts as staff for Messages: every staff workspace, including corporate affairs, but not a sign-in that only has HR self-service.
package com.pms.finance.chat.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.RoleGrants;
import com.pms.finance.platform.security.Roles;
import com.pms.finance.sales.SalesDirectory;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ChatStaffTest {

    private final ChatPeople people = new ChatPeople(mock(SalesDirectory.class));

    @Test
    void everyStaffWorkspaceMayUseMessages() {
        for (String role : List.of(Roles.FINANCE_OFFICER, Roles.WEIGHBRIDGE_OPERATOR, Roles.HSE_OFFICER, Roles.LAB_ANALYST,
                Roles.CORPORATE_AFFAIRS_OFFICER, Roles.CORPORATE_AFFAIRS_HEAD, Roles.PROCUREMENT_OFFICER, Roles.GENERAL_MANAGER)) {
            assertThat(people.who(user(role))).as(role).isPresent();
        }
    }

    @Test
    void aSignInWithoutAStaffWorkspaceMayNot() {
        assertThat(people.who(user(Roles.EMPLOYEE))).isEmpty();
    }

    private static CurrentUser user(String role) {
        Set<String> roles = Set.of(role);
        return new CurrentUser("t-" + role, "t-" + role, "Test " + role, null, roles, RoleGrants.permissionsFor(roles), Set.of(), null, "test", "2", false);
    }
}
