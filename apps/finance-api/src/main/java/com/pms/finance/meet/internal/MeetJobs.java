package com.pms.finance.meet.internal;

import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Every five minutes, meetings marked live with an empty room are ended (see {@link MeetService#closeEmpty()}). */
@Component
class MeetJobs {

    private final MeetService meet;

    MeetJobs(MeetService meet) {
        this.meet = meet;
    }

    @Scheduled(fixedDelay = 300_000, initialDelay = 120_000)
    @SchedulerLock(name = "meet.close-empty")
    public void closeEmpty() {
        meet.closeEmpty();
    }
}
