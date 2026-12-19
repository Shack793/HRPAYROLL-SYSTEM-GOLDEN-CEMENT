package com.pms.finance.platform.security;

import static org.assertj.core.api.Assertions.assertThat;
import java.util.Set;
import org.junit.jupiter.api.Test;

class CommandCentreRoleGrantsTest {
    @Test
    void systemAdministratorsOpenTheCommandCentre() {
        assertThat(RoleGrants.permissionsFor(Set.of(Roles.SYSTEM_ADMIN)))
                .contains(Permission.COMMAND_CENTRE);
    }
}
