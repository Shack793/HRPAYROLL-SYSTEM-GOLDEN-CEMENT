package com.pms.finance.platform.security;

import static org.assertj.core.api.Assertions.assertThat;
import java.util.Set;
import org.junit.jupiter.api.Test;

class MultiRoleGrantsTest {
    @Test
    void rolesFromSeveralModulesAddUp() {
        Set<Permission> permissions = RoleGrants.permissionsFor(Set.of(Roles.FINANCE_OFFICER, Roles.SALES_OFFICER,
                Roles.WEIGHBRIDGE_OPERATOR, Roles.HR_OFFICER, Roles.EMPLOYEE));

        assertThat(permissions).contains(Permission.RECEIPTS_RECORD, Permission.SALES_ORDERS, Permission.WEIGHBRIDGE_RECORD);
    }
}
