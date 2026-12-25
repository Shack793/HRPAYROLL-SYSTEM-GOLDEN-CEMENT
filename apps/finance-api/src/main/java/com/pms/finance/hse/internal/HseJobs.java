// Escalations that could not be sent at once are retried, and overdue high-priority actions go up step by step to the head of HSE and top management.
package com.pms.finance.hse.internal;

import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
class HseJobs {

    private static final Logger log = LoggerFactory.getLogger(HseJobs.class);
    private static final CurrentUser ACTOR = CurrentUser.system("HSE escalation");

    private final HseEscalation escalation;
    private final Incidents incidents;
    private final HseDashboard dashboard;

    HseJobs(HseEscalation escalation, Incidents incidents, HseDashboard dashboard) {
        this.escalation = escalation;
        this.incidents = incidents;
        this.dashboard = dashboard;
    }

    @Scheduled(fixedDelay = 120_000, initialDelay = 60_000)
    @SchedulerLock(name = "hse.pending-escalations")
    public void escalatePending() {
        CurrentUserProvider.runAs(ACTOR, () -> {
            escalation.pending().forEach(id -> escalation.incident(incidents.get(id)));
            return null;
        });
    }

    @Scheduled(cron = "0 5 7 * * *", zone = "Africa/Accra")
    @SchedulerLock(name = "hse.paper-alerts")
    public void alertPapers() {
        int alerted = CurrentUserProvider.runAs(ACTOR, () -> escalation.paperAlerts(dashboard.papers()));
        if (alerted > 0) {
            log.info("Told the HSE team about {} truck or driver papers due or expired", alerted);
        }
    }

    @Scheduled(cron = "0 15 7-19 * * *", zone = "Africa/Accra")
    @SchedulerLock(name = "hse.overdue-actions")
    public void escalateOverdueActions() {
        int raised = CurrentUserProvider.runAs(ACTOR, escalation::overdueActions);
        if (raised > 0) {
            log.info("Escalated {} overdue high-priority HSE actions", raised);
        }
    }
}
