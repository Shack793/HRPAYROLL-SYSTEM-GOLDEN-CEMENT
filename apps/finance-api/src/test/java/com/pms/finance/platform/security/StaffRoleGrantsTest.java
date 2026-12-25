package com.pms.finance.platform.security;

import static org.assertj.core.api.Assertions.assertThat;
import java.util.Set;
import org.junit.jupiter.api.Test;

class StaffRoleGrantsTest {
    @Test
    void systemAndHrAdministratorsManageStaff() {
        RoleGrants.matrix().forEach((role, permissions) ->
                assertThat(permissions.contains(Permission.STAFF_MANAGE))
                        .as("Staff management for %s", role)
                        .isEqualTo(Set.of(Roles.SYSTEM_ADMIN, Roles.HR_ADMIN).contains(role)));
    }

    @Test
    void hrAdministratorsOpenNoFinanceData() {
        assertThat(RoleGrants.permissionsFor(Set.of(Roles.HR_ADMIN))).containsExactlyInAnyOrder(Permission.STAFF_MANAGE, Permission.SAFETY_REPORT);
    }
}
