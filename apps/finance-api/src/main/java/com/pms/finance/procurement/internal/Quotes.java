// Quote requests: ask suppliers for prices, record what they answer, compare them in cedis and award the order to one.
package com.pms.finance.procurement.internal;

import com.pms.finance.ledger.LedgerApi;
import com.pms.finance.operations.OperationsAccess;
import com.pms.finance.operations.Values;
import com.pms.finance.platform.Amounts;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.NumberSeries;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.Permission;
import com.pms.finance.procurement.ProcurementInputs.PurchaseNote;
import com.pms.finance.procurement.ProcurementInputs.QuoteAwardInput;
import com.pms.finance.procurement.ProcurementInputs.QuotePriceInput;
import com.pms.finance.procurement.ProcurementInputs.QuoteRecordInput;
import com.pms.finance.procurement.ProcurementInputs.QuoteRequestInput;
import com.pms.finance.procurement.ProcurementInputs.QuoteSuppliersInput;
import com.pms.finance.procurement.ProcurementViews.PurchaseOrderView;
import com.pms.finance.procurement.ProcurementViews.QuotePriceView;
import com.pms.finance.procurement.ProcurementViews.QuoteRequestView;
import com.pms.finance.procurement.ProcurementViews.QuoteView;
import com.pms.finance.procurement.ProcurementViews.RequisitionLineView;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
class Quotes {

    record Row(UUID id, String rfqNo, UUID requisitionId, LocalDate closesOn, String note, String status, UUID awardedSupplier,
               String awardReason, String createdName, OffsetDateTime createdAt) {
    }

    private static final String COLUMNS = "id, rfq_no, requisition_id, closes_on, note, status, awarded_supplier, award_reason, created_name, created_at";
    private static final int MOST_SUPPLIERS = 20;

    private final JdbcClient jdbc;
    private final AuditService audit;
    private final OperationsAccess access;
    private final FinanceClock clock;
    private final NumberSeries numbers;
    private final LedgerApi ledger;
    private final Requisitions requisitions;
    private final Orders orders;
    private final PurchaseSettings settings;
    private final SupplierScores scores;

    Quotes(JdbcClient jdbc, AuditService audit, OperationsAccess access, FinanceClock clock, NumberSeries numbers, LedgerApi ledger, Requisitions requisitions,
           Orders orders, PurchaseSettings settings, SupplierScores scores) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.access = access;
        this.clock = clock;
        this.numbers = numbers;
        this.ledger = ledger;
        this.requisitions = requisitions;
        this.orders = orders;
        this.settings = settings;
        this.scores = scores;
    }

    QuoteRequestView create(UUID requisitionId, QuoteRequestInput in) {
        access.require(Permission.PROCUREMENT_MANAGE, "ask suppliers for quotes");
        if (in == null) {
            throw new BusinessRuleException("REQUIRED", "Choose the suppliers and the closing date.");
        }
        Requisitions.Row req = requisitions.lock(requisitionId);
        if (!"APPROVED".equals(req.status())) {
            throw new BusinessRuleException("WRONG_STATUS", "Quotes can be asked for only on an approved requisition.");
        }
        if (requisitions.hasOpenWork(requisitionId)) {
            throw new BusinessRuleException("OPEN_WORK", req.reqNo() + " already has a quote request or an order open.");
        }
        LocalDate today = clock.today();
        LocalDate closes = Values.day(in.closesOn(), today, today.plusDays(90), "Choose a closing date within the next 90 days.");
        String note = OperationsAccess.text(in.note(), 500, "The note");
        List<UUID> suppliers = suppliers(in.supplierIds());
        PurchaseSettings.Limits limits = settings.limits();
        if (req.estimatedTotal().compareTo(limits.smallPurchaseLimit()) >= 0 && suppliers.size() < limits.quotesRequired()) {
            throw new BusinessRuleException("TOO_FEW_SUPPLIERS", "This purchase needs quotes from at least " + limits.quotesRequired() + " suppliers.");
        }
        CurrentUser me = access.user();
        UUID id = Ids.newId();
        String no = numbers.next("RFQ", today.getYear());
        jdbc.sql("""
                INSERT INTO procurement.quote_requests (id, rfq_no, requisition_id, closes_on, note, status, created_by, created_name)
                VALUES (:id, :no, :req, :closes, :note, 'OPEN', :by, :name)
                """).param("id", id).param("no", no).param("req", requisitionId).param("closes", closes).param("note", note).param("by", me.id())
                .param("name", me.label()).update();
        suppliers.forEach(s -> ask(id, s));
        audit.record("procurement.quote_request_opened", "procurement_quote_request", id, null,
                Map.of("no", no, "requisition", req.reqNo(), "suppliers", suppliers.size(), "closesOn", closes));
        return get(id);
    }

    QuoteRequestView addSuppliers(UUID id, QuoteSuppliersInput in) {
        access.require(Permission.PROCUREMENT_MANAGE, "ask suppliers for quotes");
        Row q = lock(id);
        requireOpen(q);
        List<UUID> add = suppliers(in == null ? null : in.supplierIds());
        long now = jdbc.sql("SELECT count(*) FROM procurement.quotes WHERE quote_request_id = :id").param("id", id).query(Long.class).single();
        if (now + add.size() > MOST_SUPPLIERS) {
            throw new BusinessRuleException("TOO_MANY", "Ask at most " + MOST_SUPPLIERS + " suppliers.");
        }
        add.forEach(s -> ask(id, s));
        audit.record("procurement.quote_suppliers_added", "procurement_quote_request", id, null, Map.of("suppliers", add));
        return get(id);
    }

    QuoteRequestView record(UUID id, UUID supplierId, QuoteRecordInput in) {
        access.require(Permission.PROCUREMENT_MANAGE, "record quotes");
        Row q = lock(id);
        requireOpen(q);
        if (in == null) {
            throw new BusinessRuleException("REQUIRED", "Enter the quote.");
        }
        UUID quoteId = jdbc.sql("SELECT id FROM procurement.quotes WHERE quote_request_id = :r AND supplier_id = :s").param("r", id).param("s", supplierId)
                .query(UUID.class).optional().orElseThrow(() -> new BusinessRuleException("NOT_ASKED", "That supplier was not asked for a quote on this request."));
        CurrentUser me = access.user();
        if (in.declined()) {
            jdbc.sql("""
                    UPDATE procurement.quotes SET status = 'DECLINED', currency = NULL, total = NULL, delivery_days = NULL, payment_terms = NULL, valid_until = NULL,
                        note = :note, recorded_by = :by, recorded_name = :name, recorded_at = :now WHERE id = :id
                    """).param("note", OperationsAccess.text(in.note(), 500, "The note")).param("by", me.id()).param("name", me.label()).param("now", clock.now())
                    .param("id", quoteId).update();
            audit.record("procurement.quote_declined", "procurement_quote", quoteId, null, Map.of("supplier", supplierId));
            return get(id);
        }
        boolean first = !"RECEIVED".equals(jdbc.sql("SELECT status FROM procurement.quotes WHERE id = :id").param("id", quoteId).query(String.class).single());
        if (first && jdbc.sql("SELECT count(*) FROM procurement.files WHERE subject_type = 'QUOTE' AND subject_id = :id").param("id", quoteId).query(Long.class).single() == 0) {
            throw new BusinessRuleException("DOCUMENT_REQUIRED", "Attach the supplier's quote document (a scan, photo or the email saved as PDF).");
        }
        String currency = Values.oneOf(in.currency(), PurchaseRules.CURRENCIES, "Choose cedis, dollars or euros.");
        int days = Values.whole(in.deliveryDays(), 0, 365, "Delivery takes 0 to 365 days.");
        String terms = OperationsAccess.text(in.paymentTerms(), 120, "The payment terms");
        LocalDate validUntil = in.validUntil() == null ? null : Values.day(in.validUntil(), clock.today(), clock.today().plusYears(2), "Choose a valid-until date from today.");
        String note = OperationsAccess.text(in.note(), 500, "The note");
        List<RequisitionLineView> lines = requisitions.lines(q.requisitionId());
        Map<UUID, BigDecimal> prices = new HashMap<>();
        if (in.prices() != null) {
            for (QuotePriceInput p : in.prices()) {
                if (p == null || p.requisitionLineId() == null || lines.stream().noneMatch(l -> l.id().equals(p.requisitionLineId()))
                        || prices.put(p.requisitionLineId(), p.unitPrice()) != null) {
                    throw new BusinessRuleException("BAD_LINES", "Each price must belong to one of the requisition's items, once.");
                }
            }
        }
        BigDecimal total = BigDecimal.ZERO;
        for (RequisitionLineView l : lines) {
            BigDecimal price = Values.decimal(prices.get(l.id()), new BigDecimal("0.0001"), PurchaseRules.MAX_PRICE, 4,
                    "Enter a price above zero for \"" + l.description() + "\".");
            prices.put(l.id(), price);
            total = total.add(Amounts.extend(l.quantity(), price));
        }
        jdbc.sql("""
                UPDATE procurement.quotes SET status = 'RECEIVED', currency = :cur, total = :total, delivery_days = :days, payment_terms = :terms,
                    valid_until = :valid, note = :note, recorded_by = :by, recorded_name = :name, recorded_at = :now WHERE id = :id
                """).param("cur", currency).param("total", Amounts.money(total)).param("days", days).param("terms", terms).param("valid", validUntil)
                .param("note", note).param("by", me.id()).param("name", me.label()).param("now", clock.now()).param("id", quoteId).update();
        prices.forEach((lineId, price) -> jdbc.sql("""
                INSERT INTO procurement.quote_lines (quote_id, requisition_line_id, unit_price) VALUES (:q, :l, :p)
                ON CONFLICT (quote_id, requisition_line_id) DO UPDATE SET unit_price = :p
                """).param("q", quoteId).param("l", lineId).param("p", price).update());
        audit.record("procurement.quote_recorded", "procurement_quote", quoteId, null, Map.of("supplier", supplierId, "currency", currency, "total", Amounts.money(total)));
        return get(id);
    }

    PurchaseOrderView award(UUID id, QuoteAwardInput in) {
        access.require(Permission.PROCUREMENT_MANAGE, "award quotes");
        Row q = lock(id);
        requireOpen(q);
        if (in == null || in.supplierId() == null) {
            throw new BusinessRuleException("REQUIRED", "Choose the quote to award.");
        }
        Requisitions.Row req = requisitions.lock(q.requisitionId());
        if (!"APPROVED".equals(req.status())) {
            throw new BusinessRuleException("WRONG_STATUS", req.reqNo() + " is no longer waiting to be bought.");
        }
        Map<String, Object> quote = jdbc.sql("SELECT id, status, currency, total FROM procurement.quotes WHERE quote_request_id = :r AND supplier_id = :s")
                .param("r", id).param("s", in.supplierId()).query().listOfRows().stream().findFirst()
                .orElseThrow(() -> new BusinessRuleException("NOT_ASKED", "That supplier was not asked for a quote on this request."));
        if (!"RECEIVED".equals(quote.get("status"))) {
            throw new BusinessRuleException("NO_QUOTE", "That supplier has not given a quote.");
        }
        List<QuoteView> all = quotes(id);
        QuoteView chosen = all.stream().filter(x -> x.supplierId().equals(in.supplierId())).findFirst().orElseThrow();
        long quotesIn = all.stream().filter(x -> "RECEIVED".equals(x.status())).count();
        PurchaseSettings.Limits limits = settings.limits();
        String reason = OperationsAccess.text(in.reason(), 500, "The reason");
        boolean tooFew = req.estimatedTotal().compareTo(limits.smallPurchaseLimit()) >= 0 && quotesIn < limits.quotesRequired();
        if (reason == null && (!chosen.lowest() || tooFew)) {
            throw new BusinessRuleException("REASON_REQUIRED", (!chosen.lowest() ? "This is not the lowest quote. " : "")
                    + (tooFew ? "Only " + quotesIn + " of " + limits.quotesRequired() + " quotes are in. " : "") + "Say why this supplier is chosen.");
        }
        Map<UUID, BigDecimal> prices = new HashMap<>();
        jdbc.sql("SELECT requisition_line_id, unit_price FROM procurement.quote_lines WHERE quote_id = :q").param("q", quote.get("id")).query().listOfRows()
                .forEach(r -> prices.put((UUID) r.get("requisition_line_id"), (BigDecimal) r.get("unit_price")));
        UUID orderId = orders.fromQuote(req, in.supplierId(), (UUID) quote.get("id"), (String) quote.get("currency"), prices, in.terms(), reason);
        CurrentUser me = access.user();
        changed(jdbc.sql("""
                UPDATE procurement.quote_requests SET status = 'AWARDED', awarded_supplier = :s, award_reason = :reason, decided_by = :by, decided_name = :name,
                    decided_at = :now, version = version + 1, updated_at = :now WHERE id = :id AND status = 'OPEN'
                """).param("s", in.supplierId()).param("reason", reason).param("by", me.id()).param("name", me.label()).param("now", clock.now()).param("id", id)
                .update(), q);
        audit.record("procurement.quote_awarded", "procurement_quote_request", id, null, Map.of("supplier", in.supplierId(), "order", orderId, "reason", String.valueOf(reason)));
        return orders.get(orderId);
    }

    QuoteRequestView cancel(UUID id, PurchaseNote in) {
        access.require(Permission.PROCUREMENT_MANAGE, "cancel quote requests");
        Row q = lock(id);
        requireOpen(q);
        String reason = PurchaseRules.text(in == null ? null : in.note(), 3, 500, "Say why it is cancelled (3 to 500 characters).");
        changed(jdbc.sql("UPDATE procurement.quote_requests SET status = 'CANCELLED', cancel_reason = :r, version = version + 1, updated_at = :now WHERE id = :id AND status = 'OPEN'")
                .param("r", reason).param("now", clock.now()).param("id", id).update(), q);
        audit.record("procurement.quote_request_cancelled", "procurement_quote_request", id, null, Map.of("reason", reason));
        return get(id);
    }

    @Transactional(readOnly = true)
    List<QuoteRequestView> list(String status, Integer limit) {
        access.require(Permission.PROCUREMENT_VIEW, "see quote requests");
        String st = Values.optionalOneOf(status, List.of("OPEN", "AWARDED", "CANCELLED"), "Choose open, awarded or cancelled.");
        var query = jdbc.sql("SELECT " + COLUMNS + " FROM procurement.quote_requests WHERE " + (st == null ? "true" : "status = :status")
                + " ORDER BY created_at DESC LIMIT :limit").param("limit", Requisitions.cap(limit));
        if (st != null) {
            query = query.param("status", st);
        }
        return query.query(Row.class).list().stream().map(q -> render(q, false)).toList();
    }

    @Transactional(readOnly = true)
    QuoteRequestView get(UUID id) {
        access.require(Permission.PROCUREMENT_VIEW, "see quote requests");
        return render(row(id), true);
    }

    @Transactional(readOnly = true)
    Row row(UUID id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM procurement.quote_requests WHERE id = :id").param("id", id).query(Row.class).optional()
                .orElseThrow(() -> NotFoundException.of("Quote request", id));
    }

    private Row lock(UUID id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM procurement.quote_requests WHERE id = :id FOR UPDATE").param("id", id).query(Row.class).optional()
                .orElseThrow(() -> NotFoundException.of("Quote request", id));
    }

    private void changed(int rows, Row q) {
        if (rows != 1) {
            throw new BusinessRuleException("WRONG_STATUS", q.rfqNo() + " was just changed by someone else. Open it again.");
        }
    }

    private void requireOpen(Row q) {
        if (!"OPEN".equals(q.status())) {
            throw new BusinessRuleException("WRONG_STATUS", q.rfqNo() + " is \"" + PurchaseRules.words(PurchaseRules.QUOTE_REQUEST_WORDS, q.status()).toLowerCase()
                    + "\", so it cannot be changed.");
        }
    }

    private List<UUID> suppliers(List<UUID> ids) {
        if (ids == null || ids.isEmpty() || ids.size() > MOST_SUPPLIERS) {
            throw new BusinessRuleException("BAD_SUPPLIERS", "Choose between 1 and " + MOST_SUPPLIERS + " suppliers.");
        }
        List<UUID> unique = new ArrayList<>(new LinkedHashSet<>(ids));
        for (UUID s : unique) {
            String status = jdbc.sql("SELECT status FROM payables.suppliers WHERE id = :id").param("id", s).query(String.class).optional()
                    .orElseThrow(() -> NotFoundException.of("Supplier", s));
            if (!"ACTIVE".equals(status)) {
                throw new BusinessRuleException("SUPPLIER_BLOCKED", "Only active suppliers can be asked for a quote.");
            }
        }
        return unique;
    }

    private void ask(UUID requestId, UUID supplierId) {
        jdbc.sql("INSERT INTO procurement.quotes (id, quote_request_id, supplier_id) VALUES (:id, :r, :s) ON CONFLICT (quote_request_id, supplier_id) DO NOTHING")
                .param("id", Ids.newId()).param("r", requestId).param("s", supplierId).update();
    }

    private QuoteRequestView render(Row q, boolean detail) {
        Requisitions.Row req = requisitions.row(q.requisitionId());
        List<QuoteView> quotes = detail ? quotes(q.id()) : List.of();
        long in = detail ? quotes.stream().filter(x -> "RECEIVED".equals(x.status())).count()
                : jdbc.sql("SELECT count(*) FROM procurement.quotes WHERE quote_request_id = :id AND status = 'RECEIVED'").param("id", q.id()).query(Long.class).single();
        PurchaseSettings.Limits limits = settings.limits();
        boolean tooFew = req.estimatedTotal().compareTo(limits.smallPurchaseLimit()) >= 0 && in < limits.quotesRequired();
        return new QuoteRequestView(q.id(), q.rfqNo(), q.requisitionId(), req.reqNo(), req.title(), q.status(),
                PurchaseRules.words(PurchaseRules.QUOTE_REQUEST_WORDS, q.status()), q.closesOn(), q.note(), q.createdAt(), q.createdName(),
                q.awardedSupplier(), q.awardReason(), (int) in, tooFew, quotes, detail ? requisitions.lines(req.id()) : List.of());
    }

    private List<QuoteView> quotes(UUID requestId) {
        List<Map<String, Object>> rows = jdbc.sql("""
                SELECT qt.id, qt.supplier_id, p.name, qt.status, qt.currency, qt.total, qt.delivery_days, qt.payment_terms, qt.valid_until, qt.note
                FROM procurement.quotes qt JOIN payables.suppliers p ON p.id = qt.supplier_id WHERE qt.quote_request_id = :id ORDER BY p.name
                """).param("id", requestId).query().listOfRows();
        LocalDate today = clock.today();
        Map<UUID, BigDecimal> ghs = new HashMap<>();
        BigDecimal lowest = null;
        for (Map<String, Object> r : rows) {
            if ("RECEIVED".equals(r.get("status"))) {
                BigDecimal total = Amounts.money(((BigDecimal) r.get("total")).multiply(ledger.fxRate((String) r.get("currency"), today)));
                ghs.put((UUID) r.get("id"), total);
                lowest = lowest == null || total.compareTo(lowest) < 0 ? total : lowest;
            }
        }
        List<QuoteView> out = new ArrayList<>();
        for (Map<String, Object> r : rows) {
            UUID qid = (UUID) r.get("id");
            BigDecimal g = ghs.get(qid);
            List<QuotePriceView> prices = jdbc.sql("SELECT requisition_line_id, unit_price FROM procurement.quote_lines WHERE quote_id = :q").param("q", qid)
                    .query((rs, n) -> new QuotePriceView(rs.getObject("requisition_line_id", UUID.class), rs.getBigDecimal("unit_price"))).list();
            out.add(new QuoteView(qid, (UUID) r.get("supplier_id"), (String) r.get("name"), (String) r.get("status"),
                    PurchaseRules.words(PurchaseRules.QUOTE_WORDS, (String) r.get("status")), (String) r.get("currency"), (BigDecimal) r.get("total"), g,
                    g != null && g.compareTo(lowest) == 0, (Integer) r.get("delivery_days"), (String) r.get("payment_terms"),
                    r.get("valid_until") == null ? null : ((java.sql.Date) r.get("valid_until")).toLocalDate(), (String) r.get("note"), prices,
                    scores.score((UUID) r.get("supplier_id"))));
        }
        return out;
    }
}
