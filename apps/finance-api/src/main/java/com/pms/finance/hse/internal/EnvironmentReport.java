// The environment report for a period: measurements against their limits, groundwater, spills and waste taken off site, as Excel or a printable PDF.
package com.pms.finance.hse.internal;

import com.pms.finance.documents.DocumentsApi;
import com.pms.finance.operations.OperationsAccess;
import com.pms.finance.platform.Excel;
import com.pms.finance.platform.FinanceClock;
import java.math.BigDecimal;
import java.text.DecimalFormat;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
class EnvironmentReport {

    static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final DateTimeFormatter MOMENT = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");
    private static final int MOST_PDF_ROWS = 500;
    private static final Map<String, String> MEDIA = Map.of("AIR", "Air", "NOISE", "Noise", "WORKPLACE", "Workplace", "GROUNDWATER", "Groundwater");
    private static final Map<String, String> SUBSTANCES = Map.of("CEMENT", "Cement", "CLINKER", "Clinker", "DIESEL", "Diesel", "OIL", "Oil",
            "CHEMICAL", "Chemical", "WASTE_WATER", "Waste water", "OTHER", "Other");
    private static final Map<String, String> UNITS = Map.of("KG", "kg", "TONNE", "t", "LITRE", "L");

    record Measure(String parameter, String label, String unit, String medium, long readings, BigDecimal lowest, BigDecimal highest,
                   BigDecimal average, long outside, BigDecimal limitMin, BigDecimal limitValue) {
    }

    private record Waste(long loads, BigDecimal kg) {
    }

    private record Data(Spills.Period period, List<Measure> measures, List<Monitoring.ReadingView> readings, List<Spills.SpillView> spills,
                        List<WasteLoads.LoadView> loads, Map<String, Waste> waste) {
    }

    private final JdbcClient jdbc;
    private final Spills spills;
    private final WasteLoads wasteLoads;
    private final DocumentsApi documents;
    private final FinanceClock clock;
    private final OperationsAccess access;

    EnvironmentReport(JdbcClient jdbc, Spills spills, WasteLoads wasteLoads, DocumentsApi documents, FinanceClock clock, OperationsAccess access) {
        this.access = access;
        this.jdbc = jdbc;
        this.spills = spills;
        this.wasteLoads = wasteLoads;
        this.documents = documents;
        this.clock = clock;
    }

    Excel.Download excel(LocalDate from, LocalDate to) {
        Data d = data(from, to);
        String period = DAY.format(d.period().from()) + " to " + DAY.format(d.period().to());
        List<Excel.Sheet> sheets = List.of(
                new Excel.Sheet("Summary", "Environment report, " + period, List.of("Item", "Value"), summaryRows(d)),
                new Excel.Sheet("Measures", "Measures, " + period, List.of("Measure", "Unit", "Kind", "Readings", "Lowest", "Highest", "Average",
                        "Outside the limits", "Lowest allowed", "Limit"), measureRows(d.measures())),
                new Excel.Sheet("Readings", "Readings, " + period, List.of("When", "Measure", "Where", "Value", "Unit", "Lowest allowed", "Limit",
                        "Status", "Note", "Recorded by"), readingRows(d.readings())),
                new Excel.Sheet("Spills", "Spills, " + period, List.of("Spill", "When", "Where", "What spilled", "Amount", "Unit", "Cause", "Clean-up",
                        "Reached water", "Reported to the EPA", "Recorded by"), spillRows(d.spills())),
                new Excel.Sheet("Waste", "Waste taken off site, " + period, WasteLoads.HEADINGS, WasteLoads.rows(d.loads())));
        return Excel.download("environment-report-" + d.period().from() + "-to-" + d.period().to(), sheets);
    }

    byte[] pdf(LocalDate from, LocalDate to) {
        Data d = data(from, to);
        Map<String, Object> model = new HashMap<>();
        model.put("title", "Environment report");
        model.put("numberLabel", "Period");
        model.put("number", DAY.format(d.period().from()) + " to " + DAY.format(d.period().to()));
        model.put("prepared", MOMENT.format(clock.now().atZoneSameInstant(clock.zone())) + " by " + access.user().label());
        model.put("summary", summary(d));
        List<Map<String, Object>> measures = new ArrayList<>();
        for (Measure m : d.measures()) {
            measures.add(Map.of("label", m.label(), "kind", MEDIA.getOrDefault(m.medium(), m.medium()), "readings", m.readings(),
                    "lowest", num(m.lowest()), "highest", num(m.highest()), "average", num(m.average()), "outside", m.outside(),
                    "allowed", allowed(m.limitMin(), m.limitValue(), m.unit()), "unit", m.unit()));
        }
        model.put("measures", measures);
        List<Map<String, Object>> outside = new ArrayList<>();
        for (Monitoring.ReadingView r : d.readings()) {
            if (r.exceeded() && outside.size() < MOST_PDF_ROWS) {
                outside.add(Map.of("when", moment(r.measuredAt()), "label", r.label(), "point", r.point(), "value", num(r.value()) + " " + r.unit(),
                        "allowed", allowed(r.limitMin(), r.limitValue(), r.unit())));
            }
        }
        model.put("outside", outside);
        List<Map<String, Object>> spillRows = new ArrayList<>();
        for (Spills.SpillView s : d.spills().stream().limit(MOST_PDF_ROWS).toList()) {
            spillRows.add(Map.of("no", s.spillNo(), "when", moment(s.occurredAt()), "where", s.location(),
                    "what", SUBSTANCES.getOrDefault(s.substance(), s.substance()),
                    "amount", s.quantity() == null ? "Not measured" : num(s.quantity()) + " " + UNITS.getOrDefault(s.unit(), s.unit()),
                    "cleanup", s.cleanup(), "water", s.reachedWater() ? "Yes" : "No", "epa", s.reportedToEpa() ? "Yes" : "No"));
        }
        model.put("spills", spillRows);
        model.put("spillsMore", Math.max(0, d.spills().size() - MOST_PDF_ROWS));
        List<Map<String, Object>> loadRows = new ArrayList<>();
        for (WasteLoads.LoadView l : d.loads().stream().limit(MOST_PDF_ROWS).toList()) {
            loadRows.add(Map.of("no", l.loadNo(), "date", DAY.format(l.onDate()), "type", l.wasteType().equals("INDUSTRIAL") ? "Industrial" : "Office",
                    "what", l.description(), "truck", l.vehicleReg() + (l.contractor() == null ? "" : " · " + l.contractor()), "to", l.destination(),
                    "kg", num(l.netKg())));
        }
        model.put("loads", loadRows);
        model.put("loadsMore", Math.max(0, d.loads().size() - MOST_PDF_ROWS));
        return documents.preview("environment-report", model, null);
    }

    private Data data(LocalDate from, LocalDate to) {
        LocalDate today = clock.today();
        Spills.Period p = Spills.Period.of(from == null ? today.withDayOfMonth(1) : from, to == null ? today : to, today);
        OffsetDateTime start = p.start(clock);
        OffsetDateTime end = p.end(clock);
        List<Measure> measures = jdbc.sql("""
                SELECT l.parameter, l.label, l.unit, l.medium, count(r.id) AS readings, min(r.value) AS lowest, max(r.value) AS highest,
                       round(avg(r.value), 3) AS average, count(r.id) FILTER (WHERE r.exceeded) AS outside, l.limit_min, l.limit_value
                FROM hse.env_limits l
                LEFT JOIN hse.env_readings r ON r.parameter = l.parameter AND r.measured_at >= :from AND r.measured_at < :to
                GROUP BY l.parameter, l.label, l.unit, l.medium, l.limit_min, l.limit_value, l.position
                ORDER BY l.position
                """).param("from", start).param("to", end).query(Measure.class).list();
        List<Monitoring.ReadingView> readings = jdbc.sql(Monitoring.READINGS
                        + " WHERE r.measured_at >= :from AND r.measured_at < :to ORDER BY l.position, r.measured_at LIMIT 20000")
                .param("from", start).param("to", end).query(Monitoring.ReadingView.class).list();
        List<WasteLoads.LoadView> loads = wasteLoads.list(p.from(), p.to(), null).stream()
                .filter(l -> l.status().equals("DONE") || l.status().equals("RECORDED")).toList();
        Map<String, Waste> waste = new HashMap<>();
        for (String type : WasteLoads.TYPES) {
            List<WasteLoads.LoadView> of = loads.stream().filter(l -> l.wasteType().equals(type)).toList();
            waste.put(type, new Waste(of.size(), of.stream().map(WasteLoads.LoadView::netKg).reduce(BigDecimal.ZERO, BigDecimal::add)));
        }
        return new Data(p, measures, readings, spills.list(p.from(), p.to()), loads, waste);
    }

    private static List<Map<String, Object>> summary(Data d) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (List<Object> r : summaryRows(d)) {
            rows.add(Map.of("item", r.get(0), "value", r.get(1) instanceof BigDecimal n ? num(n) : String.valueOf(r.get(1))));
        }
        return rows;
    }

    private static List<List<Object>> summaryRows(Data d) {
        long water = d.readings().stream().filter(r -> r.medium().equals("GROUNDWATER")).count();
        long waterOutside = d.readings().stream().filter(r -> r.medium().equals("GROUNDWATER") && r.exceeded()).count();
        long outside = d.readings().stream().filter(Monitoring.ReadingView::exceeded).count();
        Waste industrial = d.waste().get("INDUSTRIAL");
        Waste office = d.waste().get("OFFICE");
        List<List<Object>> rows = new ArrayList<>();
        rows.add(List.of("Measurements taken", (long) d.readings().size()));
        rows.add(List.of("Outside the limits", outside));
        rows.add(List.of("Groundwater samples", water));
        rows.add(List.of("Groundwater outside the range", waterOutside));
        rows.add(List.of("Spills", (long) d.spills().size()));
        rows.add(List.of("Spills that reached water", d.spills().stream().filter(Spills.SpillView::reachedWater).count()));
        rows.add(List.of("Spills reported to the EPA", d.spills().stream().filter(Spills.SpillView::reportedToEpa).count()));
        rows.add(List.of("Industrial waste loads", industrial.loads()));
        rows.add(List.of("Industrial waste taken off site (kg)", industrial.kg()));
        rows.add(List.of("Office waste loads", office.loads()));
        rows.add(List.of("Office waste taken off site (kg)", office.kg()));
        return rows;
    }

    private static List<List<Object>> measureRows(List<Measure> measures) {
        List<List<Object>> rows = new ArrayList<>();
        for (Measure m : measures) {
            List<Object> row = new ArrayList<>();
            row.add(m.label());
            row.add(m.unit());
            row.add(MEDIA.getOrDefault(m.medium(), m.medium()));
            row.add(m.readings());
            row.add(m.lowest());
            row.add(m.highest());
            row.add(m.average());
            row.add(m.outside());
            row.add(m.limitMin());
            row.add(m.limitValue());
            rows.add(row);
        }
        return rows;
    }

    private static List<List<Object>> readingRows(List<Monitoring.ReadingView> readings) {
        List<List<Object>> rows = new ArrayList<>();
        for (Monitoring.ReadingView r : readings) {
            List<Object> row = new ArrayList<>();
            row.add(r.measuredAt());
            row.add(r.label());
            row.add(r.point());
            row.add(r.value());
            row.add(r.unit());
            row.add(r.limitMin());
            row.add(r.limitValue());
            row.add(r.limitValue() == null && r.limitMin() == null ? "No limit set" : r.exceeded() ? "Outside the limit" : "Within the limit");
            row.add(r.note());
            row.add(r.recordedName());
            rows.add(row);
        }
        return rows;
    }

    private static List<List<Object>> spillRows(List<Spills.SpillView> spills) {
        List<List<Object>> rows = new ArrayList<>();
        for (Spills.SpillView s : spills) {
            List<Object> row = new ArrayList<>();
            row.add(s.spillNo());
            row.add(s.occurredAt());
            row.add(s.location());
            row.add(SUBSTANCES.getOrDefault(s.substance(), s.substance()));
            row.add(s.quantity());
            row.add(s.unit() == null ? null : UNITS.getOrDefault(s.unit(), s.unit()));
            row.add(s.cause());
            row.add(s.cleanup());
            row.add(s.reachedWater());
            row.add(s.reportedToEpa());
            row.add(s.recordedName());
            rows.add(row);
        }
        return rows;
    }

    static String allowed(BigDecimal min, BigDecimal max, String unit) {
        if (min == null && max == null) {
            return "No limit set";
        }
        if (min != null && max != null) {
            return num(min) + " to " + num(max) + " " + unit;
        }
        return min != null ? "At least " + num(min) + " " + unit : "Up to " + num(max) + " " + unit;
    }

    private String moment(OffsetDateTime t) {
        return MOMENT.format(t.atZoneSameInstant(clock.zone()));
    }

    static String num(BigDecimal n) {
        return n == null ? "—" : new DecimalFormat("#,##0.###").format(n);
    }
}
