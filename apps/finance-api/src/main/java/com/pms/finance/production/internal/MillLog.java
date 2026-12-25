// The cement mill log: the control room records the DCS readings once an hour; supervisors, production, the lab and the GM read it and download it as Excel.
package com.pms.finance.production.internal;

import com.pms.finance.operations.OperationsAccess;
import com.pms.finance.operations.Values;
import com.pms.finance.platform.Excel;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.Permission;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
public class MillLog {

    static final int MAX_DAYS = 92;
    private static final BigDecimal HUNDRED = new BigDecimal("100");
    private static final BigDecimal MIX_SLACK = new BigDecimal("0.5");

    private record Reading(String column, String heading, BigDecimal min, BigDecimal max, int scale, Function<MillLogInput, BigDecimal> value) {
    }

    private static Reading reading(String column, String heading, String min, String max, int scale, Function<MillLogInput, BigDecimal> value) {
        return new Reading(column, heading, new BigDecimal(min), new BigDecimal(max), scale, value);
    }

    private static final List<Reading> READINGS = List.of(
            reading("clinker_pct", "Clinker (%)", "0", "100", 2, MillLogInput::clinkerPct),
            reading("gypsum_pct", "Gypsum (%)", "0", "100", 2, MillLogInput::gypsumPct),
            reading("limestone_pct", "Limestone (%)", "0", "100", 2, MillLogInput::limestonePct),
            reading("additive_pct", "Additive (%)", "0", "100", 2, MillLogInput::additivePct),
            reading("clinker_feed", "Clinker Feed (t/h)", "0", "1000", 2, MillLogInput::clinkerFeed),
            reading("gypsum_feed", "Gypsum Feed (t/h)", "0", "1000", 2, MillLogInput::gypsumFeed),
            reading("limestone_feed", "Limestone Feed (t/h)", "0", "1000", 2, MillLogInput::limestoneFeed),
            reading("additive_feed", "Additive Feed (t/h)", "0", "1000", 2, MillLogInput::additiveFeed),
            reading("inlet_temp", "Mill Inlet Temp (°C)", "0", "400", 1, MillLogInput::inletTemp),
            reading("outlet_temp", "Mill Outlet Temp (°C)", "0", "400", 1, MillLogInput::outletTemp),
            reading("outlet_bearing_temp", "Mill Outlet Bearing Temp (°C)", "0", "200", 1, MillLogInput::outletBearingTemp),
            reading("de_bearing_temp", "Drive-End Bearing Temp (°C)", "0", "200", 1, MillLogInput::deBearingTemp),
            reading("nde_bearing_temp", "Non-Drive-End Bearing Temp (°C)", "0", "200", 1, MillLogInput::ndeBearingTemp),
            reading("separator_rpm", "Separator Speed (rpm)", "0", "5000", 1, MillLogInput::separatorRpm),
            reading("vibration", "Mill Vibration (mm/s)", "0", "100", 2, MillLogInput::vibration),
            reading("motor_current", "Mill Motor Current (A)", "0", "10000", 1, MillLogInput::motorCurrent),
            reading("power_kw", "Mill Power (kW)", "0", "50000", 1, MillLogInput::powerKw),
            reading("diff_pressure", "Mill Differential Pressure (mbar)", "0", "1000", 1, MillLogInput::diffPressure),
            reading("airflow", "Mill Airflow (m³/h)", "0", "2000000", 0, MillLogInput::airflow),
            reading("blaine", "Blaine (cm²/g)", "0", "10000", 0, MillLogInput::blaine),
            reading("residue_45", "45 µm Sieve Residue (%)", "0", "100", 2, MillLogInput::residue45),
            reading("cement_temp", "Cement Temp (°C)", "0", "300", 1, MillLogInput::cementTemp),
            reading("mill_output", "Mill Output (t/h)", "0", "1000", 2, MillLogInput::millOutput),
            reading("reject_rate", "Reject/Return Rate (t/h)", "0", "4000", 2, MillLogInput::rejectRate),
            reading("bag_filter_dp", "Bag Filter DP (mbar)", "0", "500", 1, MillLogInput::bagFilterDp));

    private static final String COLUMNS = READINGS.stream().map(Reading::column).collect(Collectors.joining(", "));
    private static final String SELECT = """
            SELECT id, log_date, hour, item_id, product, %s, total_feed, observations, operator_initials, supervisor_initials,
                   entered_name, entered_at, corrected_name, corrected_at, correction_reason
            FROM production.mill_logs
            """.formatted(COLUMNS);

    private final JdbcClient jdbc;
    private final OperationsAccess access;
    private final AuditService audit;
    private final FinanceClock clock;

    MillLog(JdbcClient jdbc, OperationsAccess access, AuditService audit, FinanceClock clock) {
        this.jdbc = jdbc;
        this.access = access;
        this.audit = audit;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public List<MillLogProduct> products() {
        access.require(Permission.MILL_LOG_VIEW, "read the mill log");
        return jdbc.sql("SELECT id, code, name FROM inventory.items WHERE kind = 'FINISHED_GOOD' AND active ORDER BY name")
                .query(MillLogProduct.class).list();
    }

    @Transactional(readOnly = true)
    public MillLogPage entries(LocalDate from, LocalDate to) {
        access.require(Permission.MILL_LOG_VIEW, "read the mill log");
        LocalDate today = clock.today();
        LocalDate end = to == null ? today : to;
        LocalDate start = from == null ? end : from;
        checkRange(start, end);
        List<MillLogView> rows = jdbc.sql(SELECT + " WHERE log_date BETWEEN :f AND :t ORDER BY log_date DESC, hour DESC")
                .param("f", start).param("t", end).query(MillLog::view).list();
        List<Integer> missing = new ArrayList<>();
        if (!today.isBefore(start) && !today.isAfter(end)) {
            Set<Integer> logged = rows.stream().filter(r -> r.logDate().equals(today)).map(MillLogView::hour).collect(Collectors.toSet());
            for (int h = 0; h <= clock.now().getHour(); h++) {
                if (!logged.contains(h)) {
                    missing.add(h);
                }
            }
        }
        return new MillLogPage(start, end, rows, missing);
    }

    public MillLogView record(MillLogInput in) {
        access.require(Permission.MILL_LOG_RECORD, "record the mill log");
        LocalDate today = clock.today();
        LocalDate date = Values.day(in.logDate() == null ? today : in.logDate(), today.minusDays(1), today, "Log an hour from today or yesterday.");
        int hour = Values.whole(in.hour(), 0, 23, "Choose the hour, 00:00 to 23:00.");
        if (date.equals(today) && hour > clock.now().getHour()) {
            throw new BusinessRuleException("FUTURE_HOUR", hourText(hour) + " hasn't come yet.");
        }
        if (jdbc.sql("SELECT count(*) FROM production.mill_logs WHERE log_date = :d AND hour = :h").param("d", date).param("h", hour)
                .query(Long.class).single() > 0) {
            throw new BusinessRuleException("HOUR_LOGGED", hourText(hour) + " on " + date + " is already logged. Correct that entry instead.");
        }
        Map<String, Object> product = product(in.itemId());
        Map<String, BigDecimal> values = readings(in);
        CurrentUser u = access.user();
        UUID id = Ids.newId();
        JdbcClient.StatementSpec insert = jdbc.sql("""
                INSERT INTO production.mill_logs (id, log_date, hour, item_id, product, %s, total_feed, observations, operator_initials,
                    supervisor_initials, entered_by, entered_name)
                VALUES (:id, :d, :h, :item, :product, %s, :total, :obs, :op, :sup, :by, :name)
                """.formatted(COLUMNS, READINGS.stream().map(r -> ":" + r.column()).collect(Collectors.joining(", "))))
                .param("id", id).param("d", date).param("h", hour).param("item", product.get("id")).param("product", product.get("name"))
                .param("total", total(values)).param("obs", OperationsAccess.text(in.observations(), 1000, "The observations"))
                .param("op", initials(in.operatorInitials(), u.label())).param("sup", supervisorInitials(in.supervisorInitials()))
                .param("by", u.id()).param("name", u.label());
        for (Reading r : READINGS) {
            insert = insert.param(r.column(), values.get(r.column()));
        }
        insert.update();
        MillLogView out = view(id);
        audit.record("production.mill_log_recorded", "mill_log", id, null, Map.of("date", date.toString(), "hour", hour, "product", out.product()));
        return out;
    }

    public MillLogView correct(UUID id, MillLogInput in) {
        access.require(Permission.MILL_LOG_RECORD, "correct the mill log");
        MillLogView before = view(id);
        if (before.enteredAt().isBefore(clock.now().minusHours(24))) {
            throw new BusinessRuleException("TOO_LATE", "Entries can be corrected for 24 hours after they are logged. Ask a supervisor to note it.");
        }
        String reason = OperationsAccess.requiredText(in.correctionReason(), 500, "Say what was wrong with the reading.");
        if (reason.length() < 3) {
            throw new BusinessRuleException("REASON_REQUIRED", "Say what was wrong with the reading.");
        }
        Map<String, Object> product = product(in.itemId());
        Map<String, BigDecimal> values = readings(in);
        CurrentUser u = access.user();
        JdbcClient.StatementSpec update = jdbc.sql("""
                UPDATE production.mill_logs SET item_id = :item, product = :product, %s, total_feed = :total, observations = :obs,
                    operator_initials = :op, supervisor_initials = :sup, corrected_by = :by, corrected_name = :name, corrected_at = now(),
                    correction_reason = :reason
                WHERE id = :id
                """.formatted(READINGS.stream().map(r -> r.column() + " = :" + r.column()).collect(Collectors.joining(", "))))
                .param("id", id).param("item", product.get("id")).param("product", product.get("name")).param("total", total(values))
                .param("obs", OperationsAccess.text(in.observations(), 1000, "The observations"))
                .param("op", initials(in.operatorInitials(), before.operatorInitials())).param("sup", supervisorInitials(in.supervisorInitials()))
                .param("by", u.id()).param("name", u.label()).param("reason", reason);
        for (Reading r : READINGS) {
            update = update.param(r.column(), values.get(r.column()));
        }
        update.update();
        MillLogView after = view(id);
        audit.record("production.mill_log_corrected", "mill_log", id, before, after);
        return after;
    }

    @Transactional(readOnly = true)
    public Excel.Download excel(LocalDate from, LocalDate to) {
        MillLogPage page = entries(from, to);
        List<String> headings = new ArrayList<>(List.of("Date", "Hour", "Product Type"));
        READINGS.subList(0, 8).forEach(r -> headings.add(r.heading()));
        headings.add("Total Feed (t/h)");
        READINGS.subList(8, READINGS.size()).forEach(r -> headings.add(r.heading()));
        headings.addAll(List.of("Observations / Alarms / Corrective Action", "Operator Initials", "Supervisor Initials", "Entered by", "Corrected"));
        List<List<Object>> rows = new ArrayList<>();
        for (MillLogView v : page.entries().reversed()) {
            List<Object> row = new ArrayList<>(List.of(v.logDate(), hourText(v.hour()), v.product()));
            row.addAll(Arrays.asList(v.clinkerPct(), v.gypsumPct(), v.limestonePct(), v.additivePct(), v.clinkerFeed(), v.gypsumFeed(),
                    v.limestoneFeed(), v.additiveFeed(), v.totalFeed(), v.inletTemp(), v.outletTemp(), v.outletBearingTemp(),
                    v.deBearingTemp(), v.ndeBearingTemp(), v.separatorRpm(), v.vibration(), v.motorCurrent(), v.powerKw(),
                    v.diffPressure(), v.airflow(), v.blaine(), v.residue45(), v.cementTemp(), v.millOutput(), v.rejectRate(), v.bagFilterDp()));
            row.addAll(Arrays.asList(v.observations(), v.operatorInitials(), v.supervisorInitials(), v.enteredName(),
                    v.correctedAt() == null ? null : v.correctionReason()));
            rows.add(row);
        }
        return Excel.download("mill-log-" + page.from() + "-to-" + page.to(), "Cement mill log, " + page.from() + " to " + page.to(), headings, rows);
    }

    static void checkRange(LocalDate from, LocalDate to) {
        if (from.isAfter(to)) {
            throw new BusinessRuleException("BAD_RANGE", "The start date is after the end date.");
        }
        if (ChronoUnit.DAYS.between(from, to) >= MAX_DAYS) {
            throw new BusinessRuleException("BAD_RANGE", "Choose up to " + MAX_DAYS + " days at a time.");
        }
    }

    private Map<String, Object> product(UUID itemId) {
        if (itemId == null) {
            throw new BusinessRuleException("PRODUCT_REQUIRED", "Choose the cement being ground.");
        }
        return jdbc.sql("SELECT id, name FROM inventory.items WHERE id = :id AND kind = 'FINISHED_GOOD' AND active").param("id", itemId)
                .query().listOfRows().stream().findFirst()
                .orElseThrow(() -> new BusinessRuleException("PRODUCT_REQUIRED", "Choose the cement being ground."));
    }

    private static Map<String, BigDecimal> readings(MillLogInput in) {
        Map<String, BigDecimal> out = new LinkedHashMap<>();
        for (Reading r : READINGS) {
            out.put(r.column(), Values.decimal(r.value().apply(in), r.min(), r.max(), r.scale(),
                    "Enter " + r.heading() + " between " + r.min().toPlainString() + " and " + r.max().toPlainString()
                            + (r.scale() == 0 ? ", in whole numbers." : ", with up to " + r.scale() + " decimals.")));
        }
        BigDecimal mix = out.get("clinker_pct").add(out.get("gypsum_pct")).add(out.get("limestone_pct")).add(out.get("additive_pct"));
        if (mix.subtract(HUNDRED).abs().compareTo(MIX_SLACK) > 0) {
            throw new BusinessRuleException("MIX_NOT_100", "Clinker, gypsum, limestone and additive come to " + mix.stripTrailingZeros().toPlainString()
                    + "%. They must add up to 100%.");
        }
        return out;
    }

    private static BigDecimal total(Map<String, BigDecimal> values) {
        return values.get("clinker_feed").add(values.get("gypsum_feed")).add(values.get("limestone_feed")).add(values.get("additive_feed"));
    }

    static String initials(String typed, String fallbackName) {
        String clean = typed == null ? "" : typed.strip().toUpperCase(Locale.ROOT).replaceAll("[^A-Z.]", "");
        if (!clean.isEmpty()) {
            if (clean.length() > 6) {
                throw new BusinessRuleException("BAD_INITIALS", "Initials are up to 6 letters.");
            }
            return clean;
        }
        String fromName = Arrays.stream(Objects.toString(fallbackName, "").split("\\s+")).filter(w -> !w.isBlank())
                .map(w -> w.substring(0, 1).toUpperCase(Locale.ROOT)).filter(c -> c.matches("[A-Z]")).limit(3).collect(Collectors.joining());
        return fromName.isEmpty() ? "CR" : fromName;
    }

    private static String supervisorInitials(String typed) {
        if (typed == null || typed.isBlank()) {
            return null;
        }
        return initials(typed, null);
    }

    static String hourText(int hour) {
        return String.format("%02d:00", hour);
    }

    private MillLogView view(UUID id) {
        return jdbc.sql(SELECT + " WHERE id = :id").param("id", id).query(MillLog::view).optional()
                .orElseThrow(() -> NotFoundException.of("Mill log entry", id));
    }

    private static MillLogView view(java.sql.ResultSet rs, int n) throws java.sql.SQLException {
        return new MillLogView((UUID) rs.getObject("id"), rs.getObject("log_date", LocalDate.class), rs.getInt("hour"), (UUID) rs.getObject("item_id"),
                rs.getString("product"), rs.getBigDecimal("clinker_pct"), rs.getBigDecimal("gypsum_pct"), rs.getBigDecimal("limestone_pct"),
                rs.getBigDecimal("additive_pct"), rs.getBigDecimal("clinker_feed"), rs.getBigDecimal("gypsum_feed"), rs.getBigDecimal("limestone_feed"),
                rs.getBigDecimal("additive_feed"), rs.getBigDecimal("total_feed"), rs.getBigDecimal("inlet_temp"), rs.getBigDecimal("outlet_temp"),
                rs.getBigDecimal("outlet_bearing_temp"), rs.getBigDecimal("de_bearing_temp"), rs.getBigDecimal("nde_bearing_temp"),
                rs.getBigDecimal("separator_rpm"), rs.getBigDecimal("vibration"), rs.getBigDecimal("motor_current"), rs.getBigDecimal("power_kw"),
                rs.getBigDecimal("diff_pressure"), rs.getBigDecimal("airflow"), rs.getBigDecimal("blaine"), rs.getBigDecimal("residue_45"),
                rs.getBigDecimal("cement_temp"), rs.getBigDecimal("mill_output"), rs.getBigDecimal("reject_rate"), rs.getBigDecimal("bag_filter_dp"),
                rs.getString("observations"), rs.getString("operator_initials"), rs.getString("supervisor_initials"), rs.getString("entered_name"),
                rs.getObject("entered_at", OffsetDateTime.class), rs.getString("corrected_name"), rs.getObject("corrected_at", OffsetDateTime.class),
                rs.getString("correction_reason"));
    }

    public record MillLogProduct(UUID id, String code, String name) {
    }

    public record MillLogPage(LocalDate from, LocalDate to, List<MillLogView> entries, List<Integer> missingHours) {
    }

    public record MillLogInput(LocalDate logDate, Integer hour, UUID itemId, BigDecimal clinkerPct, BigDecimal gypsumPct, BigDecimal limestonePct,
                               BigDecimal additivePct, BigDecimal clinkerFeed, BigDecimal gypsumFeed, BigDecimal limestoneFeed, BigDecimal additiveFeed,
                               BigDecimal inletTemp, BigDecimal outletTemp, BigDecimal outletBearingTemp, BigDecimal deBearingTemp,
                               BigDecimal ndeBearingTemp, BigDecimal separatorRpm, BigDecimal vibration, BigDecimal motorCurrent, BigDecimal powerKw,
                               BigDecimal diffPressure, BigDecimal airflow, BigDecimal blaine, BigDecimal residue45, BigDecimal cementTemp,
                               BigDecimal millOutput, BigDecimal rejectRate, BigDecimal bagFilterDp, String observations, String operatorInitials,
                               String supervisorInitials, String correctionReason) {
    }

    public record MillLogView(UUID id, LocalDate logDate, int hour, UUID itemId, String product, BigDecimal clinkerPct, BigDecimal gypsumPct,
                              BigDecimal limestonePct, BigDecimal additivePct, BigDecimal clinkerFeed, BigDecimal gypsumFeed, BigDecimal limestoneFeed,
                              BigDecimal additiveFeed, BigDecimal totalFeed, BigDecimal inletTemp, BigDecimal outletTemp, BigDecimal outletBearingTemp,
                              BigDecimal deBearingTemp, BigDecimal ndeBearingTemp, BigDecimal separatorRpm, BigDecimal vibration,
                              BigDecimal motorCurrent, BigDecimal powerKw, BigDecimal diffPressure, BigDecimal airflow, BigDecimal blaine,
                              BigDecimal residue45, BigDecimal cementTemp, BigDecimal millOutput, BigDecimal rejectRate, BigDecimal bagFilterDp,
                              String observations, String operatorInitials, String supervisorInitials, String enteredName, OffsetDateTime enteredAt,
                              String correctedName, OffsetDateTime correctedAt, String correctionReason) {
    }
}
