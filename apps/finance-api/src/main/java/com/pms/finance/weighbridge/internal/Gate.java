package com.pms.finance.weighbridge.internal;

import com.pms.finance.fleet.FleetApi;
import com.pms.finance.operations.OperationsAccess;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.NumberSeries;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.Permission;
import com.pms.finance.sales.LoadingApi;
import java.math.BigDecimal;
import java.time.LocalDate;
import com.pms.finance.platform.settings.SettingsService;
import com.pms.finance.platform.settings.SettingKey;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The gate: every truck in and out. A cement truck comes in on its loading slip (the same checks as the
 * weigh-in) and goes out only once it has been weighed out and dispatched and its documents are checked.
 * A supplier truck or any other vehicle is recorded with its purpose and can't leave while it is half
 * weighed.
 */
@Service
@Transactional
public class Gate {

    private static final Pattern REG = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9 -]{1,18}[A-Za-z0-9]$");
    private static final Set<String> PURPOSES = Set.of("SUPPLIER_DELIVERY", "OTHER");

    private static final String SELECT = """
            SELECT p.id, p.pass_no, p.purpose, p.vehicle_reg, p.slip_id, p.slip_no, p.order_no, p.party, p.driver_name, p.note, p.status,
                   p.entered_at, p.entered_name, p.exited_at, p.exited_name, p.exit_ref,
                   t.ticket_no, t.outcome AS ticket_status, l.status AS slip_status,
                   false AS may_exit, NULL::text AS exit_reason, NULL::text AS exit_code, false AS document_required,
                   round(extract(epoch FROM (coalesce(p.exited_at, now()) - p.entered_at)) / 60)::int AS minutes_on_site,
                   t.id AS ticket_id, t.tare_kg, t.gross_kg, t.net_kg, t.tare_at, t.gross_at, t.tare_bridge, t.gross_bridge, t.tare_note,
                   l.loading_point, l.tonnes * 1000 AS expected_kg, t.offloaded_at, t.offload_bay, t.refused_at,
                   p.broke_down_at, p.breakdown_reason, p.broke_down_name
            FROM weighbridge.gate_passes p
            LEFT JOIN LATERAL (SELECT x.id, x.ticket_no, CASE WHEN x.refused_at IS NOT NULL THEN 'REFUSED' WHEN (x.gross_kg IS NULL) <> (x.tare_kg IS NULL) THEN 'ONE_WEIGHT' ELSE x.outcome END AS outcome,
                                      x.tare_kg, x.gross_kg, x.net_kg, x.tare_at, x.gross_at, x.tare_bridge, x.gross_bridge, x.tare_note,
                                      x.offloaded_at, x.offload_bay, x.refused_at
                               FROM weighbridge.tickets x
                               WHERE x.vehicle_key = p.vehicle_key AND x.voided_at IS NULL
                                 AND (x.gate_pass_id = p.id OR (x.gate_pass_id IS NULL AND p.delivery_appointment_id IS NULL AND x.weighed_at >= p.entered_at - interval '10 minutes'
                                 AND (p.exited_at IS NULL OR x.weighed_at <= p.exited_at)
                                 AND (p.purpose <> 'CEMENT_DISPATCH' OR x.slip_id = p.slip_id)
                                 AND (p.purpose <> 'SUPPLIER_DELIVERY' OR x.operation = 'RECEIPT')
                                 AND NOT EXISTS (SELECT 1 FROM weighbridge.gate_passes old
                                   WHERE old.vehicle_key=p.vehicle_key AND old.id<>p.id AND old.exited_at<=p.entered_at
                                     AND x.weighed_at<=old.exited_at)))
                               ORDER BY x.weighed_at DESC LIMIT 1) t ON true
            LEFT JOIN sales.loading_slips l ON l.id = p.slip_id
            """;

    private final JdbcClient jdbc;
    private final LoadingApi loading;
    private final FleetApi fleet;
    private final NumberSeries numbers;
    private final AuditService audit;
    private final FinanceClock clock;
    private final OperationsAccess access;
    private final SettingsService settings;
    private final Tickets tickets;
    private final com.pms.finance.operations.SupplierDeliveryApi supplierDeliveries;
    private final org.springframework.context.ApplicationEventPublisher events;

    Gate(JdbcClient jdbc, LoadingApi loading, FleetApi fleet, NumberSeries numbers, AuditService audit, FinanceClock clock, OperationsAccess access, SettingsService settings,
         Tickets tickets, org.springframework.context.ApplicationEventPublisher events, com.pms.finance.operations.SupplierDeliveryApi supplierDeliveries) {
        this.supplierDeliveries = supplierDeliveries;
        this.events = events;
        this.tickets = tickets;
        this.jdbc = jdbc;
        this.loading = loading;
        this.fleet = fleet;
        this.numbers = numbers;
        this.audit = audit;
        this.clock = clock;
        this.access = access;
        this.settings = settings;
    }

    /* ================================================================ reading */

    @Transactional(readOnly = true)
    public List<PassView> onSite() {
        return jdbc.sql(SELECT + " WHERE p.status = 'ON_SITE' ORDER BY p.entered_at DESC, p.id DESC").query(PassView.class).list().stream().map(this::withExit).toList();
    }

    @Transactional(readOnly = true)
    public List<PassView> day(LocalDate day) {
        LocalDate d = day != null ? day : clock.today();
        return jdbc.sql(SELECT + " WHERE (p.entered_at >= :from AND p.entered_at < :to) OR (p.exited_at >= :from AND p.exited_at < :to) ORDER BY greatest(p.entered_at,p.exited_at) DESC,p.id DESC")
                .param("from", d.atStartOfDay(clock.zone()).toOffsetDateTime()).param("to", d.plusDays(1).atStartOfDay(clock.zone()).toOffsetDateTime())
                .query(PassView.class).list().stream().map(this::withExit).toList();
    }

    @Transactional(readOnly = true)
    public PassView get(UUID id) {
        return withExit(raw(id));
    }

    private PassView raw(UUID id) {
        return jdbc.sql(SELECT + " WHERE p.id = :id").param("id", id).query(PassView.class).optional()
                .orElseThrow(() -> NotFoundException.of("Gate pass", id));
    }

    /** On scanning a loading slip: the slip, whether the truck may come in and why not, and its pass if it is already in. */
    @Transactional(readOnly = true)
    public Map<String, Object> check(String ref) {
        return check(loading.find(ref).orElseThrow(() -> new NotFoundException("Loading slip " + ref)));
    }

    private Map<String, Object> check(LoadingApi.Slip slip) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("slip", slip);
        LoadingApi.GateCheck clearance = loading.gate(slip.slipNo());
        Optional<PassView> pass = jdbc.sql(SELECT + " WHERE p.slip_id = :s AND p.broke_down_at IS NULL").param("s", slip.id()).query(PassView.class).optional();
        Optional<LateEntry> late = pass.isPresent() ? Optional.empty() : lateEntry(slip);
        if (late.isPresent()) {
            // Weighed in before the gate recorded it: the gate records its entry now, on its own slip.
            clearance = new LoadingApi.GateCheck(slip, true, List.of(), clearance.cleared());
            out.put("late", late.get());
        } else if (!"ISSUED".equals(slip.status()) && clearance.mayEnter()) {
            clearance = new LoadingApi.GateCheck(slip, false, List.of("This slip has already entered the weighing/loading process. Ask the weighbridge to resolve it."), clearance.cleared());
        }
        out.put("gate", clearance);
        pass.ifPresent(p -> out.put("pass", withExit(p)));
        return out;
    }

    /**
     * SupplierDeliveryArrival clearance by the vehicle number on the plate (spaces and dashes don't matter). A truck inside: its gate pass. Otherwise
     * the loading slip it is here for, checked as {@link #check(String)} checks a slip: one weighed in before the gate recorded it,
     * else the slip named ({@code slipNo}, or a scanned QR), else the first of its open slips (one part-way through, today's
     * booking, then earlier, then later). Its other open slips wait for later trips, and its last trip says when it last left.
     * <p>
     * A truck back on a new slip: its last slip is used (dispatched), so only the new one is open; it comes in on that slip, on a
     * new gate pass. Each slip lets a truck in once, and a truck is on site once at a time.
     */
    @Transactional(readOnly = true)
    public Map<String, Object> vehicle(String typed, String slipNo) {
        String text = typed == null ? "" : typed.strip();
        if (text.isEmpty()) throw new BusinessRuleException("REG_REQUIRED", "Enter the vehicle number.");
        // A scanner may still read the QR on the driver's slip: the truck at the gate is the one on it.
        Optional<LoadingApi.Slip> scanned = text.length() >= 6 ? loading.find(text).filter(s -> s.vehicleReg() != null) : Optional.empty();
        var supplierBooking = supplierDeliveries.find(text);
        String reg = scanned.map(LoadingApi.Slip::vehicleReg).orElseGet(() -> supplierBooking.map(com.pms.finance.operations.SupplierDeliveryApi.SupplierDeliveryArrival::vehicleReg).orElse(text));
        String named = scanned.map(LoadingApi.Slip::slipNo).orElse(slipNo == null ? null : LoadingApi.reference(slipNo));
        String key = OperationsAccess.regKey(reg);
        if (key.length() < 3 || key.length() > 20) throw new BusinessRuleException("BAD_REG", "Enter the registration as on the plate, for example GR 4410-24.");

        PassView inside = jdbc.sql(SELECT + " WHERE p.vehicle_key = :k AND p.status = 'ON_SITE'").param("k", key).query(PassView.class)
                .optional().map(this::withExit).orElse(null);
        PassView last = jdbc.sql(SELECT + " WHERE p.vehicle_key = :k AND p.status = 'LEFT' ORDER BY p.exited_at DESC, p.id DESC LIMIT 1")
                .param("k", key).query(PassView.class).optional().orElse(null);
        List<LoadingApi.Slip> open = loading.openSlipsForVehicle(reg);
        // A slip that has let its truck in once is never offered again, even if it is somehow still open.
        Set<UUID> used = open.isEmpty() ? Set.of() : Set.copyOf(jdbc.sql("SELECT slip_id FROM weighbridge.gate_passes WHERE slip_id IN (:ids) AND broke_down_at IS NULL")
                .param("ids", open.stream().map(LoadingApi.Slip::id).toList()).query(UUID.class).list());

        LoadingApi.Slip slip;
        if (inside != null) {
            slip = inside.slipId() == null ? null : loading.slip(inside.slipId()).orElse(null);
        } else {
            Optional<UUID> late = jdbc.sql("""
                    SELECT t.slip_id FROM weighbridge.tickets t
                    WHERE t.vehicle_key = :k AND t.slip_id IS NOT NULL AND t.gate_note IS NOT NULL AND t.gate_pass_id IS NULL AND t.voided_at IS NULL
                      AND t.weighed_at > :since AND""" + " " + TRIP_GOING_ON + """
                    ORDER BY t.weighed_at DESC LIMIT 1
                    """).param("k", key).param("since", clock.now().minusHours(Tickets.OPEN_HOURS)).query(UUID.class).optional();
            slip = late.flatMap(loading::slip)
                    .or(() -> open.stream().filter(s -> s.slipNo().equalsIgnoreCase(named == null ? "" : named) && !used.contains(s.id())).findFirst())
                    .or(() -> open.stream().filter(s -> !used.contains(s.id())).findFirst())
                    .or(() -> open.stream().findFirst())
                    .orElse(null);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("vehicleReg", slip != null && slip.vehicleReg() != null ? slip.vehicleReg() : inside != null ? inside.vehicleReg()
                : !open.isEmpty() ? open.getFirst().vehicleReg() : last != null ? last.vehicleReg() : reg.toUpperCase(java.util.Locale.ROOT));
        supplierBooking.ifPresent(a -> out.put("deliveryAppointment", a));
        if (slip != null) out.putAll(check(slip));
        if (inside != null) out.put("inside", inside);
        if (last != null) out.put("lastTrip", last);
        UUID chosen = slip == null ? null : slip.id();
        out.put("others", open.stream().filter(s -> !s.id().equals(chosen) && !used.contains(s.id())).toList());
        return out;
    }

    /**
     * The gate's slip search as the officer types or scans: part of the slip or order number, the truck, the customer or the
     * driver, or the slip's whole QR. Each slip says whether its truck may come in now (and if not, the first reason), or the
     * gate pass of the truck already in on it. Nothing typed: the slips released for loading.
     */
    @Transactional(readOnly = true)
    public List<SlipMatch> searchSlips(String text) {
        String q = text == null ? "" : text.strip();
        Map<UUID, LoadingApi.Slip> found = new LinkedHashMap<>();
        if (!q.isEmpty()) {
            loading.find(q).ifPresent(s -> found.put(s.id(), s)); // a scanned QR or the exact number comes first
        }
        loading.search(q.isEmpty() ? q : LoadingApi.reference(q), 8).forEach(s -> found.putIfAbsent(s.id(), s));
        return found.values().stream().map(slip -> {
            PassView pass = jdbc.sql(SELECT + " WHERE p.slip_id = :s AND p.broke_down_at IS NULL ORDER BY p.entered_at DESC LIMIT 1").param("s", slip.id())
                    .query(PassView.class).optional().map(p -> "ON_SITE".equals(p.status()) ? withExit(p) : p).orElse(null);
            if (pass != null || !Set.of("ISSUED", "WEIGHED_IN", "LOADED", "HELD").contains(slip.status())) {
                return new SlipMatch(slip, false, null, null, pass);
            }
            LoadingApi.GateCheck gate = loading.gate(slip.slipNo());
            if (!"ISSUED".equals(slip.status())) {
                if (lateEntry(slip).isPresent()) {
                    return new SlipMatch(slip, true, gate.cleared(), null, null, true);
                }
                return new SlipMatch(slip, false, gate.cleared(), "Already at the weighbridge: ask the weighbridge to resolve it.", null);
            }
            return new SlipMatch(slip, gate.mayEnter(), gate.cleared(), gate.problems().isEmpty() ? null : gate.problems().getFirst(), null);
        }).toList();
    }

    /**
     * One slip found by the gate's search: may its truck come in now, has sales cleared it, the first thing in the way, and its
     * gate pass if the truck came in. {@code late}: weighed in before the gate recorded it, so its entry is recorded now.
     */
    public record SlipMatch(LoadingApi.Slip slip, boolean ready, Boolean cleared, String problem, PassView pass, boolean late) {
        public SlipMatch(LoadingApi.Slip slip, boolean ready, Boolean cleared, String problem, PassView pass) {
            this(slip, ready, cleared, problem, pass, false);
        }
    }

    /** A truck the weighbridge weighed in that the gate has no record of: when, on which ticket and bridge. */
    public record LateEntry(String ticketNo, OffsetDateTime weighedAt, String bridge, String note) {
    }

    private Optional<LateEntry> lateEntry(LoadingApi.Slip slip) {
        if (!Set.of("WEIGHED_IN", "LOADED", "HELD", "DISPATCHED").contains(slip.status())) {
            return Optional.empty();
        }
        return jdbc.sql("""
                SELECT t.ticket_no, t.weighed_at, coalesce(t.tare_bridge, t.gross_bridge) AS bridge, t.gate_note AS note FROM weighbridge.tickets t
                WHERE t.slip_id = :s AND t.voided_at IS NULL AND t.gate_pass_id IS NULL AND t.gate_note IS NOT NULL AND""" + " " + TRIP_GOING_ON + """
                ORDER BY t.weighed_at LIMIT 1
                """).param("s", slip.id()).query(LateEntry.class).optional();
    }

    /**
     * A weighing the gate never recorded is only recorded late while its trip may still be going on: not once the truck has
     * been through the gate since, or weighed since on another slip. Its trip is over, and recording it would put a truck
     * on site that has long gone.
     */
    private static final String TRIP_GOING_ON = """
            NOT EXISTS (SELECT 1 FROM weighbridge.gate_passes g WHERE g.vehicle_key = t.vehicle_key AND g.entered_at > t.weighed_at)
            AND NOT EXISTS (SELECT 1 FROM weighbridge.tickets n WHERE n.vehicle_key = t.vehicle_key AND n.voided_at IS NULL
                            AND n.weighed_at > t.weighed_at AND n.slip_id IS DISTINCT FROM t.slip_id)
            """;

    /** Trucks weighed coming in that the gate has no record of, for the gate to record late. */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> unrecorded() {
        return jdbc.sql("""
                SELECT t.id, t.ticket_no, t.vehicle_reg, t.operation, t.slip_no, t.order_no, coalesce(t.customer_name, t.supplier_name) AS party,
                       t.weighed_at, coalesce(t.tare_bridge, t.gross_bridge) AS bridge, t.gate_note, l.token AS slip_token
                FROM weighbridge.tickets t LEFT JOIN sales.loading_slips l ON l.id = t.slip_id
                WHERE t.gate_note IS NOT NULL AND t.gate_pass_id IS NULL AND t.voided_at IS NULL AND t.weighed_at > :since AND""" + " " + TRIP_GOING_ON + """
                  AND NOT EXISTS (SELECT 1 FROM weighbridge.gate_passes g WHERE g.vehicle_key = t.vehicle_key AND g.status = 'ON_SITE')
                ORDER BY t.weighed_at DESC LIMIT 50
                """).param("since", clock.now().minusHours(Tickets.OPEN_HOURS)).query().listOfRows();
    }

    /* ================================================================ in */

    /** A cement truck in on its loading slip: only if sales has released it and it is the truck on the slip. */
    public PassView admitCement(String ref) {
        access.require(Permission.GATE_RECORD, "let trucks in");
        LoadingApi.Slip slip = loading.find(ref).orElseThrow(() -> new NotFoundException("Loading slip " + ref));
        lockVehicle(slip.vehicleReg());
        jdbc.sql("SELECT id FROM sales.loading_slips WHERE id=:id FOR UPDATE").param("id", slip.id()).query(UUID.class).single();
        LoadingApi.Slip latest = loading.find(ref).orElseThrow(() -> new NotFoundException("Loading slip " + ref));
        if (!java.util.Objects.equals(latest.vehicleReg(), slip.vehicleReg())) throw new BusinessRuleException("TRUCK_CHANGED", "The registration changed. Scan the updated slip.");
        jdbc.sql(SELECT + " WHERE p.slip_id = :s AND p.broke_down_at IS NULL").param("s", slip.id()).query(PassView.class).optional().ifPresent(p -> {
            throw new BusinessRuleException("ALREADY_IN", p.vehicleReg() + " came in on slip " + slip.slipNo() + " at "
                    + p.enteredAt().atZoneSameInstant(clock.zone()).toLocalTime().withNano(0) + ("LEFT".equals(p.status()) ? " and has left." : "."));
        });
        if (!"ISSUED".equals(latest.status())) {
            Optional<LateEntry> late = lateEntry(latest);
            if (late.isEmpty()) {
                throw new BusinessRuleException("SLIP_IN_USE", "This slip has already entered the weighing/loading process. Ask the weighbridge to resolve it.");
            }
            // The weighbridge already checked the truck against its slip when it weighed it in; the gate records it coming in now.
            onSiteCheck(latest.vehicleReg());
            UUID id = insert("CEMENT_DISPATCH", latest.vehicleReg(), latest, latest.customerName(), latest.driverName(),
                    "Recorded late: weighed in on " + late.get().ticketNo() + " before the gate recorded it.");
            tickets.gateRecorded(id, latest.vehicleReg());
            PassView p = get(id);
            loading.entered(latest.id(), p.enteredAt());
            audit.record("gate.cement_in_late", "gate_pass", id, null, Map.of("slip", slip.slipNo(), "truck", slip.vehicleReg(), "ticket", late.get().ticketNo()));
            return p;
        }
        LoadingApi.GateCheck gate = loading.gate(slip.slipNo());
        if (!gate.mayEnter()) {
            throw new BusinessRuleException("NOT_CLEARED", slip.vehicleReg() == null ? "Slip " + slip.slipNo() + " can't come in: " + String.join(" ", gate.problems())
                    : slip.vehicleReg() + " can't come in on slip " + slip.slipNo() + ": " + String.join(" ", gate.problems()));
        }
        onSiteCheck(slip.vehicleReg());
        UUID id = insert("CEMENT_DISPATCH", latest.vehicleReg(), latest, latest.customerName(), latest.driverName(), null);
        PassView p = get(id);
        loading.entered(latest.id(), p.enteredAt());
        audit.record("gate.cement_in", "gate_pass", id, null, Map.of("slip", slip.slipNo(), "truck", slip.vehicleReg()));
        events.publishEvent(new BayLive.Arrived(latest.id(), latest.slipNo(), latest.vehicleReg()));
        return p;
    }

    /** "Counted 18 of 20 pieces, 2 short": what the gate counted on a booked delivery of other goods. */
    static String countNote(com.pms.finance.operations.SupplierDeliveryApi.SupplierDeliveryArrival a) {
        String unit = a.unit() == null ? "" : " " + a.unit().toLowerCase(java.util.Locale.ROOT);
        java.math.BigDecimal shortBy = a.expectedQuantity().subtract(a.gateCountedQuantity());
        return "Counted " + com.pms.finance.platform.Amounts.quantityText(a.gateCountedQuantity()) + " of "
                + com.pms.finance.platform.Amounts.quantityText(a.expectedQuantity()) + unit
                + (shortBy.signum() > 0 ? ", " + com.pms.finance.platform.Amounts.quantityText(shortBy) + " short" : "");
    }

    /** Any other truck in: a supplier's delivery, or a visitor, fuel, repairs. */
    public PassView admitOther(OtherEntry in) {
        access.require(Permission.GATE_RECORD, "let trucks in");
        if (in == null) throw new BusinessRuleException("ENTRY_REQUIRED", "Enter the vehicle and why it is here.");
        String purpose = in.purpose() == null ? "" : in.purpose().strip().toUpperCase(java.util.Locale.ROOT);
        if (!PURPOSES.contains(purpose)) {
            throw new BusinessRuleException("PURPOSE", "Choose why the truck is here: a supplier delivery or something else.");
        }
        String reg = OperationsAccess.requiredText(in.vehicleReg(), 20, "Enter the truck's registration.");
        if (!REG.matcher(reg).matches()) {
            throw new BusinessRuleException("BAD_REG", "Enter the registration as on the plate, for example GR 4410-24.");
        }
        reg = reg.toUpperCase(java.util.Locale.ROOT);
        lockVehicle(reg);
        if (loading.openSlipForVehicle(reg).isPresent()) {
            throw new BusinessRuleException("CEMENT_TRUCK", reg + " is named on a loading slip: scan the driver's slip instead.");
        }
        String party = OperationsAccess.text(in.party(), 120, "Who it is from");
        if ("SUPPLIER_DELIVERY".equals(purpose) && party == null && in.deliveryAppointmentId() == null && supplierDeliveries.find(reg).isEmpty()) {
            throw new BusinessRuleException("PARTY_REQUIRED", "Enter the supplier delivering.");
        }
        String note = OperationsAccess.text(in.note(), 300, "The note");
        if ("OTHER".equals(purpose) && note == null) {
            throw new BusinessRuleException("NOTE_REQUIRED", "Say why the vehicle is here, for example fuel delivery or repairs.");
        }
        com.pms.finance.operations.SupplierDeliveryApi.SupplierDeliveryArrival booking = null;
        if ("SUPPLIER_DELIVERY".equals(purpose)) {
            booking = in.deliveryAppointmentId() == null ? supplierDeliveries.find(reg).orElse(null)
                    : supplierDeliveries.find(in.deliveryAppointmentId().toString()).orElse(null);
            if (booking == null && in.deliveryAppointmentId() != null) {
                throw new BusinessRuleException("APPOINTMENT_NOT_FOUND", "The supplier delivery appointment was not found.");
            }
            if (booking == null && settings.flag(SettingKey.OPS_SUPPLIER_APPOINTMENTS_REQUIRED)) {
                throw new BusinessRuleException("APPOINTMENT_REQUIRED", "Book this supplier delivery against its issued PO before gate entry. Procurement handles unscheduled arrivals and supervisor exceptions.");
            }
            if (booking != null) {
                if(party != null && !party.equalsIgnoreCase(booking.supplierName())) throw new BusinessRuleException("WRONG_SUPPLIER","The supplier differs from this appointment.");
                String actualDriver=OperationsAccess.text(in.driverName(),120,"The driver");
                if(actualDriver!=null && !actualDriver.equalsIgnoreCase(booking.driverName())) throw new BusinessRuleException("WRONG_DRIVER","The driver differs from this appointment. Ask Procurement to correct the booking before entry.");
                party = booking.supplierName();
            }
        }
        onSiteCheck(reg);
        UUID id = insert(purpose, reg, null, party, OperationsAccess.text(in.driverName(), 120, "The driver"), note);
        if (booking != null) {
            var arrived = supplierDeliveries.admit(booking.id(), id, reg, in.countedQuantity());
            String count = arrived.gateCountedQuantity() == null ? null : countNote(arrived);
            jdbc.sql("UPDATE weighbridge.gate_passes SET delivery_appointment_id=:a, order_no=:po, driver_name=:driver, note=concat_ws(' · ',CAST(:booking AS text),CAST(:count AS text),note) WHERE id=:id")
                    .param("a", arrived.id()).param("po", arrived.poNo()).param("driver", arrived.driverName())
                    .param("booking", arrived.appointmentNo()).param("count", count).param("id", id).update();
        }
        tickets.gateRecorded(id, reg);
        PassView p = get(id);
        audit.record("gate.vehicle_in", "gate_pass", id, null, Map.of("purpose", purpose, "truck", reg));
        return p;
    }

    /* ================================================================ out */

    /**
     * A truck out. A cement truck only once its slip is dispatched, after the document reference (waybill, or tax
     * invoice) has been checked; no truck while it has been weighed only once. Letting a distributor's own truck out is
     * when it is sold: its tax invoice is issued then, and if it can't be, the truck stays. Without the weighbridge
     * dispatching, a truck the loading bay marked loaded is dispatched and invoiced as it is let out.
     */
    /**
     * A distributor's truck broke down inside the plant before it was loaded. Its unfinished weighing is set aside, its loading
     * slip goes back to the distributor to name another truck (with 24 more hours to collect), and its visit stays open until it
     * is towed or repaired and let out. A loaded truck is unloaded at the warehouse first; a company truck has Fleet's breakdowns.
     */
    public PassView brokeDown(UUID id, String reason) {
        access.require(Permission.GATE_RECORD, "record a breakdown");
        String why = OperationsAccess.requiredText(reason, 300, "Say what happened to the truck.");
        if (why.length() < 3) throw new BusinessRuleException("REASON_REQUIRED", "Say what happened to the truck.");
        PassView before = raw(id);
        lockVehicle(before.vehicleReg());
        jdbc.sql("SELECT id FROM weighbridge.gate_passes WHERE id = :id FOR UPDATE").param("id", id).query(UUID.class).single();
        PassView p = raw(id);
        if (p.brokeDownAt() != null) return withExit(p);
        if (!"ON_SITE".equals(p.status())) throw new BusinessRuleException("ALREADY_LEFT", p.vehicleReg() + " has already left.");
        if (!"CEMENT_DISPATCH".equals(p.purpose()) || p.slipId() == null) {
            throw new BusinessRuleException("NOT_A_CEMENT_TRUCK", "Only a cement truck's loading slip goes back for another truck. Let this one out when it's towed or repaired.");
        }
        jdbc.sql("SELECT id FROM sales.loading_slips WHERE id=:id FOR UPDATE").param("id", p.slipId()).query(UUID.class).single();
        LoadingApi.Slip slip = loading.slip(p.slipId()).orElseThrow(() -> NotFoundException.of("Loading slip", p.slipId()));
        if ("DELIVERY".equals(slip.collection())) {
            throw new BusinessRuleException("COMPANY_TRUCK", "A company truck: record the breakdown in Fleet, Breakdowns, where a relief truck takes the load.");
        }
        switch (slip.status()) {
            case "LOADED" -> throw new BusinessRuleException("LOADED_FIRST", p.vehicleReg()
                    + " is loaded. The warehouse undoes the loading first (Warehouse, Loading, Undo loading), so the bags go back into stock.");
            case "HELD" -> throw new BusinessRuleException("HELD", "Held at the weighbridge. The sales manager resolves the hold first.");
            case "DISPATCHED" -> throw new BusinessRuleException("DISPATCHED", "Already weighed out. The distributor reports a breakdown on the road from the portal.");
            case "CANCELLED" -> throw new BusinessRuleException("SLIP_CANCELLED", "The slip was cancelled. Let the truck out.");
            default -> { /* ISSUED or WEIGHED_IN: nothing is on the truck */ }
        }
        List<VisitTicket> visit = visitTickets(p);
        for (VisitTicket t : visit) {
            if (t.grossKg() != null && t.tareKg() != null) {
                throw new BusinessRuleException("WEIGHED_LOADED", "Weighed loaded on " + t.ticketNo() + ". Resolve it at the weighbridge first.");
            }
        }
        CurrentUser u = access.user();
        for (VisitTicket t : visit) tickets.withdrawnForBreakdown(t.id(), "Truck broke down: " + why);
        jdbc.sql("""
                UPDATE weighbridge.gate_passes SET broke_down_at = :at, broke_down_by = :by, broke_down_name = :name, breakdown_reason = :r WHERE id = :id
                """).param("at", clock.now()).param("by", u.id()).param("name", u.label()).param("r", why).param("id", id).update();
        loading.truckBrokeDown(slip.slipNo(), p.vehicleReg(), why);
        audit.record("gate.truck_broke_down", "gate_pass", id, Map.of("slip", slip.slipNo(), "status", slip.status()),
                Map.of("truck", p.vehicleReg(), "reason", why));
        return get(id);
    }

    public PassView exit(UUID id, String reference) {
        access.require(Permission.GATE_RECORD, "let trucks out");
        PassView before = raw(id);
        lockVehicle(before.vehicleReg());
        jdbc.sql("SELECT id FROM weighbridge.gate_passes WHERE id = :id FOR UPDATE").param("id", id).query(UUID.class).single();
        PassView p = raw(id);
        // Lock existing visit tickets so review, correction or a second weight cannot change them during this decision.
        jdbc.sql("SELECT x.id FROM weighbridge.tickets x WHERE " + VISIT + " ORDER BY x.id")
                .param("key", OperationsAccess.regKey(p.vehicleReg())).param("entered",p.enteredAt()).param("pass",p.id())
                .query(UUID.class).list().forEach(ticket -> jdbc.sql("SELECT id FROM weighbridge.tickets WHERE id=:id FOR UPDATE")
                    .param("id",ticket).query(UUID.class).single());
        ExitCheck state = eligibility(p);
        if (!state.mayExit()) throw new BusinessRuleException(state.code(),state.reason());
        String ref = OperationsAccess.text(reference, 512, "The document reference");
        // A broken-down truck's slip went back to the distributor: its replacement carries the load, so nothing is billed here.
        LoadingApi.Slip slip = p.slipId() == null || p.brokeDownAt() != null ? null : loading.slip(p.slipId()).orElseThrow();
        // Nothing to type at the gate any more: the truck's own documents are on record. A reference sent anyway must match.
        if (state.documentRequired() && ref != null) {
            String normalized = LoadingApi.reference(ref);
            String canonical=state.invoiceNo()!=null && state.invoiceNo().equalsIgnoreCase(normalized)?state.invoiceNo():
                state.waybills().stream().filter(no -> no.equalsIgnoreCase(normalized)).findFirst().orElse(null);
            if (canonical==null) {
                List<String> permitted = new java.util.ArrayList<>(state.waybills());
                if (state.invoiceNo()!=null) permitted.add(state.invoiceNo());
                if (!permitted.isEmpty()) canonical=jdbc.sql("SELECT doc_no FROM documents.documents WHERE verify_token=:token AND doc_no IN (:numbers) AND doc_type IN ('INVOICE','WAYBILL') ORDER BY version DESC LIMIT 1")
                    .param("token",normalized).param("numbers",permitted).query(String.class).optional().orElse(null);
            }
            // Not invoiced yet: the driver's loading slip (its number or QR) identifies the truck instead.
            if (canonical==null && state.slipNo()!=null && slip!=null)
                canonical=loading.find(ref).filter(found -> found.id().equals(slip.id())).map(LoadingApi.Slip::slipNo).orElse(null);
            if (canonical==null) throw new BusinessRuleException("DOCUMENT_MISMATCH", state.slipNo() != null
                    ? "That document does not match this truck's loading slip or an issued waybill."
                    : "That document does not match this truck's invoice or an issued waybill for its loading slip.");
            ref=canonical;
        } else if (!state.documentRequired()) {
            ref=OperationsAccess.text(reference,120,"The document reference");
        }
        if (p.brokeDownAt() != null && ref == null) ref = "Broke down";
        CurrentUser u = access.user();
        OffsetDateTime now = clock.now();
        boolean billNow = slip != null && billedAtExit(slip);
        if (billNow) {
            // Billed for what the bay put on it; the distributor hears it has left. The invoice is the pass's document.
            LoadingApi.Slip billed = loading.dispatchedAtExit(slip.slipNo(), now);
            if (ref == null && billed.invoiceNo() != null) ref = billed.invoiceNo();
        } else if (slip != null && "DISPATCHED".equals(slip.status())) {
            // The sale is made here: the truck's invoice is issued as it leaves, or nothing below happens and it stays inside.
            loading.left(slip.slipNo(), now);
            // Matched by its loading slip (or nothing to match): the pass keeps the invoice it has just been issued.
            if (ref == null || ref.equals(slip.slipNo())) ref = loading.slip(slip.id()).map(LoadingApi.Slip::invoiceNo).orElse(ref);
        }
        if (ref == null && slip != null) {
            // The pass keeps the truck's own document: its invoice, else its waybill, else its loading slip.
            String invoice = loading.slip(slip.id()).map(LoadingApi.Slip::invoiceNo).orElse(null);
            ref = invoice != null ? invoice : !state.waybills().isEmpty() ? state.waybills().getFirst() : slip.slipNo();
        }
        jdbc.sql("""
                UPDATE weighbridge.gate_passes SET status = 'LEFT', exited_at = :at, exited_by = :by, exited_name = :name, exit_ref = :ref WHERE id = :id
                """).param("at", now).param("by", u.id()).param("name", u.label()).param("ref", ref).param("id", id).update();
        supplierDeliveries.departed(id);
        if (billNow || slip != null && "DISPATCHED".equals(slip.status())) {
            fleet.deliveryLeft(slip.slipNo(), p.vehicleReg(), now);
        }
        PassView after = get(id);
        audit.record("gate.vehicle_out", "gate_pass", id, Map.of("status", "ON_SITE"), Map.of("status", "LEFT", "document", String.valueOf(ref)));
        return after;
    }

    /* ================================================================ rules */

    private void lockVehicle(String reg) { lockVehicle(jdbc,reg); }
    static void lockVehicle(JdbcClient jdbc,String reg) {
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended(:key,0))")
            .param("key","gate-vehicle:"+OperationsAccess.regKey(reg)).query((rs,n)->1).list();
    }

    /** A visit's tickets: those tied to its pass, and for older tickets the same truck weighed since it came in. */
    private static final String VISIT = """
        x.vehicle_key=:key AND x.voided_at IS NULL AND (x.gate_pass_id=:pass OR (x.gate_pass_id IS NULL AND NOT EXISTS (SELECT 1 FROM weighbridge.gate_passes current_visit WHERE current_visit.id=:pass AND current_visit.delivery_appointment_id IS NOT NULL) AND x.weighed_at>=:entered - interval '10 minutes'
        AND NOT EXISTS (SELECT 1 FROM weighbridge.gate_passes old WHERE old.vehicle_key=x.vehicle_key
            AND old.id<>:pass AND old.exited_at<=:entered AND x.weighed_at<=old.exited_at)))
        """;
    private record VisitTicket(UUID id,String ticketNo,String operation,String outcome,UUID slipId,
                               BigDecimal grossKg,BigDecimal tareKg,String reviewStatus,OffsetDateTime offloadedAt) {}
    private List<VisitTicket> visitTickets(PassView p) {
        return jdbc.sql("SELECT id,ticket_no,operation,outcome,slip_id,gross_kg,tare_kg,review_status,offloaded_at FROM weighbridge.tickets x WHERE " + VISIT + " ORDER BY weighed_at DESC,id")
            .param("key",OperationsAccess.regKey(p.vehicleReg())).param("entered",p.enteredAt()).param("pass",p.id())
            .query(VisitTicket.class).list();
    }
    @Transactional(readOnly=true)
    public ExitCheck exitCheck(UUID id) { return eligibility(raw(id)); }

    /** One rule for the board, scanner, exit dialog and final API mutation. */
    private ExitCheck eligibility(PassView p) {
        if (!"ON_SITE".equals(p.status())) return blocked("ALREADY_LEFT","This gate pass is closed; the vehicle has already left.");
        if (p.brokeDownAt()!=null) return new ExitCheck(true,null,"Broke down: let it out when it's towed or repaired",false,null,List.of());
        LoadingApi.Slip slip=p.slipId()==null?null:loading.slip(p.slipId()).orElse(null);
        if (p.slipId()!=null && slip==null) return blocked("SLIP_MISSING","The loading slip could not be found. Ask sales to resolve it.");
        List<VisitTicket> tickets=visitTickets(p);
        if (slip!=null) {
            // Weighed on another slip than the one it came in on: said first, so the gate is not told to wait for a weighing that happened.
            VisitTicket other=tickets.stream().filter(t -> "DISPATCH".equals(t.operation()) && t.slipId()!=null && !slip.id().equals(t.slipId())).findFirst().orElse(null);
            if (other!=null) return blocked("WRONG_LOADING_SLIP","Weighed on another loading slip ("+other.ticketNo()+"), not "+slip.slipNo()+". Ask the weighbridge to correct it.");
            if ("HELD".equals(slip.status())) return blocked("HELD","Held at the weighbridge. The sales manager must resolve the hold.");
            if (!billedAtExit(slip) && !Set.of("DISPATCHED","CANCELLED").contains(slip.status())) return blocked("NOT_DISPATCHED",
                !settings.flag(SettingKey.SALES_WEIGHBRIDGE_DISPATCH)?"Not loaded yet: the loading bay marks it loaded":
                "LOADED".equals(slip.status())?"Loaded: to weigh out":"WEIGHED_IN".equals(slip.status())?"At the loading bay":"To weigh in");
            if ("CANCELLED".equals(slip.status()) && (slip.bagsLoaded()!=null || slip.netKg()!=null))
                return blocked("LOAD_NOT_CLEARED","A cancelled slip has a recorded load. Resolve it with the weighbridge before exit.");
        }
        for (VisitTicket t:tickets) {
            if ("REFUSED".equals(t.outcome())) continue; // the warehouse refused the load: it leaves with it, not weighed empty
            if ((t.grossKg()==null)!=(t.tareKg()==null)) return blocked("HALF_WEIGHED", "RECEIPT".equals(t.operation()) && t.grossKg()!=null
                    ? t.offloadedAt()!=null ? "Offloaded: weigh it empty at the exit bridge first ("+t.ticketNo()+")."
                        : "At the warehouse: offloaded, then weighed empty, before it leaves ("+t.ticketNo()+")."
                    : "Weighed once: weigh again first ("+t.ticketNo()+").");
            if ("REJECTED".equals(t.reviewStatus())) return blocked("TICKET_REJECTED","The supervisor rejected ticket "+t.ticketNo()+". Correct or void it before exit.");
            if (Set.of("SALES_HOLD","UNMATCHED","NOT_CLEARED","RECORDED","WEIGHED_IN").contains(t.outcome()))
                return blocked("TICKET_NOT_CLEARED","Ticket "+t.ticketNo()+" is not cleared ("+Tickets.label(t.outcome())+"). Resolve it at the weighbridge.");
            if ("DISPATCH".equals(t.operation()) && (slip==null || !slip.id().equals(t.slipId())))
                return blocked("WRONG_LOADING_SLIP","A dispatch ticket for this vehicle does not match this gate pass's loading slip.");
        }
        if (slip!=null && billedAtExit(slip)) return new ExitCheck(true,null,slip.companyTruck()
                ? "Loaded at the bay: a Golden Cement delivery, invoiced once the distributor confirms it" : "Loaded at the bay: billed as it leaves",false,null,List.of());
        boolean refused = tickets.stream().anyMatch(t -> "RECEIPT".equals(t.operation()) && "REFUSED".equals(t.outcome()));
        var supplierBooking = supplierDeliveries.forVisit(p.id());
        if (refused && tickets.stream().noneMatch(t -> "RECEIPT".equals(t.operation()) && "RECEIVED".equals(t.outcome())))
            return new ExitCheck(true,null,"Load refused at the warehouse: leaves loaded",false,null,List.of());
        if (supplierBooking.isPresent()) {
            var booking = supplierBooking.get();
            if (!"RECEIVED".equals(booking.status()) && !"COMPLETED".equals(booking.status()))
                return blocked("DELIVERY_NOT_RECEIVED", "Complete this appointment's accepted / rejected delivery record before gate exit.");
            if ("STORE".equals(booking.receiveMethod())) return new ExitCheck(true,null,"Store delivery recorded against its appointment",false,null,List.of());
        }
        if ("SUPPLIER_DELIVERY".equals(p.purpose()) && tickets.stream().noneMatch(t -> "RECEIPT".equals(t.operation()) && "RECEIVED".equals(t.outcome())))
            return blocked("WEIGHING_REQUIRED","Waiting for a completed, recorded material receipt for this visit.");
        if (slip!=null && "DISPATCHED".equals(slip.status())) {
            if (settings.flag(SettingKey.SALES_WEIGHBRIDGE_DISPATCH) && tickets.stream().noneMatch(t -> slip.id().equals(t.slipId()) && "DISPATCHED".equals(t.outcome())))
                return blocked("WEIGHING_REQUIRED","Waiting for this visit's dispatched weighbridge ticket.");
            List<UUID> ids=tickets.stream().filter(t -> slip.id().equals(t.slipId()) && "DISPATCHED".equals(t.outcome())).map(VisitTicket::id).toList();
            UUID waybillTicket=ids.isEmpty()?null:ids.getFirst(); // the waybill the driver takes on the road
            List<String> waybills=ids.isEmpty()?List.of():jdbc.sql("SELECT DISTINCT doc_no FROM documents.documents WHERE doc_type='WAYBILL' AND subject_id IN (:ids) ORDER BY doc_no")
                .param("ids",ids).query(String.class).list();
            // A distributor's own truck is sold as it leaves: letting it out issues its tax invoice, and if that fails it stays here.
            // A Golden Cement truck delivers to the site: it leaves with its waybill, and is invoiced once the distributor confirms delivery.
            if (slip.invoiceNo()==null && slip.companyTruck())
                return new ExitCheck(true,null,"Golden Cement delivery: "+(waybills.isEmpty()?"":"check the waybill; ")+"invoiced once the distributor confirms delivery",!waybills.isEmpty(),null,waybills,null,waybillTicket);
            if (slip.invoiceNo()==null)
                return new ExitCheck(true,null,"Weighed out: check the "+(waybills.isEmpty()?"loading slip":"waybill or loading slip")+"; its invoice is issued as you let it out",true,null,waybills,slip.slipNo(),waybillTicket);
            return new ExitCheck(true,null,"Dispatched: check invoice "+slip.invoiceNo()+(waybills.isEmpty()?"":" and the waybill"),true,slip.invoiceNo(),waybills,null,waybillTicket);
        }
        return new ExitCheck(true,null,slip!=null?"Slip cancelled: leaves empty":tickets.isEmpty()?"No weighing required":"Weighing completed",false,null,List.of());
    }
    /** Without the weighbridge dispatching, a truck the bay loaded is billed as the gate lets it out. */
    private boolean billedAtExit(LoadingApi.Slip slip) {
        return "LOADED".equals(slip.status()) && !settings.flag(SettingKey.SALES_WEIGHBRIDGE_DISPATCH);
    }
    private static ExitCheck blocked(String code,String reason) { return new ExitCheck(false,code,reason,false,null,List.of()); }
    private PassView withExit(PassView p) {
        ExitCheck e=eligibility(p);
        return new PassView(p.id(),p.passNo(),p.purpose(),p.vehicleReg(),p.slipId(),p.slipNo(),p.orderNo(),p.party(),p.driverName(),p.note(),p.status(),
            p.enteredAt(),p.enteredName(),p.exitedAt(),p.exitedName(),p.exitRef(),p.ticketNo(),p.ticketStatus(),p.slipStatus(),p.minutesOnSite(),e.mayExit(),e.reason(),e.code(),e.documentRequired(),
            p.ticketId(),p.tareKg(),p.grossKg(),p.netKg(),p.tareAt(),p.grossAt(),p.tareBridge(),p.grossBridge(),p.tareNote(),p.loadingPoint(),p.expectedKg(),
            p.offloadedAt(),p.offloadBay(),p.refusedAt(),p.brokeDownAt(),p.breakdownReason(),p.brokeDownName());
    }
    /**
     * {@code slipNo}: the loading slip on record for a truck whose invoice is only issued as it leaves. {@code waybillTicket}: the
     * dispatch ticket whose waybill the gate downloads or prints for the driver to take on the road.
     */
    public record ExitCheck(boolean mayExit,String code,String reason,boolean documentRequired,String invoiceNo,List<String> waybills,String slipNo,
                            UUID waybillTicket) {
        ExitCheck(boolean mayExit,String code,String reason,boolean documentRequired,String invoiceNo,List<String> waybills) {
            this(mayExit,code,reason,documentRequired,invoiceNo,waybills,null,null);
        }
    }

    private void onSiteCheck(String reg) {
        jdbc.sql("SELECT pass_no FROM weighbridge.gate_passes WHERE vehicle_key = :k AND status = 'ON_SITE'").param("k", OperationsAccess.regKey(reg))
                .query(String.class).optional().ifPresent(no -> {
                    throw new BusinessRuleException("ALREADY_ON_SITE", reg + " is already on site (gate pass " + no + "). Record it out first.");
                });
    }

    private UUID insert(String purpose, String reg, LoadingApi.Slip slip, String party, String driver, String note) {
        CurrentUser u = access.user();
        UUID id = Ids.newId();
        OffsetDateTime now = clock.now();
        jdbc.sql("""
                INSERT INTO weighbridge.gate_passes (id, pass_no, purpose, vehicle_reg, slip_id, slip_no, order_no, party, driver_name, note,
                    entered_at, entered_by, entered_name)
                VALUES (:id, :no, :purpose, :reg, :slip, :slipNo, :orderNo, :party, :driver, :note, :at, :by, :name)
                """).param("id", id).param("no", numbers.next("GP", now.atZoneSameInstant(clock.zone()).getYear())).param("purpose", purpose)
                .param("reg", reg).param("slip", slip == null ? null : slip.id()).param("slipNo", slip == null ? null : slip.slipNo())
                .param("orderNo", slip == null ? null : slip.orderNo()).param("party", party).param("driver", driver).param("note", note)
                .param("at", now).param("by", u.id()).param("name", u.label()).update();
        return id;
    }

    /* ================================================================ shapes */

    /** {@code countedQuantity}: what the gate counted on a booked delivery of other goods (not weighed). */
    public record OtherEntry(String purpose, String vehicleReg, String party, String driverName, String note, UUID deliveryAppointmentId,
                             java.math.BigDecimal countedQuantity) {
        public OtherEntry(String purpose, String vehicleReg, String party, String driverName, String note, UUID deliveryAppointmentId) {
            this(purpose,vehicleReg,party,driverName,note,deliveryAppointmentId,null);
        }
        public OtherEntry(String purpose, String vehicleReg, String party, String driverName, String note) {
            this(purpose,vehicleReg,party,driverName,note,null,null);
        }
    }

    public record PassView(UUID id, String passNo, String purpose, String vehicleReg, UUID slipId, String slipNo, String orderNo, String party,
                           String driverName, String note, String status, OffsetDateTime enteredAt, String enteredName,
                           OffsetDateTime exitedAt, String exitedName, String exitRef, String ticketNo, String ticketStatus,
                           String slipStatus, int minutesOnSite, boolean mayExit, String exitReason, String exitCode, boolean documentRequired,
                           UUID ticketId, BigDecimal tareKg, BigDecimal grossKg, BigDecimal netKg, OffsetDateTime tareAt, OffsetDateTime grossAt,
                           String tareBridge, String grossBridge, String tareNote, Integer loadingPoint, BigDecimal expectedKg,
                           OffsetDateTime offloadedAt, String offloadBay, OffsetDateTime refusedAt,
                           OffsetDateTime brokeDownAt, String breakdownReason, String brokeDownName) {
    }
}
