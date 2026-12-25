package com.pms.finance.payables.internal;

import com.pms.finance.platform.FinanceProperties;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import java.util.UUID;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Every minute: a supplier bill parked until every truck on its purchase order was in goes to the finance manager
 * once they are, and every open bill on an order keeps its "waiting for trucks" note current. One bill at a time,
 * so one that fails (and is logged) doesn't hold up the rest.
 */
@Component
class TrucksInJob {

    private static final Logger log = LoggerFactory.getLogger(TrucksInJob.class);
    private static final CurrentUser ACTOR = CurrentUser.system("Payables");

    private final PayablesService payables;
    private final FinanceProperties properties;

    TrucksInJob(PayablesService payables, FinanceProperties properties) {
        this.payables = payables;
        this.properties = properties;
    }

    @Scheduled(cron = "30 * * * * *", zone = "Africa/Accra")
    @SchedulerLock(name = "payables.trucks-in")
    public void recheck() {
        if (!properties.jobs().enabled()) {
            return;
        }
        CurrentUserProvider.runAs(ACTOR, () -> {
            for (UUID id : payables.billsAwaitingTrucks()) {
                try {
                    payables.recheckTrucks(id);
                } catch (RuntimeException ex) {
                    log.warn("Could not re-check the trucks on bill {}: {}", id, ex.getMessage());
                }
            }
            return null;
        });
    }
}
