package com.pms.finance.weighbridge.internal;

import com.pms.finance.fleet.FleetApi;
import com.pms.finance.inventory.InventoryApi;
import com.pms.finance.weighbridge.WeighbridgeEvents;
import com.pms.finance.operations.OperationsAccess;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.Json;
import com.pms.finance.platform.NumberSeries;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.ConflictException;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.Permission;
import com.pms.finance.platform.settings.SettingKey;
import com.pms.finance.platform.settings.SettingsService;
import com.pms.finance.sales.LoadingApi;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The weighbridge, SmartPort's way: every weighing is one ticket with the truck, its gross, tare and net.
 *
 * <p>Tickets come from the weighbridge software through the API, under the software's own number (a second
 * post with the same number adds the weight that was missing), or from Manual Entry when the scale or its
 * software is down: our own number, a reason, evidence where the reason needs it, and the supervisor's
 * review afterwards. Manual Entry keeps the plant moving; the review is the sign-off.
 *
 * <p>A ticket then does its job. A cement dispatch moves its loading slip: weighed in on the empty weight,
 * dispatched on the loaded one (invoiced as the gate lets it out), or held for the sales manager when it is off the slip. A receipt
 * puts the net weight into the raw-material store and closes a company truck's pickup. A ticket that can't
 * do its job yet (no slip, not released by sales, no supplier) is still recorded and says why.
 *
 * <p>Weights are never edited. A wrong manual entry is voided, or replaced by a correction that voids it.
 */
@Service
@Transactional
public class Tickets {

    static final String SCALE = "SCALE";
    static final String MANUAL = "MANUAL";
    static final String DISPATCH = "DISPATCH";
    static final String RECEIPT = "RECEIPT";
    private static final BigDecimal MIN_KG = new BigDecimal("500");
    private static final BigDecimal MAX_KG = new BigDecimal("150000");
    private static final BigDecimal THOUSAND = new BigDecimal("1000");
    private static final Pattern REG = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9 -]{1,18}[A-Za-z0-9]$");
    private static final Pattern TICKET_NO = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9._/-]{0,63}$");
    private static final Set<String> PHOTO_TYPES = Set.of("image/jpeg", "image/png", "image/webp");
    /** The reasons older Manual Entry forms gave for logging by hand. The form no longer asks; a reason sent is still checked. */
    static final List<String> REASONS = List.of("Scale down", "Camera failure", "Weighbridge software offline", "Other");
    /**
     * A weighing logged by hand waits on the supervisor's review list without holding the truck. Weighings approved as they
     * were logged, under the rule before the sales controls document, carry this name; their operator can still void them.
     */
    static final String AUTO_APPROVED = "Approved automatically";
    /** Two weighings of the same truck this close together are worth a second look before logging another. */
    static final int DUPLICATE_WARNING_MINUTES = 45;
    /** How long a truck's first weighing waits for its second: past this, a new weighing starts a new ticket. */
    static final int OPEN_HOURS = 48;
    static final String ENTRY = "ENTRY";
    static final String EXIT = "EXIT";

    static final String SELECT = """
            SELECT t.id, t.ticket_no, t.source, t.operation, t.weighed_at, t.vehicle_reg, t.vehicle_id, t.gross_kg, t.tare_kg, t.net_kg,
                   t.status, t.scale_name, t.slip_id, t.slip_no, t.order_no, t.customer_name, t.product, t.expected_kg, t.supplier_id,
                   t.supplier_name, t.item_id, coalesce(i.name, t.material) AS material, t.waybill_no, t.waybill_kg, t.appointment_id,
                   a.appt_no, t.driver_name, t.driver_phone, t.trailer_no, t.seal_nos, t.driver_licence, t.outcome, t.outcome_note, t.dispatched_at,
                   coalesce(t.invoice_no, ls.invoice_no) AS invoice_no, t.received_kg, t.operator_id, t.operator_name, t.reason,
                   t.supervisor, t.duplicate_ack, t.has_photo, t.review_status, t.reviewed_name, t.reviewed_at, t.review_note,
                   t.voided_at, t.voided_name, t.void_reason, t.corrects_ticket_no, t.corrected_by,
                   t.net_kg - t.waybill_kg AS waybill_diff_kg, t.version, t.created_at, t.updated_at,
                   t.tare_bridge, t.tare_at, t.tare_by, t.tare_source, t.gross_bridge, t.gross_at, t.gross_by, t.gross_source,
                   t.second_ticket_no, t.gate_pass_id, gp.pass_no AS gate_pass_no, gp.status AS gate_pass_status, t.usual_tare_kg,
                   t.tare_note, t.gate_note, t.offloaded_at, t.offloaded_name, t.offload_bay, t.offload_note, t.refused_at, t.refused_name,
                   t.refusal_reason, t.expected_gross_kg, t.gross_difference_kg, t.gross_reason, t.gross_note
            FROM weighbridge.tickets t
            LEFT JOIN weighbridge.gate_passes gp ON gp.id = t.gate_pass_id
            LEFT JOIN inventory.items i ON i.id = t.item_id
            LEFT JOIN fleet.appointments a ON a.id = t.appointment_id
            LEFT JOIN sales.loading_slips ls ON ls.id = t.slip_id
            """;

    private final JdbcClient jdbc;
    private final FleetApi fleet;
    private final InventoryApi inventory;
    private final LoadingApi loading;
    private final NumberSeries numbers;
    private final AuditService audit;
    private final FinanceClock clock;
    private final OperationsAccess access;
    private final SettingsService settings;
    private final com.pms.finance.operations.SupplierDeliveryApi supplierDeliveries;
    private final Json json;
    private final org.springframework.context.ApplicationEventPublisher events;

    Tickets(JdbcClient jdbc, FleetApi fleet, InventoryApi inventory, LoadingApi loading, NumberSeries numbers, AuditService audit,
            FinanceClock clock, OperationsAccess access, SettingsService settings, Json json,
            org.springframework.context.ApplicationEventPublisher events, com.pms.finance.operations.SupplierDeliveryApi supplierDeliveries) {
        this.supplierDeliveries = supplierDeliveries;
        this.jdbc = jdbc;
        this.fleet = fleet;
        this.inventory = inventory;
        this.loading = loading;
        this.numbers = numbers;
        this.audit = audit;
        this.clock = clock;
        this.access = access;
        this.settings = settings;
        this.json = json;
        this.events = events;
    }

    /* ================================================================ reading */

    @Transactional(readOnly = true)
    public List<TicketView> list(Filter f) {
        LocalDate from = f.from() != null ? f.from() : clock.today().minusDays(30);
        LocalDate to = f.to() != null ? f.to() : clock.today();
        if (to.isBefore(from) || from.plusDays(370).isBefore(to)) {
            throw new BusinessRuleException("BAD_RANGE", "Choose a date range of up to a year.");
        }
        String q = f.q() == null || f.q().isBlank() ? null : "%" + f.q().strip().replace("%", "") + "%";
        String review = upper(f.review());
        return jdbc.sql(SELECT + """
                 WHERE t.weighed_at >= :from AND t.weighed_at < :to
                   AND (CAST(:operation AS text) IS NULL OR t.operation = :operation)
                   AND (CAST(:source AS text) IS NULL OR t.source = :source OR (:source = 'MANUAL' AND t.review_status IS NOT NULL))
                   AND (CAST(:outcome AS text) IS NULL OR t.outcome = :outcome
                        OR (:outcome = 'ATTENTION' AND t.outcome IN ('UNMATCHED', 'NOT_CLEARED', 'SALES_HOLD'))
                        OR (:outcome = 'UNRESOLVED' AND t.outcome IN ('UNMATCHED', 'NOT_CLEARED')))
                   AND (CAST(:review AS text) IS NULL OR t.review_status = :review)
                   AND (:voided OR t.voided_at IS NULL)
                   AND (CAST(:q AS text) IS NULL OR t.ticket_no ILIKE :q OR t.vehicle_reg ILIKE :q OR t.slip_no ILIKE :q
                        OR t.order_no ILIKE :q OR t.customer_name ILIKE :q OR t.supplier_name ILIKE :q OR t.waybill_no ILIKE :q
                        OR t.driver_name ILIKE :q OR t.operator_name ILIKE :q)
                 ORDER BY t.weighed_at DESC, t.created_at DESC LIMIT 1000""")
                .param("from", start(from)).param("to", start(to.plusDays(1))).param("operation", upper(f.operation()))
                .param("source", upper(f.source())).param("outcome", upper(f.outcome())).param("review", review)
                .param("voided", f.includeVoided() == null || f.includeVoided() || review != null)
                .param("q", q).query(TicketView.class).list();
    }

    @Transactional(readOnly = true)
    public TicketView get(UUID id) {
        return jdbc.sql(SELECT + " WHERE t.id = :id").param("id", id).query(TicketView.class).optional()
                .orElseThrow(() -> NotFoundException.of("Weighbridge ticket", id));
    }

    @Transactional(readOnly = true)
    public Optional<TicketView> byNumber(String ticketNo) {
        return jdbc.sql(SELECT + " WHERE t.ticket_no = :no").param("no", ticketNo).query(TicketView.class).optional();
    }

    /**
     * The weighing that stands for a loading slip's truck: its newest ticket that isn't voided (a truck sent back to reload
     * is weighed again on a new ticket, and a correction voids the ticket it replaces).
     */
    @Transactional(readOnly = true)
    public Optional<TicketView> forSlip(UUID slipId) {
        return jdbc.sql(SELECT + " WHERE t.slip_id = :s AND t.voided_at IS NULL ORDER BY t.created_at DESC, t.id DESC LIMIT 1")
                .param("s", slipId).query(TicketView.class).optional();
    }

    /** Several tickets at once, by id (a scale PC's page of tickets). */
    @Transactional(readOnly = true)
    Map<UUID, TicketView> byIds(java.util.Collection<UUID> ids) {
        if (ids.isEmpty()) {
            return Map.of();
        }
        Map<UUID, TicketView> out = new java.util.HashMap<>();
        jdbc.sql(SELECT + " WHERE t.id IN (:ids)").param("ids", ids).query(TicketView.class).list().forEach(t -> out.put(t.id(), t));
        return out;
    }

    /** A ticket with its history, and the tickets it replaced or was replaced by. */
    @Transactional(readOnly = true)
    public Map<String, Object> detail(UUID id) {
        TicketView t = get(id);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ticket", t);
        out.put("history", jdbc.sql("""
                SELECT id, action, actor_name, message, before_json::text AS before_json, after_json::text AS after_json, at
                FROM weighbridge.ticket_logs WHERE ticket_id = :id ORDER BY at, id
                """).param("id", id).query().listOfRows().stream().map(r -> {
                    Map<String, Object> m = new LinkedHashMap<>(r);
                    m.put("before_json", r.get("before_json") == null ? null : json.readMap((String) r.get("before_json")));
                    m.put("after_json", r.get("after_json") == null ? null : json.readMap((String) r.get("after_json")));
                    return m;
                }).toList());
        if (t.correctsTicketNo() != null) {
            byNumber(t.correctsTicketNo()).ifPresent(x -> out.put("corrects", x));
        }
        if (t.correctedBy() != null) {
            byNumber(t.correctedBy()).ifPresent(x -> out.put("correctedBy", x));
        }
        return out;
    }

    @Transactional(readOnly = true)
    public Optional<Photo> photo(UUID id) {
        return jdbc.sql("SELECT file_name, content_type, bytes FROM weighbridge.ticket_photos WHERE ticket_id = :id").param("id", id)
                .query((rs, i) -> new Photo(rs.getString(1), rs.getString(2), rs.getBytes(3))).optional();
    }

    /* ================================================================ the weighbridge software */

    /**
     * A ticket from the weighbridge software. The first post records it; a later post with the same number fills in a
     * weight that was missing and updates the software's status.
     *
     * <p>With two weighbridges each weighing says which bridge took it ({@code bridge}, or the scale's name). The entry
     * bridge weighs a cement truck empty and a delivery loaded; the exit bridge the other way round. When the exit bridge
     * prints its own ticket, its weighing completes the visit's ticket from the entry bridge, so the net is always this
     * visit's two weighings; its number is kept, so the software sending it again counts once.
     *
     * <p>A recorded weight that comes back different is refused: the record stands, and the software issues a new ticket.
     */
    public TicketView ingest(ScaleTicket in) {
        String no = OperationsAccess.requiredText(in.ticketNo(), 64, "Send the weighbridge software's ticket number.");
        if (!TICKET_NO.matcher(no).matches()) {
            throw new BusinessRuleException("BAD_TICKET_NO", "A ticket number is letters, digits, dots, dashes or slashes.");
        }
        BigDecimal gross = optionalWeight(in.gross());
        BigDecimal tare = optionalWeight(in.tare());
        String status = scaleStatus(in.status());
        String bridge = bridge(in.bridge(), in.scaleName());
        String vehicle = jdbc.sql("SELECT vehicle_reg FROM weighbridge.tickets WHERE ticket_no = :no OR second_ticket_no = :no LIMIT 1").param("no", no)
                .query(String.class).optional().orElseGet(() -> registration(in.vehicleReg()));
        Gate.lockVehicle(jdbc, vehicle);
        Optional<UUID> existing = jdbc.sql("SELECT id FROM weighbridge.tickets WHERE ticket_no = :no FOR UPDATE").param("no", no)
                .query(UUID.class).optional();
        if (existing.isPresent()) {
            TicketView ticket = update(existing.get(), in, gross, tare, status, bridge);
            jdbc.sql("UPDATE weighbridge.tickets SET last_imported_at = clock_timestamp() WHERE id = :id").param("id", ticket.id()).update();
            return get(ticket.id());
        }
        Optional<UUID> joined = jdbc.sql("SELECT id FROM weighbridge.tickets WHERE second_ticket_no = :no FOR UPDATE").param("no", no)
                .query(UUID.class).optional();
        if (joined.isPresent()) {
            return resent(joined.get(), no, gross, tare, in.status());
        }
        String reg = registration(in.vehicleReg());
        String operation = operation(in.operation());
        if (gross == null && tare == null) {
            throw new BusinessRuleException("NO_WEIGHT", "A ticket needs at least one weight.");
        }
        boolean relabeled = false;
        if (bridge != null && (gross == null) != (tare == null)) {
            // One weight from a known bridge: the bridge says which weight it is, whatever the software calls it.
            BigDecimal kg = gross != null ? gross : tare;
            boolean loaded = loadedAt(operation, bridge);
            relabeled = loaded != (gross != null);
            gross = loaded ? kg : null;
            tare = loaded ? null : kg;
        }
        checkPair(gross, tare);
        OffsetDateTime at = scaleTime(in.date());
        String who = OperationsAccess.text(in.operator(), 120, "The operator");
        UUID slipId = DISPATCH.equals(operation) && in.loadingSlipRef() != null && !in.loadingSlipRef().isBlank()
                ? loading.find(in.loadingSlipRef().strip()).map(LoadingApi.Slip::id).orElse(null) : null;

        // The other bridge's own ticket for the visit's second weighing completes the visit's ticket.
        String unjoined = null;
        Optional<Join> join = joinable(reg, operation, gross, tare, slipId, at);
        if (join.isPresent()) {
            Join j = join.get();
            TicketView t = j.ticket();
            BigDecimal g = j.gross() ? j.kg() : t.grossKg();
            BigDecimal ta = j.gross() ? t.tareKg() : j.kg();
            if (g.compareTo(ta) > 0) {
                complete(t, j.gross(), j.kg(), bridge, at, SCALE, who, no, null);
                jdbc.sql("UPDATE weighbridge.tickets SET last_imported_at = clock_timestamp() WHERE id = :id").param("id", t.id()).update();
                secondStatus(t, in.status(), no);
                if (t.slipId() == null && t.supplierId() == null && t.itemId() == null) {
                    link(t.id(), operation, t.vehicleReg(), in.loadingSlipRef(), supplierByCode(in.supplierCode()), in.itemCode(), in.material(),
                            in.waybillNo(), in.waybillKg(), in.appointmentNo());
                }
                log(t.id(), "weight", weighing(operation, j.gross(), bridge) + " from the weighbridge software, its ticket " + no
                        + (relabeled ? " (the bridge says which weight it is)" : "") + ": net " + kg(g.subtract(ta)) + ".",
                        weights(t.grossKg(), t.tareKg()), weights(g, ta));
                post(t.id());
                return get(t.id());
            }
            unjoined = "Not joined to " + t.ticketNo() + ": " + kg(j.kg()) + (j.gross() ? " is not above its empty weight of " + kg(t.tareKg())
                    : " is not below its loaded weight of " + kg(t.grossKg())) + ". Check the truck and its weighings.";
        }

        UUID id = Ids.newId();
        insertBase(id, no, SCALE, operation, at, reg, gross, tare, status, bridge, in.scaleName(), in.driver(), in.driverPhone(), in.trailerNo(),
                null, who, null, null, null, false);
        jdbc.sql("UPDATE weighbridge.tickets SET raw = CAST(:raw AS jsonb), last_imported_at = clock_timestamp() WHERE id = :id").param("raw", json.write(in)).param("id", id).update();
        link(id, operation, reg, in.loadingSlipRef(), supplierByCode(in.supplierCode()), in.itemCode(), in.material(), in.waybillNo(),
                in.waybillKg(), in.appointmentNo());
        log(id, "create", "From the weighbridge software" + (in.scaleName() != null ? " (" + in.scaleName() + ")" : "")
                        + (bridge != null ? " at the " + bridgeName(bridge) : "") + (relabeled ? "; the bridge says which weight it is" : ""),
                null, weights(gross, tare));
        firstWeighing(id, bridge);
        if (unjoined != null) {
            outcome(get(id), "RECORDED", unjoined);
            return get(id);
        }
        post(id);
        return get(id);
    }

    private TicketView update(UUID id, ScaleTicket in, BigDecimal gross, BigDecimal tare, String status, String bridge) {
        TicketView t = get(id);
        if (!SCALE.equals(t.source())) {
            throw new ConflictException("Ticket " + t.ticketNo() + " is a manual entry: the weighbridge software can't change it.");
        }
        if (bridge != null && (gross == null) != (tare == null)) {
            // The second pass carries one weight under the name of the one already taken: the bridge says which it is.
            BigDecimal kg = gross != null ? gross : tare;
            boolean loaded = loadedAt(t.operation(), bridge);
            boolean namedTaken = gross != null ? t.grossKg() != null : t.tareKg() != null;
            boolean bridgeMissing = loaded ? t.grossKg() == null : t.tareKg() == null;
            if (namedTaken && bridgeMissing && loaded != (gross != null)) {
                gross = loaded ? kg : null;
                tare = loaded ? null : kg;
            }
        }
        if ((gross != null && t.grossKg() != null && gross.compareTo(t.grossKg()) != 0)
                || (tare != null && t.tareKg() != null && tare.compareTo(t.tareKg()) != 0)) {
            throw new ConflictException("Ticket " + t.ticketNo() + " already has " + kg(t.grossKg()) + " gross and " + kg(t.tareKg())
                    + " tare. Recorded weights never change: issue a new ticket.");
        }
        BigDecimal g = t.grossKg() != null ? t.grossKg() : gross;
        BigDecimal ta = t.tareKg() != null ? t.tareKg() : tare;
        checkPair(g, ta);
        boolean newGross = t.grossKg() == null && gross != null;
        boolean newTare = t.tareKg() == null && tare != null;
        boolean newWeight = newGross || newTare;
        if (!newWeight && status.equals(t.status())) {
            return t; // sent again
        }
        OffsetDateTime at = scaleTime(in.date());
        if (at.isBefore(t.weighedAt())) {
            at = t.weighedAt();
        }
        String who = OperationsAccess.text(in.operator(), 120, "The operator");
        jdbc.sql("""
                UPDATE weighbridge.tickets SET gross_kg = :g, tare_kg = :t, status = :s,
                    gross_at = CASE WHEN :ng THEN CAST(:at AS timestamptz) ELSE gross_at END,
                    gross_bridge = CASE WHEN :ng THEN CAST(:b AS text) ELSE gross_bridge END,
                    gross_by = CASE WHEN :ng THEN CAST(:by AS text) ELSE gross_by END,
                    gross_source = CASE WHEN :ng THEN 'SCALE' ELSE gross_source END,
                    tare_at = CASE WHEN :nt THEN CAST(:at AS timestamptz) ELSE tare_at END,
                    tare_bridge = CASE WHEN :nt THEN CAST(:b AS text) ELSE tare_bridge END,
                    tare_by = CASE WHEN :nt THEN CAST(:by AS text) ELSE tare_by END,
                    tare_source = CASE WHEN :nt THEN 'SCALE' ELSE tare_source END,
                    version = version + 1 WHERE id = :id
                """).param("g", g).param("t", ta).param("s", status).param("ng", newGross).param("nt", newTare).param("at", at)
                .param("b", bridge).param("by", who).param("id", id).update();
        if (t.voidedAt() == null && t.slipId() == null && t.supplierId() == null && t.itemId() == null) {
            link(id, t.operation(), t.vehicleReg(), in.loadingSlipRef(), supplierByCode(in.supplierCode()), in.itemCode(), in.material(),
                    in.waybillNo(), in.waybillKg(), in.appointmentNo());
        }
        log(id, newWeight ? "weight" : "status", newWeight ? "Second weight from the weighbridge software"
                        + (bridge != null ? " at the " + bridgeName(bridge) : "") : "Weighbridge software: " + label(status),
                Map.of("gross", String.valueOf(t.grossKg()), "tare", String.valueOf(t.tareKg()), "status", t.status()),
                Map.of("gross", String.valueOf(g), "tare", String.valueOf(ta), "status", status));
        if (newWeight) {
            weighedAgain(id, newTare);
        }
        if (newWeight && t.voidedAt() == null) {
            post(id);
        }
        return get(id);
    }

    /** The other bridge's ticket sent again after it was joined to the visit's ticket: the same weight changes nothing. */
    private TicketView resent(UUID id, String no, BigDecimal gross, BigDecimal tare, String status) {
        TicketView t = get(id);
        for (BigDecimal w : java.util.Arrays.asList(gross, tare)) {
            if (w != null && (t.grossKg() == null || w.compareTo(t.grossKg()) != 0) && (t.tareKg() == null || w.compareTo(t.tareKg()) != 0)) {
                throw new ConflictException("Ticket " + no + " was joined to " + t.ticketNo() + ", which has " + kg(t.grossKg()) + " gross and "
                        + kg(t.tareKg()) + " tare. Recorded weights never change: issue a new ticket.");
            }
        }
        jdbc.sql("UPDATE weighbridge.tickets SET last_imported_at = clock_timestamp() WHERE id = :id").param("id", id).update();
        secondStatus(t, status, no);
        return get(id);
    }

    /** A status the other bridge's software sends with its own number (the truck exited, say) becomes the visit's; none sent changes nothing. */
    private void secondStatus(TicketView t, String sent, String no) {
        if (sent == null || sent.isBlank()) {
            return;
        }
        String status = scaleStatus(sent);
        if (status.equals(t.status())) {
            return;
        }
        jdbc.sql("UPDATE weighbridge.tickets SET status = :s, version = version + 1 WHERE id = :id").param("s", status).param("id", t.id()).update();
        log(t.id(), "status", "Weighbridge software, its ticket " + no + ": " + label(status), Map.of("status", t.status()), Map.of("status", status));
    }

    /* ================================================================ the two bridges */

    /** A weighing the visit's open ticket is waiting for: which ticket, whether it brings the loaded weight, and the weight. */
    private record Join(TicketView ticket, boolean gross, BigDecimal kg) {
    }

    /** The visit's open ticket this weighing completes, if any. */
    private Optional<Join> joinable(String reg, String operation, BigDecimal gross, BigDecimal tare, UUID slipId, OffsetDateTime at) {
        if ((gross == null) != (tare == null)) {
            boolean fillGross = gross != null;
            BigDecimal kg = fillGross ? gross : tare;
            return openWeighing(reg, operation, fillGross, slipId, at).map(t -> new Join(t, fillGross, kg));
        }
        // Both weights from the other bridge's software: the second weighing when one of them is the open ticket's.
        Optional<TicketView> missingGross = openWeighing(reg, operation, true, slipId, at).filter(t -> t.tareKg().compareTo(tare) == 0);
        if (missingGross.isPresent()) {
            return missingGross.map(t -> new Join(t, true, gross));
        }
        return openWeighing(reg, operation, false, slipId, at).filter(t -> t.grossKg().compareTo(gross) == 0).map(t -> new Join(t, false, tare));
    }

    /**
     * The truck's open ticket: the same job, one weight, the other missing, weighed in the last two days and not on a gate
     * visit that is over. {@code missingGross}: waiting for its loaded weight (else its empty one). Locked for the caller.
     */
    private Optional<TicketView> openWeighing(String reg, String operation, boolean missingGross, UUID slipId, OffsetDateTime at) {
        return jdbc.sql(SELECT + """
                 WHERE t.vehicle_key = :k AND t.voided_at IS NULL AND t.operation = :op
                   AND (CASE WHEN :gross THEN t.gross_kg IS NULL AND t.tare_kg IS NOT NULL ELSE t.tare_kg IS NULL AND t.gross_kg IS NOT NULL END)
                   AND t.weighed_at <= :latest AND t.weighed_at > :since
                   AND (CAST(:slip AS uuid) IS NULL OR t.slip_id IS NULL OR t.slip_id = CAST(:slip AS uuid))
                   AND (t.gate_pass_id IS NULL OR gp.status = 'ON_SITE')
                 ORDER BY t.weighed_at DESC LIMIT 1 FOR UPDATE OF t""")
                .param("k", OperationsAccess.regKey(reg)).param("op", operation).param("gross", missingGross)
                .param("latest", at.plusMinutes(5)).param("since", at.minusHours(OPEN_HOURS)).param("slip", slipId)
                .query(TicketView.class).optional();
    }

    /** Fills the visit's missing weight from the other bridge or by hand: where, when, how and by whom it was taken. */
    private void complete(TicketView t, boolean gross, BigDecimal kg, String bridge, OffsetDateTime at, String source, String by,
                          String secondNo, String clientRef) {
        String w = gross ? "gross" : "tare";
        OffsetDateTime when = at.isBefore(t.weighedAt()) ? t.weighedAt() : at;
        jdbc.sql("UPDATE weighbridge.tickets SET " + w + "_kg = :kg, " + w + "_bridge = :b, " + w + "_at = :at, " + w + "_by = :by, "
                        + w + "_source = :src, second_ticket_no = coalesce(second_ticket_no, CAST(:no AS text)), "
                        + "second_client_ref = coalesce(second_client_ref, CAST(:ref AS text)), version = version + 1 WHERE id = :id")
                .param("kg", kg).param("b", bridge).param("at", when).param("by", by).param("src", source).param("no", secondNo)
                .param("ref", clientRef).param("id", t.id()).update();
        weighedAgain(t.id(), !gross);
    }

    /** A ticket's first weighing: tied to the truck's gate visit (or flagged for the gate), and its empty weight checked. */
    private void firstWeighing(UUID id, String bridge) {
        linkGate(id, bridge, true);
        if (get(id).tareKg() != null) {
            checkTare(id);
        }
    }

    private void weighedAgain(UUID id, boolean tare) {
        linkGate(id, null, false);
        if (tare) {
            checkTare(id);
        }
    }

    /**
     * Ties the ticket to the truck's gate visit. A truck weighed coming in that the gate has no record of is flagged, and the
     * gate records its entry late. Company trucks fetching material run on their trip passes instead.
     */
    private void linkGate(UUID id, String bridge, boolean first) {
        TicketView t = get(id);
        if (t.gatePassId() != null) {
            return;
        }
        // The visit the truck was on when it was weighed: in by then (give or take the clocks), and not yet out.
        Optional<UUID> pass = jdbc.sql("""
                SELECT id FROM weighbridge.gate_passes WHERE vehicle_key = :k AND entered_at - interval '10 minutes' <= :at
                  AND (exited_at IS NULL OR exited_at >= :at) ORDER BY entered_at DESC LIMIT 1
                """).param("k", OperationsAccess.regKey(t.vehicleReg())).param("at", t.weighedAt()).query(UUID.class).optional();
        if (pass.isPresent()) {
            jdbc.sql("UPDATE weighbridge.tickets SET gate_pass_id = :p, gate_note = NULL WHERE id = :id").param("p", pass.get()).param("id", id).update();
            return;
        }
        boolean comingIn = bridge == null || ENTRY.equals(bridge);
        boolean gateKept = DISPATCH.equals(t.operation()) || t.vehicleId() == null;
        if (first && comingIn && gateKept && t.gateNote() == null) {
            String note = "No gate entry: the gate has not recorded " + t.vehicleReg() + " coming in.";
            jdbc.sql("UPDATE weighbridge.tickets SET gate_note = :n WHERE id = :id").param("n", note).param("id", id).update();
            log(id, "gate", note, null, null);
        }
    }

    /** The gate recorded the truck coming in after it was weighed: its flagged weighings join that visit. */
    void gateRecorded(UUID passId, String reg) {
        String passNo = jdbc.sql("SELECT pass_no FROM weighbridge.gate_passes WHERE id = :id").param("id", passId).query(String.class).single();
        var booking=supplierDeliveries.forVisit(passId);
        jdbc.sql("""
                SELECT x.id FROM weighbridge.tickets x WHERE x.vehicle_key = :k AND x.gate_pass_id IS NULL AND x.voided_at IS NULL
                  AND x.gate_note IS NOT NULL AND x.weighed_at > :since
                  AND (NOT :booked OR (x.operation='RECEIPT' AND x.outcome<>'RECEIVED'
                    AND (x.supplier_id IS NULL OR x.supplier_id=:supplier) AND (x.item_id IS NULL OR x.item_id=:item)
                    AND (:exception OR (x.weighed_at>=:arrivalFrom - interval '30 minutes' AND x.weighed_at<=:arrivalTo + interval '30 minutes'))))
                  AND NOT EXISTS (SELECT 1 FROM weighbridge.gate_passes old WHERE old.vehicle_key = x.vehicle_key AND old.id <> :p
                                  AND old.exited_at IS NOT NULL AND x.weighed_at <= old.exited_at)
                ORDER BY x.weighed_at FOR UPDATE
                """).param("k", OperationsAccess.regKey(reg)).param("p", passId).param("since", clock.now().minusHours(OPEN_HOURS))
                .param("booked",booking.isPresent()).param("supplier",booking.map(com.pms.finance.operations.SupplierDeliveryApi.SupplierDeliveryArrival::supplierId).orElse(null))
                .param("item",booking.map(com.pms.finance.operations.SupplierDeliveryApi.SupplierDeliveryArrival::itemId).orElse(null))
                .param("exception",booking.map(com.pms.finance.operations.SupplierDeliveryApi.SupplierDeliveryArrival::exceptionApproved).orElse(false))
                .param("arrivalFrom",booking.map(com.pms.finance.operations.SupplierDeliveryApi.SupplierDeliveryArrival::arrivalFrom).orElse(clock.now()))
                .param("arrivalTo",booking.map(com.pms.finance.operations.SupplierDeliveryApi.SupplierDeliveryArrival::arrivalTo).orElse(clock.now()))
                .query(UUID.class).list()
                .forEach(id -> {
                    jdbc.sql("UPDATE weighbridge.tickets SET gate_pass_id = :p, gate_note = NULL WHERE id = :id").param("p", passId).param("id", id).update();
                    log(id, "gate", "The gate recorded the truck coming in after it was weighed (" + passNo + ").", null, null);
                    if (RECEIPT.equals(get(id).operation())) post(id);
                });
    }

    /** The truck's usual empty weight, and how far a new one may be from it before it is noted. */
    record UsualTare(BigDecimal kg, BigDecimal tolerance, String basis) {
    }

    /**
     * A company truck's stored empty weight; any other truck's middle empty weight of its last five, when it has at least
     * two from the last six months.
     */
    Optional<UsualTare> usualTare(String reg, UUID except, OffsetDateTime before) {
        Optional<FleetApi.Vehicle> company = fleet.vehicleByReg(reg).filter(v -> v.storedTareKg() != null);
        if (company.isPresent()) {
            return Optional.of(new UsualTare(company.get().storedTareKg().setScale(1, RoundingMode.HALF_UP),
                    settings.decimal(SettingKey.OPS_TARE_TOLERANCE_KG), "its stored empty weight"));
        }
        List<BigDecimal> past = jdbc.sql("""
                SELECT tare_kg FROM weighbridge.tickets
                WHERE vehicle_key = :k AND id <> :id AND voided_at IS NULL AND tare_kg IS NOT NULL
                  AND coalesce(tare_at, weighed_at) > :since AND coalesce(tare_at, weighed_at) < :before
                ORDER BY coalesce(tare_at, weighed_at) DESC LIMIT 5
                """).param("k", OperationsAccess.regKey(reg)).param("id", except == null ? Ids.newId() : except)
                .param("since", before.minusDays(183)).param("before", before).query(BigDecimal.class).list();
        if (past.size() < 2) {
            return Optional.empty();
        }
        List<BigDecimal> sorted = past.stream().sorted().toList();
        int n = sorted.size();
        BigDecimal middle = n % 2 == 1 ? sorted.get(n / 2)
                : sorted.get(n / 2 - 1).add(sorted.get(n / 2)).divide(new BigDecimal("2"), 1, RoundingMode.HALF_UP);
        return Optional.of(new UsualTare(middle.setScale(1, RoundingMode.HALF_UP), settings.decimal(SettingKey.OPS_TARE_CHECK_KG),
                "its last " + n + " empty weights"));
    }

    /** The empty weight against the truck's usual one: noted at the weighbridge and the gate when far off, never blocked. */
    private void checkTare(UUID id) {
        TicketView t = get(id);
        if (t.tareKg() == null) {
            return;
        }
        Optional<UsualTare> usual = usualTare(t.vehicleReg(), id, t.tareAt() != null ? t.tareAt() : t.weighedAt());
        if (usual.isEmpty()) {
            return;
        }
        BigDecimal diff = t.tareKg().subtract(usual.get().kg());
        String note = null;
        if (diff.abs().compareTo(usual.get().tolerance()) > 0) {
            note = diff.signum() > 0
                    ? "Empty weight " + kg(diff) + " heavier than usual (" + kg(usual.get().kg()) + ", " + usual.get().basis() + "): "
                            + (DISPATCH.equals(t.operation()) ? "check nothing extra is on board." : "material may still be on board.")
                    : "Empty weight " + kg(diff.abs()) + " lighter than usual (" + kg(usual.get().kg()) + ", " + usual.get().basis()
                            + "): check it is the same truck and trailer.";
        }
        jdbc.sql("UPDATE weighbridge.tickets SET usual_tare_kg = :u, tare_note = :n WHERE id = :id")
                .param("u", usual.get().kg()).param("n", note).param("id", id).update();
        if (note != null) {
            log(id, "tare_check", note, null, Map.of("usual", usual.get().kg(), "tare", t.tareKg()));
        }
    }

    /**
     * Which bridge took a weighing: as the software says, else the scale named in Settings, else a scale named with ENTRY or
     * IN, EXIT or OUT. Null for a single weighbridge that weighs both ways.
     */
    String bridge(String said, String scaleName) {
        String b = upper(said);
        if (b != null) {
            return switch (b) {
                case "ENTRY", "IN", "ENTRANCE" -> ENTRY;
                case "EXIT", "OUT" -> EXIT;
                default -> throw new BusinessRuleException("BAD_BRIDGE", "The bridge is ENTRY or EXIT.");
            };
        }
        if (scaleName == null || scaleName.isBlank()) {
            return null;
        }
        String name = scaleName.strip().toUpperCase(Locale.ROOT);
        if (named(settings.text(SettingKey.OPS_ENTRY_SCALES), name)) {
            return ENTRY;
        }
        if (named(settings.text(SettingKey.OPS_EXIT_SCALES), name)) {
            return EXIT;
        }
        Set<String> words = Set.of(name.split("[^A-Z0-9]+"));
        boolean in = words.contains("ENTRY") || words.contains("IN") || words.contains("ENTRANCE") || words.contains("INBOUND");
        boolean out = words.contains("EXIT") || words.contains("OUT") || words.contains("OUTBOUND");
        return in == out ? null : in ? ENTRY : EXIT;
    }

    private static boolean named(String list, String name) {
        if (list == null || list.isBlank()) {
            return false;
        }
        for (String n : list.split(",")) {
            if (n.strip().equalsIgnoreCase(name)) {
                return true;
            }
        }
        return false;
    }

    /** Is the loaded (gross) weight the one this bridge takes? Cement goes out loaded; material comes in loaded. */
    static boolean loadedAt(String operation, String bridge) {
        return DISPATCH.equals(operation) == EXIT.equals(bridge);
    }

    /** The bridge that takes the loaded or the empty weight for this job. */
    static String bridgeFor(String operation, boolean loaded) {
        return DISPATCH.equals(operation) == loaded ? EXIT : ENTRY;
    }

    static String bridgeName(String bridge) {
        return ENTRY.equals(bridge) ? "entry bridge" : EXIT.equals(bridge) ? "exit bridge" : "weighbridge";
    }

    private static String weighing(String operation, boolean gross, String bridge) {
        return (gross ? "Loaded" : "Empty") + " weight" + (bridge != null ? " at the " + bridgeName(bridge) : "");
    }

    /* ================================================================ manual entry */

    /**
     * A ticket logged by hand, when a scale or its software is down: the reason, and evidence where the reason needs it. It
     * takes effect at once (the truck is dispatched or the material received) and waits for the supervisor's review.
     *
     * <p>Both weights at once, or one weighing at one bridge ({@code bridge}): the empty weight at the entry bridge, say,
     * while the exit bridge still weighs it loaded. A single weighing completes the visit's open ticket, whichever bridge
     * or hand took the other, and brings that ticket to review. With {@code correctsTicketNo} it replaces a wrong manual
     * entry, which is voided in the same step; both are kept.
     */
    public TicketView manual(ManualEntry in) {
        access.require(Permission.WEIGHBRIDGE_RECORD, "log weighbridge tickets");
        CurrentUser u = access.user();
        String clientRef = OperationsAccess.text(in.clientRef(), 100, "The entry reference");
        if (clientRef != null) {
            Optional<TicketView> sent = jdbc.sql(SELECT + " WHERE t.client_ref = :r OR t.second_client_ref = :r").param("r", clientRef)
                    .query(TicketView.class).optional();
            if (sent.isPresent()) {
                return sent.get(); // queued offline and sent again
            }
        }
        String reg = registration(in.vehicleReg());
        Gate.lockVehicle(jdbc,reg);
        String operation = operation(in.operation());
        String bridge = manualBridge(in.bridge());
        boolean correcting = in.correctsTicketNo() != null && !in.correctsTicketNo().isBlank();
        if (bridge == null && !correcting) {
            throw new BusinessRuleException("ONE_WEIGHING", "Log one weighing at a time, at the bridge the truck is on: "
                    + (DISPATCH.equals(operation) ? "empty at the entry bridge, loaded at the exit." : "loaded at the entry bridge, empty at the exit.")
                    + " Both weights go together only to correct a ticket.");
        }
        BigDecimal gross;
        BigDecimal tare;
        if (bridge != null) {
            boolean loaded = loadedAt(operation, bridge);
            BigDecimal kg = weight(loaded ? in.grossKg() : in.tareKg(), loaded ? "loaded (gross)" : "empty (tare)");
            gross = loaded ? kg : null;
            tare = loaded ? null : kg;
        } else {
            gross = weight(in.grossKg(), "gross");
            tare = weight(in.tareKg(), "tare");
            checkPair(gross, tare);
        }
        // No reason, supervisor or photo is needed any more; one an older form (or the offline queue) still sends is kept.
        String reason = reason(in.reason());
        String supervisor = OperationsAccess.text(in.supervisor(), 120, "The supervisor");
        Photo photo = photo(in.photoBase64(), in.photoName());
        OffsetDateTime at = manualTime(in.capturedAt());

        TicketView corrected = null;
        GrossCheck grossCheck = null;
        if (correcting) {
            if (bridge != null) {
                throw new BusinessRuleException("CORRECTION_BOTH_WEIGHTS", "A correction carries both weights: choose Both weights.");
            }
            corrected = byNumber(in.correctsTicketNo().strip()).orElseThrow(() -> new NotFoundException("Ticket " + in.correctsTicketNo()));
            mayWithdraw(corrected, u, "correct");
            if (!corrected.operation().equals(operation)) {
                throw new BusinessRuleException("CORRECTION_KIND", corrected.ticketNo() + " is a " + label(corrected.operation())
                        + ": its correction must be one too.");
            }
            if ("SALES_HOLD".equals(corrected.outcome())) {
                throw new BusinessRuleException("SALES_DECIDING", corrected.vehicleReg() + " is held for the sales manager on "
                        + corrected.ticketNo() + ". Once they send it back to reload, log the new weighing; if they release it, correct it then.");
            }
            jdbc.sql("SELECT id FROM weighbridge.tickets WHERE id = :id FOR UPDATE").param("id", corrected.id()).query(UUID.class).single();
        }

        // One weighing at one bridge, in order: a cement truck empty at the entry bridge, then loaded at the exit once the
        // loading bay has loaded it; a delivery loaded at the entry, then empty at the exit. It completes the visit's open
        // ticket, or starts one. A cement truck is weighed on the slip it is here for now, never one already used.
        TicketView open = null;
        LoadingApi.Slip slip = null;
        List<TicketView> superseded = List.of();
        if (bridge != null) {
            boolean loaded = gross != null;
            open = openWeighing(reg, operation, loaded, null, at).orElse(null);
            if (DISPATCH.equals(operation)) {
                slip = slipFor(reg, open, in.loadingSlipRef());
            }
            if (RECEIPT.equals(operation) && !loaded && open != null) {
                if (open.refusedAt() != null) {
                    throw new BusinessRuleException("LOAD_REFUSED", "The warehouse refused " + reg + "'s load (" + open.refusalReason()
                            + "). It leaves loaded, without an empty weight: the gate lets it out.");
                }
                if (open.offloadedAt() == null) {
                    throw new BusinessRuleException("NOT_OFFLOADED", "Waiting for the warehouse: " + reg + " isn't marked offloaded yet.");
                }
            }
            if (open == null) {
                UUID current = slip == null ? null : slip.id();
                Optional<TicketView> already = openWeighing(reg, operation, !loaded, null, at)
                        .filter(a -> current == null || a.slipId() == null || current.equals(a.slipId()));
                if (already.isPresent()) {
                    TicketView a = already.get();
                    throw new BusinessRuleException("ALREADY_WEIGHED", reg + " was already weighed " + (loaded ? "loaded" : "empty") + " at "
                            + clockTime(loaded ? a.tareAt() : a.grossAt(), a.weighedAt()) + " on " + a.ticketNo() + ": weigh it " + (loaded ? "empty" : "loaded")
                            + " at the " + bridgeName(bridgeFor(operation, !loaded)) + ".");
                }
                if (DISPATCH.equals(operation) && loaded) {
                    throw new BusinessRuleException("NO_EMPTY_WEIGHT", reg + " hasn't been weighed empty on this visit: the entry bridge first.");
                }
                if (RECEIPT.equals(operation) && !loaded && fleet.vehicleByReg(reg).isEmpty()) {
                    throw new BusinessRuleException("NO_LOADED_WEIGHT", reg + " hasn't been weighed loaded on this visit: the entry bridge first.");
                }
                if (DISPATCH.equals(operation)) {
                    superseded = unfinished(reg, current);
                }
            }
        }

        // A dispatch by hand is checked like the scale's: sales must have released the truck on the slip.
        if (DISPATCH.equals(operation)) {
            if (slip == null) {
                String ref = OperationsAccess.requiredText(in.loadingSlipRef(), 150, "Enter the driver's loading slip.");
                slip = loading.find(ref).orElseThrow(() -> new BusinessRuleException("UNKNOWN_SLIP", "There is no loading slip " + ref + "."));
            }
            boolean replacing = corrected != null && slip.id().equals(corrected.slipId());
            if (!replacing) {
                LoadingApi.Slip s = slip;
                dispatchable(slip, reg).ifPresent(problem -> {
                    // A load sales hasn't cleared has its own code; the plant sees why in plain words, never the money.
                    throw new BusinessRuleException(!loading.gate(s.slipNo()).cleared() ? "PAYMENT_NOT_CLEARED" : "NOT_CLEARED", problem);
                });
            }
            if (bridge != null && gross != null && settings.flag(SettingKey.SALES_WEIGHBRIDGE_DISPATCH)) {
                if (open != null && open.slipId() == null && "ISSUED".equals(slip.status())) {
                    throw new BusinessRuleException("MATCH_FIRST", open.ticketNo() + " isn't on a loading slip yet: match it to " + slip.slipNo()
                            + " in Manual records, then the loading bay confirms the load.");
                }
                if (!"LOADED".equals(slip.status())) {
                    throw new BusinessRuleException("NOT_LOADED", "Waiting for the loading bay: " + reg + " isn't marked loaded on " + slip.slipNo() + " yet.");
                }
            }
            // The loaded weight is typed, prefilled with the empty weight plus the load. Further off than the tolerance needs a
            // reason; the truck still leaves, the supervisor reviews the weighing, and the invoice still bills the bags.
            if (bridge != null && gross != null && corrected == null && open != null && open.tareKg() != null) {
                grossCheck = gross.compareTo(open.tareKg()) <= 0 ? null // "not above the empty weight" comes first
                        : grossCheck(reg, gross, slip.loadedGrossKg(open.tareKg()), slip, in.grossReason(), in.grossNote());
            }
        } else if (in.loadingSlipRef() != null && !in.loadingSlipRef().isBlank()) {
            throw new BusinessRuleException("RECEIPT_SLIP", "A loading slip is for cement going out. Log it as a dispatch.");
        }
        if (open != null) {
            return completeByHand(open, gross != null, gross != null ? gross : tare, bridge, at, u, reason, supervisor, photo, clientRef,
                    Boolean.TRUE.equals(in.duplicateAck()), slip, grossCheck);
        }
        UUID supplierId = null;
        String itemCode = null;
        if (RECEIPT.equals(operation)) {
            boolean company = fleet.vehicleByReg(reg).isPresent();
            supplierId = in.supplierId();
            itemCode = OperationsAccess.text(in.itemCode(), 40, "The material");
            // Left blank on a booked supplier truck: the booking says who sent it and what.
            if (!company && (supplierId == null || itemCode == null)) {
                var booked = supplierBooking(reg).filter(a -> "WEIGHBRIDGE".equals(a.receiveMethod()) && a.itemCode() != null);
                if (booked.isPresent()) {
                    supplierId = supplierId != null ? supplierId : booked.get().supplierId();
                    itemCode = itemCode != null ? itemCode : booked.get().itemCode();
                }
            }
            if (!company && (supplierId == null || itemCode == null)) {
                throw new BusinessRuleException("SUPPLIER_REQUIRED", "Choose the supplier and the material delivered.");
            }
        }

        UUID id = Ids.newId();
        String ticketNo = numbers.next("WBM", at.atZoneSameInstant(clock.zone()).getYear());
        insertBase(id, ticketNo, MANUAL, operation, at, reg, gross, tare, "EXITED", bridge, null, in.driverName(), in.driverPhone(), in.trailerNo(),
                u.id(), u.label(), reason, supervisor, clientRef, Boolean.TRUE.equals(in.duplicateAck()));
        jdbc.sql("""
                UPDATE weighbridge.tickets SET review_status = 'PENDING', reviewed_name = NULL, reviewed_at = NULL, corrects_ticket_no = :corrects
                WHERE id = :id
                """).param("corrects", corrected == null ? null : corrected.ticketNo()).param("id", id).update();
        if (photo != null) {
            jdbc.sql("INSERT INTO weighbridge.ticket_photos (ticket_id, file_name, content_type, bytes) VALUES (:id, :n, :t, :b)")
                    .param("id", id).param("n", photo.fileName()).param("t", photo.contentType()).param("b", photo.bytes()).update();
            jdbc.sql("UPDATE weighbridge.tickets SET has_photo = true WHERE id = :id").param("id", id).update();
        }
        link(id, operation, reg, slip == null ? null : slip.slipNo(), supplierId, itemCode, null, in.waybillNo(), in.waybillKg(), null);

        if (corrected != null) {
            withdraw(corrected, u, "Corrected by " + ticketNo);
            jdbc.sql("UPDATE weighbridge.tickets SET corrected_by = :no WHERE id = :id").param("no", ticketNo).param("id", corrected.id()).update();
            log(corrected.id(), "void", "Corrected by " + ticketNo, null, null);
            if (corrected.gatePassId() != null) {
                jdbc.sql("UPDATE weighbridge.tickets SET gate_pass_id = :p WHERE id = :id").param("p", corrected.gatePassId()).param("id", id).update();
            }
            if (RECEIPT.equals(operation) && (corrected.offloadedAt() != null || corrected.refusedAt() != null)) {
                jdbc.sql("""
                        UPDATE weighbridge.tickets n SET offloaded_at = o.offloaded_at, offloaded_by = o.offloaded_by, offloaded_name = o.offloaded_name,
                            offload_bay = o.offload_bay, offload_note = o.offload_note, refused_at = o.refused_at, refused_by = o.refused_by,
                            refused_name = o.refused_name, refusal_reason = o.refusal_reason
                        FROM weighbridge.tickets o WHERE n.id = :id AND o.id = :old
                        """).param("id", id).param("old", corrected.id()).update();
            }
        }
        log(id, corrected != null ? "correct" : "create", (corrected != null ? "Correction of " + corrected.ticketNo() + " · " : "Manual entry · ")
                        + (bridge != null ? weighing(operation, gross != null, bridge) : "Both weights") + (reason != null ? " · " + reason : "")
                        + (Boolean.TRUE.equals(in.duplicateAck()) ? " · logged past a possible-duplicate warning" : ""),
                null, weights(gross, tare));
        firstWeighing(id, bridge);
        for (TicketView old : superseded) {
            supersede(old, u, ticketNo, slip);
        }
        if (corrected != null && "DISPATCHED".equals(corrected.outcome())) {
            // The truck left on the ticket being replaced; the dispatch stands and this ticket carries the right weights.
            boolean bulk = slip != null && !slip.bagged();
            jdbc.sql("""
                    UPDATE weighbridge.tickets SET outcome = 'DISPATCHED', dispatched_at = :at, invoice_no = :inv, outcome_note = :note WHERE id = :id
                    """).param("at", corrected.dispatchedAt()).param("inv", corrected.invoiceNo())
                    .param("note", "Replaces " + corrected.ticketNo() + ": the truck was dispatched on it." + (bulk
                            ? " Bulk cement is billed by weight: ask finance to correct the invoice to " + kg(gross.subtract(tare)) + "."
                            : " Bagged cement is billed by the bags loaded, so the invoice stands."))
                    .param("id", id).update();
        } else {
            post(id);
        }
        TicketView created = get(id);
        audit.record("weighbridge.manual_entry", "weighbridge_ticket", id, corrected == null ? null : Map.of("corrects", corrected.ticketNo()), created);
        return created;
    }

    /**
     * The visit's second weighing logged by hand: it completes the open ticket, whoever took the first. Like every weighing
     * logged by hand, it goes on the supervisor's review list.
     */
    private TicketView completeByHand(TicketView t, boolean gross, BigDecimal kg, String bridge, OffsetDateTime at, CurrentUser u, String reason,
                                      String supervisor, Photo photo, String clientRef, boolean duplicateAck, LoadingApi.Slip slip,
                                      GrossCheck check) {
        BigDecimal g = gross ? kg : t.grossKg();
        BigDecimal ta = gross ? t.tareKg() : kg;
        if (g.compareTo(ta) <= 0) {
            throw new BusinessRuleException("GROSS_NOT_ABOVE_TARE", gross
                    ? "The loaded weight " + kg(kg) + " is not above " + t.vehicleReg() + "'s empty weight of " + kg(ta) + " on " + t.ticketNo() + "."
                    : "The empty weight " + kg(kg) + " is not below " + t.vehicleReg() + "'s loaded weight of " + kg(g) + " on " + t.ticketNo() + ".");
        }
        if (slip != null && t.slipId() == null) {
            setSlip(t.id(), slip);
        }
        complete(t, gross, kg, bridge, at, MANUAL, u.label(), null, clientRef);
        jdbc.sql("""
                UPDATE weighbridge.tickets SET reason = coalesce(reason, :reason), supervisor = coalesce(supervisor, :sup),
                    operator_id = coalesce(operator_id, :uid), operator_name = CASE WHEN operator_id IS NULL THEN :uname ELSE operator_name END,
                    duplicate_ack = duplicate_ack OR :dup,
                    review_status = 'PENDING', reviewed_by = NULL, reviewed_name = NULL, reviewed_at = NULL, review_note = NULL WHERE id = :id
                """).param("reason", reason).param("sup", supervisor).param("uid", u.id()).param("uname", u.label()).param("dup", duplicateAck)
                .param("id", t.id()).update();
        if (check != null) {
            jdbc.sql("""
                    UPDATE weighbridge.tickets SET expected_gross_kg = :e, gross_difference_kg = :d, gross_reason = :r, gross_note = :n WHERE id = :id
                    """).param("e", check.expectedKg()).param("d", check.differenceKg()).param("r", check.reason()).param("n", check.note())
                    .param("id", t.id()).update();
        }
        if (photo != null) {
            jdbc.sql("""
                    INSERT INTO weighbridge.ticket_photos (ticket_id, file_name, content_type, bytes) VALUES (:id, :n, :t, :b)
                    ON CONFLICT (ticket_id) DO NOTHING
                    """).param("id", t.id()).param("n", photo.fileName()).param("t", photo.contentType()).param("b", photo.bytes()).update();
            jdbc.sql("UPDATE weighbridge.tickets SET has_photo = true WHERE id = :id").param("id", t.id()).update();
        }
        log(t.id(), "weight", weighing(t.operation(), gross, bridge) + " logged by hand" + (reason != null ? " · " + reason : "") + ": net "
                        + kg(g.subtract(ta)) + "." + (check != null && check.differenceKg().signum() != 0 ? " " + check.describe() : ""),
                weights(t.grossKg(), t.tareKg()), weights(g, ta));
        post(t.id());
        TicketView after = get(t.id());
        audit.record("weighbridge.manual_weighing", "weighbridge_ticket", t.id(), null, after);
        return after;
    }

    /** Why a typed loaded weight may be off the expected one, as the operator picks it. */
    static final Map<String, String> GROSS_REASONS = new LinkedHashMap<>();

    static {
        GROSS_REASONS.put("BAGS_SHORT", "Bags short");
        GROSS_REASONS.put("EXTRA_BAGS", "Extra bags");
        GROSS_REASONS.put("BAG_WEIGHT", "Bag weight off");
        GROSS_REASONS.put("SCALE", "Scale problem");
        GROSS_REASONS.put("OTHER", "Other");
    }

    /** A typed loaded weight against the expected one: how far off, and the reason when past the tolerance. */
    record GrossCheck(BigDecimal expectedKg, BigDecimal differenceKg, BigDecimal toleranceKg, BigDecimal bagKg, String reason, String note) {

        boolean outside() {
            return differenceKg.abs().compareTo(toleranceKg) > 0;
        }

        /** "+120 kg over expected (about 2 bags) · Extra bags". */
        String describe() {
            String side = differenceKg.signum() > 0 ? "over" : "under";
            String text = (differenceKg.signum() > 0 ? "+" : "−") + kg(differenceKg.abs()) + " " + side + " expected";
            if (bagKg != null && bagKg.signum() > 0) {
                long bags = differenceKg.abs().divide(bagKg, 0, java.math.RoundingMode.HALF_UP).longValue();
                if (bags > 0) {
                    text += " (about " + bags + (bags == 1 ? " bag)" : " bags)");
                }
            }
            if (reason != null) {
                text += " · " + GROSS_REASONS.get(reason) + (note != null ? ": " + note : "");
            }
            return text + ".";
        }
    }

    /**
     * Checks a typed loaded weight against the empty weight plus the load. Within the tolerance it is kept as typed; past it a
     * reason is needed ("Other" with a note). The weight itself is never refused for being off: the supervisor reviews it.
     */
    private GrossCheck grossCheck(String reg, BigDecimal gross, BigDecimal expected, LoadingApi.Slip slip, String reasonIn, String noteIn) {
        if (expected == null) {
            return null;
        }
        BigDecimal tolerance = settings.decimal(SettingKey.OPS_GROSS_TOLERANCE_KG).abs();
        BigDecimal bagKg = slip.bagged() && slip.tonnes() != null && slip.quantity() != null && slip.quantity().signum() > 0
                ? slip.tonnes().multiply(new BigDecimal("1000")).divide(slip.quantity(), 3, java.math.RoundingMode.HALF_UP) : null;
        BigDecimal difference = gross.subtract(expected).setScale(1, java.math.RoundingMode.HALF_UP);
        String reason = upper(reasonIn);
        String note = OperationsAccess.text(noteIn, 300, "The note");
        GrossCheck check = new GrossCheck(expected, difference, tolerance, bagKg, null, null);
        if (!check.outside()) {
            return check; // within tolerance: no reason is kept
        }
        if (reason == null) {
            throw new BusinessRuleException("GROSS_REASON", reg + "'s loaded weight is " + check.describe().replace(".", "")
                    + ": pick why (bags short, extra bags, bag weight off, scale problem or other).");
        }
        if (!GROSS_REASONS.containsKey(reason)) {
            throw new BusinessRuleException("GROSS_REASON", "Pick why the loaded weight is off: bags short, extra bags, bag weight off, scale problem or other.");
        }
        if ("OTHER".equals(reason) && note == null) {
            throw new BusinessRuleException("GROSS_NOTE", "Say in a few words why the loaded weight is off.");
        }
        return new GrossCheck(expected, difference, tolerance, bagKg, reason, note);
    }

    /**
     * The slip a cement truck is weighed on by hand: its open ticket's, else the one it is here for now. A slip the operator
     * typed or scanned must be that one: a used slip is never valid again, and a later booking waits its turn.
     */
    private LoadingApi.Slip slipFor(String reg, TicketView open, String ref) {
        String typed = ref == null || ref.isBlank() ? null : ref.strip();
        LoadingApi.Slip asked = typed == null ? null
                : loading.find(typed).orElseThrow(() -> new BusinessRuleException("UNKNOWN_SLIP", "There is no loading slip " + typed + "."));
        boolean onTicket = open != null && open.slipId() != null;
        LoadingApi.Slip slip = onTicket ? loading.slip(open.slipId()).orElseThrow() : openSlips(reg).stream().findFirst().orElse(null);
        if (asked != null && slip != null && !asked.id().equals(slip.id())) {
            if (onTicket) {
                throw new BusinessRuleException("WRONG_SLIP", reg + " was weighed empty on slip " + slip.slipNo() + ", not " + asked.slipNo() + ".");
            }
            used(asked).ifPresent(why -> {
                throw new BusinessRuleException("USED_SLIP", why);
            });
            throw new BusinessRuleException("NOT_CURRENT", reg + " is here for slip " + slip.slipNo() + " first: " + asked.slipNo() + " comes after it.");
        }
        if (slip != null) {
            return slip;
        }
        if (asked == null) {
            throw new BusinessRuleException("NO_SLIP", "There is no open loading slip for " + reg + ". Send the driver to the sales office.");
        }
        used(asked).ifPresent(why -> {
            throw new BusinessRuleException("USED_SLIP", why);
        });
        return asked; // not this truck's, or no truck named yet: the dispatch check says which
    }

    /** Why a slip can't be weighed on again, if it has been used or cancelled. */
    private Optional<String> used(LoadingApi.Slip s) {
        if ("DISPATCHED".equals(s.status())) {
            return Optional.of("Slip " + s.slipNo() + " was used" + (s.dispatchedAt() != null ? " on " + dayTime(s.dispatchedAt()) : "")
                    + (s.weighbridgeTicket() != null ? " on " + s.weighbridgeTicket() : "") + ": it isn't valid again.");
        }
        return "CANCELLED".equals(s.status()) ? Optional.of("Slip " + s.slipNo() + " was cancelled: it isn't valid.") : Optional.empty();
    }

    /** A cement truck's unfinished tickets on its other slips: closed once it starts the slip it is here for now. */
    private List<TicketView> unfinished(String reg, UUID current) {
        if (current == null) {
            return List.of();
        }
        return jdbc.sql(SELECT + """
                 WHERE t.vehicle_key = :k AND t.voided_at IS NULL AND t.operation = 'DISPATCH' AND t.gross_kg IS NULL AND t.tare_kg IS NOT NULL
                   AND t.slip_id IS NOT NULL AND t.slip_id <> :s
                 ORDER BY t.weighed_at FOR UPDATE OF t""").param("k", OperationsAccess.regKey(reg)).param("s", current).query(TicketView.class).list();
    }

    /** Voids an unfinished ticket the truck left behind on an older slip, and opens that slip again for when it comes for it. */
    private void supersede(TicketView t, CurrentUser u, String ticketNo, LoadingApi.Slip slip) {
        String why = "Superseded: " + t.vehicleReg() + " started slip " + slip.slipNo() + " on " + ticketNo + " without finishing " + t.slipNo() + ".";
        withdraw(t, u, why);
        log(t.id(), "void", why, Map.of("voided", "no"), Map.of("voided", "yes"));
        loading.slip(t.slipId()).filter(s -> "WEIGHED_IN".equals(s.status()) || "LOADED".equals(s.status()))
                .ifPresent(s -> loading.weighInWithdrawn(s.slipNo(), "the truck came back on " + slip.slipNo() + " without finishing it (" + t.ticketNo() + ")."));
        audit.record("weighbridge.ticket_superseded", "weighbridge_ticket", t.id(), Map.of("outcome", t.outcome()), Map.of("voided", why, "by", ticketNo));
    }

    private static final java.time.format.DateTimeFormatter HH_MM = java.time.format.DateTimeFormatter.ofPattern("HH:mm", Locale.UK);
    private static final java.time.format.DateTimeFormatter DAY_TIME = java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy 'at' HH:mm", Locale.UK);

    /** The time a weighing was taken, as the plant says it: 07:42 today, else with its day. */
    private String clockTime(OffsetDateTime at, OffsetDateTime fallback) {
        OffsetDateTime when = at != null ? at : fallback;
        java.time.ZonedDateTime local = when.atZoneSameInstant(clock.zone());
        return local.toLocalDate().equals(clock.today()) ? local.format(HH_MM) : local.format(DAY_TIME);
    }

    private String dayTime(OffsetDateTime at) {
        return at.atZoneSameInstant(clock.zone()).format(DAY_TIME);
    }

    private static String manualBridge(String value) {
        String b = upper(value);
        if (b == null || "BOTH".equals(b)) {
            return null;
        }
        return switch (b) {
            case "ENTRY" -> ENTRY;
            case "EXIT" -> EXIT;
            default -> throw new BusinessRuleException("BAD_BRIDGE", "Choose the entry bridge, the exit bridge or both weights.");
        };
    }

    /* ================================================================ the supervisor's review */

    /** How far a typed loaded weight may be from the expected one before it needs a reason. */
    public Map<String, Object> grossTolerance() {
        access.require(Permission.WEIGHBRIDGE_VIEW, "see the weighbridge settings");
        return Map.of("toleranceKg", settings.decimal(SettingKey.OPS_GROSS_TOLERANCE_KG).abs(), "reasons", GROSS_REASONS);
    }

    /** The plant manager or weighbridge supervisor sets it: 0 to 2,000 kg. */
    @Transactional
    public Map<String, Object> grossTolerance(BigDecimal kg) {
        access.require(Permission.OPERATIONS_APPROVE, "change the loaded-weight tolerance");
        if (kg == null || kg.signum() < 0 || kg.compareTo(new BigDecimal("2000")) > 0) {
            throw new BusinessRuleException("BAD_TOLERANCE", "The tolerance is between 0 and 2,000 kg.");
        }
        settings.update(SettingKey.OPS_GROSS_TOLERANCE_KG.key(), kg.setScale(0, java.math.RoundingMode.HALF_UP).toPlainString());
        return grossTolerance();
    }

    /** Signs off hand-logged tickets, one or a backlog after an outage. A rejection needs a note. Never your own entry. */
    public List<Map<String, Object>> review(Review in) {
        access.require(Permission.OPERATIONS_APPROVE, "review manual entries");
        String decision = upper(in.decision());
        if (!"APPROVED".equals(decision) && !"REJECTED".equals(decision)) {
            throw new BusinessRuleException("BAD_DECISION", "Approve or reject.");
        }
        String note = OperationsAccess.text(in.note(), 500, "The note");
        if ("REJECTED".equals(decision) && (note == null || note.length() < 3)) {
            throw new BusinessRuleException("NOTE_REQUIRED", "Say why the entry is rejected.");
        }
        if (in.ids() == null || in.ids().isEmpty() || in.ids().size() > 200) {
            throw new BusinessRuleException("BAD_BATCH", "Choose between 1 and 200 entries.");
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (UUID id : in.ids()) {
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("id", id);
            TicketView t = jdbc.sql(SELECT + " WHERE t.id = :id FOR UPDATE OF t").param("id", id).query(TicketView.class).optional().orElse(null);
            if (t == null || t.reviewStatus() == null) {
                r.put("ok", false);
                r.put("error", t == null ? "Not found" : "Nothing on it was logged by hand");
            } else if (t.voidedAt() != null) {
                r.put("ok", false);
                r.put("error", t.ticketNo() + " is voided");
            } else if (decision.equals(t.reviewStatus())) {
                r.put("ok", true);
                r.put("unchanged", true);
            } else {
                CurrentUser u;
                try {
                    u = access.approver(t.operatorId());
                } catch (BusinessRuleException e) {
                    r.put("ok", false);
                    r.put("ticketNo", t.ticketNo());
                    r.put("error", "OWN_REQUEST".equals(e.code()) ? "You logged " + t.ticketNo() + ": another supervisor reviews it." : e.getMessage());
                    out.add(r);
                    continue;
                }
                jdbc.sql("""
                        UPDATE weighbridge.tickets SET review_status = :d, reviewed_by = :by, reviewed_name = :name, reviewed_at = now(),
                            review_note = :note, version = version + 1 WHERE id = :id
                        """).param("d", decision).param("by", u.id()).param("name", u.label()).param("note", note).param("id", id).update();
                log(id, "APPROVED".equals(decision) ? "approve" : "reject", note != null ? note : label(decision) + " by " + u.label(),
                        Map.of("review", t.reviewStatus()), Map.of("review", decision));
                r.put("ok", true);
                r.put("ticketNo", t.ticketNo());
                r.put("reviewStatus", decision);
            }
            out.add(r);
        }
        audit.record("weighbridge.manual_review", "weighbridge_ticket", null, null, Map.of("decision", decision, "results", out));
        return out;
    }

    /* ================================================================ void */

    /**
     * Withdraws a wrong manual entry: the row stays, struck through. Its operator may void it while it awaits review; after
     * that, or someone else's, only the supervisor. A received load comes out of the store again. A dispatched truck can't
     * be un-dispatched: correct the ticket instead, so the record of its departure stays whole.
     */
    public TicketView voidTicket(UUID id, String reason) {
        TicketView t = jdbc.sql(SELECT + " WHERE t.id = :id FOR UPDATE OF t").param("id", id).query(TicketView.class).optional()
                .orElseThrow(() -> NotFoundException.of("Weighbridge ticket", id));
        CurrentUser u = access.user();
        mayWithdraw(t, u, "void");
        String why = OperationsAccess.requiredText(reason, 500, "Say why the ticket is voided.");
        if (why.length() < 3) {
            throw new BusinessRuleException("REASON_REQUIRED", "Say why the ticket is voided.");
        }
        if (Set.of("DISPATCHED", "SALES_HOLD").contains(t.outcome())) {
            throw new BusinessRuleException("DISPATCHED", t.vehicleReg() + " was " + ("DISPATCHED".equals(t.outcome()) ? "dispatched" : "weighed out")
                    + " on " + t.ticketNo() + ". Correct the ticket instead: the replacement keeps the record of the truck leaving.");
        }
        withdraw(t, u, why);
        log(id, "void", why, Map.of("voided", "no"), Map.of("voided", "yes"));
        audit.record("weighbridge.ticket_voided", "weighbridge_ticket", id, Map.of("outcome", t.outcome()), Map.of("voided", why));
        return get(id);
    }

    /** The truck broke down at the plant before it was loaded: its unfinished weighing is set aside, whether a scale or a person recorded it. */
    void withdrawnForBreakdown(UUID id, String why) {
        TicketView t = jdbc.sql(SELECT + " WHERE t.id = :id FOR UPDATE OF t").param("id", id).query(TicketView.class).optional()
                .orElseThrow(() -> NotFoundException.of("Weighbridge ticket", id));
        if (t.voidedAt() != null) return;
        if (t.grossKg() != null && t.tareKg() != null) {
            throw new BusinessRuleException("WEIGHED_LOADED", "Weighed loaded on " + t.ticketNo() + ". Resolve it at the weighbridge first.");
        }
        withdraw(t, access.user(), why);
        log(id, "void", why, Map.of("voided", "no"), Map.of("voided", "yes"));
        audit.record("weighbridge.ticket_voided", "weighbridge_ticket", id, Map.of("outcome", t.outcome()), Map.of("voided", why));
    }

    private void mayWithdraw(TicketView t, CurrentUser u, String doing) {
        if (t.reviewStatus() == null) {
            throw new BusinessRuleException("SCALE_TICKET", "Only a manual entry can be " + (doing.equals("void") ? "voided" : "corrected")
                    + ". A ticket from the weighbridge software is the source record.");
        }
        if (t.voidedAt() != null) {
            throw new BusinessRuleException("ALREADY_VOIDED", t.ticketNo() + " is already voided" + (t.correctedBy() != null ? " (corrected by " + t.correctedBy() + ")" : "") + ".");
        }
        // Your own entry is yours to put right, unless a supervisor reviewed it under the old rule.
        boolean own = u.id().equals(t.operatorId())
                && ("PENDING".equals(t.reviewStatus()) || "APPROVED".equals(t.reviewStatus()) && AUTO_APPROVED.equals(t.reviewedName()));
        if (!own) {
            if (!u.has(Permission.OPERATIONS_APPROVE)) {
                throw new BusinessRuleException("NOT_APPROVER", "Only the operations supervisor can " + doing + " " + t.ticketNo()
                        + ": another operator logged it, or a supervisor reviewed it.");
            }
            access.approver(null);
        }
    }

    /** Marks a ticket voided and undoes what it did to the store. */
    private void withdraw(TicketView t, CurrentUser u, String why) {
        jdbc.sql("""
                UPDATE weighbridge.tickets SET voided_at = now(), voided_by = :by, voided_name = :name, void_reason = :r, version = version + 1
                WHERE id = :id AND voided_at IS NULL
                """).param("by", u.id()).param("name", u.label()).param("r", why).param("id", t.id()).update();
        if ("RECEIVED".equals(t.outcome()) && t.itemId() != null && t.receivedKg() != null) {
            inventory.correctReceipt(Ids.newId(), t.ticketNo(), t.itemId(), t.receivedKg().negate().divide(THOUSAND, 3, RoundingMode.HALF_UP),
                    "Ticket " + t.ticketNo() + " voided: " + why);
            if (t.supplierId() != null) {
                supplierDeliveries.voidReceipt(t.id());
                events.publishEvent(new WeighbridgeEvents.MaterialReceiptVoided(t.id(), t.ticketNo(), why));
            }
        }
    }

    /* ================================================================ matching */

    /**
     * Names what a ticket was for when the scale didn't say (the loading slip, or the supplier and material), then lets it do
     * its job. Also retries a ticket sales hadn't cleared, once they have.
     */
    public TicketView match(UUID id, Match in) {
        access.require(Permission.WEIGHBRIDGE_RECORD, "match weighbridge tickets");
        TicketView t = jdbc.sql(SELECT + " WHERE t.id = :id FOR UPDATE OF t").param("id", id).query(TicketView.class).optional()
                .orElseThrow(() -> NotFoundException.of("Weighbridge ticket", id));
        if (t.voidedAt() != null) {
            throw new BusinessRuleException("ALREADY_VOIDED", t.ticketNo() + " is voided.");
        }
        if (!Set.of("UNMATCHED", "NOT_CLEARED", "RECORDED").contains(t.outcome())) {
            throw new BusinessRuleException("ALREADY_DONE", t.ticketNo() + " is " + label(t.outcome()) + ": nothing to match.");
        }
        Match m = in == null ? new Match(null, null, null) : in;
        if (DISPATCH.equals(t.operation()) && m.loadingSlipRef() != null && !m.loadingSlipRef().isBlank()) {
            LoadingApi.Slip slip = loading.find(m.loadingSlipRef().strip())
                    .orElseThrow(() -> new BusinessRuleException("UNKNOWN_SLIP", "There is no loading slip " + m.loadingSlipRef() + "."));
            setSlip(id, slip);
        }
        if (RECEIPT.equals(t.operation()) && (m.supplierId() != null || m.itemCode() != null)) {
            setReceipt(id, m.supplierId() != null ? m.supplierId() : t.supplierId(), m.itemCode() != null ? m.itemCode() : null, true);
        }
        log(id, "match", "Matched by " + access.user().label(), Map.of("outcome", t.outcome()), null);
        post(id);
        return get(id);
    }

    /* ================================================================ what a ticket does */

    /** Sets what the ticket is for from what the scale or the operator gave. */
    private void link(UUID id, String operation, String reg, String slipRef, UUID supplierId, String itemCode, String material, String waybillNo,
                      BigDecimal waybillKg, String appointmentNo) {
        boolean strict = !SCALE.equals(jdbc.sql("SELECT source FROM weighbridge.tickets WHERE id = :id").param("id", id).query(String.class).single());
        fleet.vehicleByReg(reg).ifPresent(v -> jdbc.sql("UPDATE weighbridge.tickets SET vehicle_id = :v WHERE id = :id")
                .param("v", v.id()).param("id", id).update());
        if (DISPATCH.equals(operation)) {
            Optional<LoadingApi.Slip> slip = slipRef != null && !slipRef.isBlank() ? loading.find(slipRef.strip()) : openSlips(reg).stream().findFirst();
            slip.ifPresent(s -> setSlip(id, s));
            return;
        }
        BigDecimal waybill = waybillKg == null ? null : waybillKg.setScale(1, RoundingMode.HALF_UP);
        if (waybill != null && (waybill.signum() <= 0 || waybill.compareTo(MAX_KG) > 0)) {
            if (strict) {
                throw new BusinessRuleException("BAD_WAYBILL", "Enter the waybill weight in kg.");
            }
            waybill = null;
        }
        jdbc.sql("UPDATE weighbridge.tickets SET waybill_no = :w, waybill_kg = :wk, material = :m WHERE id = :id")
                .param("w", OperationsAccess.text(waybillNo, 60, "The waybill number")).param("wk", waybill)
                .param("m", OperationsAccess.text(material, 120, "The material")).param("id", id).update();
        UUID appointment = appointmentNo == null || appointmentNo.isBlank() ? null : jdbc.sql("SELECT id FROM fleet.appointments WHERE appt_no = :n")
                .param("n", appointmentNo.strip()).query(UUID.class).optional().orElse(null);
        if (appointment == null) {
            appointment = fleet.vehicleByReg(reg).flatMap(v -> fleet.pickupOut(v.id()).or(() -> fleet.duePickup(v.id(), clock.now())))
                    .map(FleetApi.Appointment::id).orElse(null);
        }
        if (appointment != null) {
            FleetApi.Appointment a = fleet.appointment(appointment).orElseThrow();
            jdbc.sql("UPDATE weighbridge.tickets SET appointment_id = :a, driver_name = coalesce(driver_name, :d), driver_phone = coalesce(driver_phone, :p) WHERE id = :id")
                    .param("a", a.id()).param("d", a.driverName()).param("p", a.driverPhone()).param("id", id).update();
            setReceipt(id, supplierId != null ? supplierId : a.supplierId(), itemCode != null ? itemCode : a.itemCode(), strict);
        } else {
            setReceipt(id, supplierId, itemCode, strict);
        }
    }

    private void setSlip(UUID id, LoadingApi.Slip s) {
        jdbc.sql("""
                UPDATE weighbridge.tickets SET slip_id = :slip, slip_no = :no, order_no = :order, customer_name = :customer, product = :product,
                    expected_kg = :expected, driver_name = coalesce(driver_name, :driver), driver_phone = coalesce(driver_phone, :phone) WHERE id = :id
                """).param("slip", s.id()).param("no", s.slipNo()).param("order", s.orderNo()).param("customer", s.customerName())
                .param("product", s.product()).param("expected", s.expectedKg()).param("driver", s.driverName()).param("phone", s.driverPhone())
                .param("id", id).update();
    }

    /** {@code strict}: a person chose these, so an unknown one is refused; from the scale it just leaves the ticket to be matched. */
    private void setReceipt(UUID id, UUID supplierId, String itemCode, boolean strict) {
        String supplier = supplierId == null ? null : jdbc.sql("SELECT name FROM payables.suppliers WHERE id = :id AND status = 'ACTIVE'")
                .param("id", supplierId).query(String.class).optional().orElse(null);
        if (supplierId != null && supplier == null) {
            if (strict) {
                throw new BusinessRuleException("UNKNOWN_SUPPLIER", "That supplier is not active.");
            }
            supplierId = null;
        }
        UUID item = null;
        if (itemCode != null && !itemCode.isBlank()) {
            item = inventory.item(itemCode.strip().toUpperCase(Locale.ROOT)).filter(i -> i.active() && "RAW_MATERIAL".equals(i.kind()))
                    .map(InventoryApi.Item::id).orElse(null);
            if (item == null && strict) {
                throw new BusinessRuleException("UNKNOWN_MATERIAL", "There is no raw material " + itemCode + ".");
            }
        }
        jdbc.sql("""
                UPDATE weighbridge.tickets SET supplier_id = coalesce(:s, supplier_id), supplier_name = coalesce(:sn, supplier_name),
                    item_id = coalesce(:i, item_id) WHERE id = :id
                """).param("s", supplierId).param("sn", supplier).param("i", item).param("id", id).update();
    }

    /** Lets the ticket do its job, as far as its weights and links allow. Never throws for the business: it records why not. */
    void post(UUID id) {
        TicketView t = get(id);
        if (t.voidedAt() != null) {
            return;
        }
        if (DISPATCH.equals(t.operation())) {
            postDispatch(t);
        } else {
            postReceipt(t);
        }
    }

    private void postDispatch(TicketView t) {
        if (t.slipId() == null) {
            outcome(t, "UNMATCHED", "No loading slip: match the ticket to the driver's slip.");
            return;
        }
        LoadingApi.Slip slip = loading.slip(t.slipId()).orElseThrow();
        if ("DISPATCHED".equals(slip.status()) || "HELD".equals(slip.status())) {
            String other = jdbc.sql("""
                    SELECT ticket_no FROM weighbridge.tickets WHERE slip_id = :s AND id <> :id AND voided_at IS NULL
                      AND outcome IN ('DISPATCHED', 'SALES_HOLD') ORDER BY weighed_at DESC LIMIT 1
                    """).param("s", slip.id()).param("id", t.id()).query(String.class).optional().orElse(null);
            outcome(t, "RECORDED", "Slip " + slip.slipNo() + " was already " + ("HELD".equals(slip.status()) ? "weighed out and is held" : "dispatched")
                    + (other != null ? " on ticket " + other : "") + ". Check Manual records for a duplicate.");
            return;
        }
        if ("CANCELLED".equals(slip.status())) {
            outcome(t, "NOT_CLEARED", "Slip " + slip.slipNo() + " was cancelled: don't load this truck.");
            return;
        }
        if ("ISSUED".equals(slip.status()) && t.tareKg() == null) {
            outcome(t, "RECORDED", "Waiting for the empty weight.");
            return;
        }
        Optional<String> problem = dispatchable(slip, t.vehicleReg());
        if (problem.isPresent()) {
            outcome(t, "NOT_CLEARED", problem.get());
            return;
        }
        if ("ISSUED".equals(slip.status())) {
            slip = loading.weighedIn(slip.slipNo(), t.vehicleReg(), t.tareKg(), t.ticketNo(), t.tareAt() != null ? t.tareAt() : t.weighedAt());
        }
        followLoad(t.id(), slip);
        if (t.grossKg() == null) {
            outcome(t, "WEIGHED_IN", "Weighed in empty: loading at " + (slip.bagged() && slip.loadingPoint() != null ? "point " + slip.loadingPoint() : "the bay") + ".");
            return;
        }
        if ("WEIGHED_IN".equals(slip.status())) {
            loading.loaded(slip.slipNo(), null); // the full slip, unless packing has already counted fewer bags
        }
        // Weighed out when the loaded weight was taken: at two bridges, not when the ticket began with the empty weight.
        // A loaded weight typed against the expected one is reviewed by the supervisor afterwards: the truck isn't held for it.
        boolean typed = MANUAL.equals(t.grossSource()) && t.expectedGrossKg() != null;
        LoadingApi.WeighOut out = loading.weighedOut(slip.slipNo(), t.grossKg(), t.tareKg(), t.ticketNo(),
                t.grossAt() != null ? t.grossAt() : t.weighedAt(), typed);
        if (out.held()) {
            outcome(t, "SALES_HOLD", out.holdReason());
        } else {
            jdbc.sql("""
                    UPDATE weighbridge.tickets SET outcome = 'DISPATCHED', outcome_note = NULL, dispatched_at = coalesce(:at, now()), invoice_no = :inv,
                        version = version + 1 WHERE id = :id
                    """).param("at", out.slip().dispatchedAt()).param("inv", out.invoiceNo() != null ? out.invoiceNo() : out.slip().invoiceNo())
                    .param("id", t.id()).update();
            log(t.id(), "dispatch", "Dispatched on slip " + slip.slipNo() + " and billed", Map.of("outcome", t.outcome()), Map.of("outcome", "DISPATCHED"));
        }
    }

    /**
     * A truck's open slips, the one the gate let it in on first: that is the slip it is here for, whatever its booking day. A slip
     * it is already part-way through stays first.
     */
    private List<LoadingApi.Slip> openSlips(String reg) {
        List<LoadingApi.Slip> slips = loading.openSlipsForVehicle(reg);
        if (slips.size() < 2 || !"ISSUED".equals(slips.getFirst().status())) {
            return slips;
        }
        Optional<UUID> admitted = jdbc.sql("SELECT slip_id FROM weighbridge.gate_passes WHERE vehicle_key = :k AND status = 'ON_SITE' AND slip_id IS NOT NULL AND broke_down_at IS NULL")
                .param("k", OperationsAccess.regKey(reg)).query(UUID.class).optional();
        if (admitted.isEmpty() || slips.getFirst().id().equals(admitted.get())) {
            return slips;
        }
        List<LoadingApi.Slip> ordered = new ArrayList<>(slips);
        ordered.sort(java.util.Comparator.comparing(s -> !s.id().equals(admitted.get())));
        return ordered;
    }

    /**
     * The truck came in on one of its slips and is weighed on another of its own (the operator or the scale named it): its gate
     * pass follows the load, so the gate checks the papers of what the truck carries. The slip it came in on waits for its next
     * trip. Said on the pass and the ticket.
     */
    private void followLoad(UUID ticketId, LoadingApi.Slip slip) {
        jdbc.sql("""
                SELECT p.id, p.pass_no, p.slip_id FROM weighbridge.tickets t JOIN weighbridge.gate_passes p ON p.id = t.gate_pass_id
                WHERE t.id = :t AND p.status = 'ON_SITE' AND p.slip_id IS NOT NULL AND p.slip_id <> :s
                  AND NOT EXISTS (SELECT 1 FROM weighbridge.gate_passes q WHERE q.slip_id = :s AND q.broke_down_at IS NULL)
                FOR UPDATE OF p""").param("t", ticketId).param("s", slip.id()).query().listOfRows().stream().findFirst().ifPresent(row -> {
            LoadingApi.Slip came = loading.slip((UUID) row.get("slip_id")).orElse(null);
            if (came == null || !"ISSUED".equals(came.status()) || slip.vehicleReg() == null || came.vehicleReg() == null
                    || !OperationsAccess.regKey(slip.vehicleReg()).equals(OperationsAccess.regKey(came.vehicleReg()))) {
                return;
            }
            String note = "Came in on " + came.slipNo() + "; weighed on " + slip.slipNo() + ".";
            jdbc.sql("SELECT set_config('weighbridge.pass_follows_load', 'on', true)").query().singleValue();
            jdbc.sql("""
                    UPDATE weighbridge.gate_passes SET slip_id = :s, slip_no = :no, order_no = :o, party = :c,
                        note = CASE WHEN note IS NULL THEN :n ELSE note || ' ' || :n END WHERE id = :p
                    """).param("s", slip.id()).param("no", slip.slipNo()).param("o", slip.orderNo()).param("c", slip.customerName())
                    .param("n", note).param("p", row.get("id")).update();
            jdbc.sql("SELECT set_config('weighbridge.pass_follows_load', '', true)").query().singleValue();
            log(ticketId, "gate", "Gate pass " + row.get("pass_no") + " moved to slip " + slip.slipNo() + ": the truck came in on " + came.slipNo() + ".", null, null);
            audit.record("gate.pass_follows_load", "gate_pass", (UUID) row.get("id"), Map.of("slip", came.slipNo()), Map.of("slip", slip.slipNo()));
        });
    }

    /** Why the truck on this slip can't be dispatched now, if it can't. Asked before anything moves, so nothing half-happens. */
    private Optional<String> dispatchable(LoadingApi.Slip slip, String reg) {
        if (!"ISSUED".equals(slip.status()) && !"WEIGHED_IN".equals(slip.status()) && !"LOADED".equals(slip.status())) {
            return Optional.of("Slip " + slip.slipNo() + " is " + label(slip.status()) + ".");
        }
        if (slip.vehicleReg() != null && !OperationsAccess.regKey(slip.vehicleReg()).equals(OperationsAccess.regKey(reg))) {
            return Optional.of("Slip " + slip.slipNo() + " is for " + slip.vehicleReg() + ", not " + reg + ".");
        }
        LoadingApi.GateCheck gate = loading.gate(slip.slipNo());
        return gate.mayEnter() ? Optional.empty() : Optional.of("Slip " + slip.slipNo() + ": " + String.join(" ", gate.problems()));
    }

    private void postReceipt(TicketView t) {
        if (t.refusedAt() != null) {
            outcome(t, "REFUSED", "Refused at the warehouse: " + t.refusalReason() + ". It leaves loaded; nothing is received.");
            return;
        }
        var booking = supplierDeliveries.forVisit(t.gatePassId());
        if (booking.isPresent()) {
            var a = booking.get();
            if (!"WEIGHBRIDGE".equals(a.receiveMethod()) || a.itemId() == null) {
                outcome(t, "NOT_CLEARED", "This supplier appointment is a store delivery; Procurement must record its receipt."); return;
            }
            if ((t.supplierId() != null && !a.supplierId().equals(t.supplierId())) || (t.itemId() != null && !a.itemId().equals(t.itemId()))) {
                outcome(t, "UNMATCHED", "Supplier or material differs from appointment " + a.appointmentNo() + " and " + a.poNo() + ". Correct the ticket match."); return;
            }
            jdbc.sql("UPDATE weighbridge.tickets SET supplier_id=:s,supplier_name=:sn,item_id=:i,material=:m,delivery_appointment_id=:a,order_no=:po WHERE id=:id")
                    .param("s",a.supplierId()).param("sn",a.supplierName()).param("i",a.itemId()).param("m",a.description())
                    .param("a",a.id()).param("po",a.poNo()).param("id",t.id()).update();
            t = get(t.id());
        }
        if (t.itemId() == null || (t.supplierId() == null && t.appointmentId() == null)) {
            outcome(t, "UNMATCHED", t.itemId() == null ? "Name the material delivered." : "Name the supplier.");
            return;
        }
        if (t.grossKg() == null) {
            outcome(t, "RECORDED", "Waiting for the loaded weight.");
            return;
        }
        if (t.tareKg() != null && booking.isEmpty() && settings.flag(SettingKey.OPS_SUPPLIER_APPOINTMENTS_REQUIRED) && t.appointmentId() == null) {
            outcome(t, "NOT_CLEARED", "Supplier appointment and gate entry required before stock can be received. The recorded weights are retained."); return;
        }
        if (t.offloadedAt() == null) {
            // The warehouse confirms what went into its bay before the load counts as stock, whichever weight came last.
            outcome(t, "RECORDED", t.tareKg() == null ? "Weighed loaded: waiting for the warehouse to confirm offloading."
                    : "Weighed empty before the warehouse confirmed offloading: it goes into stock once they do.");
            return;
        }
        if (t.tareKg() == null) {
            outcome(t, "RECORDED", "Offloaded" + (t.offloadBay() != null ? " into the " + Offloads.bayName(t.offloadBay()) : "")
                    + ": weigh it empty at the exit bridge.");
            return;
        }
        BigDecimal net = t.netKg();
        BigDecimal tonnes = net.divide(THOUSAND, 3, RoundingMode.HALF_UP);
        if (booking.isPresent()) {
            try { supplierDeliveries.weighed(booking.get().id(), t.id(), tonnes); }
            catch (BusinessRuleException e) { outcome(t, "NOT_CLEARED", e.getMessage()); return; }
        }
        inventory.receive(t.id(), t.ticketNo(), t.itemId(), tonnes, t.weighedAt(),
                (t.supplierName() != null ? t.supplierName() : "Company truck " + t.vehicleReg()) + (t.waybillNo() != null ? ", waybill " + t.waybillNo() : ""));
        if (t.supplierId() != null) {
            // Finance records it as goods received from the supplier, so their bill is matched against what was weighed.
            String code = inventory.item(t.itemId()).map(InventoryApi.Item::code).orElse(null);
            events.publishEvent(new WeighbridgeEvents.MaterialReceived(t.id(), t.ticketNo(), t.supplierId(), code, t.material(), tonnes,
                    t.weighedAt().atZoneSameInstant(clock.zone()).toLocalDate(), t.waybillNo(),
                    booking.map(com.pms.finance.operations.SupplierDeliveryApi.SupplierDeliveryArrival::poNo).orElse(null),
                    booking.map(com.pms.finance.operations.SupplierDeliveryApi.SupplierDeliveryArrival::currency).orElse(null)));
        }
        String note = null;
        if (t.waybillKg() != null) {
            BigDecimal diff = net.subtract(t.waybillKg());
            BigDecimal pct = diff.multiply(new BigDecimal("100")).divide(t.waybillKg(), 2, RoundingMode.HALF_UP);
            if (pct.abs().compareTo(settings.decimal(SettingKey.OPS_WAYBILL_TOLERANCE)) > 0) {
                note = kg(diff.abs()) + (diff.signum() > 0 ? " more" : " less") + " than the waybill (" + pct.abs().toPlainString() + "%).";
            }
        }
        jdbc.sql("""
                UPDATE weighbridge.tickets SET outcome = 'RECEIVED', outcome_note = :note, received_kg = :kg, version = version + 1 WHERE id = :id
                """).param("note", note).param("kg", net).param("id", t.id()).update();
        log(t.id(), "receive", "Received " + kg(net) + " of " + t.material() + " into the store", Map.of("outcome", t.outcome()), Map.of("outcome", "RECEIVED"));
        if (t.appointmentId() != null) {
            fleet.pickupReceived(t.appointmentId(), t.ticketNo(), t.weighedAt());
        }
        if (SCALE.equals(t.source()) && t.vehicleId() != null) {
            fleet.recordTare(t.vehicleId(), t.tareKg(), t.weighedAt());
        }
    }

    private void outcome(TicketView t, String outcome, String note) {
        if (outcome.equals(t.outcome()) && java.util.Objects.equals(note, t.outcomeNote())) {
            return;
        }
        jdbc.sql("UPDATE weighbridge.tickets SET outcome = :o, outcome_note = :n, version = version + 1 WHERE id = :id")
                .param("o", outcome).param("n", note).param("id", t.id()).update();
        if (!"RECORDED".equals(outcome) || !"RECORDED".equals(t.outcome())) {
            String what = label(outcome);
            log(t.id(), "outcome", note != null ? note : Character.toUpperCase(what.charAt(0)) + what.substring(1), Map.of("outcome", t.outcome()), Map.of("outcome", outcome));
        }
    }

    /* ================================================================ sales follows up */

    /** The sales manager released a held truck, or sales dispatched its slip itself. */
    void slipDispatched(UUID slipId) {
        LoadingApi.Slip slip = loading.slip(slipId).orElse(null);
        if (slip == null || !"DISPATCHED".equals(slip.status())) {
            return;
        }
        if (slip.invoiceNo() != null) {
            // Invoiced as it left the gate (or on delivery): the weighing that dispatched it carries the number too.
            jdbc.sql("UPDATE weighbridge.tickets SET invoice_no = :inv, version = version + 1 WHERE slip_id = :s AND voided_at IS NULL AND outcome = 'DISPATCHED' AND invoice_no IS NULL")
                    .param("inv", slip.invoiceNo()).param("s", slipId).update();
        }
        jdbc.sql(SELECT + " WHERE t.slip_id = :s AND t.voided_at IS NULL AND t.outcome IN ('SALES_HOLD', 'WEIGHED_IN') FOR UPDATE OF t")
                .param("s", slipId).query(TicketView.class).list().forEach(t -> {
                    if ("SALES_HOLD".equals(t.outcome())) {
                        jdbc.sql("""
                                UPDATE weighbridge.tickets SET outcome = 'DISPATCHED', outcome_note = 'Released by the sales manager', dispatched_at = :at,
                                    invoice_no = :inv, version = version + 1 WHERE id = :id
                                """).param("at", slip.dispatchedAt()).param("inv", slip.invoiceNo()).param("id", t.id()).update();
                        log(t.id(), "dispatch", "Released by the sales manager and dispatched", Map.of("outcome", "SALES_HOLD"), Map.of("outcome", "DISPATCHED"));
                    } else {
                        outcome(t, "RECORDED", "Sales dispatched slip " + slip.slipNo() + " at its own weight.");
                    }
                });
    }

    /**
     * The sales manager sent a held truck back to reload: its ticket is closed as reloaded and the next weighing comes on a new
     * ticket. Notices arrive after the fact, so the slip itself must still say it is back on the bay: a late notice of the
     * truck's first weigh-in, arriving once it is already held, changes nothing.
     */
    void slipReloaded(UUID slipId) {
        if (loading.slip(slipId).filter(s -> Set.of("WEIGHED_IN", "LOADED").contains(s.status()) && s.grossKg() == null).isEmpty()) {
            return;
        }
        jdbc.sql(SELECT + " WHERE t.slip_id = :s AND t.voided_at IS NULL AND t.outcome = 'SALES_HOLD' FOR UPDATE OF t")
                .param("s", slipId).query(TicketView.class).list()
                .forEach(t -> outcome(t, "RELOADED", "Sent back to reload by the sales manager: the next weighing comes on a new ticket."));
    }

    /* ================================================================ lookups for the screens */

    /**
     * What Manual Entry shows on typing a registration: the truck's last weights (to fill the tare), who drove it and for whom,
     * a company truck's stored empty weight, the loading slip it is here for now (and how many more it has), the unfinished
     * tickets that slip will close, and whether it was weighed in the last 45 minutes.
     */
    @Transactional(readOnly = true)
    public Map<String, Object> truck(String reg) {
        String key = OperationsAccess.regKey(reg);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("reg", reg == null ? null : reg.strip());
        if (key == null || key.length() < 3) {
            return out;
        }
        List<TicketView> recent = jdbc.sql(SELECT + " WHERE t.vehicle_key = :k AND t.voided_at IS NULL ORDER BY t.weighed_at DESC LIMIT 12")
                .param("k", key).query(TicketView.class).list();
        out.put("found", !recent.isEmpty());
        if (!recent.isEmpty()) {
            TicketView last = recent.getFirst();
            out.put("lastSeenAt", last.weighedAt());
            out.put("lastTicketNo", last.ticketNo());
            out.put("lastTare", recent.stream().map(TicketView::tareKg).filter(java.util.Objects::nonNull).findFirst().orElse(null));
            out.put("lastGross", recent.stream().map(TicketView::grossKg).filter(java.util.Objects::nonNull).findFirst().orElse(null));
            out.put("lastDriver", recent.stream().map(TicketView::driverName).filter(java.util.Objects::nonNull).findFirst().orElse(null));
            out.put("lastParty", last.customerName() != null ? last.customerName() : last.supplierName());
            out.put("lastOperation", last.operation());
            out.put("recentTares", recent.stream().map(TicketView::tareKg).filter(java.util.Objects::nonNull).distinct().limit(5).toList());
            out.put("recentGrosses", recent.stream().map(TicketView::grossKg).filter(java.util.Objects::nonNull).distinct().limit(5).toList());
            OffsetDateTime since = clock.now().minusMinutes(DUPLICATE_WARNING_MINUTES);
            recent.stream().filter(t -> t.weighedAt().isAfter(since)).findFirst().ifPresent(t -> {
                Map<String, Object> d = new LinkedHashMap<>();
                d.put("ticketNo", t.ticketNo());
                d.put("source", t.source());
                d.put("weighedAt", t.weighedAt());
                d.put("minutesAgo", Duration.between(t.weighedAt(), clock.now()).toMinutes());
                d.put("netKg", t.netKg());
                out.put("duplicate", d);
            });
        }
        fleet.vehicleByReg(reg).ifPresent(v -> {
            out.put("companyTruck", v);
            fleet.pickupOut(v.id()).or(() -> fleet.duePickup(v.id(), clock.now())).ifPresent(a -> out.put("pickup", a));
        });
        // A supplier's truck Procurement booked: its supplier, material, order and driver come with it.
        supplierBooking(reg).ifPresent(a -> {
            Map<String, Object> b = new LinkedHashMap<>();
            b.put("appointmentNo", a.appointmentNo());
            b.put("poNo", a.poNo());
            b.put("supplierId", a.supplierId());
            b.put("supplierName", a.supplierName());
            b.put("itemCode", a.itemCode());
            b.put("material", a.description());
            b.put("expectedQuantity", a.expectedQuantity());
            b.put("unit", a.unit());
            b.put("receiveMethod", a.receiveMethod());
            b.put("driverName", a.driverName());
            b.put("driverPhone", a.driverPhone());
            b.put("onSite", "ARRIVED".equals(a.status()));
            out.put("supplierDelivery", b);
        });
        // The slip it is here for now, how many more wait behind it, and its unfinished tickets on older slips (closed on the tare).
        List<LoadingApi.Slip> slips = openSlips(reg);
        if (!slips.isEmpty()) {
            LoadingApi.Slip slip = slips.getFirst();
            out.put("cementSlip", slip);
            out.put("gate", loading.gate(slip.slipNo()));
            out.put("moreSlips", slips.size() - 1);
            out.put("bayConfirms", settings.flag(SettingKey.SALES_WEIGHBRIDGE_DISPATCH)); // the loaded weight waits for the loading bay
            List<Map<String, Object>> closing = jdbc.sql("""
                    SELECT ticket_no, slip_no, weighed_at FROM weighbridge.tickets
                    WHERE vehicle_key = :k AND voided_at IS NULL AND operation = 'DISPATCH' AND gross_kg IS NULL AND tare_kg IS NOT NULL
                      AND slip_id IS NOT NULL AND slip_id <> :s ORDER BY weighed_at""").param("k", key).param("s", slip.id()).query().listOfRows();
            if (!closing.isEmpty()) {
                out.put("supersedes", closing);
            }
        }
        // Its weighing still waiting for the other bridge: the second weighing completes it, and the net shows as it is typed.
        jdbc.sql(SELECT + """
                 WHERE t.vehicle_key = :k AND t.voided_at IS NULL AND (t.gross_kg IS NULL) <> (t.tare_kg IS NULL)
                   AND t.weighed_at > :since AND (t.gate_pass_id IS NULL OR gp.status = 'ON_SITE')
                 ORDER BY t.weighed_at DESC LIMIT 1""").param("k", key).param("since", clock.now().minusHours(OPEN_HOURS))
                .query(TicketView.class).optional().ifPresent(t -> {
                    out.put("openTicket", t);
                    // A cement truck's loaded weight follows from its empty weight and its load: the exit bridge logs exactly that.
                    if (!slips.isEmpty() && DISPATCH.equals(t.operation()) && t.grossKg() == null && slips.get(0).id().equals(t.slipId())) {
                        BigDecimal gross = slips.get(0).loadedGrossKg(t.tareKg());
                        if (gross != null) {
                            out.put("loadedGrossKg", gross);
                            out.put("grossToleranceKg", settings.decimal(SettingKey.OPS_GROSS_TOLERANCE_KG).abs());
                            out.put("grossReasons", GROSS_REASONS);
                        }
                    }
                });
        usualTare(reg, null, clock.now()).ifPresent(u -> out.put("usualTare", u));
        return out;
    }

    /** The supplier booking for this truck's visit: the one the gate let it in on, else one still waiting for the gate. */
    private Optional<com.pms.finance.operations.SupplierDeliveryApi.SupplierDeliveryArrival> supplierBooking(String reg) {
        Optional<UUID> pass = jdbc.sql("""
                SELECT id FROM weighbridge.gate_passes WHERE vehicle_key = :k AND status = 'ON_SITE' ORDER BY entered_at DESC LIMIT 1
                """).param("k", OperationsAccess.regKey(reg)).query(UUID.class).optional();
        if (pass.isPresent()) {
            return supplierDeliveries.forVisit(pass.get()).filter(a -> "ARRIVED".equals(a.status()));
        }
        return supplierDeliveries.find(reg).filter(a -> Set.of("SCHEDULED", "AWAITING_EXCEPTION").contains(a.status()));
    }

    /**
     * Manual Entry's slip search as the operator types. A slip still to leave says whether its truck may be loaded now and
     * whether sales has cleared it; one already gone shows when it left, on which ticket, and its invoice.
     */
    @Transactional(readOnly = true)
    public List<SlipMatch> searchSlips(String text) {
        return loading.search(text, 8).stream().map(slip -> {
            if (!Set.of("ISSUED", "WEIGHED_IN", "LOADED", "HELD").contains(slip.status())) {
                return new SlipMatch(slip, false, null, null);
            }
            LoadingApi.GateCheck gate = loading.gate(slip.slipNo());
            return new SlipMatch(slip, gate.mayEnter(), gate.cleared(), gate.problems().isEmpty() ? null : gate.problems().getFirst());
        }).toList();
    }

    /** One slip found by the search: may it be loaded now, has sales cleared it (null once it has left), and the first thing in the way. */
    public record SlipMatch(LoadingApi.Slip slip, boolean ready, Boolean cleared, String problem) {
    }

    /** What the screens show on scanning a loading slip: the slip, whether the truck on it may be dispatched, and its tickets. */
    @Transactional(readOnly = true)
    public Map<String, Object> lookupSlip(String ref) {
        LoadingApi.Slip slip = loading.find(ref).orElseThrow(() -> new NotFoundException("Loading slip " + ref));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("cementSlip", slip);
        out.put("gate", loading.gate(slip.slipNo()));
        out.put("tickets", jdbc.sql(SELECT + " WHERE t.slip_id = :s ORDER BY t.weighed_at DESC").param("s", slip.id()).query(TicketView.class).list());
        return out;
    }

    /* ================================================================ reconciliation and figures */

    /**
     * Manual entries that look like another ticket for the same truck: the weighbridge software coming back after an outage and
     * sending the movements the gate already logged by hand, or two operators logging one truck. Ranked for a person to resolve;
     * nothing is merged or removed.
     */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> duplicates(LocalDate from, LocalDate to, Integer windowMinutes) {
        LocalDate f = from != null ? from : clock.today().minusDays(7);
        LocalDate t = to != null ? to : clock.today();
        int window = Math.min(1440, Math.max(5, windowMinutes == null ? 240 : windowMinutes));
        List<Map<String, Object>> rows = jdbc.sql("""
                SELECT m.id AS manual_id, m.ticket_no AS manual_ticket_no, m.weighed_at AS manual_at, m.vehicle_reg, m.gross_kg AS manual_gross,
                       m.net_kg AS manual_net, m.operator_name, m.reason, m.review_status, o.id AS other_id, o.ticket_no AS other_ticket_no,
                       o.weighed_at AS other_at, o.gross_kg AS other_gross, o.net_kg AS other_net, o.source AS other_source,
                       round(abs(extract(epoch FROM (m.weighed_at - o.weighed_at))) / 60)::int AS minutes_apart
                FROM weighbridge.tickets m
                JOIN weighbridge.tickets o ON o.vehicle_key = m.vehicle_key AND o.id <> m.id AND o.voided_at IS NULL
                     AND abs(extract(epoch FROM (m.weighed_at - o.weighed_at))) <= :window * 60
                     AND (o.source = 'SCALE' OR o.ticket_no > m.ticket_no)
                WHERE m.source = 'MANUAL' AND m.voided_at IS NULL AND m.weighed_at >= :from AND m.weighed_at < :to
                ORDER BY m.weighed_at DESC LIMIT 500
                """).param("window", window).param("from", start(f)).param("to", start(t.plusDays(1))).query().listOfRows();
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> r : rows) {
            Map<String, Object> m = new LinkedHashMap<>(r);
            Boolean net = within((BigDecimal) r.get("manual_net"), (BigDecimal) r.get("other_net"));
            Boolean gross = within((BigDecimal) r.get("manual_gross"), (BigDecimal) r.get("other_gross"));
            int minutes = ((Number) r.get("minutes_apart")).intValue();
            boolean weightMatch = Boolean.TRUE.equals(net) || Boolean.TRUE.equals(gross);
            m.put("confidence", weightMatch && minutes <= 60 ? "high" : weightMatch || minutes <= 30 ? "medium" : "low");
            out.add(m);
        }
        Map<String, Integer> rank = Map.of("high", 0, "medium", 1, "low", 2);
        out.sort((a, b) -> rank.get((String) a.get("confidence")) - rank.get((String) b.get("confidence")) != 0
                ? rank.get((String) a.get("confidence")) - rank.get((String) b.get("confidence"))
                : (Integer) a.get("minutes_apart") - (Integer) b.get("minutes_apart"));
        return out;
    }

    /** Two weights of the same load rarely agree to the kilogram: within 2%, or 500 kg for light loads. */
    private static Boolean within(BigDecimal a, BigDecimal b) {
        if (a == null || b == null) {
            return null;
        }
        BigDecimal tolerance = a.abs().multiply(new BigDecimal("0.02")).max(new BigDecimal("500"));
        return a.subtract(b).abs().compareTo(tolerance) <= 0;
    }

    /** The headline figures of Manual records over a period. */
    @Transactional(readOnly = true)
    public Map<String, Object> manualStats(LocalDate from, LocalDate to) {
        LocalDate f = from != null ? from : clock.today().minusDays(30);
        LocalDate t = to != null ? to : clock.today();
        Map<String, Object> out = new LinkedHashMap<>(jdbc.sql("""
                SELECT count(*) FILTER (WHERE review_status IS NOT NULL) AS total,
                       count(*) AS all_tickets,
                       count(*) FILTER (WHERE review_status IS NOT NULL AND review_status = 'PENDING' AND voided_at IS NULL) AS pending,
                       count(*) FILTER (WHERE review_status IS NOT NULL AND review_status = 'APPROVED' AND voided_at IS NULL) AS approved,
                       count(*) FILTER (WHERE review_status IS NOT NULL AND review_status = 'REJECTED' AND voided_at IS NULL) AS rejected,
                       count(*) FILTER (WHERE review_status IS NOT NULL AND voided_at IS NOT NULL) AS voided,
                       count(*) FILTER (WHERE review_status IS NOT NULL AND has_photo) AS with_photo,
                       coalesce(sum(net_kg) FILTER (WHERE review_status IS NOT NULL AND voided_at IS NULL), 0) AS net_kg,
                       count(DISTINCT operator_id) FILTER (WHERE review_status IS NOT NULL) AS operators
                FROM weighbridge.tickets WHERE weighed_at >= :from AND weighed_at < :to
                """).param("from", start(f)).param("to", start(t.plusDays(1))).query().singleRow());
        long total = ((Number) out.get("total")).longValue();
        long all = ((Number) out.get("all_tickets")).longValue();
        out.put("share_pct", all == 0 ? BigDecimal.ZERO : BigDecimal.valueOf(total * 100.0 / all).setScale(1, RoundingMode.HALF_UP));
        out.put("reasons", jdbc.sql("""
                SELECT split_part(reason, ':', 1) AS label, count(*) AS n FROM weighbridge.tickets
                WHERE review_status IS NOT NULL AND reason IS NOT NULL AND weighed_at >= :from AND weighed_at < :to GROUP BY 1 ORDER BY n DESC
                """).param("from", start(f)).param("to", start(t.plusDays(1))).query().listOfRows());
        out.put("operators_top", jdbc.sql("""
                SELECT operator_name AS label, count(*) AS n FROM weighbridge.tickets
                WHERE review_status IS NOT NULL AND weighed_at >= :from AND weighed_at < :to GROUP BY 1 ORDER BY n DESC LIMIT 5
                """).param("from", start(f)).param("to", start(t.plusDays(1))).query().listOfRows());
        out.put("pending_all", jdbc.sql("SELECT count(*) FROM weighbridge.tickets WHERE review_status IS NOT NULL AND review_status = 'PENDING' AND voided_at IS NULL")
                .query(Long.class).single());
        return out;
    }

    /**
     * The live figures for the weighbridge screens: today so far against the same time yesterday, hour by hour, and what is
     * waiting on someone.
     */
    @Transactional(readOnly = true)
    public Map<String, Object> summary() {
        OffsetDateTime now = clock.now();
        OffsetDateTime today = start(clock.today());
        OffsetDateTime yesterday = start(clock.today().minusDays(1));
        OffsetDateTime sameTimeYesterday = now.minusDays(1);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("today", figures(today, now));
        out.put("yesterday", figures(yesterday, sameTimeYesterday));
        List<Map<String, Object>> hours = jdbc.sql("""
                SELECT h AS hour,
                       count(t.id) AS tickets,
                       coalesce(sum(t.net_kg) FILTER (WHERE t.outcome = 'DISPATCHED'), 0) AS dispatched_kg,
                       coalesce(sum(t.received_kg) FILTER (WHERE t.outcome = 'RECEIVED'), 0) AS received_kg,
                       count(t.id) FILTER (WHERE t.source = 'MANUAL') AS manual
                FROM generate_series(0, 23) h
                LEFT JOIN weighbridge.tickets t ON t.voided_at IS NULL AND t.weighed_at >= :from AND t.weighed_at < :to
                     AND extract(hour FROM t.weighed_at AT TIME ZONE :zone) = h
                GROUP BY h ORDER BY h
                """).param("from", today).param("to", today.plusDays(1)).param("zone", clock.zone().getId()).query().listOfRows();
        out.put("hours", hours);
        out.put("waiting", jdbc.sql("""
                SELECT count(*) FILTER (WHERE review_status = 'PENDING') AS review,
                       count(*) FILTER (WHERE outcome = 'SALES_HOLD') AS sales_hold,
                       count(*) FILTER (WHERE outcome IN ('UNMATCHED', 'NOT_CLEARED')) AS unmatched,
                       count(*) FILTER (WHERE outcome = 'WEIGHED_IN') AS weighed_in,
                       count(*) FILTER (WHERE (gross_kg IS NULL) <> (tare_kg IS NULL) AND refused_at IS NULL AND weighed_at >= :from) AS one_weight
                FROM weighbridge.tickets WHERE voided_at IS NULL
                """).param("from", now.minusDays(2)).query().singleRow());
        out.put("dispatchedToday", jdbc.sql("""
                SELECT coalesce(product, 'Cement') AS name, count(*) AS trucks, sum(net_kg) AS kg FROM weighbridge.tickets
                WHERE outcome = 'DISPATCHED' AND voided_at IS NULL AND weighed_at >= :from GROUP BY 1 ORDER BY 1
                """).param("from", today).query().listOfRows());
        out.put("receivedToday", jdbc.sql("""
                SELECT coalesce(i.name, t.material, 'Material') AS name, count(*) AS trucks, sum(t.received_kg) AS kg FROM weighbridge.tickets t
                LEFT JOIN inventory.items i ON i.id = t.item_id
                WHERE t.outcome = 'RECEIVED' AND t.voided_at IS NULL AND t.weighed_at >= :from GROUP BY 1 ORDER BY 1
                """).param("from", today).query().listOfRows());
        out.put("lastScaleTicketAt", jdbc.sql("SELECT max(created_at) FROM weighbridge.tickets WHERE source = 'SCALE'").query(OffsetDateTime.class).optional().orElse(null));
        return out;
    }

    private Map<String, Object> figures(OffsetDateTime from, OffsetDateTime to) {
        return jdbc.sql("""
                SELECT count(*) AS tickets,
                       count(*) FILTER (WHERE source = 'MANUAL') AS manual,
                       count(*) FILTER (WHERE source = 'SCALE') AS scale,
                       count(*) FILTER (WHERE outcome = 'DISPATCHED') AS dispatched_trucks,
                       coalesce(sum(net_kg) FILTER (WHERE outcome = 'DISPATCHED'), 0) AS dispatched_kg,
                       count(*) FILTER (WHERE outcome = 'RECEIVED') AS received_trucks,
                       coalesce(sum(received_kg) FILTER (WHERE outcome = 'RECEIVED'), 0) AS received_kg
                FROM weighbridge.tickets WHERE voided_at IS NULL AND weighed_at >= :from AND weighed_at < :to
                """).param("from", from).param("to", to).query().singleRow();
    }

    /** Weighings waiting for their second weight, oldest first: the exit bridge's queue for cement, the entry's for company trips. */
    @Transactional(readOnly = true)
    List<TicketView> waitingForSecondWeight() {
        return jdbc.sql(SELECT + """
                 WHERE t.voided_at IS NULL AND (t.gross_kg IS NULL) <> (t.tare_kg IS NULL) AND t.weighed_at > :since
                   AND (t.gate_pass_id IS NULL OR gp.status = 'ON_SITE')
                 ORDER BY t.weighed_at""").param("since", clock.now().minusHours(OPEN_HOURS)).query(TicketView.class).list();
    }

    /** Tickets with one weight for longer than the plant allows, not yet alerted: a truck that may have left unweighed. */
    @Transactional(readOnly = true)
    List<TicketView> overdue() {
        int hours = settings.integer(SettingKey.OPS_SUPPLIER_TICKET_HOURS);
        return jdbc.sql(SELECT + """
                 WHERE t.voided_at IS NULL AND t.alerted_at IS NULL AND (t.gross_kg IS NULL) <> (t.tare_kg IS NULL) AND t.refused_at IS NULL
                   AND t.weighed_at < :before AND t.weighed_at > :since ORDER BY t.weighed_at""")
                .param("before", clock.now().minusHours(hours)).param("since", clock.now().minusDays(7)).query(TicketView.class).list();
    }

    void alerted(UUID id) {
        jdbc.sql("UPDATE weighbridge.tickets SET alerted_at = now() WHERE id = :id").param("id", id).update();
    }

    /* ================================================================ rules and helpers */

    private void insertBase(UUID id, String no, String source, String operation, OffsetDateTime at, String reg, BigDecimal gross, BigDecimal tare,
                            String status, String bridge, String scaleName, String driver, String phone, String trailer, String operatorId,
                            String operatorName, String reason, String supervisor, String clientRef, boolean duplicateAck) {
        // A bridge is known for the weight it takes; with both weights at once, the other's bridge is not said.
        String grossBridge = gross != null && bridge != null && loadedAt(operation, bridge) ? bridge : null;
        String tareBridge = tare != null && bridge != null && !loadedAt(operation, bridge) ? bridge : null;
        String by = OperationsAccess.text(operatorName, 120, "The operator");
        jdbc.sql("""
                INSERT INTO weighbridge.tickets (id, ticket_no, source, operation, weighed_at, vehicle_reg, gross_kg, tare_kg, status, scale_name,
                    driver_name, driver_phone, trailer_no, operator_id, operator_name, reason, supervisor, client_ref, duplicate_ack, review_status,
                    gross_at, gross_bridge, gross_by, gross_source, tare_at, tare_bridge, tare_by, tare_source)
                VALUES (:id, :no, :source, :op, :at, :reg, :gross, :tare, :status, :scale, :driver, :phone, :trailer, :opId, :opName, :reason,
                    :supervisor, :ref, :dup, :review,
                    CASE WHEN CAST(:gross AS numeric) IS NULL THEN NULL ELSE CAST(:at AS timestamptz) END, :gb,
                    CASE WHEN CAST(:gross AS numeric) IS NULL THEN NULL ELSE CAST(:by AS text) END,
                    CASE WHEN CAST(:gross AS numeric) IS NULL THEN NULL ELSE CAST(:source AS text) END,
                    CASE WHEN CAST(:tare AS numeric) IS NULL THEN NULL ELSE CAST(:at AS timestamptz) END, :tb,
                    CASE WHEN CAST(:tare AS numeric) IS NULL THEN NULL ELSE CAST(:by AS text) END,
                    CASE WHEN CAST(:tare AS numeric) IS NULL THEN NULL ELSE CAST(:source AS text) END)
                """).param("gb", grossBridge).param("tb", tareBridge).param("by", by)
                .param("id", id).param("no", no).param("source", source).param("op", operation).param("at", at).param("reg", reg)
                .param("gross", gross).param("tare", tare).param("status", status).param("scale", OperationsAccess.text(scaleName, 60, "The scale"))
                .param("driver", OperationsAccess.text(driver, 120, "The driver")).param("phone", OperationsAccess.text(phone, 20, "The phone"))
                .param("trailer", OperationsAccess.text(trailer, 30, "The trailer")).param("opId", operatorId)
                .param("opName", OperationsAccess.text(operatorName, 120, "The operator")).param("reason", reason).param("supervisor", supervisor)
                .param("ref", clientRef).param("dup", duplicateAck).param("review", MANUAL.equals(source) ? "PENDING" : null).update();
    }

    /** The seals and the driver's licence the waybill carries, recorded before it is first printed. */
    void waybillDetails(UUID id, String sealNos, String driverLicence) {
        TicketView t = get(id);
        if (java.util.Objects.equals(t.sealNos(), sealNos) && java.util.Objects.equals(t.driverLicence(), driverLicence)) {
            return;
        }
        jdbc.sql("UPDATE weighbridge.tickets SET seal_nos = :s, driver_licence = :l, version = version + 1 WHERE id = :id")
                .param("s", sealNos).param("l", driverLicence).param("id", id).update();
        Map<String, Object> before = new java.util.HashMap<>(), after = new java.util.HashMap<>();
        before.put("sealNos", t.sealNos()); before.put("driverLicence", t.driverLicence());
        after.put("sealNos", sealNos); after.put("driverLicence", driverLicence);
        log(id, "waybill_details", "Seals and driver's licence for the waybill", before, after);
    }

    void log(UUID ticketId, String action, String message, Object before, Object after) {
        CurrentUser u = access.user();
        jdbc.sql("""
                INSERT INTO weighbridge.ticket_logs (ticket_id, ticket_no, action, actor_id, actor_name, message, before_json, after_json)
                SELECT id, ticket_no, :action, :actor, :name, :msg, CAST(:before AS jsonb), CAST(:after AS jsonb) FROM weighbridge.tickets WHERE id = :id
                """).param("action", action).param("actor", u.id()).param("name", u.label())
                .param("msg", message == null ? null : message.length() > 500 ? message.substring(0, 500) : message)
                .param("before", before == null ? null : json.write(before)).param("after", after == null ? null : json.write(after))
                .param("id", ticketId).update();
    }

    private static Map<String, Object> weights(BigDecimal gross, BigDecimal tare) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("gross", gross);
        m.put("tare", tare);
        m.put("net", gross != null && tare != null ? gross.subtract(tare) : null);
        return m;
    }

    private static String registration(String value) {
        String reg = OperationsAccess.requiredText(value, 20, "Enter the truck's registration.");
        if (!REG.matcher(reg).matches()) {
            throw new BusinessRuleException("BAD_REG", "Enter the registration as on the plate, for example GR 4410-24.");
        }
        return reg.toUpperCase(Locale.ROOT);
    }

    private static String operation(String value) {
        String op = upper(value);
        if (op != null && Set.of("CEMENT_DISPATCH", "EXPORT", "OUT").contains(op)) {
            op = DISPATCH;
        } else if (op != null && Set.of("SUPPLIER_RECEIPT", "COMPANY_COLLECTION", "IMPORT", "IN").contains(op)) {
            op = RECEIPT;
        }
        if (!DISPATCH.equals(op) && !RECEIPT.equals(op)) {
            throw new BusinessRuleException("BAD_OPERATION", "Say whether the truck is taking cement out (DISPATCH) or bringing material in (RECEIPT).");
        }
        return op;
    }

    private static String scaleStatus(String value) {
        String s = upper(value);
        return s == null ? "PENDING" : switch (s) {
            case "PENDING", "EXITED", "FLAGGED" -> s;
            default -> throw new BusinessRuleException("BAD_STATUS", "The status is Pending, Exited or Flagged.");
        };
    }

    /** No reason is asked for; one that is given must still be one of the old form's. */
    private static String reason(String value) {
        String r = OperationsAccess.text(value, 300, "The reason");
        if (r == null) {
            return null;
        }
        String category = r.split(":")[0].strip();
        if (!REASONS.contains(category)) {
            throw new BusinessRuleException("BAD_REASON", "Choose a reason: " + String.join(", ", REASONS) + ".");
        }
        if ("Other".equals(category) && r.replaceFirst("^Other:?", "").isBlank()) {
            throw new BusinessRuleException("REASON_DETAIL", "Say what happened.");
        }
        return r;
    }

    private static BigDecimal weight(BigDecimal kg, String which) {
        if (kg == null) {
            throw new BusinessRuleException("WEIGHT_REQUIRED", "Enter the " + which + " weight in kg.");
        }
        BigDecimal w = optionalWeight(kg);
        return w;
    }

    private static BigDecimal optionalWeight(BigDecimal kg) {
        if (kg == null) {
            return null;
        }
        if (kg.compareTo(MIN_KG) < 0 || kg.compareTo(MAX_KG) > 0 || kg.stripTrailingZeros().scale() > 1) {
            throw new BusinessRuleException("BAD_WEIGHT", "A weight is between 500 and 150,000 kg, to 0.1 kg.");
        }
        return kg.setScale(1, RoundingMode.HALF_UP);
    }

    private static void checkPair(BigDecimal gross, BigDecimal tare) {
        if (gross != null && tare != null && gross.compareTo(tare) <= 0) {
            throw new BusinessRuleException("GROSS_NOT_ABOVE_TARE", "The gross (loaded) weight must be more than the tare (empty) weight.");
        }
    }

    private OffsetDateTime scaleTime(OffsetDateTime given) {
        OffsetDateTime now = clock.now();
        if (given == null) {
            return now;
        }
        if (given.isAfter(now.plusMinutes(5)) || given.isBefore(now.minusDays(30))) {
            throw new BusinessRuleException("BAD_TIME", "The ticket time is out of range; check the weighbridge PC's clock.");
        }
        notInClosedMonth(given);
        return given;
    }

    /** A weighing, and so the waybill and invoice built on it, is never dated into a month finance has closed. */
    private void notInClosedMonth(OffsetDateTime at) {
        java.time.LocalDate day = at.atZoneSameInstant(clock.zone()).toLocalDate();
        if (day.withDayOfMonth(1).isBefore(clock.today().withDayOfMonth(1))
                && jdbc.sql("SELECT count(*) FROM ledger.fiscal_periods WHERE starts_on <= :d AND ends_on >= :d AND status = 'CLOSED'")
                        .param("d", day).query(Long.class).single() > 0) {
            throw new BusinessRuleException("PERIOD_CLOSED", day.getMonth().getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.UK)
                    + " " + day.getYear() + " is closed: a weighing can't be dated into it. Log it with today's time.");
        }
    }

    /** An entry queued on a tablet while offline keeps the time it was logged; up to a week back. */
    private OffsetDateTime manualTime(OffsetDateTime given) {
        OffsetDateTime now = clock.now();
        if (given == null || given.isAfter(now)) {
            return now;
        }
        if (given.isBefore(now.minusDays(7))) {
            throw new BusinessRuleException("BAD_TIME", "This entry was queued more than a week ago. Log it again with today's details.");
        }
        notInClosedMonth(given);
        return given;
    }

    private UUID supplierByCode(String code) {
        if (code == null || code.isBlank()) {
            return null;
        }
        return jdbc.sql("SELECT id FROM payables.suppliers WHERE code = :c AND status = 'ACTIVE'").param("c", code.strip())
                .query(UUID.class).optional().orElse(null);
    }

    private static Photo photo(String base64, String name) {
        if (base64 == null || base64.isBlank()) {
            return null;
        }
        String data = base64.strip();
        String type = "image/jpeg";
        if (data.startsWith("data:")) {
            int comma = data.indexOf(',');
            if (comma < 0) {
                throw new BusinessRuleException("BAD_PHOTO", "The photo could not be read.");
            }
            type = data.substring(5, data.indexOf(';') > 0 ? data.indexOf(';') : comma).toLowerCase(Locale.ROOT);
            data = data.substring(comma + 1);
        }
        if (!PHOTO_TYPES.contains(type)) {
            throw new BusinessRuleException("BAD_PHOTO", "The photo must be a JPEG, PNG or WebP image.");
        }
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(data);
        } catch (IllegalArgumentException e) {
            throw new BusinessRuleException("BAD_PHOTO", "The photo could not be read.");
        }
        if (bytes.length == 0 || bytes.length > 5 * 1024 * 1024) {
            throw new BusinessRuleException("PHOTO_TOO_BIG", "The photo must be under 5 MB.");
        }
        com.pms.finance.platform.files.FileGuard.check(null, bytes, PHOTO_TYPES, 5L * 1024 * 1024);
        String file = OperationsAccess.text(name, 120, "The photo name");
        return new Photo(file != null ? file : "evidence." + type.substring(6), type, bytes);
    }

    private OffsetDateTime start(LocalDate d) {
        return d.atStartOfDay(clock.zone()).toOffsetDateTime();
    }

    static String kg(BigDecimal v) {
        return v == null ? "—" : String.format(Locale.UK, "%,.0f kg", v);
    }

    static String label(String status) {
        return status == null ? "" : status.toLowerCase(Locale.ROOT).replace('_', ' ');
    }

    private static String upper(String s) {
        return s == null || s.isBlank() || "ALL".equalsIgnoreCase(s.strip()) ? null : s.strip().toUpperCase(Locale.ROOT);
    }

    /* ================================================================ shapes */

    public record Filter(String q, String operation, String source, String outcome, String review, LocalDate from, LocalDate to, Boolean includeVoided) {
    }

    /** A ticket as the weighbridge software sends it, SmartPort-style; {@code date} is the software's own weighing time. */
    public record ScaleTicket(String ticketNo, OffsetDateTime date, String vehicleReg, String operation, BigDecimal gross, BigDecimal tare,
                              String status, String loadingSlipRef, String supplierCode, String itemCode, String material, String waybillNo,
                              BigDecimal waybillKg, String appointmentNo, String driver, String driverPhone, String trailerNo, String scaleName,
                              String operator, String bridge) {

        /** Without naming the bridge: the scale's name says, or it is a single weighbridge that weighs both ways. */
        public ScaleTicket(String ticketNo, OffsetDateTime date, String vehicleReg, String operation, BigDecimal gross, BigDecimal tare,
                           String status, String loadingSlipRef, String supplierCode, String itemCode, String material, String waybillNo,
                           BigDecimal waybillKg, String appointmentNo, String driver, String driverPhone, String trailerNo, String scaleName,
                           String operator) {
            this(ticketNo, date, vehicleReg, operation, gross, tare, status, loadingSlipRef, supplierCode, itemCode, material, waybillNo, waybillKg,
                    appointmentNo, driver, driverPhone, trailerNo, scaleName, operator, null);
        }
    }

    /**
     * A ticket logged by hand. {@code clientRef} makes an entry queued offline count once; {@code capturedAt} is when it was
     * logged. {@code bridge} ENTRY or EXIT logs one weighing at that bridge; empty, both weights.
     */
    public record ManualEntry(String vehicleReg, String operation, BigDecimal grossKg, BigDecimal tareKg, String loadingSlipRef, UUID supplierId,
                              String itemCode, String waybillNo, BigDecimal waybillKg, String driverName, String driverPhone, String trailerNo,
                              String reason, String supervisor, String photoBase64, String photoName, String correctsTicketNo,
                              Boolean duplicateAck, String clientRef, OffsetDateTime capturedAt, String bridge, String grossReason,
                              String grossNote) {

        /** One weighing at a bridge, with no reason for a loaded weight off the expected. */
        public ManualEntry(String vehicleReg, String operation, BigDecimal grossKg, BigDecimal tareKg, String loadingSlipRef, UUID supplierId,
                           String itemCode, String waybillNo, BigDecimal waybillKg, String driverName, String driverPhone, String trailerNo,
                           String reason, String supervisor, String photoBase64, String photoName, String correctsTicketNo,
                           Boolean duplicateAck, String clientRef, OffsetDateTime capturedAt, String bridge) {
            this(vehicleReg, operation, grossKg, tareKg, loadingSlipRef, supplierId, itemCode, waybillNo, waybillKg, driverName, driverPhone, trailerNo,
                    reason, supervisor, photoBase64, photoName, correctsTicketNo, duplicateAck, clientRef, capturedAt, bridge, null, null);
        }

        /** Both weights at once. */
        public ManualEntry(String vehicleReg, String operation, BigDecimal grossKg, BigDecimal tareKg, String loadingSlipRef, UUID supplierId,
                           String itemCode, String waybillNo, BigDecimal waybillKg, String driverName, String driverPhone, String trailerNo,
                           String reason, String supervisor, String photoBase64, String photoName, String correctsTicketNo,
                           Boolean duplicateAck, String clientRef, OffsetDateTime capturedAt) {
            this(vehicleReg, operation, grossKg, tareKg, loadingSlipRef, supplierId, itemCode, waybillNo, waybillKg, driverName, driverPhone, trailerNo,
                    reason, supervisor, photoBase64, photoName, correctsTicketNo, duplicateAck, clientRef, capturedAt, null);
        }
    }

    public record Review(List<UUID> ids, String decision, String note) {
    }

    public record Match(String loadingSlipRef, UUID supplierId, String itemCode) {
    }

    public record Photo(String fileName, String contentType, byte[] bytes) {
    }

    public record TicketView(UUID id, String ticketNo, String source, String operation, OffsetDateTime weighedAt, String vehicleReg, UUID vehicleId,
                             BigDecimal grossKg, BigDecimal tareKg, BigDecimal netKg, String status, String scaleName, UUID slipId, String slipNo,
                             String orderNo, String customerName, String product, BigDecimal expectedKg, UUID supplierId, String supplierName,
                             UUID itemId, String material, String waybillNo, BigDecimal waybillKg, UUID appointmentId, String apptNo,
                             String driverName, String driverPhone, String trailerNo, String sealNos, String driverLicence, String outcome, String outcomeNote,
                             OffsetDateTime dispatchedAt, String invoiceNo, BigDecimal receivedKg, String operatorId, String operatorName,
                             String reason, String supervisor, boolean duplicateAck, boolean hasPhoto, String reviewStatus, String reviewedName,
                             OffsetDateTime reviewedAt, String reviewNote, OffsetDateTime voidedAt, String voidedName, String voidReason,
                             String correctsTicketNo, String correctedBy, BigDecimal waybillDiffKg, int version, OffsetDateTime createdAt,
                             OffsetDateTime updatedAt, String tareBridge, OffsetDateTime tareAt, String tareBy, String tareSource,
                             String grossBridge, OffsetDateTime grossAt, String grossBy, String grossSource, String secondTicketNo,
                             UUID gatePassId, String gatePassNo, String gatePassStatus, BigDecimal usualTareKg, String tareNote, String gateNote,
                             OffsetDateTime offloadedAt, String offloadedName, String offloadBay, String offloadNote, OffsetDateTime refusedAt,
                             String refusedName, String refusalReason, BigDecimal expectedGrossKg, BigDecimal grossDifferenceKg,
                             String grossReason, String grossNote) {
    }
}
