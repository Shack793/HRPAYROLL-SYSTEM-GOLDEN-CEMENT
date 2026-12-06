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
 * dispatched and billed on the loaded one, or held for the sales manager when it is off the slip. A receipt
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
    /** Same as the Manual Entry form: the reasons a ticket is logged by hand, and the evidence each needs. */
    static final List<String> REASONS = List.of("Scale down", "Camera failure", "Weighbridge software offline", "Other");
    /** Two weighings of the same truck this close together are worth a second look before logging another. */
    static final int DUPLICATE_WARNING_MINUTES = 45;

    private static final String SELECT = """
            SELECT t.id, t.ticket_no, t.source, t.operation, t.weighed_at, t.vehicle_reg, t.vehicle_id, t.gross_kg, t.tare_kg, t.net_kg,
                   t.status, t.scale_name, t.slip_id, t.slip_no, t.order_no, t.customer_name, t.product, t.expected_kg, t.supplier_id,
                   t.supplier_name, t.item_id, coalesce(i.name, t.material) AS material, t.waybill_no, t.waybill_kg, t.appointment_id,
                   a.appt_no, t.driver_name, t.driver_phone, t.trailer_no, t.seal_nos, t.driver_licence, t.outcome, t.outcome_note, t.dispatched_at,
                   coalesce(t.invoice_no, ls.invoice_no) AS invoice_no, t.received_kg, t.operator_id, t.operator_name, t.reason,
                   t.supervisor, t.duplicate_ack, t.has_photo, t.review_status, t.reviewed_name, t.reviewed_at, t.review_note,
                   t.voided_at, t.voided_name, t.void_reason, t.corrects_ticket_no, t.corrected_by,
                   t.net_kg - t.waybill_kg AS waybill_diff_kg, t.version, t.created_at, t.updated_at
            FROM weighbridge.tickets t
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
    private final Json json;
    private final org.springframework.context.ApplicationEventPublisher events;

    Tickets(JdbcClient jdbc, FleetApi fleet, InventoryApi inventory, LoadingApi loading, NumberSeries numbers, AuditService audit,
            FinanceClock clock, OperationsAccess access, SettingsService settings, Json json,
            org.springframework.context.ApplicationEventPublisher events) {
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
                   AND (CAST(:source AS text) IS NULL OR t.source = :source)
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
     * weight that was missing and updates the software's status. A recorded weight that comes back different is refused:
     * the record stands, and the software issues a new ticket.
     */
    public TicketView ingest(ScaleTicket in) {
        String no = OperationsAccess.requiredText(in.ticketNo(), 64, "Send the weighbridge software's ticket number.");
        if (!TICKET_NO.matcher(no).matches()) {
            throw new BusinessRuleException("BAD_TICKET_NO", "A ticket number is letters, digits, dots, dashes or slashes.");
        }
        BigDecimal gross = optionalWeight(in.gross());
        BigDecimal tare = optionalWeight(in.tare());
        String status = scaleStatus(in.status());
        String vehicle=jdbc.sql("SELECT vehicle_reg FROM weighbridge.tickets WHERE ticket_no=:no").param("no",no).query(String.class).optional()
            .orElseGet(()->registration(in.vehicleReg()));
        Gate.lockVehicle(jdbc,vehicle);
        Optional<UUID> existing = jdbc.sql("SELECT id FROM weighbridge.tickets WHERE ticket_no = :no FOR UPDATE").param("no", no)
                .query(UUID.class).optional();
        if (existing.isPresent()) {
            TicketView ticket = update(existing.get(), in, gross, tare, status);
            jdbc.sql("UPDATE weighbridge.tickets SET last_imported_at = clock_timestamp() WHERE id = :id").param("id", ticket.id()).update();
            return get(ticket.id());
        }
        String reg = registration(in.vehicleReg());
        String operation = operation(in.operation());
        if (gross == null && tare == null) {
            throw new BusinessRuleException("NO_WEIGHT", "A ticket needs at least one weight.");
        }
        checkPair(gross, tare);
        OffsetDateTime at = scaleTime(in.date());
        UUID id = Ids.newId();
        insertBase(id, no, SCALE, operation, at, reg, gross, tare, status, in.scaleName(), in.driver(), in.driverPhone(), in.trailerNo(),
                null, in.operator(), null, null, null, false);
        jdbc.sql("UPDATE weighbridge.tickets SET raw = CAST(:raw AS jsonb), last_imported_at = clock_timestamp() WHERE id = :id").param("raw", json.write(in)).param("id", id).update();
        link(id, operation, reg, in.loadingSlipRef(), supplierByCode(in.supplierCode()), in.itemCode(), in.material(), in.waybillNo(),
                in.waybillKg(), in.appointmentNo());
        log(id, "create", "From the weighbridge software" + (in.scaleName() != null ? " (" + in.scaleName() + ")" : ""), null,
                weights(gross, tare));
        post(id);
        return get(id);
    }

    private TicketView update(UUID id, ScaleTicket in, BigDecimal gross, BigDecimal tare, String status) {
        TicketView t = get(id);
        if (!SCALE.equals(t.source())) {
            throw new ConflictException("Ticket " + t.ticketNo() + " is a manual entry: the weighbridge software can't change it.");
        }
        if ((gross != null && t.grossKg() != null && gross.compareTo(t.grossKg()) != 0)
                || (tare != null && t.tareKg() != null && tare.compareTo(t.tareKg()) != 0)) {
            throw new ConflictException("Ticket " + t.ticketNo() + " already has " + kg(t.grossKg()) + " gross and " + kg(t.tareKg())
                    + " tare. Recorded weights never change: issue a new ticket.");
        }
        BigDecimal g = t.grossKg() != null ? t.grossKg() : gross;
        BigDecimal ta = t.tareKg() != null ? t.tareKg() : tare;
        checkPair(g, ta);
        boolean newWeight = (t.grossKg() == null && gross != null) || (t.tareKg() == null && tare != null);
        if (!newWeight && status.equals(t.status())) {
            return t; // sent again
        }
        jdbc.sql("UPDATE weighbridge.tickets SET gross_kg = :g, tare_kg = :t, status = :s, version = version + 1 WHERE id = :id")
                .param("g", g).param("t", ta).param("s", status).param("id", id).update();
        if (t.voidedAt() == null && t.slipId() == null && t.supplierId() == null && t.itemId() == null) {
            link(id, t.operation(), t.vehicleReg(), in.loadingSlipRef(), supplierByCode(in.supplierCode()), in.itemCode(), in.material(),
                    in.waybillNo(), in.waybillKg(), in.appointmentNo());
        }
        log(id, newWeight ? "weight" : "status", newWeight ? "Second weight from the weighbridge software" : "Weighbridge software: " + label(status),
                Map.of("gross", String.valueOf(t.grossKg()), "tare", String.valueOf(t.tareKg()), "status", t.status()),
                Map.of("gross", String.valueOf(g), "tare", String.valueOf(ta), "status", status));
        if (newWeight && t.voidedAt() == null) {
            post(id);
        }
        return get(id);
    }

    /* ================================================================ manual entry */

    /**
     * A ticket logged by hand: both weights, the reason, and evidence where the reason needs it. It takes effect at once (the
     * truck is dispatched or the material received) and waits for the supervisor's review. With {@code correctsTicketNo} it
     * replaces a wrong manual entry, which is voided in the same step; both are kept.
     */
    public TicketView manual(ManualEntry in) {
        access.require(Permission.WEIGHBRIDGE_RECORD, "log weighbridge tickets");
        CurrentUser u = access.user();
        String clientRef = OperationsAccess.text(in.clientRef(), 100, "The entry reference");
        if (clientRef != null) {
            Optional<TicketView> sent = jdbc.sql(SELECT + " WHERE t.client_ref = :r").param("r", clientRef).query(TicketView.class).optional();
            if (sent.isPresent()) {
                return sent.get(); // queued offline and sent again
            }
        }
        String reg = registration(in.vehicleReg());
        Gate.lockVehicle(jdbc,reg);
        String operation = operation(in.operation());
        BigDecimal gross = weight(in.grossKg(), "gross");
        BigDecimal tare = weight(in.tareKg(), "tare");
        checkPair(gross, tare);
        String reason = reason(in.reason());
        String category = reason.split(":")[0].strip();
        String supervisor = OperationsAccess.text(in.supervisor(), 120, "The supervisor");
        if ("Scale down".equals(category) && supervisor == null) {
            throw new BusinessRuleException("SUPERVISOR_REQUIRED", "Name the supervisor who authorised logging this ticket by hand while the scale is down.");
        }
        Photo photo = photo(in.photoBase64(), in.photoName());
        if ("Camera failure".equals(category) && photo == null) {
            throw new BusinessRuleException("PHOTO_REQUIRED", "Add a photo of the truck on the scale or of the indicator when the camera has failed.");
        }
        OffsetDateTime at = manualTime(in.capturedAt());

        TicketView corrected = null;
        if (in.correctsTicketNo() != null && !in.correctsTicketNo().isBlank()) {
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

        // A dispatch by hand is checked like the scale's: sales must have released the truck on the slip.
        LoadingApi.Slip slip = null;
        if (DISPATCH.equals(operation)) {
            String ref = OperationsAccess.requiredText(in.loadingSlipRef(), 150, "Enter the driver's loading slip.");
            slip = loading.find(ref).orElseThrow(() -> new BusinessRuleException("UNKNOWN_SLIP", "There is no loading slip " + ref + "."));
            boolean replacing = corrected != null && slip.id().equals(corrected.slipId());
            if (!replacing) {
                LoadingApi.Slip s = slip;
                dispatchable(slip, reg).ifPresent(problem -> {
                    // A load sales hasn't cleared has its own code; the plant sees why in plain words, never the money.
                    throw new BusinessRuleException(!loading.gate(s.slipNo()).cleared() ? "PAYMENT_NOT_CLEARED" : "NOT_CLEARED", problem);
                });
            }
        } else if (in.loadingSlipRef() != null && !in.loadingSlipRef().isBlank()) {
            throw new BusinessRuleException("RECEIPT_SLIP", "A loading slip is for cement going out. Log it as a dispatch.");
        }
        UUID supplierId = null;
        String itemCode = null;
        if (RECEIPT.equals(operation)) {
            boolean company = fleet.vehicleByReg(reg).isPresent();
            supplierId = in.supplierId();
            itemCode = OperationsAccess.text(in.itemCode(), 40, "The material");
            if (!company && (supplierId == null || itemCode == null)) {
                throw new BusinessRuleException("SUPPLIER_REQUIRED", "Choose the supplier and the material delivered.");
            }
        }

        UUID id = Ids.newId();
        String ticketNo = numbers.next("WBM", at.atZoneSameInstant(clock.zone()).getYear());
        insertBase(id, ticketNo, MANUAL, operation, at, reg, gross, tare, "EXITED", null, in.driverName(), in.driverPhone(), in.trailerNo(),
                u.id(), u.label(), reason, supervisor, clientRef, Boolean.TRUE.equals(in.duplicateAck()));
        jdbc.sql("""
                UPDATE weighbridge.tickets SET review_status = 'PENDING', corrects_ticket_no = :corrects WHERE id = :id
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
        }
        log(id, corrected != null ? "correct" : "create", (corrected != null ? "Correction of " + corrected.ticketNo() + " · " : "Manual entry · ") + reason
                        + (Boolean.TRUE.equals(in.duplicateAck()) ? " · logged past a possible-duplicate warning" : ""),
                null, weights(gross, tare));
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

    /* ================================================================ the supervisor's review */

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
            if (t == null || !MANUAL.equals(t.source())) {
                r.put("ok", false);
                r.put("error", t == null ? "Not found" : "Not a manual entry");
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

    private void mayWithdraw(TicketView t, CurrentUser u, String doing) {
        if (!MANUAL.equals(t.source())) {
            throw new BusinessRuleException("SCALE_TICKET", "Only a manual entry can be " + (doing.equals("void") ? "voided" : "corrected")
                    + ". A ticket from the weighbridge software is the source record.");
        }
        if (t.voidedAt() != null) {
            throw new BusinessRuleException("ALREADY_VOIDED", t.ticketNo() + " is already voided" + (t.correctedBy() != null ? " (corrected by " + t.correctedBy() + ")" : "") + ".");
        }
        boolean ownPending = "PENDING".equals(t.reviewStatus()) && u.id().equals(t.operatorId());
        if (!ownPending) {
            if (!u.has(Permission.OPERATIONS_APPROVE)) {
                throw new BusinessRuleException("NOT_APPROVER", "Only the operations supervisor can " + doing + " " + t.ticketNo()
                        + ": it has been reviewed, or another operator logged it.");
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
            Optional<LoadingApi.Slip> slip = slipRef != null && !slipRef.isBlank() ? loading.find(slipRef.strip()) : loading.openSlipForVehicle(reg);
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
    private void post(UUID id) {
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
            slip = loading.weighedIn(slip.slipNo(), t.vehicleReg(), t.tareKg(), t.ticketNo(), t.weighedAt());
        }
        if (t.grossKg() == null) {
            outcome(t, "WEIGHED_IN", "Weighed in empty: loading at " + (slip.bagged() && slip.loadingPoint() != null ? "point " + slip.loadingPoint() : "the bay") + ".");
            return;
        }
        if ("WEIGHED_IN".equals(slip.status())) {
            loading.loaded(slip.slipNo(), null); // the full slip, unless packing has already counted fewer bags
        }
        LoadingApi.WeighOut out = loading.weighedOut(slip.slipNo(), t.grossKg(), t.tareKg(), t.ticketNo(), t.weighedAt());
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
        if (t.itemId() == null || (t.supplierId() == null && t.appointmentId() == null)) {
            outcome(t, "UNMATCHED", t.itemId() == null ? "Name the material delivered." : "Name the supplier.");
            return;
        }
        if (t.grossKg() == null || t.tareKg() == null) {
            outcome(t, "RECORDED", t.grossKg() == null ? "Waiting for the loaded weight." : "Waiting for the empty weight, after offloading.");
            return;
        }
        BigDecimal net = t.netKg();
        BigDecimal tonnes = net.divide(THOUSAND, 3, RoundingMode.HALF_UP);
        inventory.receive(t.id(), t.ticketNo(), t.itemId(), tonnes, t.weighedAt(),
                (t.supplierName() != null ? t.supplierName() : "Company truck " + t.vehicleReg()) + (t.waybillNo() != null ? ", waybill " + t.waybillNo() : ""));
        if (t.supplierId() != null) {
            // Finance records it as goods received from the supplier, so their bill is matched against what was weighed.
            String code = inventory.item(t.itemId()).map(InventoryApi.Item::code).orElse(null);
            events.publishEvent(new WeighbridgeEvents.MaterialReceived(t.id(), t.ticketNo(), t.supplierId(), code, t.material(), tonnes,
                    t.weighedAt().atZoneSameInstant(clock.zone()).toLocalDate(), t.waybillNo()));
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
     * a company truck's stored empty weight, a released loading slip naming it, and whether it was weighed in the last 45 minutes.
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
        loading.openSlipForVehicle(reg).ifPresent(slip -> {
            out.put("cementSlip", slip);
            out.put("gate", loading.gate(slip.slipNo()));
        });
        return out;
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
                SELECT count(*) FILTER (WHERE source = 'MANUAL') AS total,
                       count(*) AS all_tickets,
                       count(*) FILTER (WHERE source = 'MANUAL' AND review_status = 'PENDING' AND voided_at IS NULL) AS pending,
                       count(*) FILTER (WHERE source = 'MANUAL' AND review_status = 'APPROVED' AND voided_at IS NULL) AS approved,
                       count(*) FILTER (WHERE source = 'MANUAL' AND review_status = 'REJECTED' AND voided_at IS NULL) AS rejected,
                       count(*) FILTER (WHERE source = 'MANUAL' AND voided_at IS NOT NULL) AS voided,
                       count(*) FILTER (WHERE source = 'MANUAL' AND has_photo) AS with_photo,
                       coalesce(sum(net_kg) FILTER (WHERE source = 'MANUAL' AND voided_at IS NULL), 0) AS net_kg,
                       count(DISTINCT operator_id) FILTER (WHERE source = 'MANUAL') AS operators
                FROM weighbridge.tickets WHERE weighed_at >= :from AND weighed_at < :to
                """).param("from", start(f)).param("to", start(t.plusDays(1))).query().singleRow());
        long total = ((Number) out.get("total")).longValue();
        long all = ((Number) out.get("all_tickets")).longValue();
        out.put("share_pct", all == 0 ? BigDecimal.ZERO : BigDecimal.valueOf(total * 100.0 / all).setScale(1, RoundingMode.HALF_UP));
        out.put("reasons", jdbc.sql("""
                SELECT split_part(reason, ':', 1) AS label, count(*) AS n FROM weighbridge.tickets
                WHERE source = 'MANUAL' AND weighed_at >= :from AND weighed_at < :to GROUP BY 1 ORDER BY n DESC
                """).param("from", start(f)).param("to", start(t.plusDays(1))).query().listOfRows());
        out.put("operators_top", jdbc.sql("""
                SELECT operator_name AS label, count(*) AS n FROM weighbridge.tickets
                WHERE source = 'MANUAL' AND weighed_at >= :from AND weighed_at < :to GROUP BY 1 ORDER BY n DESC LIMIT 5
                """).param("from", start(f)).param("to", start(t.plusDays(1))).query().listOfRows());
        out.put("pending_all", jdbc.sql("SELECT count(*) FROM weighbridge.tickets WHERE source = 'MANUAL' AND review_status = 'PENDING' AND voided_at IS NULL")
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
                SELECT count(*) FILTER (WHERE source = 'MANUAL' AND review_status = 'PENDING') AS review,
                       count(*) FILTER (WHERE outcome = 'SALES_HOLD') AS sales_hold,
                       count(*) FILTER (WHERE outcome IN ('UNMATCHED', 'NOT_CLEARED')) AS unmatched,
                       count(*) FILTER (WHERE outcome = 'WEIGHED_IN') AS weighed_in,
                       count(*) FILTER (WHERE (gross_kg IS NULL) <> (tare_kg IS NULL) AND weighed_at >= :from) AS one_weight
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

    /** Tickets with one weight for longer than the plant allows, not yet alerted: a truck that may have left unweighed. */
    @Transactional(readOnly = true)
    List<TicketView> overdue() {
        int hours = settings.integer(SettingKey.OPS_SUPPLIER_TICKET_HOURS);
        return jdbc.sql(SELECT + """
                 WHERE t.voided_at IS NULL AND t.alerted_at IS NULL AND (t.gross_kg IS NULL) <> (t.tare_kg IS NULL)
                   AND t.weighed_at < :before AND t.weighed_at > :since ORDER BY t.weighed_at""")
                .param("before", clock.now().minusHours(hours)).param("since", clock.now().minusDays(7)).query(TicketView.class).list();
    }

    void alerted(UUID id) {
        jdbc.sql("UPDATE weighbridge.tickets SET alerted_at = now() WHERE id = :id").param("id", id).update();
    }

    /* ================================================================ rules and helpers */

    private void insertBase(UUID id, String no, String source, String operation, OffsetDateTime at, String reg, BigDecimal gross, BigDecimal tare,
                            String status, String scaleName, String driver, String phone, String trailer, String operatorId, String operatorName,
                            String reason, String supervisor, String clientRef, boolean duplicateAck) {
        jdbc.sql("""
                INSERT INTO weighbridge.tickets (id, ticket_no, source, operation, weighed_at, vehicle_reg, gross_kg, tare_kg, status, scale_name,
                    driver_name, driver_phone, trailer_no, operator_id, operator_name, reason, supervisor, client_ref, duplicate_ack, review_status)
                VALUES (:id, :no, :source, :op, :at, :reg, :gross, :tare, :status, :scale, :driver, :phone, :trailer, :opId, :opName, :reason,
                    :supervisor, :ref, :dup, :review)
                """).param("id", id).param("no", no).param("source", source).param("op", operation).param("at", at).param("reg", reg)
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

    private void log(UUID ticketId, String action, String message, Object before, Object after) {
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

    private static String reason(String value) {
        String r = OperationsAccess.requiredText(value, 300, "Say why this ticket is being logged by hand.");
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
        return given;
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
                              String operator) {
    }

    /** A ticket logged by hand. {@code clientRef} makes an entry queued offline count once; {@code capturedAt} is when it was logged. */
    public record ManualEntry(String vehicleReg, String operation, BigDecimal grossKg, BigDecimal tareKg, String loadingSlipRef, UUID supplierId,
                              String itemCode, String waybillNo, BigDecimal waybillKg, String driverName, String driverPhone, String trailerNo,
                              String reason, String supervisor, String photoBase64, String photoName, String correctsTicketNo,
                              Boolean duplicateAck, String clientRef, OffsetDateTime capturedAt) {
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
                             OffsetDateTime updatedAt) {
    }
}
