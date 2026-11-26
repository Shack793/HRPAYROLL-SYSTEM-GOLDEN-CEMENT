package com.pms.finance.platform;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import org.springframework.stereotype.Component;

/** Business time. Ghana is UTC+0 all year (Africa/Accra); dates are business dates in that zone. */
@Component
public class FinanceClock {

    private final ZoneId zone;
    private volatile Clock clock;

    public FinanceClock(FinanceProperties properties) {
        this.zone = ZoneId.of(properties.timeZone());
        this.clock = Clock.system(zone);
    }

    public LocalDate today() {
        return LocalDate.now(clock);
    }

    public OffsetDateTime now() {
        return OffsetDateTime.now(clock);
    }

    public Instant instant() {
        return clock.instant();
    }

    public ZoneId zone() {
        return zone;
    }

    /** For tests and back-dated demo data only. */
    public void use(Clock fixed) {
        this.clock = fixed.withZone(zone);
    }

    public void reset() {
        this.clock = Clock.system(zone);
    }
}
