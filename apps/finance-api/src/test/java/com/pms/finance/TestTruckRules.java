package com.pms.finance;

import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.platform.settings.SettingKey;
import com.pms.finance.platform.settings.SettingsService;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Tests about something other than truck sizes load whole trucks of up to 600 bags, the size their figures were
 * written for (any quantity of bags is accepted). {@code TruckLoadsIntegrationTest} switches to the real rules
 * (trucks of 800–1,000 bags, 30 t and 50 t tankers) and back.
 */
@Component
@Profile("test")
public class TestTruckRules {

    private final SettingsService settings;

    TestTruckRules(SettingsService settings) {
        this.settings = settings;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void classic() {
        apply(1, 600);
    }

    /** The defaults the plant runs on. */
    public void real() {
        apply(Integer.parseInt(SettingKey.SALES_TRUCK_MIN_BAGS.defaultValue()), Integer.parseInt(SettingKey.SALES_TRUCK_MAX_BAGS.defaultValue()));
    }

    public void apply(int minBags, int maxBags) {
        CurrentUserProvider.runAs(CurrentUser.system("Truck rules for tests"), () -> {
            settings.update(SettingKey.SALES_TRUCK_MIN_BAGS.key(), String.valueOf(minBags));
            settings.update(SettingKey.SALES_TRUCK_MAX_BAGS.key(), String.valueOf(maxBags));
            settings.update(SettingKey.SALES_TANKER_SMALL_TONNES.key(), SettingKey.SALES_TANKER_SMALL_TONNES.defaultValue());
            settings.update(SettingKey.SALES_TANKER_LARGE_TONNES.key(), SettingKey.SALES_TANKER_LARGE_TONNES.defaultValue());
        });
    }
}
