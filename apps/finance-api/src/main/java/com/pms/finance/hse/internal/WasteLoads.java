// Waste taken off site: logistics book the truck, the weighbridge weighs it in empty and out loaded, and HSE sees every load and its weight.
package com.pms.finance.hse.internal;

import com.pms.finance.operations.OperationsAccess;
import com.pms.finance.operations.Values;
import com.pms.finance.platform.Excel;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.NumberSeries;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.Permission;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
class WasteLoads {

    static final List<String> TYPES = List.of("INDUSTRIAL", "OFFICE");
    static final List<String> OWNERS = List.of("COMPANY", "CONTRACTOR");
    static final List<String> STATUSES = List.of("BOOKED", "WEIGHED_IN", "DONE", "RECORDED", "CANCELLED");
    private static final BigDecimal LEAST_TRUCK_KG = new BigDecimal("100");
    private static final BigDecimal MOST_KG = new BigDecimal("80000");
    private static final Map<String, String> TRUCK_STATES = Map.of("MAINTENANCE", "in maintenance", "BROKEN_DOWN", "broken down",
            "ON_HOLD", "on hold", "RETIRED", "retired");

    record Booking(String wasteType, String description, LocalDate onDate, String truckOwner, UUID vehicleId, String vehicleReg,
                   String contractor, String driverName, String destination, String note) {
    }

    record Recorded(String wasteType, String description, LocalDate onDate, String truckOwner, UUID vehicleId, String vehicleReg,
                    String contractor, String driverName, String destination, BigDecimal netKg, String note) {
    }

    record Weight(BigDecimal kg) {
    }

    record TruckOption(UUID id, String regNo, String fleetNo, String status) {
    }

    record LoadView(UUID id, String loadNo, String wasteType, String description, LocalDate onDate, String truckOwner, UUID vehicleId,
                    String vehicleReg, String contractor, String driverName, String destination, String status, BigDecimal tareKg,
                    BigDecimal grossKg, BigDecimal netKg, OffsetDateTime weighedInAt, String weighedInName, OffsetDateTime weighedOutAt,
                    String weighedOutName, String note, String bookedName, OffsetDateTime bookedAt, String cancelReason) {
    }

    private record Truck(String owner, UUID vehicleId, String reg, String contractor) {
    }

    private record Details(String type, String description, Truck truck, String driver, String destination, String note) {
    }

    static final String SELECT = """
            SELECT id, load_no, waste_type, description, on_date, truck_owner, vehicle_id, vehicle_reg, contractor, driver_name, destination, status,
                   tare_kg, gross_kg, net_kg, weighed_in_at, weighed_in_name, weighed_out_at, weighed_out_name, note, booked_name, booked_at,
                   cancel_reason
            FROM hse.waste_loads
            """;

    private final JdbcClient jdbc;
    private final NumberSeries numbers;
    private final AuditService audit;
    private final OperationsAccess access;
    private final FinanceClock clock;

    WasteLoads(JdbcClient jdbc, NumberSeries numbers, AuditService audit, OperationsAccess access, FinanceClock clock) {
        this.jdbc = jdbc;
        this.numbers = numbers;
        this.audit = audit;
        this.access = access;
        this.clock = clock;
    }

    LoadView book(Booking in) {
        access.require(Permission.APPOINTMENTS_MANAGE, "book a waste truck; logistics book them");
        Booking d = in == null ? new Booking(null, null, null, null, null, null, null, null, null, null) : in;
        LocalDate today = clock.today();
        LocalDate on = Values.day(d.onDate(), today, today.plusDays(60), "Book it for today or a day in the next 60 days.");
        Details x = details(d.wasteType(), d.description(), d.truckOwner(), d.vehicleId(), d.vehicleReg(), d.contractor(), d.driverName(),
                d.destination(), d.note(), true);
        return insert(x, on, "BOOKED", null, "hse.waste_booked");
    }

    LoadView record(Recorded in) {
        access.require(Permission.HSE_MANAGE, "record a waste load; the HSE team records loads weighed elsewhere");
        Recorded d = in == null ? new Recorded(null, null, null, null, null, null, null, null, null, null, null) : in;
        LocalDate today = clock.today();
        LocalDate on = Values.day(d.onDate(), today.minusDays(90), today, "It went out in the last 90 days.");
        BigDecimal net = Values.decimal(d.netKg(), new BigDecimal("0.1"), MOST_KG, 1, "Enter the weight in kilograms, up to 80,000, with up to 1 decimal.");
        Details x = details(d.wasteType(), d.description(), d.truckOwner(), d.vehicleId(), d.vehicleReg(), d.contractor(), d.driverName(),
                d.destination(), d.note(), false);
        return insert(x, on, "RECORDED", net, "hse.waste_recorded");
    }

    LoadView weighIn(UUID id, Weight in) {
        access.require(Permission.WEIGHBRIDGE_RECORD, "weigh a waste truck; the weighbridge weighs them");
        LoadView before = locked(id);
        if (!before.status().equals("BOOKED")) {
            throw new BusinessRuleException("BAD_STATUS", before.loadNo() + " is not waiting to be weighed in.");
        }
        BigDecimal tare = Values.decimal(in == null ? null : in.kg(), LEAST_TRUCK_KG, MOST_KG, 1,
                "Enter the empty weight in kilograms, from 100 to 80,000, with up to 1 decimal.");
        CurrentUser me = access.user();
        jdbc.sql("""
                UPDATE hse.waste_loads SET status = 'WEIGHED_IN', tare_kg = :tare, weighed_in_at = :now, weighed_in_name = :name WHERE id = :id
                """).param("tare", tare).param("now", clock.now()).param("name", me.label()).param("id", id).update();
        LoadView after = view(id);
        audit.record("hse.waste_weighed_in", "hse_waste_load", id, Map.of("status", before.status()), Map.of("status", after.status(), "tareKg", tare));
        return after;
    }

    LoadView weighOut(UUID id, Weight in) {
        access.require(Permission.WEIGHBRIDGE_RECORD, "weigh a waste truck; the weighbridge weighs them");
        LoadView before = locked(id);
        if (!before.status().equals("WEIGHED_IN")) {
            throw new BusinessRuleException("BAD_STATUS", before.loadNo() + " has to be weighed in empty first.");
        }
        BigDecimal gross = Values.decimal(in == null ? null : in.kg(), LEAST_TRUCK_KG, MOST_KG, 1,
                "Enter the loaded weight in kilograms, from 100 to 80,000, with up to 1 decimal.");
        if (gross.compareTo(before.tareKg()) <= 0) {
            throw new BusinessRuleException("BAD_WEIGHT", "The loaded weight has to be more than the empty weight of "
                    + before.tareKg().stripTrailingZeros().toPlainString() + " kg.");
        }
        BigDecimal net = gross.subtract(before.tareKg());
        CurrentUser me = access.user();
        jdbc.sql("""
                UPDATE hse.waste_loads SET status = 'DONE', gross_kg = :gross, net_kg = :net, weighed_out_at = :now, weighed_out_name = :name
                WHERE id = :id
                """).param("gross", gross).param("net", net).param("now", clock.now()).param("name", me.label()).param("id", id).update();
        LoadView after = view(id);
        audit.record("hse.waste_weighed_out", "hse_waste_load", id, Map.of("status", before.status()),
                Map.of("status", after.status(), "grossKg", gross, "netKg", net));
        return after;
    }

    LoadView cancel(UUID id, String reason) {
        access.require(Permission.APPOINTMENTS_MANAGE, "cancel a waste booking; logistics manage the bookings");
        LoadView before = locked(id);
        if (!before.status().equals("BOOKED")) {
            throw new BusinessRuleException("BAD_STATUS", "Only a booking not yet weighed can be cancelled.");
        }
        String why = OperationsAccess.requiredText(reason, 300, "Say why the booking is cancelled.");
        jdbc.sql("UPDATE hse.waste_loads SET status = 'CANCELLED', cancel_reason = :why WHERE id = :id").param("why", why).param("id", id).update();
        LoadView after = view(id);
        audit.record("hse.waste_cancelled", "hse_waste_load", id, Map.of("status", before.status()), Map.of("status", after.status(), "reason", why));
        return after;
    }

    @Transactional(readOnly = true)
    List<LoadView> list(LocalDate from, LocalDate to, String status) {
        Window w = window(from, to);
        String state = status == null || status.isBlank() ? null : status.strip().toUpperCase(Locale.ROOT);
        if (state != null && !state.equals("OPEN")) {
            Values.oneOf(state, STATUSES, "Choose a status from the list.");
        }
        String where = state == null ? "" : state.equals("OPEN") ? " AND status IN ('BOOKED','WEIGHED_IN')" : " AND status = :status";
        return jdbc.sql(SELECT + " WHERE on_date BETWEEN :from AND :to" + where + " ORDER BY on_date DESC, load_no DESC LIMIT 2000")
                .param("from", w.from()).param("to", w.to()).param("status", state).query(LoadView.class).list();
    }

    @Transactional(readOnly = true)
    Excel.Download excel(LocalDate from, LocalDate to) {
        Window w = window(from, to);
        return Excel.download("waste-loads-" + w.from() + "-to-" + w.to(), "Waste loads, " + EnvironmentReport.DAY.format(w.from()) + " to "
                + EnvironmentReport.DAY.format(w.to()), HEADINGS, rows(list(w.from(), w.to(), null)));
    }

    private record Window(LocalDate from, LocalDate to) {
    }

    private Window window(LocalDate from, LocalDate to) {
        LocalDate today = clock.today();
        LocalDate start = from == null ? today.minusDays(30) : from;
        LocalDate end = to == null ? today.plusDays(60) : to;
        if (start.isAfter(end) || start.isBefore(end.minusYears(5))) {
            throw new BusinessRuleException("BAD_DATE", "Choose a start on or before the end, within five years.");
        }
        return new Window(start, end);
    }

    static final List<String> HEADINGS = List.of("Load", "Date", "Waste", "What", "Truck", "Truck of", "Driver", "Taken to", "Status",
            "Empty (kg)", "Loaded (kg)", "Net (kg)", "Weighed in by", "Weighed out by", "Booked by", "Note");

    static List<List<Object>> rows(List<LoadView> loads) {
        List<List<Object>> rows = new ArrayList<>();
        for (LoadView l : loads) {
            List<Object> row = new ArrayList<>();
            row.add(l.loadNo());
            row.add(l.onDate());
            row.add(l.wasteType().equals("INDUSTRIAL") ? "Industrial" : "Office");
            row.add(l.description());
            row.add(l.vehicleReg());
            row.add(l.truckOwner().equals("COMPANY") ? "Golden Cement" : l.contractor());
            row.add(l.driverName());
            row.add(l.destination());
            row.add(statusLabel(l.status()));
            row.add(l.tareKg());
            row.add(l.grossKg());
            row.add(l.netKg());
            row.add(l.weighedInName());
            row.add(l.weighedOutName());
            row.add(l.bookedName());
            row.add(l.status().equals("CANCELLED") ? "Cancelled: " + l.cancelReason() : l.note());
            rows.add(row);
        }
        return rows;
    }

    static String statusLabel(String status) {
        return switch (status) {
            case "BOOKED" -> "Booked";
            case "WEIGHED_IN" -> "Weighed in empty";
            case "DONE" -> "Weighed out";
            case "RECORDED" -> "Recorded by HSE";
            default -> "Cancelled";
        };
    }

    @Transactional(readOnly = true)
    List<TruckOption> trucks() {
        return jdbc.sql("SELECT id, reg_no, fleet_no, status FROM fleet.vehicles WHERE status <> 'RETIRED' ORDER BY fleet_no").query(TruckOption.class).list();
    }

    private Details details(String wasteType, String description, String owner, UUID vehicleId, String vehicleReg, String contractor,
                            String driverName, String destination, String note, boolean booking) {
        String type = Values.oneOf(wasteType, TYPES, "Choose industrial or office waste.");
        String what = OperationsAccess.requiredText(description, 300, "Say what waste is going out.");
        Truck truck = truck(owner, vehicleId, vehicleReg, contractor, booking);
        String driver = OperationsAccess.text(driverName, 120, "The driver's name");
        String to = OperationsAccess.requiredText(destination, 160, "Say where the waste is taken.");
        String remark = OperationsAccess.text(note, 500, "The note");
        return new Details(type, what, truck, driver, to, remark);
    }

    private Truck truck(String owner, UUID vehicleId, String vehicleReg, String contractor, boolean booking) {
        String whose = Values.oneOf(owner, OWNERS, "Say whether it is a company truck or the waste contractor's.");
        if (whose.equals("COMPANY")) {
            if (vehicleId == null) {
                throw new BusinessRuleException("REQUIRED", "Choose the company truck.");
            }
            Map<String, Object> v = jdbc.sql("SELECT reg_no, status FROM fleet.vehicles WHERE id = :id").param("id", vehicleId).query().listOfRows()
                    .stream().findFirst().orElseThrow(() -> new BusinessRuleException("BAD_CHOICE", "Choose a truck from the fleet register."));
            String state = (String) v.get("status");
            if (booking && !"AVAILABLE".equals(state)) {
                throw new BusinessRuleException("TRUCK_UNAVAILABLE", v.get("reg_no") + " is " + TRUCK_STATES.getOrDefault(state, "not available") + ".");
            }
            return new Truck(whose, vehicleId, (String) v.get("reg_no"), null);
        }
        String company = OperationsAccess.requiredText(contractor, 160, "Name the waste contractor.");
        String reg = OperationsAccess.requiredText(vehicleReg, 20, "Enter the truck's number plate.").toUpperCase(Locale.ROOT).replaceAll("\\s+", " ");
        if (!reg.matches("[A-Z0-9][A-Z0-9 -]{1,19}")) {
            throw new BusinessRuleException("BAD_PLATE", "Enter the number plate in letters, digits, spaces and dashes.");
        }
        return new Truck(whose, null, reg, company);
    }

    private LoadView insert(Details x, LocalDate on, String status, BigDecimal net, String action) {
        CurrentUser me = access.user();
        UUID id = Ids.newId();
        jdbc.sql("""
                INSERT INTO hse.waste_loads (id, load_no, waste_type, description, on_date, truck_owner, vehicle_id, vehicle_reg, contractor, driver_name,
                                             destination, status, net_kg, note, booked_by, booked_name, booked_at)
                VALUES (:id, :no, :type, :what, :on, :owner, :vehicle, :reg, :contractor, :driver, :to, :status, :net, :note, :by, :name, :now)
                """).param("id", id).param("no", numbers.next("WST", clock.today().getYear())).param("type", x.type()).param("what", x.description())
                .param("on", on).param("owner", x.truck().owner()).param("vehicle", x.truck().vehicleId()).param("reg", x.truck().reg())
                .param("contractor", x.truck().contractor()).param("driver", x.driver()).param("to", x.destination()).param("status", status)
                .param("net", net).param("note", x.note()).param("by", me.id()).param("name", me.label()).param("now", clock.now()).update();
        LoadView created = view(id);
        audit.record(action, "hse_waste_load", id, null, Map.of("loadNo", created.loadNo(), "wasteType", x.type(), "truck", x.truck().reg(),
                "status", status));
        return created;
    }

    private LoadView locked(UUID id) {
        return jdbc.sql(SELECT + " WHERE id = :id FOR UPDATE").param("id", id).query(LoadView.class).optional()
                .orElseThrow(() -> NotFoundException.of("Waste load", id));
    }

    private LoadView view(UUID id) {
        return jdbc.sql(SELECT + " WHERE id = :id").param("id", id).query(LoadView.class).single();
    }
}
