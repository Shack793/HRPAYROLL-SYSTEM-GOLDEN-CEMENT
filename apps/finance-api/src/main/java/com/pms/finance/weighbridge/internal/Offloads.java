package com.pms.finance.weighbridge.internal;

import com.pms.finance.operations.OperationsAccess;
import com.pms.finance.operations.SupplierDeliveryApi;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.Permission;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Offloading at the raw materials warehouse, between a delivery's two weighings. The warehouse checks the load against the
 * waybill and marks it offloaded into a bay; only then does the exit bridge weigh the truck empty and the load go into stock.
 * A load that isn't what was ordered is refused: the truck leaves with it and nothing is received.
 */
@Service
@Transactional
public class Offloads {

    /** The warehouse's bays, in the order the plant lists them. */
    static final Map<String, String> BAYS = new LinkedHashMap<>(Map.of());

    static {
        BAYS.put("CLINKER", "Clinker bay");
        BAYS.put("GYPSUM", "Gypsum bay");
        BAYS.put("LIMESTONE", "Limestone bay");
        BAYS.put("OTHER", "Other bay");
    }

    private final JdbcClient jdbc;
    private final Tickets tickets;
    private final OperationsAccess access;
    private final FinanceClock clock;
    private final AuditService audit;
    private final SupplierDeliveryApi supplierDeliveries;

    Offloads(JdbcClient jdbc, Tickets tickets, OperationsAccess access, FinanceClock clock, AuditService audit, SupplierDeliveryApi supplierDeliveries) {
        this.jdbc = jdbc;
        this.tickets = tickets;
        this.access = access;
        this.clock = clock;
        this.audit = audit;
        this.supplierDeliveries = supplierDeliveries;
    }

    static String bayName(String bay) {
        return BAYS.getOrDefault(bay, "bay").toLowerCase(Locale.ROOT);
    }

    /** The bay a material usually goes into, from its name; none when the name doesn't say. */
    static String suggestedBay(String material) {
        String m = material == null ? "" : material.toLowerCase(Locale.ROOT);
        return m.contains("clinker") ? "CLINKER" : m.contains("gypsum") ? "GYPSUM" : m.contains("limestone") ? "LIMESTONE" : null;
    }

    /**
     * Trucks weighed loaded and not yet offloaded, oldest first, each with its booking; and what the warehouse confirmed or refused
     * today, newest first.
     */
    @Transactional(readOnly = true)
    public Map<String, Object> board() {
        CurrentUser u = access.user();
        if (!u.has(Permission.RAW_MATERIALS_MANAGE) && !u.has(Permission.OPERATIONS_OVERSIGHT) && !u.has(Permission.WEIGHBRIDGE_RECORD)) {
            throw new BusinessRuleException("FORBIDDEN", "Your role does not allow you to see the trucks to offload.");
        }
        List<Tickets.TicketView> waiting = jdbc.sql(Tickets.SELECT + """
                 WHERE t.operation = 'RECEIPT' AND t.voided_at IS NULL AND t.gross_kg IS NOT NULL
                   AND t.offloaded_at IS NULL AND t.refused_at IS NULL
                   AND (gp.status = 'ON_SITE' OR (t.gate_pass_id IS NULL AND t.weighed_at > :since))
                 ORDER BY coalesce(t.gross_at, t.weighed_at)""")
                .param("since", clock.now().minusHours(Tickets.OPEN_HOURS)).query(Tickets.TicketView.class).list();
        OffsetDateTime dayStart = clock.today().atStartOfDay(clock.zone()).toOffsetDateTime();
        List<Tickets.TicketView> today = jdbc.sql(Tickets.SELECT + """
                 WHERE t.operation = 'RECEIPT' AND t.voided_at IS NULL AND (t.offloaded_by IS NOT NULL AND t.offloaded_at >= :day OR t.refused_at >= :day)
                 ORDER BY coalesce(t.refused_at, t.offloaded_at) DESC LIMIT 60""")
                .param("day", dayStart).query(Tickets.TicketView.class).list();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("toOffload", waiting.stream().map(t -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("ticket", t);
            m.put("booking", supplierDeliveries.forVisit(t.gatePassId()).map(a -> {
                Map<String, Object> b = new LinkedHashMap<>();
                b.put("appointmentNo", a.appointmentNo());
                b.put("poNo", a.poNo());
                b.put("expectedQuantity", a.expectedQuantity());
                b.put("unit", a.unit());
                return b;
            }).orElse(null));
            m.put("suggestedBay", suggestedBay(t.material()));
            return m;
        }).toList());
        out.put("today", today);
        out.put("bays", BAYS.entrySet().stream().map(e -> Map.of("value", e.getKey(), "label", e.getValue())).toList());
        return out;
    }

    /** The load is in the bay: the exit bridge may weigh the truck empty, and the load goes into stock with that weight. */
    public Tickets.TicketView offload(UUID id, String bay, String note) {
        access.require(Permission.RAW_MATERIALS_MANAGE, "confirm offloading");
        Tickets.TicketView t = locked(id);
        String b = bay == null ? null : bay.strip().toUpperCase(Locale.ROOT);
        if (b == null || !BAYS.containsKey(b)) {
            throw new BusinessRuleException("BAY_REQUIRED", "Choose the bay the load went into.");
        }
        String n = OperationsAccess.text(note, 300, "The note");
        if (t.offloadedAt() != null) {
            if (b.equals(t.offloadBay())) {
                return t; // sent again
            }
            throw new BusinessRuleException("ALREADY_OFFLOADED", t.vehicleReg() + " was already marked offloaded into the "
                    + bayName(t.offloadBay()) + " by " + t.offloadedName() + ".");
        }
        if (t.refusedAt() != null) {
            throw new BusinessRuleException("LOAD_REFUSED", t.vehicleReg() + "'s load was refused. Undo the refusal first if it was a mistake.");
        }
        CurrentUser u = access.user();
        jdbc.sql("""
                UPDATE weighbridge.tickets SET offloaded_at = :at, offloaded_by = :by, offloaded_name = :name, offload_bay = :bay, offload_note = :note,
                    version = version + 1 WHERE id = :id
                """).param("at", clock.now()).param("by", u.id()).param("name", u.label()).param("bay", b).param("note", n).param("id", id).update();
        tickets.log(id, "offload", "Offloaded into the " + bayName(b) + (n != null ? " · " + n : ""), null, Map.of("bay", b));
        tickets.post(id);
        audit.record("weighbridge.offloaded", "weighbridge_ticket", id, null, Map.of("bay", b, "truck", t.vehicleReg()));
        return tickets.get(id);
    }

    /** Not what was ordered, or not fit to use: the truck leaves with its load and nothing is received. */
    public Tickets.TicketView refuse(UUID id, String reason) {
        access.require(Permission.RAW_MATERIALS_MANAGE, "refuse a load");
        Tickets.TicketView t = locked(id);
        String why = OperationsAccess.requiredText(reason, 500, "Say why the load is refused.");
        if (t.refusedAt() != null) {
            return t; // sent again
        }
        if (t.offloadedAt() != null) {
            throw new BusinessRuleException("ALREADY_OFFLOADED", t.vehicleReg() + " was already marked offloaded. Undo that first if the load must go back.");
        }
        if (t.tareKg() != null) {
            throw new BusinessRuleException("ALREADY_EMPTY", t.vehicleReg() + " was already weighed empty, so its load was offloaded. Mark it offloaded.");
        }
        CurrentUser u = access.user();
        jdbc.sql("""
                UPDATE weighbridge.tickets SET refused_at = :at, refused_by = :by, refused_name = :name, refusal_reason = :why, version = version + 1
                WHERE id = :id
                """).param("at", clock.now()).param("by", u.id()).param("name", u.label()).param("why", why).param("id", id).update();
        supplierDeliveries.refused(t.gatePassId(), why);
        tickets.log(id, "refuse", "Load refused at the warehouse · " + why, null, Map.of("reason", why));
        tickets.post(id);
        audit.record("weighbridge.load_refused", "weighbridge_ticket", id, null, Map.of("reason", why, "truck", t.vehicleReg()));
        return tickets.get(id);
    }

    /** A mistake, while the truck is still here and not weighed empty: back to waiting for the warehouse. */
    public Tickets.TicketView undo(UUID id) {
        access.require(Permission.RAW_MATERIALS_MANAGE, "undo offloading");
        Tickets.TicketView t = locked(id);
        if (t.offloadedAt() == null && t.refusedAt() == null) {
            return t;
        }
        if (t.offloadedAt() != null && t.offloadedName() == null) {
            throw new BusinessRuleException("BEFORE_OFFLOADS", t.ticketNo() + " was received before the warehouse confirmed offloads: it stands.");
        }
        if (t.tareKg() != null) {
            throw new BusinessRuleException("ALREADY_EMPTY", t.vehicleReg() + " was already weighed empty on " + t.ticketNo() + ": the offload stands.");
        }
        boolean refused = t.refusedAt() != null;
        jdbc.sql("""
                UPDATE weighbridge.tickets SET offloaded_at = NULL, offloaded_by = NULL, offloaded_name = NULL, offload_bay = NULL, offload_note = NULL,
                    refused_at = NULL, refused_by = NULL, refused_name = NULL, refusal_reason = NULL, version = version + 1 WHERE id = :id
                """).param("id", id).update();
        if (refused) {
            supplierDeliveries.refusalUndone(t.gatePassId());
        }
        tickets.log(id, "offload", refused ? "Refusal undone: waiting for the warehouse again" : "Offload undone: waiting for the warehouse again",
                Map.of(refused ? "reason" : "bay", String.valueOf(refused ? t.refusalReason() : t.offloadBay())), null);
        tickets.post(id);
        audit.record("weighbridge.offload_undone", "weighbridge_ticket", id, Map.of("refused", refused), null);
        return tickets.get(id);
    }

    /** The ticket, locked with its truck, if it is a delivery weighed loaded whose truck is still at the plant. */
    private Tickets.TicketView locked(UUID id) {
        Tickets.TicketView before = tickets.get(id);
        Gate.lockVehicle(jdbc, before.vehicleReg());
        jdbc.sql("SELECT id FROM weighbridge.tickets WHERE id = :id FOR UPDATE").param("id", id).query(UUID.class).single();
        Tickets.TicketView t = tickets.get(id);
        if (!Tickets.RECEIPT.equals(t.operation())) {
            throw new BusinessRuleException("NOT_MATERIAL_IN", t.ticketNo() + " is cement going out: the loading bay loads it.");
        }
        if (t.voidedAt() != null) {
            throw new BusinessRuleException("VOIDED", t.ticketNo() + " was voided.");
        }
        if (t.grossKg() == null) {
            throw new BusinessRuleException("NOT_WEIGHED_LOADED", t.vehicleReg() + " hasn't been weighed loaded yet: the entry bridge first.");
        }
        boolean gone = t.gatePassId() != null ? !"ON_SITE".equals(t.gatePassStatus())
                : t.weighedAt().isBefore(clock.now().minusHours(Tickets.OPEN_HOURS));
        if (gone) {
            throw new BusinessRuleException("TRUCK_LEFT", t.vehicleReg() + " has already left the plant.");
        }
        return t;
    }
}
