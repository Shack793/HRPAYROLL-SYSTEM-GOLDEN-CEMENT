package com.pms.finance.platform.security;

import static org.assertj.core.api.Assertions.assertThat;
import java.util.Set;
import org.junit.jupiter.api.Test;

class SettingsRoleGrantsTest {
    @Test
    void onlyExecutivesAndSystemAdministratorsManageSettings() {
        RoleGrants.matrix().forEach((role, permissions) ->
                assertThat(permissions.contains(Permission.SETTINGS_EDIT))
                        .as("Settings access for %s", role)
                        .isEqualTo(Set.of(Roles.EXECUTIVE, Roles.SYSTEM_ADMIN).contains(role)));
    }
}
