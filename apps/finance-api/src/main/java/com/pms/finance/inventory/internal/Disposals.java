// Raw material thrown away: the warehouse asks with the material, tonnes, reason and dump site; finance and the general manager sign; the truck booked for it takes it off stock as it leaves.
package com.pms.finance.inventory.internal;

import com.pms.finance.approvals.ActionTypes;
import com.pms.finance.approvals.ApprovalHandler;
import com.pms.finance.approvals.ApprovalsApi;
import com.pms.finance.inventory.DumpingApi;
import com.pms.finance.inventory.InventoryApi;
import com.pms.finance.inventory.InventoryApi.Item;
import com.pms.finance.inventory.InventoryApi.Posting;
import com.pms.finance.operations.OperationsAccess;
import com.pms.finance.operations.Values;
import com.pms.finance.platform.Amounts;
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
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
public class Disposals implements DumpingApi {

    static final Set<String> REASONS = Set.of("CONTAMINATED", "WET", "OFF_SPEC", "SWEEPINGS", "OTHER");
    private static final BigDecimal MOST = new BigDecimal("100000");
    private static final int MOST_DAYS = 366;

    private static final String SELECT = """
            SELECT d.id, d.disposal_no, d.item_id, i.code AS item_code, i.name AS item_name, d.quantity, d.reason, d.note, d.dump_site,
                   d.wanted_on, d.status, d.approval_id, d.appointment_id, d.appointment_no, d.requested_by, d.requested_name, d.requested_at,
                   d.decided_name, d.decided_at, d.decision_note, d.dumped_at, d.cancelled_name, d.cancelled_at, d.cancel_reason,
                   (SELECT string_agg(s.signer_name, ', ' ORDER BY s.signed_at) FROM approvals.signatures s WHERE s.request_id = d.approval_id) AS signed_by,
                   EXISTS (SELECT 1 FROM approvals.signatures s WHERE s.request_id = d.approval_id AND s.signer_id = :me) AS signed_by_me
            FROM inventory.disposals d JOIN inventory.items i ON i.id = d.item_id
            """;

    private final JdbcClient jdbc;
    private final StockLedger ledger;
    private final NumberSeries numbers;
    private final AuditService audit;
    private final FinanceClock clock;
    private final OperationsAccess access;
    private final ApprovalsApi approvals;

    Disposals(JdbcClient jdbc, StockLedger ledger, NumberSeries numbers, AuditService audit, FinanceClock clock, OperationsAccess access,
              ApprovalsApi approvals) {
        this.jdbc = jdbc;
        this.ledger = ledger;
        this.numbers = numbers;
        this.audit = audit;
        this.clock = clock;
        this.access = access;
        this.approvals = approvals;
    }

    @Transactional(readOnly = true)
    public List<DisposalView> list(String status, LocalDate from, LocalDate to) {
        mayRead();
        LocalDate end = to == null ? clock.today() : to;
        LocalDate start = from == null ? end.minusDays(89) : from;
        range(start, end);
        String s = status == null || status.isBlank() || "ALL".equalsIgnoreCase(status) ? null : status.strip().toUpperCase(Locale.ROOT);
        return jdbc.sql(SELECT + """
                 WHERE (CAST(:s AS text) IS NULL OR d.status = :s)
                   AND (d.requested_at AT TIME ZONE :zone)::date BETWEEN :from AND :to
                 ORDER BY (d.status IN ('PENDING','APPROVED','BOOKED')) DESC, d.requested_at DESC LIMIT 500
                """).param("s", s).param("zone", clock.zone().getId()).param("from", start).param("to", end).param("me", access.user().id()).query(DisposalView.class).list();
    }

    @Transactional(readOnly = true)
    public DisposalView get(UUID id) {
        mayRead();
        return view(id);
    }

    public DisposalView request(DisposalInput in) {
        access.require(Permission.RAW_MATERIALS_MANAGE, "ask to dump raw material");
        Item item = (in.itemId() == null ? Optional.<Item>empty() : ledger.item(in.itemId()))
                .filter(i -> i.active() && "RAW_MATERIAL".equals(i.kind()))
                .orElseThrow(() -> new BusinessRuleException("UNKNOWN_ITEM", "Choose the raw material to dump."));
        BigDecimal qty = OperationsAccess.positive(in.quantity(), MOST, "Enter the tonnes to dump, with up to three decimals.");
        BigDecimal onHand = ledger.balance(item.id(), InventoryApi.RAW_MATERIALS);
        if (qty.compareTo(onHand) > 0) {
            throw new BusinessRuleException("NOT_ENOUGH", "There is only " + Amounts.quantityText(onHand) + " t of " + item.name() + " in the raw materials store.");
        }
        String reason = Values.oneOf(in.reason(), REASONS, "Choose why it is thrown away.");
        String note = OperationsAccess.requiredText(in.note(), 500, "Describe the material and why it can't be used.");
        if (note.length() < 3) {
            throw new BusinessRuleException("REQUIRED", "Describe the material and why it can't be used.");
        }
        String site = OperationsAccess.requiredText(in.dumpSite(), 200, "Say where it will be dumped.");
        if (site.length() < 2) {
            throw new BusinessRuleException("REQUIRED", "Say where it will be dumped.");
        }
        LocalDate today = clock.today();
        LocalDate wanted = Values.day(in.wantedOn() == null ? today : in.wantedOn(), today, today.plusDays(60), "Choose a day from today to 60 days ahead.");
        CurrentUser u = access.user();
        UUID id = Ids.newId();
        String no = numbers.next("DMP", today.getYear());
        jdbc.sql("""
                INSERT INTO inventory.disposals (id, disposal_no, item_id, quantity, reason, note, dump_site, wanted_on, requested_by, requested_name)
                VALUES (:id, :no, :item, :qty, :reason, :note, :site, :wanted, :by, :name)
                """).param("id", id).param("no", no).param("item", item.id()).param("qty", qty).param("reason", reason).param("note", note)
                .param("site", site).param("wanted", wanted).param("by", u.id()).param("name", u.label()).update();
        String what = item.name() + " in the raw materials store";
        ApprovalsApi.Ticket ticket = approvals.submit(new ApprovalsApi.Submission(ActionTypes.RAW_MATERIAL_DUMPING, "raw_material_dumping", id, no, null,
                no + ": dump " + Amounts.quantityText(qty) + " t of " + item.name() + " at " + site + " (" + reason.toLowerCase(Locale.ROOT).replace('_', ' ')
                        + "). " + note,
                Map.of("itemId", item.id().toString(), "quantity", qty.toPlainString(), "reason", reason, "dumpSite", site),
                Map.of(what, Amounts.quantityText(onHand) + " t"), Map.of(what, Amounts.quantityText(onHand.subtract(qty)) + " t")));
        jdbc.sql("UPDATE inventory.disposals SET approval_id = :a WHERE id = :id").param("a", ticket.id()).param("id", id).update();
        DisposalView created = view(id);
        audit.record("inventory.dumping_requested", "raw_material_dumping", id, null, created);
        return created;
    }

    public DisposalView decide(UUID id, boolean approve, String note) {
        access.require(Permission.STOCK_APPROVE, "sign dumping requests");
        DisposalView d = view(id);
        if (!"PENDING".equals(d.status())) {
            throw new BusinessRuleException("DECIDED", d.disposalNo() + " is " + label(d.status()) + ".");
        }
        if (d.approvalId() == null) {
            throw new BusinessRuleException("NOT_SENT", d.disposalNo() + " hasn't reached finance and the general manager yet. Try again in a minute.");
        }
        approvals.sign(d.approvalId(), approve, note);
        return view(id);
    }

    public DisposalView cancel(UUID id, String reason) {
        CurrentUser u = access.user();
        if (!u.has(Permission.RAW_MATERIALS_MANAGE) && !u.has(Permission.OPERATIONS_OVERSIGHT)) {
            throw new BusinessRuleException("FORBIDDEN", "Your role does not allow you to cancel dumping requests.");
        }
        String why = OperationsAccess.requiredText(reason, 300, "Say why the dumping is cancelled.");
        DisposalView d = lock(id);
        if ("BOOKED".equals(d.status())) {
            throw new BusinessRuleException("BOOKED", d.disposalNo() + " has a truck booked (" + d.appointmentNo() + "): the appointments office cancels that first.");
        }
        if (!Set.of("PENDING", "APPROVED").contains(d.status())) {
            throw new BusinessRuleException("DECIDED", d.disposalNo() + " is " + label(d.status()) + ".");
        }
        jdbc.sql("""
                UPDATE inventory.disposals SET status = 'CANCELLED', cancelled_by = :by, cancelled_name = :name, cancelled_at = now(), cancel_reason = :why
                WHERE id = :id
                """).param("by", u.id()).param("name", u.label()).param("why", why).param("id", id).update();
        if ("PENDING".equals(d.status()) && d.approvalId() != null) {
            approvals.withdraw(d.approvalId(), why);
        }
        DisposalView after = view(id);
        audit.record("inventory.dumping_cancelled", "raw_material_dumping", id, d, after);
        return after;
    }

    @Transactional(readOnly = true)
    public Excel.Download excel(String status, LocalDate from, LocalDate to) {
        List<DisposalView> rows = list(status, from, to);
        List<List<Object>> out = new ArrayList<>();
        for (DisposalView d : rows) {
            out.add(java.util.Arrays.asList(d.disposalNo(), d.requestedAt(), d.itemName(), d.quantity(), reasonLabel(d.reason()), d.note(), d.dumpSite(),
                    d.wantedOn(), label(d.status()), d.requestedName(), d.signedBy(), d.appointmentNo(), d.dumpedAt()));
        }
        LocalDate end = to == null ? clock.today() : to;
        LocalDate start = from == null ? end.minusDays(89) : from;
        return Excel.download("raw-material-dumping-" + start + "-to-" + end, "Raw material dumping, " + start + " to " + end,
                List.of("Number", "Asked", "Material", "Tonnes", "Reason", "Note", "Dump site", "Wanted on", "Status", "Asked by", "Signed by",
                        "Truck booking", "Taken out"), out);
    }

    void approved(ApprovalHandler.Decision decision) {
        DisposalView d = lock(decision.subjectId());
        if (!"PENDING".equals(d.status())) {
            throw new BusinessRuleException("DECIDED", d.disposalNo() + " is " + label(d.status()) + ".");
        }
        BigDecimal onHand = ledger.balance(d.itemId(), InventoryApi.RAW_MATERIALS);
        if (d.quantity().compareTo(onHand) > 0) {
            throw new BusinessRuleException("NOT_ENOUGH", "Only " + Amounts.quantityText(onHand) + " t of " + d.itemName()
                    + " is in the store now, less than " + d.disposalNo() + " dumps. Reject it and ask again.");
        }
        decided(d, "APPROVED", decision);
        audit.record("inventory.dumping_approved", "raw_material_dumping", d.id(), d, view(d.id()));
    }

    void closed(ApprovalHandler.Decision decision) {
        DisposalView d = lock(decision.subjectId());
        if (!"PENDING".equals(d.status())) {
            return;
        }
        decided(d, "REJECTED", decision);
        audit.record("inventory.dumping_rejected", "raw_material_dumping", d.id(), d, view(d.id()));
    }

    private void decided(DisposalView d, String status, ApprovalHandler.Decision decision) {
        String by = decision.decidedBy().id().equals(d.requestedBy()) ? "system" : decision.decidedBy().id();
        jdbc.sql("""
                UPDATE inventory.disposals SET status = :st, decided_by = :by, decided_name = :name, decided_at = now(), decision_note = :note
                WHERE id = :id
                """).param("st", status).param("by", by).param("name", decision.decidedBy().label()).param("note", decision.note())
                .param("id", d.id()).update();
    }

    @Override
    @Transactional(readOnly = true)
    public List<DumpingJob> toBook() {
        return jdbc.sql(SELECT + " WHERE d.status = 'APPROVED' ORDER BY d.wanted_on, d.requested_at").param("me", "").query(DisposalView.class).list()
                .stream().map(Disposals::job).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<DumpingJob> job(UUID id) {
        return jdbc.sql(SELECT + " WHERE d.id = :id").param("id", id).param("me", "").query(DisposalView.class).optional().map(Disposals::job);
    }

    @Override
    public void booked(UUID id, UUID appointmentId, String appointmentNo) {
        DisposalView d = lock(id);
        if (!"APPROVED".equals(d.status()) || d.appointmentId() != null) {
            throw new BusinessRuleException("DUMPING_NOT_READY", d.disposalNo() + " is " + label(d.status()) + ": only a signed dumping without a truck can be booked.");
        }
        jdbc.sql("UPDATE inventory.disposals SET status = 'BOOKED', appointment_id = :a, appointment_no = :no WHERE id = :id")
                .param("a", appointmentId).param("no", appointmentNo).param("id", id).update();
        audit.record("inventory.dumping_booked", "raw_material_dumping", id, Map.of("status", d.status()),
                Map.of("status", "BOOKED", "appointment", appointmentNo));
    }

    @Override
    public void unbooked(UUID appointmentId) {
        jdbc.sql("SELECT id FROM inventory.disposals WHERE appointment_id = :a AND status = 'BOOKED' FOR UPDATE").param("a", appointmentId)
                .query(UUID.class).optional().ifPresent(id -> {
                    jdbc.sql("UPDATE inventory.disposals SET status = 'APPROVED', appointment_id = NULL, appointment_no = NULL WHERE id = :id")
                            .param("id", id).update();
                    audit.record("inventory.dumping_unbooked", "raw_material_dumping", id, Map.of("status", "BOOKED"), Map.of("status", "APPROVED"));
                });
    }

    @Override
    public void takenOut(UUID appointmentId, OffsetDateTime at) {
        UUID id = jdbc.sql("SELECT id FROM inventory.disposals WHERE appointment_id = :a FOR UPDATE").param("a", appointmentId).query(UUID.class)
                .optional().orElseThrow(() -> new BusinessRuleException("NO_DUMPING", "No dumping is booked on this truck."));
        DisposalView d = view(id);
        if ("DUMPED".equals(d.status())) {
            return;
        }
        if (!"BOOKED".equals(d.status())) {
            throw new BusinessRuleException("DUMPING_NOT_READY", d.disposalNo() + " is " + label(d.status()) + ".");
        }
        BigDecimal onHand = ledger.balance(d.itemId(), InventoryApi.RAW_MATERIALS);
        if (d.quantity().compareTo(onHand) > 0) {
            throw new BusinessRuleException("NOT_ENOUGH", "Only " + Amounts.quantityText(onHand) + " t of " + d.itemName()
                    + " is in the store, less than " + d.disposalNo() + " takes out. The warehouse checks it before the truck leaves.");
        }
        ledger.post(new Posting("DISPOSAL", "DISPOSAL", d.id(), d.disposalNo(), at, "Dumped at " + d.dumpSite() + ": " + d.note(),
                List.of(new Posting.Line(d.itemId(), InventoryApi.RAW_MATERIALS, d.quantity().negate()))));
        jdbc.sql("UPDATE inventory.disposals SET status = 'DUMPED', dumped_at = :at WHERE id = :id").param("at", at).param("id", id).update();
        audit.record("inventory.dumping_taken_out", "raw_material_dumping", id, Map.of("status", "BOOKED"),
                Map.of("status", "DUMPED", "appointment", String.valueOf(d.appointmentNo())));
    }

    private void mayRead() {
        CurrentUser u = access.user();
        if (!u.has(Permission.RAW_MATERIALS_MANAGE) && !u.has(Permission.OPERATIONS_OVERSIGHT) && !u.has(Permission.STOCK_APPROVE)) {
            throw new BusinessRuleException("FORBIDDEN", "Your role does not allow you to see dumping requests.");
        }
    }

    private static void range(LocalDate from, LocalDate to) {
        if (from.isAfter(to)) {
            throw new BusinessRuleException("BAD_RANGE", "The start date is after the end date.");
        }
        if (ChronoUnit.DAYS.between(from, to) >= MOST_DAYS) {
            throw new BusinessRuleException("BAD_RANGE", "Choose up to a year at a time.");
        }
    }

    private DisposalView view(UUID id) {
        return jdbc.sql(SELECT + " WHERE d.id = :id").param("id", id).param("me", access.user().id()).query(DisposalView.class).optional()
                .orElseThrow(() -> NotFoundException.of("Dumping request", id));
    }

    private DisposalView lock(UUID id) {
        jdbc.sql("SELECT id FROM inventory.disposals WHERE id = :id FOR UPDATE").param("id", id).query(UUID.class).optional()
                .orElseThrow(() -> NotFoundException.of("Dumping request", id));
        return view(id);
    }

    private static DumpingJob job(DisposalView d) {
        return new DumpingJob(d.id(), d.disposalNo(), d.itemCode(), d.itemName(), d.quantity(), d.dumpSite(), d.status(), d.appointmentId());
    }

    static String label(String status) {
        return switch (status) {
            case "PENDING" -> "waiting for finance and the general manager";
            case "APPROVED" -> "signed, waiting for a truck";
            case "BOOKED" -> "booked on a truck";
            case "DUMPED" -> "taken out and dumped";
            case "REJECTED" -> "rejected";
            default -> "cancelled";
        };
    }

    private static String reasonLabel(String reason) {
        return switch (reason) {
            case "CONTAMINATED" -> "Contaminated";
            case "WET" -> "Wet or caked";
            case "OFF_SPEC" -> "Off specification";
            case "SWEEPINGS" -> "Spillage and sweepings";
            default -> "Other";
        };
    }

    public record DisposalInput(UUID itemId, BigDecimal quantity, String reason, String note, String dumpSite, LocalDate wantedOn) {
    }

    public record DisposalView(UUID id, String disposalNo, UUID itemId, String itemCode, String itemName, BigDecimal quantity, String reason,
                               String note, String dumpSite, LocalDate wantedOn, String status, UUID approvalId, UUID appointmentId,
                               String appointmentNo, String requestedBy, String requestedName, OffsetDateTime requestedAt, String decidedName,
                               OffsetDateTime decidedAt, String decisionNote, OffsetDateTime dumpedAt, String cancelledName,
                               OffsetDateTime cancelledAt, String cancelReason, String signedBy, boolean signedByMe) {
    }
}
