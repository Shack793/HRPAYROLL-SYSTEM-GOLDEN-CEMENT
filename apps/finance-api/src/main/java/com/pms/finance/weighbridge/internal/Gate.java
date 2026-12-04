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
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
                   round(extract(epoch FROM (coalesce(p.exited_at, now()) - p.entered_at)) / 60)::int AS minutes_on_site
            FROM weighbridge.gate_passes p
            LEFT JOIN LATERAL (SELECT ticket_no, CASE WHEN (gross_kg IS NULL) <> (tare_kg IS NULL) THEN 'ONE_WEIGHT' ELSE outcome END AS outcome
                               FROM weighbridge.tickets x
                               WHERE x.vehicle_key = p.vehicle_key AND x.voided_at IS NULL AND x.weighed_at >= p.entered_at - interval '10 minutes'
                                 AND (p.exited_at IS NULL OR x.weighed_at <= p.exited_at)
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

    Gate(JdbcClient jdbc, LoadingApi loading, FleetApi fleet, NumberSeries numbers, AuditService audit, FinanceClock clock, OperationsAccess access) {
        this.jdbc = jdbc;
        this.loading = loading;
        this.fleet = fleet;
        this.numbers = numbers;
        this.audit = audit;
        this.clock = clock;
        this.access = access;
    }

    /* ================================================================ reading */

    @Transactional(readOnly = true)
    public List<PassView> onSite() {
        return jdbc.sql(SELECT + " WHERE p.status = 'ON_SITE' ORDER BY p.entered_at DESC, p.id DESC").query(PassView.class).list();
    }

    @Transactional(readOnly = true)
    public List<PassView> day(LocalDate day) {
        LocalDate d = day != null ? day : clock.today();
        return jdbc.sql(SELECT + " WHERE p.entered_at >= :from AND p.entered_at < :to ORDER BY p.entered_at DESC")
                .param("from", d.atStartOfDay(clock.zone()).toOffsetDateTime()).param("to", d.plusDays(1).atStartOfDay(clock.zone()).toOffsetDateTime())
                .query(PassView.class).list();
    }

    @Transactional(readOnly = true)
    public PassView get(UUID id) {
        return jdbc.sql(SELECT + " WHERE p.id = :id").param("id", id).query(PassView.class).optional()
                .orElseThrow(() -> NotFoundException.of("Gate pass", id));
    }

    /** On scanning a loading slip: the slip, whether the truck may come in and why not, and its pass if it is already in. */
    @Transactional(readOnly = true)
    public Map<String, Object> check(String ref) {
        LoadingApi.Slip slip = loading.find(ref).orElseThrow(() -> new NotFoundException("Loading slip " + ref));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("slip", slip);
        out.put("gate", loading.gate(slip.slipNo()));
        jdbc.sql(SELECT + " WHERE p.slip_id = :s").param("s", slip.id()).query(PassView.class).optional().ifPresent(p -> out.put("pass", p));
        return out;
    }

    /* ================================================================ in */

    /** A cement truck in on its loading slip: only if sales has released it and it is the truck on the slip. */
    public PassView admitCement(String ref) {
        access.require(Permission.GATE_RECORD, "let trucks in");
        LoadingApi.Slip slip = loading.find(ref).orElseThrow(() -> new NotFoundException("Loading slip " + ref));
        jdbc.sql("SELECT id FROM sales.loading_slips WHERE id=:id FOR UPDATE").param("id", slip.id()).query(UUID.class).single();
        LoadingApi.Slip latest = loading.find(ref).orElseThrow(() -> new NotFoundException("Loading slip " + ref));
        if (!java.util.Objects.equals(latest.vehicleReg(), slip.vehicleReg())) throw new BusinessRuleException("TRUCK_CHANGED", "The registration changed. Scan the updated slip.");
        jdbc.sql(SELECT + " WHERE p.slip_id = :s").param("s", slip.id()).query(PassView.class).optional().ifPresent(p -> {
            throw new BusinessRuleException("ALREADY_IN", p.vehicleReg() + " came in on slip " + slip.slipNo() + " at "
                    + p.enteredAt().atZoneSameInstant(clock.zone()).toLocalTime().withNano(0) + ("LEFT".equals(p.status()) ? " and has left." : "."));
        });
        LoadingApi.GateCheck gate = loading.gate(slip.slipNo());
        if (!gate.mayEnter()) {
            throw new BusinessRuleException("NOT_CLEARED", slip.vehicleReg() == null ? "Slip " + slip.slipNo() + " can't come in: " + String.join(" ", gate.problems())
                    : slip.vehicleReg() + " can't come in on slip " + slip.slipNo() + ": " + String.join(" ", gate.problems()));
        }
        onSiteCheck(slip.vehicleReg());
        UUID id = insert("CEMENT_DISPATCH", slip.vehicleReg(), slip, slip.customerName(), slip.driverName(), null);
        PassView p = get(id);
        audit.record("gate.cement_in", "gate_pass", id, null, Map.of("slip", slip.slipNo(), "truck", slip.vehicleReg()));
        return p;
    }

    /** Any other truck in: a supplier's delivery, or a visitor, fuel, repairs. */
    public PassView admitOther(OtherEntry in) {
        access.require(Permission.GATE_RECORD, "let trucks in");
        String purpose = in.purpose() == null ? "" : in.purpose().strip().toUpperCase(java.util.Locale.ROOT);
        if (!PURPOSES.contains(purpose)) {
            throw new BusinessRuleException("PURPOSE", "Choose why the truck is here: a supplier delivery or something else.");
        }
        String reg = OperationsAccess.requiredText(in.vehicleReg(), 20, "Enter the truck's registration.");
        if (!REG.matcher(reg).matches()) {
            throw new BusinessRuleException("BAD_REG", "Enter the registration as on the plate, for example GR 4410-24.");
        }
        reg = reg.toUpperCase(java.util.Locale.ROOT);
        if (loading.openSlipForVehicle(reg).isPresent()) {
            throw new BusinessRuleException("CEMENT_TRUCK", reg + " is named on a loading slip: scan the driver's slip instead.");
        }
        String party = OperationsAccess.text(in.party(), 120, "Who it is from");
        if ("SUPPLIER_DELIVERY".equals(purpose) && party == null) {
            throw new BusinessRuleException("PARTY_REQUIRED", "Enter the supplier delivering.");
        }
        String note = OperationsAccess.text(in.note(), 300, "The note");
        if ("OTHER".equals(purpose) && note == null) {
            throw new BusinessRuleException("NOTE_REQUIRED", "Say why the vehicle is here, for example fuel delivery or repairs.");
        }
        onSiteCheck(reg);
        UUID id = insert(purpose, reg, null, party, OperationsAccess.text(in.driverName(), 120, "The driver"), note);
        PassView p = get(id);
        audit.record("gate.vehicle_in", "gate_pass", id, null, Map.of("purpose", purpose, "truck", reg));
        return p;
    }

    /* ================================================================ out */

    /**
     * A truck out. A cement truck only once its slip is dispatched, after the document reference (tax invoice
     * or waybill) has been checked; no truck while it has been weighed only once.
     */
    public PassView exit(UUID id, String reference) {
        access.require(Permission.GATE_RECORD, "let trucks out");
        jdbc.sql("SELECT id FROM weighbridge.gate_passes WHERE id = :id FOR UPDATE").param("id", id).query(UUID.class).optional()
                .orElseThrow(() -> NotFoundException.of("Gate pass", id));
        PassView p = get(id);
        if (!"ON_SITE".equals(p.status())) {
            throw new BusinessRuleException("ALREADY_LEFT", p.vehicleReg() + " already left at " + p.exitedAt().atZoneSameInstant(clock.zone()).toLocalTime().withNano(0) + ".");
        }
        String ref = OperationsAccess.text(reference, 120, "The document reference");
        if ("SUPPLIER_DELIVERY".equals(p.purpose()) && p.ticketNo() == null) {
            throw new BusinessRuleException("WEIGHING_REQUIRED", p.vehicleReg() + " has no weighing ticket. Complete the delivery checks before gate exit.");
        }
        LoadingApi.Slip slip = p.slipId() == null ? null : loading.slip(p.slipId()).orElseThrow();
        if (slip != null) {
            if ("HELD".equals(slip.status())) {
                throw new BusinessRuleException("HELD", p.vehicleReg() + " is held at the weighbridge (" + slip.holdReason() + "). The sales manager releases it or sends it back to reload.");
            }
            if (!"DISPATCHED".equals(slip.status()) && !"CANCELLED".equals(slip.status())) {
                throw new BusinessRuleException("NOT_DISPATCHED", p.vehicleReg() + " hasn't been weighed out and dispatched yet (slip " + slip.slipNo() + " is "
                        + Tickets.label(slip.status()) + ").");
            }
            if ("DISPATCHED".equals(slip.status()) && ref == null) {
                throw new BusinessRuleException("DOCUMENT_REQUIRED", "Check the truck's tax invoice or waybill and enter its number.");
            }
        }
        jdbc.sql("""
                SELECT ticket_no FROM weighbridge.tickets WHERE vehicle_key = :k AND voided_at IS NULL AND (gross_kg IS NULL) <> (tare_kg IS NULL)
                  AND weighed_at >= :since ORDER BY weighed_at DESC LIMIT 1
                """).param("k", OperationsAccess.regKey(p.vehicleReg())).param("since", p.enteredAt().minusMinutes(10)).query(String.class).optional()
                .ifPresent(ticketNo -> {
                    throw new BusinessRuleException("HALF_WEIGHED", p.vehicleReg() + " has been weighed only once (ticket " + ticketNo
                            + "). Weigh it again before it leaves.");
                });
        jdbc.sql("""
                SELECT ticket_no FROM weighbridge.tickets WHERE vehicle_key = :k AND voided_at IS NULL
                  AND outcome IN ('SALES_HOLD', 'UNMATCHED') AND operation = 'DISPATCH' AND weighed_at >= :since
                ORDER BY weighed_at DESC LIMIT 1
                """).param("k", OperationsAccess.regKey(p.vehicleReg())).param("since", p.enteredAt().minusMinutes(10)).query(String.class).optional()
                .ifPresent(ticketNo -> {
                    throw new BusinessRuleException("TICKET_NOT_CLEARED", p.vehicleReg() + " has an unresolved weighing or warehouse check (" + ticketNo
                            + "). Clear the ticket before gate exit.");
                });
        CurrentUser u = access.user();
        OffsetDateTime now = clock.now();
        jdbc.sql("""
                UPDATE weighbridge.gate_passes SET status = 'LEFT', exited_at = :at, exited_by = :by, exited_name = :name, exit_ref = :ref WHERE id = :id
                """).param("at", now).param("by", u.id()).param("name", u.label()).param("ref", ref).param("id", id).update();
        if (slip != null && "DISPATCHED".equals(slip.status())) {
            fleet.deliveryLeft(slip.slipNo(), p.vehicleReg(), now);
        }
        PassView after = get(id);
        audit.record("gate.vehicle_out", "gate_pass", id, Map.of("status", "ON_SITE"), Map.of("status", "LEFT", "document", String.valueOf(ref)));
        return after;
    }

    /* ================================================================ rules */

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

    public record OtherEntry(String purpose, String vehicleReg, String party, String driverName, String note) {
    }

    public record PassView(UUID id, String passNo, String purpose, String vehicleReg, UUID slipId, String slipNo, String orderNo, String party,
                           String driverName, String note, String status, OffsetDateTime enteredAt, String enteredName,
                           OffsetDateTime exitedAt, String exitedName, String exitRef, String ticketNo, String ticketStatus,
                           String slipStatus, int minutesOnSite) {
    }
}
