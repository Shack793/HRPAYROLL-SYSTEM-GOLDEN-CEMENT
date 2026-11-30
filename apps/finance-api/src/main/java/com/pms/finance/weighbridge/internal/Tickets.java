package com.pms.finance.weighbridge.internal;

import com.pms.finance.fleet.FleetApi;
import com.pms.finance.inventory.InventoryApi;
import com.pms.finance.operations.OperationsAccess;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.NumberSeries;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.settings.SettingKey;
import com.pms.finance.platform.settings.SettingsService;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Weighbridge tickets for raw materials: weighing, holds, offload, corrections. */
@Service
@Transactional
public class Tickets {

    static final String SCALE = "SCALE";
    static final String MANUAL = "MANUAL";
    private static final BigDecimal MIN_KG = new BigDecimal("500");
    private static final BigDecimal MAX_KG = new BigDecimal("150000");
    private static final Set<String> IN_PROGRESS = Set.of("OPEN", "HELD", "AWAITING_OFFLOAD");
    private static final Pattern REG = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9 -]{1,18}[A-Za-z0-9]$");

    private static final String SELECT = """
            SELECT t.id, t.ticket_no, t.kind, t.status, t.vehicle_reg, t.vehicle_id, t.appointment_id, a.appt_no, t.item_id,
                   i.code AS item_code, i.name AS item_name, t.supplier_id, t.supplier_name, t.waybill_no, t.waybill_kg, t.driver_name,
                   t.driver_phone, t.first_kg, t.first_at, t.first_source, t.first_by, t.first_name, t.second_kg, t.second_at,
                   t.second_source, t.second_by, t.second_name, t.tare_source, t.gross_kg, t.tare_kg, t.net_kg, t.received_kg,
                   t.net_kg - t.waybill_kg AS waybill_diff_kg,
                   round((t.net_kg - t.waybill_kg) * 100 / t.waybill_kg, 2) AS waybill_diff_pct,
                   coalesce(abs(t.net_kg - t.waybill_kg) * 100 / t.waybill_kg > :tol, false) AS waybill_alert,
                   t.hold_reason, t.approved_name, t.approved_at, t.offload_by, t.offload_name, t.offload_at, t.offload_note,
                   t.flag, t.flag_closed_name, t.flag_closed_at, t.flag_note, t.cancelled_name, t.cancelled_at, t.cancel_reason,
                   t.version, t.created_at, t.updated_at
            FROM weighbridge.tickets t
            JOIN inventory.items i ON i.id = t.item_id
            LEFT JOIN fleet.appointments a ON a.id = t.appointment_id
            """;

    private final JdbcClient jdbc;
    private final FleetApi fleet;
    private final InventoryApi inventory;
    private final NumberSeries numbers;
    private final AuditService audit;
    private final FinanceClock clock;
    private final SettingsService settings;
    private final OperationsAccess access;

    public Tickets(JdbcClient jdbc, FleetApi fleet, InventoryApi inventory, NumberSeries numbers, AuditService audit, FinanceClock clock,
                   SettingsService settings, OperationsAccess access) {
        this.jdbc = jdbc;
        this.fleet = fleet;
        this.inventory = inventory;
        this.numbers = numbers;
        this.audit = audit;
        this.clock = clock;
        this.settings = settings;
        this.access = access;
    }

    /* ================================================================ reading */

    @Transactional(readOnly = true)
    public List<TicketView> list(String status, String kind, LocalDate from, LocalDate to, String q) {
        LocalDate f = from != null ? from : clock.today().minusDays(30);
        LocalDate t = to != null ? to : clock.today();
        if (t.isBefore(f) || f.plusDays(370).isBefore(t)) {
            throw new BusinessRuleException("BAD_RANGE", "Choose a date range of up to a year.");
        }
        String st = upper(status);
        boolean inProgress = "IN_PROGRESS".equals(st);
        return jdbc.sql(SELECT + """
                 WHERE (t.first_at >= :from AND t.first_at < :to OR (:inProgress AND t.status IN ('OPEN','HELD','AWAITING_OFFLOAD')))
                   AND (CAST(:status AS text) IS NULL OR :inProgress OR t.status = :status)
                   AND (NOT :inProgress OR t.status IN ('OPEN','HELD','AWAITING_OFFLOAD'))
                   AND (CAST(:kind AS text) IS NULL OR t.kind = :kind)
                   AND (CAST(:q AS text) IS NULL OR t.ticket_no ILIKE :q OR t.vehicle_reg ILIKE :q OR t.supplier_name ILIKE :q
                        OR t.waybill_no ILIKE :q)
                 ORDER BY t.first_at DESC LIMIT 500""")
                .param("tol", tolerance()).param("from", f.atStartOfDay(clock.zone()).toOffsetDateTime())
                .param("to", t.plusDays(1).atStartOfDay(clock.zone()).toOffsetDateTime()).param("inProgress", inProgress)
                .param("status", inProgress ? null : st).param("kind", upper(kind))
                .param("q", q == null || q.isBlank() ? null : "%" + q.strip().replace("%", "") + "%").query(TicketView.class).list();
    }

    @Transactional(readOnly = true)
    public TicketView get(UUID id) {
        return jdbc.sql(SELECT + " WHERE t.id = :id").param("tol", tolerance()).param("id", id).query(TicketView.class).optional()
                .orElseThrow(() -> NotFoundException.of("Weighbridge ticket", id));
    }

    @Transactional(readOnly = true)
    public Map<String, Object> detail(UUID id) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ticket", get(id));
        out.put("corrections", jdbc.sql("""
                SELECT id, from_kg, to_kg, reason, status, requested_by, requested_name, requested_at, decided_name, decided_at, decision_note
                FROM weighbridge.corrections WHERE ticket_id = :t ORDER BY requested_at
                """).param("t", id).query(CorrectionView.class).list());
        return out;
    }

    /** The raw-material suppliers a delivery can be weighed in from. */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> suppliers() {
        return jdbc.sql("""
                SELECT id, code, name, category FROM payables.suppliers WHERE status = 'ACTIVE' AND category = 'RAW_MATERIAL' ORDER BY name
                """).query().listOfRows();
    }

    /** What the weighbridge screen needs on typing a registration: a company truck? a ticket in progress? a pickup due? */
    @Transactional(readOnly = true)
    public Map<String, Object> lookup(String reg) {
        String key = OperationsAccess.regKey(reg);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("reg", reg == null ? null : reg.strip());
        if (key == null || key.length() < 3) {
            return out;
        }
        jdbc.sql(SELECT + " WHERE t.vehicle_key = :k AND t.status IN ('OPEN','HELD','AWAITING_OFFLOAD')").param("tol", tolerance())
                .param("k", key).query(TicketView.class).optional().ifPresent(t -> out.put("inProgress", t));
        fleet.vehicleByReg(reg).ifPresent(v -> {
            out.put("companyTruck", v);
            fleet.duePickup(v.id(), clock.now()).ifPresent(a -> out.put("duePickup", a));
        });
        return out;
    }

    /* ================================================================ weighing */

    /** The first weighing: opens a ticket. A supplier truck arrives loaded; a company truck leaves empty on a booked pickup. */
    public TicketView open(FirstWeighing in, String source) {
        String reg = OperationsAccess.requiredText(in.vehicleReg(), 20, "Enter the truck's registration.");
        if (!REG.matcher(reg).matches()) {
            throw new BusinessRuleException("BAD_REG", "Enter the registration as on the plate, for example GR 4410-24.");
        }
        BigDecimal kg = weight(in.weightKg());
        OffsetDateTime at = when(in.at(), source);
        inProgressCheck(reg);
        if (in.clientRef() != null) {
            UUID existing = jdbc.sql("SELECT id FROM weighbridge.tickets WHERE client_ref = :r").param("r", in.clientRef()).query(UUID.class)
                    .optional().orElse(null);
            if (existing != null) {
                return get(existing); // the gateway sent this weighing again
            }
        }
        CurrentUser u = access.user();
        UUID id = Ids.newId();
        String ticketNo = numbers.next("WB", at.atZoneSameInstant(clock.zone()).getYear());
        FleetApi.Vehicle truck = fleet.vehicleByReg(reg).orElse(null);
        String kind = upper(in.kind());
        if (truck != null) {
            if ("SUPPLIER_DELIVERY".equals(kind)) {
                throw new BusinessRuleException("COMPANY_TRUCK", reg + " is a company truck: weigh it as a company trip.");
            }
            FleetApi.Appointment appt = pickup(truck, in.appointmentId(), at);
            InventoryApi.Item item = inventory.item(appt.itemCode())
                    .orElseThrow(() -> new BusinessRuleException("UNKNOWN_MATERIAL", "The material on " + appt.apptNo() + " is not set up."));
            if (in.loadedArrival()) {
                return storedTareArrival(id, ticketNo, truck, appt, item, kg, at, source, u, in);
            }
            insert(id, ticketNo, "FLEET_PICKUP", "OPEN", reg, truck.id(), appt.id(), item.id(), appt.supplierId(), appt.supplierName(), null, null,
                    appt.driverName(), appt.driverPhone(), kg, at, source, u, in.clientRef());
            jdbc.sql("UPDATE weighbridge.tickets SET tare_source = 'WEIGHED' WHERE id = :id").param("id", id).update();
            fleet.tripDeparted(appt.id(), ticketNo, at);
            if (SCALE.equals(source)) {
                fleet.recordTare(truck.id(), kg, at);
            }
            departureCheck(truck, id, ticketNo, kg);
        } else {
            if ("FLEET_PICKUP".equals(kind)) {
                throw new BusinessRuleException("NOT_COMPANY_TRUCK", reg + " is not in the company fleet register.");
            }
            if (in.loadedArrival()) {
                throw new BusinessRuleException("NOT_COMPANY_TRUCK", "Only a company truck can use a stored empty weight.");
            }
            if (in.supplierId() == null) {
                throw new BusinessRuleException("SUPPLIER_REQUIRED", "Choose the supplier delivering.");
            }
            String supplier = jdbc.sql("SELECT name FROM payables.suppliers WHERE id = :id AND status = 'ACTIVE'").param("id", in.supplierId())
                    .query(String.class).optional().orElseThrow(() -> new BusinessRuleException("UNKNOWN_SUPPLIER", "That supplier is not active."));
            InventoryApi.Item item = rawMaterial(in.itemCode());
            BigDecimal waybill = in.waybillKg();
            if (waybill != null && (waybill.signum() <= 0 || waybill.compareTo(MAX_KG) > 0 || waybill.scale() > 1)) {
                throw new BusinessRuleException("BAD_WAYBILL", "Enter the waybill weight in kg.");
            }
            insert(id, ticketNo, "SUPPLIER_DELIVERY", "OPEN", reg, null, null, item.id(), in.supplierId(), supplier,
                    OperationsAccess.text(in.waybillNo(), 60, "The waybill number"), waybill, OperationsAccess.text(in.driverName(), 120, "The driver"),
                    OperationsAccess.text(in.driverPhone(), 20, "The phone"), kg, at, source, u, in.clientRef());
        }
        TicketView created = get(id);
        audit.record("weighbridge.first_weighing", "weighbridge_ticket", id, null, created);
        return created;
    }

    /** The second weighing: a supplier truck leaving empty, a company truck back loaded. */
    public TicketView second(UUID id, SecondWeighing in, String source) {
        TicketView t = lock(id);
        if (in.clientRef() != null && in.clientRef().equals(jdbc.sql("SELECT second_client_ref FROM weighbridge.tickets WHERE id = :id")
                .param("id", id).query(String.class).optional().orElse(null))) {
            return t; // the gateway sent this weighing again
        }
        if (!"OPEN".equals(t.status())) {
            throw new BusinessRuleException("NOT_OPEN", "Ticket " + t.ticketNo() + " is " + label(t.status()) + ": it takes no more weighings.");
        }
        BigDecimal kg = weight(in.weightKg());
        OffsetDateTime at = when(in.at(), source);
        if (!at.isAfter(t.firstAt())) {
            throw new BusinessRuleException("BAD_TIME", "The second weighing must come after the first.");
        }
        boolean supplier = "SUPPLIER_DELIVERY".equals(t.kind());
        BigDecimal gross = supplier ? t.firstKg() : kg;
        BigDecimal tare = supplier ? kg : t.firstKg();
        BigDecimal net = gross.subtract(tare);
        if (net.signum() <= 0) {
            throw new BusinessRuleException("NO_LOAD", supplier
                    ? "The truck is not lighter than when it arrived: it must leave empty. Weigh it again after offloading."
                    : "The truck came back no heavier than it left. If it brought nothing, ask the supervisor to cancel the trip.");
        }
        CurrentUser u = access.user();
        List<String> holds = new ArrayList<>();
        if (MANUAL.equals(t.firstSource()) || MANUAL.equals(source)) {
            holds.add("A weight was typed in, not taken from the scale.");
        }
        String status = !holds.isEmpty() ? "HELD" : t.offloadBy() != null ? "COMPLETED" : "AWAITING_OFFLOAD";
        jdbc.sql("""
                UPDATE weighbridge.tickets SET second_kg = :kg, second_at = :at, second_source = :src, second_by = :by, second_name = :byName,
                    second_client_ref = :ref, gross_kg = :gross, tare_kg = :tare, net_kg = :net, tare_source = coalesce(tare_source, 'WEIGHED'),
                    status = :status, hold_reason = :hold, received_kg = CASE WHEN :status = 'COMPLETED' THEN :net END, version = version + 1
                WHERE id = :id
                """).param("kg", kg).param("at", at).param("src", source).param("by", u.id()).param("byName", u.label())
                .param("ref", in.clientRef()).param("gross", gross).param("tare", tare).param("net", net).param("status", status)
                .param("hold", holds.isEmpty() ? null : String.join(" ", holds)).param("id", id).update();
        if (!supplier) {
            fleet.tripReturned(t.appointmentId(), at);
        }
        if ("COMPLETED".equals(status)) {
            receive(get(id));
        }
        TicketView after = get(id);
        audit.record("weighbridge.second_weighing", "weighbridge_ticket", id, t, after);
        return after;
    }

    /** For the site gateway: the scale reports a weight, and the truck's open ticket decides whether it is the first or second. */
    public TicketView weigh(GatewayWeighing in) {
        if (in.clientRef() == null || in.clientRef().isBlank() || in.clientRef().length() > 100) {
            throw new BusinessRuleException("CLIENT_REF_REQUIRED", "Send the gateway's own id for this weighing (clientRef).");
        }
        UUID seen = jdbc.sql("SELECT id FROM weighbridge.tickets WHERE client_ref = :r OR second_client_ref = :r").param("r", in.clientRef())
                .query(UUID.class).optional().orElse(null);
        if (seen != null) {
            return get(seen);
        }
        String key = OperationsAccess.regKey(in.vehicleReg());
        UUID open = key == null ? null : jdbc.sql("SELECT id FROM weighbridge.tickets WHERE vehicle_key = :k AND status = 'OPEN'")
                .param("k", key).query(UUID.class).optional().orElse(null);
        if (open != null) {
            return second(open, new SecondWeighing(in.weightKg(), in.at(), in.clientRef()), SCALE);
        }
        UUID supplierId = in.supplierCode() == null ? null : jdbc.sql("SELECT id FROM payables.suppliers WHERE code = :c")
                .param("c", in.supplierCode().strip()).query(UUID.class).optional()
                .orElseThrow(() -> new BusinessRuleException("UNKNOWN_SUPPLIER", "No supplier " + in.supplierCode() + "."));
        UUID appointmentId = in.appointmentNo() == null ? null : jdbc.sql("SELECT id FROM fleet.appointments WHERE appt_no = :n")
                .param("n", in.appointmentNo().strip()).query(UUID.class).optional()
                .orElseThrow(() -> new BusinessRuleException("UNKNOWN_APPOINTMENT", "No appointment " + in.appointmentNo() + "."));
        return open(new FirstWeighing(in.kind(), in.vehicleReg(), appointmentId, supplierId, in.itemCode(), in.waybillNo(), in.waybillKg(),
                in.driverName(), in.driverPhone(), in.weightKg(), in.at(), in.clientRef(), in.loadedArrival()), SCALE);
    }

    /* ================================================================ warehouse */

    /** The raw-material officer confirms the material is in the warehouse. Stock is received once the weights are settled. */
    public TicketView confirmOffload(UUID id, String note) {
        TicketView t = lock(id);
        CurrentUser u = access.user();
        if (!IN_PROGRESS.contains(t.status())) {
            throw new BusinessRuleException("NOT_IN_PROGRESS", "Ticket " + t.ticketNo() + " is " + label(t.status()) + ".");
        }
        if (t.offloadBy() != null) {
            throw new BusinessRuleException("ALREADY_CONFIRMED", "The offload on " + t.ticketNo() + " was already confirmed by " + t.offloadName() + ".");
        }
        if ("FLEET_PICKUP".equals(t.kind()) && t.netKg() == null) {
            throw new BusinessRuleException("NOT_BACK", t.vehicleReg() + " isn't back yet: it is weighed loaded on return first.");
        }
        if (u.id().equals(t.firstBy()) || u.id().equals(t.secondBy())) {
            throw new BusinessRuleException("SAME_PERSON", "You weighed this truck: someone else confirms what was received.");
        }
        String status = "AWAITING_OFFLOAD".equals(t.status()) ? "COMPLETED" : t.status();
        jdbc.sql("""
                UPDATE weighbridge.tickets SET offload_by = :by, offload_name = :name, offload_at = now(), offload_note = :note, status = :status,
                    received_kg = CASE WHEN :status = 'COMPLETED' THEN net_kg END, version = version + 1
                WHERE id = :id
                """).param("by", u.id()).param("name", u.label()).param("note", OperationsAccess.text(note, 500, "The note"))
                .param("status", status).param("id", id).update();
        if ("COMPLETED".equals(status)) {
            receive(get(id));
        }
        TicketView after = get(id);
        audit.record("weighbridge.offload_confirmed", "weighbridge_ticket", id, Map.of("status", t.status()), Map.of("status", after.status()));
        return after;
    }

    /** Close a "left heavier" flag once checked: nothing was on board, or a correction was asked for. */
    public TicketView closeFlag(UUID id, String note) {
        TicketView t = lock(id);
        if (t.flag() == null || t.flagClosedAt() != null) {
            throw new BusinessRuleException("NO_FLAG", "Ticket " + t.ticketNo() + " has no open flag.");
        }
        String why = OperationsAccess.requiredText(note, 500, "Say what was checked.");
        CurrentUser u = access.user();
        jdbc.sql("""
                UPDATE weighbridge.tickets SET flag_closed_by = :by, flag_closed_name = :name, flag_closed_at = now(), flag_note = :note,
                    version = version + 1 WHERE id = :id
                """).param("by", u.id()).param("name", u.label()).param("note", why).param("id", id).update();
        audit.record("weighbridge.flag_closed", "weighbridge_ticket", id, Map.of("flag", t.flag()), Map.of("note", why));
        return get(id);
    }

    public CorrectionView requestCorrection(UUID id, BigDecimal toKg, String reason) {
        TicketView t = lock(id);
        if (!"COMPLETED".equals(t.status())) {
            throw new BusinessRuleException("NOT_COMPLETED", "Only a completed ticket's received weight can be corrected; " + t.ticketNo() + " is "
                    + label(t.status()) + ".");
        }
        if (toKg == null || toKg.signum() < 0 || toKg.compareTo(MAX_KG) > 0 || toKg.scale() > 1) {
            throw new BusinessRuleException("BAD_WEIGHT", "Enter the corrected received weight in kg.");
        }
        if (toKg.compareTo(t.receivedKg()) == 0) {
            throw new BusinessRuleException("NO_CHANGE", "That is already the received weight.");
        }
        String why = OperationsAccess.requiredText(reason, 500, "Say why the received weight is wrong.");
        if (jdbc.sql("SELECT count(*) FROM weighbridge.corrections WHERE ticket_id = :t AND status = 'PENDING'").param("t", id)
                .query(Long.class).single() > 0) {
            throw new BusinessRuleException("CORRECTION_PENDING", "A correction to " + t.ticketNo() + " is already waiting for the supervisor.");
        }
        CurrentUser u = access.user();
        UUID cid = Ids.newId();
        jdbc.sql("""
                INSERT INTO weighbridge.corrections (id, ticket_id, from_kg, to_kg, reason, requested_by, requested_name)
                VALUES (:id, :t, :from, :to, :reason, :by, :name)
                """).param("id", cid).param("t", id).param("from", t.receivedKg()).param("to", toKg).param("reason", why)
                .param("by", u.id()).param("name", u.label()).update();
        audit.record("weighbridge.correction_requested", "weighbridge_ticket", id, Map.of("receivedKg", t.receivedKg()),
                Map.of("toKg", toKg, "reason", why));
        return correction(cid);
    }

    /* ================================================================ the supervisor */

    /** Accept a held ticket (typed weight or stored empty weight). Never by whoever weighed it. */
    public TicketView approve(UUID id, String note) {
        TicketView t = lock(id);
        if (!"HELD".equals(t.status())) {
            throw new BusinessRuleException("NOT_HELD", "Ticket " + t.ticketNo() + " isn't waiting for approval.");
        }
        CurrentUser u = access.approver(t.firstBy());
        if (u.id().equals(t.secondBy())) {
            throw new BusinessRuleException("OWN_REQUEST", "Someone else has to approve weights you recorded.");
        }
        String status = t.offloadBy() != null ? "COMPLETED" : "AWAITING_OFFLOAD";
        jdbc.sql("""
                UPDATE weighbridge.tickets SET status = :status, approved_by = :by, approved_name = :name, approved_at = now(),
                    received_kg = CASE WHEN :status = 'COMPLETED' THEN net_kg END, version = version + 1
                WHERE id = :id
                """).param("status", status).param("by", u.id()).param("name", u.label()).param("id", id).update();
        if ("COMPLETED".equals(status)) {
            receive(get(id));
        }
        TicketView after = get(id);
        audit.record("weighbridge.ticket_approved", "weighbridge_ticket", id, Map.of("status", "HELD", "hold", t.holdReason()),
                Map.of("status", status, "note", String.valueOf(OperationsAccess.text(note, 500, "The note"))));
        return after;
    }

    /** Cancel a ticket that was opened by mistake. Kept with the reason; nothing was received on it. */
    public TicketView cancel(UUID id, String reason) {
        TicketView t = lock(id);
        if (!IN_PROGRESS.contains(t.status())) {
            throw new BusinessRuleException("NOT_IN_PROGRESS", "Ticket " + t.ticketNo() + " is " + label(t.status()) + " and can't be cancelled."
                    + ("COMPLETED".equals(t.status()) ? " Ask for a correction instead." : ""));
        }
        CurrentUser u = access.approver(null);
        String why = OperationsAccess.requiredText(reason, 300, "Say why the ticket is cancelled.");
        jdbc.sql("""
                UPDATE weighbridge.tickets SET status = 'CANCELLED', cancelled_by = :by, cancelled_name = :name, cancelled_at = now(),
                    cancel_reason = :r, version = version + 1 WHERE id = :id
                """).param("by", u.id()).param("name", u.label()).param("r", why).param("id", id).update();
        if (t.appointmentId() != null) {
            fleet.tripAbandoned(t.appointmentId(), "Ticket " + t.ticketNo() + " cancelled: " + why);
        }
        audit.record("weighbridge.ticket_cancelled", "weighbridge_ticket", id, Map.of("status", t.status()), Map.of("status", "CANCELLED", "reason", why));
        return get(id);
    }

    public CorrectionView decideCorrection(UUID correctionId, boolean approve, String note) {
        jdbc.sql("SELECT id FROM weighbridge.corrections WHERE id = :id FOR UPDATE").param("id", correctionId).query(UUID.class).optional()
                .orElseThrow(() -> NotFoundException.of("Correction", correctionId));
        CorrectionView c = correction(correctionId);
        if (!"PENDING".equals(c.status())) {
            throw new BusinessRuleException("DECIDED", "This correction was already " + c.status().toLowerCase(Locale.ROOT) + ".");
        }
        CurrentUser u = access.approver(c.requestedBy());
        String why = OperationsAccess.text(note, 500, "The note");
        if (!approve && why == null) {
            throw new BusinessRuleException("NOTE_REQUIRED", "Say why the correction is declined.");
        }
        UUID ticketId = jdbc.sql("SELECT ticket_id FROM weighbridge.corrections WHERE id = :id").param("id", correctionId).query(UUID.class).single();
        TicketView t = lock(ticketId);
        if (approve) {
            if (t.receivedKg().compareTo(c.fromKg()) != 0) {
                throw new BusinessRuleException("STALE", "The received weight changed since this correction was asked for. Ask again.");
            }
            BigDecimal diff = c.toKg().subtract(c.fromKg());
            inventory.correctReceipt(correctionId, t.ticketNo(), t.itemId(), tonnes(diff), c.reason());
            jdbc.sql("UPDATE weighbridge.tickets SET received_kg = :kg, version = version + 1 WHERE id = :id").param("kg", c.toKg()).param("id", ticketId)
                    .update();
        }
        jdbc.sql("""
                UPDATE weighbridge.corrections SET status = :st, decided_by = :by, decided_name = :name, decided_at = now(), decision_note = :note
                WHERE id = :id
                """).param("st", approve ? "APPROVED" : "REJECTED").param("by", u.id()).param("name", u.label()).param("note", why)
                .param("id", correctionId).update();
        audit.record(approve ? "weighbridge.correction_approved" : "weighbridge.correction_rejected", "weighbridge_ticket", ticketId,
                Map.of("receivedKg", c.fromKg()), Map.of("receivedKg", approve ? c.toKg() : c.fromKg()));
        return correction(correctionId);
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> pendingCorrections() {
        return jdbc.sql("""
                SELECT c.id, c.ticket_id, t.ticket_no, t.vehicle_reg, i.name AS item_name, c.from_kg, c.to_kg, c.reason, c.requested_by,
                       c.requested_name, c.requested_at
                FROM weighbridge.corrections c JOIN weighbridge.tickets t ON t.id = c.ticket_id JOIN inventory.items i ON i.id = t.item_id
                WHERE c.status = 'PENDING' ORDER BY c.requested_at
                """).query().listOfRows();
    }

    /* ================================================================ summary */

    @Transactional(readOnly = true)
    public Map<String, Object> summary() {
        Map<String, Object> out = new LinkedHashMap<>();
        for (String status : List.of("open", "held", "awaiting_offload")) {
            out.put(status, 0L); // every status is in the answer, even with no tickets
        }
        jdbc.sql("SELECT status, count(*) AS n FROM weighbridge.tickets WHERE status IN ('OPEN','HELD','AWAITING_OFFLOAD') GROUP BY status")
                .query().listOfRows().forEach(r -> out.put(((String) r.get("status")).toLowerCase(Locale.ROOT), r.get("n")));
        out.put("openFlags", jdbc.sql("SELECT count(*) FROM weighbridge.tickets WHERE flag IS NOT NULL AND flag_closed_at IS NULL")
                .query(Long.class).single());
        out.put("pendingCorrections", jdbc.sql("SELECT count(*) FROM weighbridge.corrections WHERE status = 'PENDING'").query(Long.class).single());
        OffsetDateTime since = clock.today().atStartOfDay(clock.zone()).toOffsetDateTime();
        out.put("receivedToday", jdbc.sql("""
                SELECT i.code, i.name, count(*) AS trucks, sum(t.received_kg) AS kg FROM weighbridge.tickets t JOIN inventory.items i ON i.id = t.item_id
                WHERE t.status = 'COMPLETED' AND coalesce(t.second_at, t.first_at) >= :since GROUP BY i.code, i.name ORDER BY i.name
                """).param("since", since).query().listOfRows());
        out.put("waybillTolerancePct", tolerance());
        out.put("tareToleranceKg", settings.decimal(SettingKey.OPS_TARE_TOLERANCE_KG));
        return out;
    }

    /** Tickets in progress longer than the plant allows, not yet alerted. */
    List<TicketView> overdue() {
        OffsetDateTime now = clock.now();
        int supplierHours = Math.max(1, settings.integer(SettingKey.OPS_SUPPLIER_TICKET_HOURS));
        int tripHours = Math.max(1, settings.integer(SettingKey.OPS_TRIP_TICKET_HOURS));
        return jdbc.sql(SELECT + """
                 WHERE t.status IN ('OPEN','HELD','AWAITING_OFFLOAD') AND t.alerted_at IS NULL
                   AND t.first_at < CASE t.kind WHEN 'SUPPLIER_DELIVERY' THEN :s ELSE :f END""")
                .param("tol", tolerance()).param("s", now.minusHours(supplierHours)).param("f", now.minusHours(tripHours))
                .query(TicketView.class).list();
    }

    void alerted(UUID id) {
        jdbc.sql("UPDATE weighbridge.tickets SET alerted_at = now() WHERE id = :id").param("id", id).update();
    }

    /* ================================================================ rules */

    private FleetApi.Appointment pickup(FleetApi.Vehicle truck, UUID appointmentId, OffsetDateTime at) {
        FleetApi.Appointment appt = appointmentId != null
                ? fleet.appointment(appointmentId).orElseThrow(() -> new BusinessRuleException("UNKNOWN_APPOINTMENT", "That appointment does not exist."))
                : fleet.duePickup(truck.id(), at).orElseThrow(() -> new BusinessRuleException("NO_PICKUP_BOOKED",
                        "No raw-material pickup is booked for " + truck.regNo() + " now. The appointment officer books it first."));
        if (!truck.id().equals(appt.vehicleId()) || !"RAW_MATERIAL_PICKUP".equals(appt.purpose()) || !"SCHEDULED".equals(appt.status())) {
            throw new BusinessRuleException("WRONG_APPOINTMENT", appt.apptNo() + " is not a scheduled raw-material pickup for " + truck.regNo() + ".");
        }
        return appt;
    }

    /** A company truck back loaded with no departure weight: its stored empty weight stands in, and the supervisor approves it. */
    private TicketView storedTareArrival(UUID id, String ticketNo, FleetApi.Vehicle truck, FleetApi.Appointment appt, InventoryApi.Item item,
                                         BigDecimal grossKg, OffsetDateTime at, String source, CurrentUser u, FirstWeighing in) {
        if (truck.storedTareKg() == null) {
            throw new BusinessRuleException("NO_STORED_TARE", truck.regNo() + " has no stored empty weight. Offload it, weigh it empty, then the supervisor decides.");
        }
        BigDecimal net = grossKg.subtract(truck.storedTareKg());
        if (net.signum() <= 0) {
            throw new BusinessRuleException("NO_LOAD", "The truck is not heavier than its stored empty weight.");
        }
        insert(id, ticketNo, "FLEET_PICKUP", "HELD", truck.regNo(), truck.id(), appt.id(), item.id(), appt.supplierId(), appt.supplierName(),
                null, null, appt.driverName(), appt.driverPhone(), grossKg, at, source, u, in.clientRef());
        String reason = "Came back loaded with no departure weight: the stored empty weight of " + kg(truck.storedTareKg()) + " kg"
                + (truck.storedTareAt() != null ? " (from " + truck.storedTareAt().toLocalDate() + ")" : "") + " was used."
                + (MANUAL.equals(source) ? " The loaded weight was typed in." : "");
        jdbc.sql("""
                UPDATE weighbridge.tickets SET tare_source = 'STORED', gross_kg = first_kg, tare_kg = :tare, net_kg = :net, hold_reason = :r
                WHERE id = :id
                """).param("tare", truck.storedTareKg()).param("net", net).param("r", reason).param("id", id).update();
        fleet.tripDeparted(appt.id(), ticketNo, at);
        fleet.tripReturned(appt.id(), at);
        TicketView created = get(id);
        audit.record("weighbridge.stored_tare_used", "weighbridge_ticket", id, null, created);
        return created;
    }

    /** A company truck leaving heavier than on its last trip may still carry material from it: flag that trip. */
    private void departureCheck(FleetApi.Vehicle truck, UUID ticketId, String ticketNo, BigDecimal tareKg) {
        jdbc.sql("""
                SELECT id, ticket_no, tare_kg FROM weighbridge.tickets
                WHERE vehicle_id = :v AND kind = 'FLEET_PICKUP' AND id <> :id AND tare_source = 'WEIGHED' AND status <> 'CANCELLED'
                ORDER BY first_at DESC LIMIT 1
                """).param("v", truck.id()).param("id", ticketId).query().listOfRows().stream().findFirst().ifPresent(prev -> {
            BigDecimal heavier = tareKg.subtract((BigDecimal) prev.get("tare_kg"));
            if (heavier.compareTo(settings.decimal(SettingKey.OPS_TARE_TOLERANCE_KG)) > 0) {
                String flag = truck.regNo() + " left on " + ticketNo + " " + kg(heavier) + " kg heavier than on this trip's departure. "
                        + "Check whether material stayed on board; nothing was changed in stock.";
                jdbc.sql("UPDATE weighbridge.tickets SET flag = :f, flag_closed_at = NULL, flag_closed_by = NULL, flag_closed_name = NULL, flag_note = NULL WHERE id = :id")
                        .param("f", flag).param("id", prev.get("id")).update();
                audit.record("weighbridge.departure_flagged", "weighbridge_ticket", prev.get("id"), null, Map.of("flag", flag));
            }
        });
    }

    private void receive(TicketView t) {
        String note = "SUPPLIER_DELIVERY".equals(t.kind())
                ? t.supplierName() + (t.waybillNo() != null ? ", waybill " + t.waybillNo() : "")
                : "Company trip " + t.apptNo() + " from " + t.supplierName();
        inventory.receive(t.id(), t.ticketNo(), t.itemId(), tonnes(t.receivedKg()), t.secondAt() != null ? t.secondAt() : t.firstAt(), note);
        if (t.appointmentId() != null) {
            fleet.tripCompleted(t.appointmentId(), clock.now());
        }
    }

    private void insert(UUID id, String ticketNo, String kind, String status, String reg, UUID vehicleId, UUID appointmentId, UUID itemId,
                        UUID supplierId, String supplierName, String waybillNo, BigDecimal waybillKg, String driverName, String driverPhone,
                        BigDecimal firstKg, OffsetDateTime at, String source, CurrentUser u, String clientRef) {
        jdbc.sql("""
                INSERT INTO weighbridge.tickets (id, ticket_no, kind, status, vehicle_reg, vehicle_id, appointment_id, item_id, supplier_id,
                    supplier_name, waybill_no, waybill_kg, driver_name, driver_phone, first_kg, first_at, first_source, first_by, first_name,
                    client_ref, hold_reason)
                VALUES (:id, :no, :kind, :status, :reg, :vehicle, :appt, :item, :supplier, :supplierName, :waybill, :waybillKg, :driver,
                    :driverPhone, :kg, :at, :src, :by, :byName, :ref, CASE WHEN :status = 'HELD' THEN 'Waiting for the supervisor' END)
                """).param("id", id).param("no", ticketNo).param("kind", kind).param("status", status).param("reg", reg)
                .param("vehicle", vehicleId).param("appt", appointmentId).param("item", itemId).param("supplier", supplierId)
                .param("supplierName", supplierName).param("waybill", waybillNo).param("waybillKg", waybillKg).param("driver", driverName)
                .param("driverPhone", driverPhone).param("kg", firstKg).param("at", at).param("src", source).param("by", u.id())
                .param("byName", u.label()).param("ref", clientRef).update();
    }

    private void inProgressCheck(String reg) {
        jdbc.sql("SELECT ticket_no, status FROM weighbridge.tickets WHERE vehicle_key = :k AND status IN ('OPEN','HELD','AWAITING_OFFLOAD')")
                .param("k", OperationsAccess.regKey(reg)).query().listOfRows().stream().findFirst().ifPresent(r -> {
                    throw new BusinessRuleException("TICKET_IN_PROGRESS", reg + " already has ticket " + r.get("ticket_no") + " ("
                            + label((String) r.get("status")) + "). Finish it, or ask the supervisor to cancel it.");
                });
    }

    private InventoryApi.Item rawMaterial(String code) {
        return inventory.item(code == null ? null : code.strip().toUpperCase(Locale.ROOT))
                .filter(i -> i.active() && "RAW_MATERIAL".equals(i.kind()))
                .orElseThrow(() -> new BusinessRuleException("UNKNOWN_MATERIAL", "Choose the raw material on the truck."));
    }

    private static BigDecimal weight(BigDecimal kg) {
        if (kg == null || kg.compareTo(MIN_KG) < 0 || kg.compareTo(MAX_KG) > 0 || kg.stripTrailingZeros().scale() > 1) {
            throw new BusinessRuleException("BAD_WEIGHT", "Enter the weight in kg, between 500 and 150,000, to one decimal place.");
        }
        return kg.setScale(1, RoundingMode.UNNECESSARY);
    }

    /** Typed weighings are timed by the server; the gateway's own time is kept when it syncs later (up to a week). */
    private OffsetDateTime when(OffsetDateTime given, String source) {
        OffsetDateTime now = clock.now();
        if (!SCALE.equals(source) || given == null) {
            return now;
        }
        if (given.isAfter(now.plusMinutes(5)) || given.isBefore(now.minus(Duration.ofDays(7)))) {
            throw new BusinessRuleException("BAD_TIME", "The weighing time is out of range; check the gateway's clock.");
        }
        return given;
    }

    private TicketView lock(UUID id) {
        jdbc.sql("SELECT id FROM weighbridge.tickets WHERE id = :id FOR UPDATE").param("id", id).query(UUID.class).optional()
                .orElseThrow(() -> NotFoundException.of("Weighbridge ticket", id));
        return get(id);
    }

    private CorrectionView correction(UUID id) {
        return jdbc.sql("""
                SELECT id, from_kg, to_kg, reason, status, requested_by, requested_name, requested_at, decided_name, decided_at, decision_note
                FROM weighbridge.corrections WHERE id = :id
                """).param("id", id).query(CorrectionView.class).single();
    }

    private BigDecimal tolerance() {
        return settings.decimal(SettingKey.OPS_WAYBILL_TOLERANCE);
    }

    static BigDecimal tonnes(BigDecimal kg) {
        return kg.divide(new BigDecimal("1000"), 3, RoundingMode.HALF_UP);
    }

    private static String kg(BigDecimal v) {
        return String.format(Locale.ROOT, "%,.0f", v);
    }

    static String label(String status) {
        return status == null ? "" : status.toLowerCase(Locale.ROOT).replace('_', ' ');
    }

    private static String upper(String s) {
        return s == null || s.isBlank() || "ALL".equalsIgnoreCase(s.strip()) ? null : s.strip().toUpperCase(Locale.ROOT);
    }

    /* ================================================================ shapes */

    public record FirstWeighing(String kind, String vehicleReg, UUID appointmentId, UUID supplierId, String itemCode, String waybillNo,
                                BigDecimal waybillKg, String driverName, String driverPhone, BigDecimal weightKg, OffsetDateTime at,
                                String clientRef, Boolean loadedArrival) {

        /** Left out, it is a normal weighing, not a company truck back loaded on its stored empty weight. */
        public FirstWeighing {
            loadedArrival = Boolean.TRUE.equals(loadedArrival);
        }
    }

    public record SecondWeighing(BigDecimal weightKg, OffsetDateTime at, String clientRef) {
    }

    public record GatewayWeighing(String vehicleReg, BigDecimal weightKg, OffsetDateTime at, String clientRef, String kind, String appointmentNo,
                                  String supplierCode, String itemCode, String waybillNo, BigDecimal waybillKg, String driverName,
                                  String driverPhone, Boolean loadedArrival) {

        public GatewayWeighing {
            loadedArrival = Boolean.TRUE.equals(loadedArrival);
        }
    }

    public record TicketView(UUID id, String ticketNo, String kind, String status, String vehicleReg, UUID vehicleId, UUID appointmentId,
                             String apptNo, UUID itemId, String itemCode, String itemName, UUID supplierId, String supplierName,
                             String waybillNo, BigDecimal waybillKg, String driverName, String driverPhone, BigDecimal firstKg,
                             OffsetDateTime firstAt, String firstSource, String firstBy, String firstName, BigDecimal secondKg,
                             OffsetDateTime secondAt, String secondSource, String secondBy, String secondName, String tareSource,
                             BigDecimal grossKg, BigDecimal tareKg, BigDecimal netKg, BigDecimal receivedKg, BigDecimal waybillDiffKg,
                             BigDecimal waybillDiffPct, boolean waybillAlert, String holdReason, String approvedName,
                             OffsetDateTime approvedAt, String offloadBy, String offloadName, OffsetDateTime offloadAt, String offloadNote,
                             String flag, String flagClosedName, OffsetDateTime flagClosedAt, String flagNote, String cancelledName,
                             OffsetDateTime cancelledAt, String cancelReason, int version, OffsetDateTime createdAt, OffsetDateTime updatedAt) {
    }

    public record CorrectionView(UUID id, BigDecimal fromKg, BigDecimal toKg, String reason, String status, String requestedBy,
                                 String requestedName, OffsetDateTime requestedAt, String decidedName, OffsetDateTime decidedAt,
                                 String decisionNote) {
    }
}
