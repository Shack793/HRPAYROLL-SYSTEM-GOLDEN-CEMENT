// Keeps each night's seven-day cement forecast, so it can later be compared with what was actually dispatched.
package com.pms.finance.inventory.internal;

import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
class ForecastJobs {

    private static final Logger log = LoggerFactory.getLogger(ForecastJobs.class);

    private final Forecasting forecasting;

    ForecastJobs(Forecasting forecasting) {
        this.forecasting = forecasting;
    }

    @Scheduled(cron = "0 40 3 * * *", zone = "Africa/Accra")
    @SchedulerLock(name = "inventory.forecast-snapshot")
    public void keepForecasts() {
        int kept = forecasting.snapshot();
        if (kept > 0) {
            log.info("Kept {} cement forecasts to measure their accuracy", kept);
        }
    }
}
