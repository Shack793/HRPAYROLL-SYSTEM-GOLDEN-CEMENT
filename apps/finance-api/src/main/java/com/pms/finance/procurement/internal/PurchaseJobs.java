// Every two minutes, brings the delivery status of open orders with weighbridge loads up to date, since the laboratory's decisions arrive without an event.
package com.pms.finance.procurement.internal;

import com.pms.finance.platform.SeedFlag;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import java.util.UUID;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
class PurchaseJobs {

    private static final Logger log = LoggerFactory.getLogger(PurchaseJobs.class);
    private static final CurrentUser ACTOR = CurrentUser.system("Procurement");

    private final Orders orders;

    PurchaseJobs(Orders orders) {
        this.orders = orders;
    }

    @Scheduled(fixedDelay = 120_000, initialDelay = 120_000)
    @SchedulerLock(name = "procurement.delivery-status")
    public void scheduledRefresh() {
        if (!SeedFlag.active()) {
            refresh();
        }
    }

    public int refresh() {
        return CurrentUserProvider.runAs(ACTOR, () -> {
            int done = 0;
            for (UUID id : orders.awaitingDeliveryCheck()) {
                try {
                    orders.refresh(id);
                    done++;
                } catch (RuntimeException e) {
                    log.warn("Could not refresh the delivery status of order {} ({})", id, e.getMessage());
                }
            }
            return done;
        });
    }
}
