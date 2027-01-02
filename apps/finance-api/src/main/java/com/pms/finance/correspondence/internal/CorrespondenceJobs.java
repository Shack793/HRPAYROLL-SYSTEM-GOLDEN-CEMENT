// Daily reminders for letters and routed actions that are past their due date.
package com.pms.finance.correspondence.internal;

import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
class CorrespondenceJobs {

    private static final Logger log = LoggerFactory.getLogger(CorrespondenceJobs.class);
    private static final CurrentUser ACTOR = CurrentUser.system("Correspondence reminders");

    private final Letters letters;

    CorrespondenceJobs(Letters letters) {
        this.letters = letters;
    }

    @Scheduled(cron = "0 10 7 * * *", zone = "Africa/Accra")
    @SchedulerLock(name = "correspondence.overdue-reminders")
    public void remindOverdue() {
        int reminded = CurrentUserProvider.runAs(ACTOR, letters::remindOverdue);
        if (reminded > 0) {
            log.info("Sent overdue correspondence reminders for {} letter(s)", reminded);
        }
    }
}
