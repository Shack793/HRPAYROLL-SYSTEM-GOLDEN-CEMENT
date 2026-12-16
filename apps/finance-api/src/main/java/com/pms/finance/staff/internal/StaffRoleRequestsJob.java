package com.pms.finance.staff.internal;

import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Closes staff role requests left waiting from before a system administrator's roles applied at once:
 * shortly after start-up, then hourly in case Keycloak was unreachable. Once none are left it does nothing.
 */
@Component
class StaffRoleRequestsJob {

    private static final Logger log = LoggerFactory.getLogger(StaffRoleRequestsJob.class);
    private static final CurrentUser ACTOR = CurrentUser.system("Manage Staff");

    private final StaffService staff;

    StaffRoleRequestsJob(StaffService staff) {
        this.staff = staff;
    }

    @Scheduled(initialDelay = 45_000, fixedDelay = 3_600_000)
    @SchedulerLock(name = "staff.settle-role-requests", lockAtMostFor = "PT10M")
    public void settle() {
        try {
            int closed = CurrentUserProvider.runAs(ACTOR, staff::settleWaitingRoleRequests);
            if (closed > 0) {
                log.info("Closed {} staff role request(s) left waiting for approval; the roles were given directly.", closed);
            }
        } catch (RuntimeException e) {
            log.warn("Could not close the staff role requests left waiting for approval; will try again in an hour: {}", e.getMessage());
        }
    }
}
