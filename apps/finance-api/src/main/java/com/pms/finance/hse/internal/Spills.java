// The spillage register: what spilled, where and how much, the clean-up, and whether it reached water or was reported to the EPA.
package com.pms.finance.hse.internal;

import com.pms.finance.operations.OperationsAccess;
import com.pms.finance.operations.Values;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.NumberSeries;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.Permission;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
class Spills {

    static final List<String> SUBSTANCES = List.of("CEMENT", "CLINKER", "DIESEL", "OIL", "CHEMICAL", "WASTE_WATER", "OTHER");
    static final List<String> UNITS = List.of("KG", "TONNE", "LITRE");
    private static final BigDecimal MOST_QUANTITY = new BigDecimal("999999.999");

    record SpillInput(OffsetDateTime occurredAt, String location, String substance, BigDecimal quantity, String unit, String cause,
                      String cleanup, Boolean reachedWater, Boolean reportedToEpa) {
    }

    record SpillView(UUID id, String spillNo, OffsetDateTime occurredAt, String location, String substance, BigDecimal quantity, String unit,
                     String cause, String cleanup, boolean reachedWater, boolean reportedToEpa, String recordedName, OffsetDateTime recordedAt) {
    }

    private static final String SELECT = """
            SELECT id, spill_no, occurred_at, location, substance, quantity, unit, cause, cleanup, reached_water, reported_to_epa,
                   recorded_name, recorded_at
            FROM hse.spills
            """;

    private final JdbcClient jdbc;
    private final NumberSeries numbers;
    private final AuditService audit;
    private final OperationsAccess access;
    private final FinanceClock clock;

    Spills(JdbcClient jdbc, NumberSeries numbers, AuditService audit, OperationsAccess access, FinanceClock clock) {
        this.jdbc = jdbc;
        this.numbers = numbers;
        this.audit = audit;
        this.access = access;
        this.clock = clock;
    }

    SpillView record(SpillInput in) {
        access.require(Permission.HSE_MANAGE, "record a spill; the HSE team records them");
        SpillInput d = in == null ? new SpillInput(null, null, null, null, null, null, null, null, null) : in;
        OffsetDateTime now = clock.now();
        OffsetDateTime at = Values.moment(d.occurredAt(), now.minusDays(365), now.plusMinutes(10), "The spill happened in the last 12 months.");
        String location = OperationsAccess.requiredText(d.location(), 120, "Say where it spilled.");
        String substance = Values.oneOf(d.substance(), SUBSTANCES, "Choose what spilled.");
        BigDecimal quantity = d.quantity() == null ? null
                : Values.decimal(d.quantity(), new BigDecimal("0.001"), MOST_QUANTITY, 3, "Enter the amount above zero, with up to 3 decimals.");
        String unit = Values.optionalOneOf(d.unit(), UNITS, "Choose the unit of the amount.");
        if ((quantity == null) != (unit == null)) {
            throw new BusinessRuleException("REQUIRED", quantity == null ? "Enter the amount, or clear the unit." : "Choose the unit of the amount.");
        }
        String cause = OperationsAccess.text(d.cause(), 1000, "The cause");
        String cleanup = OperationsAccess.requiredText(d.cleanup(), 1000, "Say how it was cleaned up.");
        boolean water = Boolean.TRUE.equals(d.reachedWater());
        boolean epa = Boolean.TRUE.equals(d.reportedToEpa());
        CurrentUser me = access.user();
        UUID id = Ids.newId();
        jdbc.sql("""
                INSERT INTO hse.spills (id, spill_no, occurred_at, location, substance, quantity, unit, cause, cleanup, reached_water, reported_to_epa,
                                        recorded_by, recorded_name, recorded_at)
                VALUES (:id, :no, :at, :location, :substance, :quantity, :unit, :cause, :cleanup, :water, :epa, :by, :name, :now)
                """).param("id", id).param("no", numbers.next("SPL", clock.today().getYear())).param("at", at).param("location", location)
                .param("substance", substance).param("quantity", quantity).param("unit", unit).param("cause", cause).param("cleanup", cleanup)
                .param("water", water).param("epa", epa).param("by", me.id()).param("name", me.label()).param("now", now).update();
        SpillView created = jdbc.sql(SELECT + " WHERE id = :id").param("id", id).query(SpillView.class).single();
        audit.record("hse.spill_recorded", "hse_spill", id, null, Map.of("spillNo", created.spillNo(), "substance", substance,
                "location", location, "reachedWater", water));
        return created;
    }

    @Transactional(readOnly = true)
    List<SpillView> list(LocalDate from, LocalDate to) {
        Period p = Period.of(from, to, clock.today());
        return jdbc.sql(SELECT + " WHERE occurred_at >= :from AND occurred_at < :to ORDER BY occurred_at DESC LIMIT 2000")
                .param("from", p.start(clock)).param("to", p.end(clock)).query(SpillView.class).list();
    }

    record Period(LocalDate from, LocalDate to) {

        static Period of(LocalDate from, LocalDate to, LocalDate today) {
            LocalDate end = to == null ? today : to;
            LocalDate start = from == null ? end.minusDays(89) : from;
            if (start.isAfter(end)) {
                throw new BusinessRuleException("BAD_DATE", "The start date has to be on or before the end date.");
            }
            if (start.isBefore(end.minusYears(5))) {
                throw new BusinessRuleException("BAD_DATE", "Choose a period of up to five years.");
            }
            return new Period(start, end);
        }

        OffsetDateTime start(FinanceClock clock) {
            return from.atStartOfDay(clock.zone()).toOffsetDateTime();
        }

        OffsetDateTime end(FinanceClock clock) {
            return to.plusDays(1).atStartOfDay(clock.zone()).toOffsetDateTime();
        }
    }
}
