// Purchase orders: made from an award or bought directly, approved by the general manager only when over the estimate, issued, tracked and closed.
package com.pms.finance.procurement.internal;

import com.pms.finance.inventory.InventoryApi;
import com.pms.finance.ledger.LedgerApi;
import com.pms.finance.operations.OperationsAccess;
import com.pms.finance.operations.Values;
import com.pms.finance.payables.PayablesApi;
import com.pms.finance.platform.Amounts;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.NumberSeries;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.Permission;
import com.pms.finance.procurement.ProcurementInputs.PurchaseDirectInput;
import com.pms.finance.procurement.ProcurementInputs.PurchaseLineInput;
import com.pms.finance.procurement.ProcurementInputs.PurchaseNote;
import com.pms.finance.procurement.ProcurementInputs.PurchaseTermsInput;
import com.pms.finance.procurement.ProcurementViews.PurchaseInvoiceView;
import com.pms.finance.procurement.ProcurementViews.PurchaseOrderLineView;
import com.pms.finance.procurement.ProcurementViews.PurchaseOrderView;
import com.pms.finance.procurement.ProcurementViews.PurchaseReceiptLineView;
import com.pms.finance.procurement.ProcurementViews.PurchaseReceiptView;
import com.pms.finance.procurement.ProcurementViews.RequisitionLineView;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
class Orders {

    record Row(UUID id, String poNo, UUID requisitionId, String reqNo, String title, String department, String category, String requesterId, UUID supplierId,
               String supplierName, String status, String currency, BigDecimal fxRate, BigDecimal subtotal, BigDecimal vatRate,
               BigDecimal vatAmount, BigDecimal total, BigDecimal totalGhs, BigDecimal estimateGhs, String deliverySite, LocalDate deliverBy, String incoterm,
               int paymentTermsDays, BigDecimal advancePct, String terms, String directReason, String awardReason, String createdBy, String createdName,
               OffsetDateTime createdAt, String decidedName, OffsetDateTime decidedAt, String decisionNote, OffsetDateTime issuedAt,
               String cancelReason, String closeReason) {
    }

    private static final String SELECT = """
            SELECT o.id, o.po_no, o.requisition_id, r.req_no, r.title, r.department, r.category, r.requester_id, o.supplier_id, s.name AS supplier_name,
                   o.status, o.currency, o.fx_rate, o.subtotal, o.vat_rate, o.vat_amount, o.total, o.total_ghs, o.estimate_ghs,
                   o.delivery_site, o.deliver_by, o.incoterm, o.payment_terms_days, o.advance_pct, o.terms, o.direct_reason, o.award_reason, o.created_by,
                   o.created_name, o.created_at, o.decided_name, o.decided_at, o.decision_note, o.issued_at, o.cancel_reason, o.close_reason
            FROM procurement.orders o JOIN procurement.requisitions r ON r.id = o.requisition_id JOIN payables.suppliers s ON s.id = o.supplier_id
            """;

    private final JdbcClient jdbc;
    private final AuditService audit;
    private final OperationsAccess access;
    private final FinanceClock clock;
    private final NumberSeries numbers;
    private final LedgerApi ledger;
    private final PayablesApi payables;
    private final InventoryApi inventory;
    private final PurchaseSettings settings;
    private final Requisitions requisitions;
    private final PurchaseDocuments documents;
    private final PurchaseMail mail;

    Orders(JdbcClient jdbc, AuditService audit, OperationsAccess access, FinanceClock clock, NumberSeries numbers, LedgerApi ledger, PayablesApi payables,
           InventoryApi inventory, PurchaseSettings settings, Requisitions requisitions, PurchaseDocuments documents, PurchaseMail mail) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.access = access;
        this.clock = clock;
        this.numbers = numbers;
        this.ledger = ledger;
        this.payables = payables;
        this.inventory = inventory;
        this.settings = settings;
        this.requisitions = requisitions;
        this.documents = documents;
        this.mail = mail;
    }


    PurchaseOrderView direct(UUID requisitionId, PurchaseDirectInput in) {
        access.require(Permission.PROCUREMENT_MANAGE, "place purchase orders");
        if (in == null) {
            throw new BusinessRuleException("REQUIRED", "Choose the supplier and enter the prices.");
        }
        Requisitions.Row req = requisitions.lock(requisitionId);
        requireBuyable(req);
        String reason = OperationsAccess.text(in.reason(), 500, "The reason");
        PurchaseSettings.Limits limits = settings.limits();
        if (reason == null && req.estimatedTotal().compareTo(limits.smallPurchaseLimit()) >= 0 && !"URGENT".equals(req.urgency())) {
            throw new BusinessRuleException("REASON_REQUIRED", req.reqNo() + " is GHS " + Amounts.moneyText(req.estimatedTotal())
                    + ", over the small-purchase limit of GHS " + Amounts.moneyText(limits.smallPurchaseLimit())
                    + ". Ask for quotes, or say why one supplier is used (single source, contract supplier).");
        }
        if (in.supplierId() == null) {
            throw new BusinessRuleException("REQUIRED", "Choose the supplier.");
        }
        UUID id = build(req, in.supplierId(), null, null, null, in.terms(), reason, null);
        return get(id);
    }

    UUID fromQuote(Requisitions.Row req, UUID supplierId, UUID quoteId, String currency, Map<UUID, BigDecimal> prices, PurchaseTermsInput terms,
                   String awardReason) {
        return build(req, supplierId, quoteId, currency, prices, terms, null, awardReason);
    }

    private void requireBuyable(Requisitions.Row req) {
        if (!"APPROVED".equals(req.status())) {
            throw new BusinessRuleException("WRONG_STATUS", req.reqNo() + " is \"" + PurchaseRules.words(PurchaseRules.REQUISITION_WORDS, req.status()).toLowerCase()
                    + "\": only an approved requisition can be bought.");
        }
        if (requisitions.hasOpenWork(req.id())) {
            throw new BusinessRuleException("OPEN_WORK", req.reqNo() + " already has a quote request or an order open.");
        }
    }

    private UUID build(Requisitions.Row req, UUID supplierId, UUID quoteId, String fixedCurrency, Map<UUID, BigDecimal> fixedPrices, PurchaseTermsInput terms,
                       String directReason, String awardReason) {
        Map<String, Object> supplier = jdbc.sql("SELECT status, vat_registered, terms_days FROM payables.suppliers WHERE id = :id").param("id", supplierId)
                .query().listOfRows().stream().findFirst().orElseThrow(() -> NotFoundException.of("Supplier", supplierId));
        if (!"ACTIVE".equals(supplier.get("status"))) {
            throw new BusinessRuleException("SUPPLIER_BLOCKED", "That supplier is not active, so nothing can be ordered from them.");
        }
        PurchaseTermsInput t = terms == null ? new PurchaseTermsInput(null, null, null, null, null, null, null, null, null) : terms;
        LocalDate today = clock.today();
        String currency = fixedCurrency != null ? fixedCurrency
                : t.currency() == null || t.currency().isBlank() ? "GHS" : Values.oneOf(t.currency(), PurchaseRules.CURRENCIES, "Choose cedis, dollars or euros.");
        BigDecimal fx = "GHS".equals(currency) ? BigDecimal.ONE.setScale(8)
                : t.fxRate() != null ? Values.decimal(t.fxRate(), new BigDecimal("0.0001"), new BigDecimal("100000"), 8, "Enter the exchange rate in cedis per " + currency + ".")
                : ledger.fxRate(currency, today);
        if (fx == null || fx.signum() <= 0) {
            throw new BusinessRuleException("NO_RATE", "There is no exchange rate for " + currency + ". Enter one.");
        }
        String site = t.deliverySite() == null || t.deliverySite().isBlank() ? PurchaseRules.DEFAULT_SITE
                : PurchaseRules.text(t.deliverySite(), 2, 160, "The delivery site is 2 to 160 characters.");
        LocalDate deliverBy = Values.day(t.deliverBy(), today, today.plusYears(1), "Deliver by must be today or a day within the next year.");
        String incoterm = Values.optionalOneOf(t.incoterm(), PurchaseRules.INCOTERMS, "Choose a valid incoterm.");
        int termsDays = t.paymentTermsDays() == null ? ((Number) supplier.get("terms_days")).intValue()
                : Values.whole(t.paymentTermsDays(), 0, 365, "Payment terms are 0 to 365 days.");
        BigDecimal advance = t.advancePct() == null ? BigDecimal.ZERO
                : Values.decimal(t.advancePct(), BigDecimal.ZERO, new BigDecimal("100"), 2, "The advance is 0 to 100 percent.");
        String termsText = OperationsAccess.text(t.terms(), 2000, "The terms");

        List<RequisitionLineView> reqLines = requisitions.lines(req.id());
        Map<UUID, PurchaseLineInput> given = new HashMap<>();
        if (t.lines() != null) {
            for (PurchaseLineInput l : t.lines()) {
                if (l == null || l.requisitionLineId() == null || reqLines.stream().noneMatch(r -> r.id().equals(l.requisitionLineId()))
                        || given.put(l.requisitionLineId(), l) != null) {
                    throw new BusinessRuleException("BAD_LINES", "Each line must be one of the requisition's items, once.");
                }
            }
        }
        PurchaseRules.Category category = PurchaseRules.category(req.category());
        BigDecimal subtotal = BigDecimal.ZERO;
        List<Object[]> rows = new ArrayList<>();
        for (RequisitionLineView rl : reqLines) {
            PurchaseLineInput in = given.get(rl.id());
            BigDecimal qty = in == null || in.quantity() == null ? rl.quantity()
                    : Values.decimal(in.quantity(), new BigDecimal("0.001"), PurchaseRules.MAX_QUANTITY, 3, "Enter a quantity above zero (up to 3 decimals).");
            BigDecimal price;
            if (fixedPrices != null) {
                price = fixedPrices.get(rl.id());
            } else {
                if (in == null) {
                    throw new BusinessRuleException("PRICE_REQUIRED", "Enter a price for \"" + rl.description() + "\".");
                }
                price = in.unitPrice();
            }
            price = Values.decimal(price, new BigDecimal("0.0001"), PurchaseRules.MAX_PRICE, 4, "Enter a price above zero for \"" + rl.description() + "\".");
            String method = in == null || in.receiveMethod() == null || in.receiveMethod().isBlank() ? category.receive().get(0)
                    : Values.oneOf(in.receiveMethod(), category.receive(), "This category is received by " + String.join(" or ", category.receive()).toLowerCase() + ".");
            if ("WEIGHBRIDGE".equals(method)) {
                InventoryApi.Item item = rl.itemId() == null ? null : inventory.item(rl.itemId()).orElse(null);
                if (item == null || !"RAW_MATERIAL".equals(item.kind())) {
                    throw new BusinessRuleException("ITEM_REQUIRED", "\"" + rl.description() + "\" is received over the weighbridge, so it needs a raw material from stock.");
                }
            }
            BigDecimal net = Amounts.extend(qty, price);
            subtotal = subtotal.add(net);
            rows.add(new Object[]{rl, qty, price, net, method});
        }
        subtotal = Amounts.money(subtotal);
        BigDecimal vatRate = Boolean.TRUE.equals(supplier.get("vat_registered")) ? PurchaseRules.VAT_PCT : BigDecimal.ZERO;
        BigDecimal vat = Amounts.percentOf(subtotal, vatRate);
        BigDecimal total = subtotal.add(vat);
        BigDecimal subtotalGhs = Amounts.money(subtotal.multiply(fx));
        BigDecimal totalGhs = Amounts.money(total.multiply(fx));
        BigDecimal limit = req.estimatedTotal().multiply(BigDecimal.ONE.add(settings.limits().poTolerancePct().divide(Amounts.HUNDRED, 6, RoundingMode.HALF_UP)));
        boolean needsGm = subtotalGhs.compareTo(limit) > 0;

        CurrentUser me = access.user();
        UUID id = Ids.newId();
        String no = numbers.next("PO", today.getYear());
        jdbc.sql("""
                INSERT INTO procurement.orders (id, po_no, requisition_id, quote_id, supplier_id, status, currency, fx_rate, subtotal, vat_rate, vat_amount,
                    total, subtotal_ghs, total_ghs, estimate_ghs, delivery_site, deliver_by, incoterm, payment_terms_days, advance_pct, terms,
                    direct_reason, award_reason, created_by, created_name)
                VALUES (:id, :no, :req, :quote, :supplier, :status, :cur, :fx, :sub, :vr, :vat, :total, :subGhs, :totalGhs, :est, :site, :by, :inco,
                    :days, :adv, :terms, :direct, :award, :user, :userName)
                """).param("id", id).param("no", no).param("req", req.id()).param("quote", quoteId).param("supplier", supplierId)
                .param("status", needsGm ? "AWAITING_APPROVAL" : "APPROVED").param("cur", currency).param("fx", fx).param("sub", subtotal).param("vr", vatRate)
                .param("vat", vat).param("total", total).param("subGhs", subtotalGhs).param("totalGhs", totalGhs).param("est", req.estimatedTotal())
                .param("site", site).param("by", deliverBy).param("inco", incoterm).param("days", termsDays).param("adv", advance).param("terms", termsText)
                .param("direct", directReason).param("award", awardReason).param("user", me.id()).param("userName", me.label()).update();
        int n = 1;
        for (Object[] r : rows) {
            RequisitionLineView rl = (RequisitionLineView) r[0];
            jdbc.sql("""
                    INSERT INTO procurement.order_lines (id, order_id, line_no, requisition_line_id, description, quantity, unit, unit_price, net, item_id,
                        receive_method)
                    VALUES (:id, :order, :n, :rl, :d, :q, :u, :p, :net, :item, :m)
                    """).param("id", Ids.newId()).param("order", id).param("n", n++).param("rl", rl.id()).param("d", rl.description()).param("q", r[1])
                    .param("u", rl.unit()).param("p", r[2]).param("net", r[3]).param("item", rl.itemId()).param("m", r[4]).update();
        }
        audit.record("procurement.order_created", "procurement_order", id, null, Map.of("no", no, "requisition", req.reqNo(), "supplier", supplierId,
                "totalGhs", totalGhs, "needsGeneralManager", needsGm, "direct", directReason != null));
        if (needsGm) {
            mail.toGeneralManagers("Purchase order " + no + " needs your approval", "Hello,\n\nPurchase order " + no + " for " + req.reqNo() + " (" + req.title()
                    + ") is GHS " + Amounts.moneyText(subtotalGhs) + " before VAT, above the approved estimate of GHS " + Amounts.moneyText(req.estimatedTotal())
                    + " by more than " + Amounts.quantityText(settings.limits().poTolerancePct()) + "%.\n\nPlease open it on the Purchase orders page to decide.\n\nGolden Cement procurement",
                    "procurement_order", id, "po-approve:" + id);
        }
        syncRequisition(req.id());
        return id;
    }


    PurchaseOrderView approve(UUID id, PurchaseNote in) {
        Row o = lock(id);
        CurrentUser gm = access.decider(Permission.PROCUREMENT_APPROVE, o.createdBy(), PurchaseRules.GM);
        requireStatus(o, "AWAITING_APPROVAL");
        String note = OperationsAccess.text(in == null ? null : in.note(), 500, "The note");
        decide(o, "APPROVED", gm, note);
        audit.record("procurement.order_approved", "procurement_order", id, Map.of("status", o.status()), Map.of("status", "APPROVED"));
        syncRequisition(o.requisitionId());
        return get(id);
    }

    PurchaseOrderView reject(UUID id, PurchaseNote in) {
        Row o = lock(id);
        CurrentUser gm = access.decider(Permission.PROCUREMENT_APPROVE, o.createdBy(), PurchaseRules.GM);
        requireStatus(o, "AWAITING_APPROVAL");
        String reason = PurchaseRules.text(in == null ? null : in.note(), 3, 500, "Say why it is rejected (3 to 500 characters).");
        decide(o, "REJECTED", gm, reason);
        audit.record("procurement.order_rejected", "procurement_order", id, Map.of("status", o.status()), Map.of("status", "REJECTED", "reason", reason));
        syncRequisition(o.requisitionId());
        return get(id);
    }

    PurchaseOrderView issue(UUID id) {
        access.require(Permission.PROCUREMENT_MANAGE, "issue purchase orders");
        Row o = lock(id);
        requireStatus(o, "APPROVED");
        CurrentUser me = access.user();
        changed(jdbc.sql("""
                UPDATE procurement.orders SET status = 'ISSUED', issued_by = :by, issued_name = :name, issued_at = :now, version = version + 1, updated_at = :now
                WHERE id = :id AND status = 'APPROVED'
                """).param("by", me.id()).param("name", me.label()).param("now", clock.now()).param("id", id).update(), o);
        var doc = documents.print(id);
        audit.record("procurement.order_issued", "procurement_order", id, Map.of("status", o.status()), Map.of("status", "ISSUED", "documentId", doc.id()));
        syncRequisition(o.requisitionId());
        return get(id);
    }

    PurchaseOrderView cancel(UUID id, PurchaseNote in) {
        access.require(Permission.PROCUREMENT_MANAGE, "cancel purchase orders");
        Row o = lock(id);
        if (jdbc.sql("SELECT count(*) FROM procurement.delivery_appointments WHERE order_id=:o AND status IN ('SCHEDULED','AWAITING_EXCEPTION','ARRIVED','RECEIVED')")
                .param("o",id).query(Long.class).single()>0) throw new BusinessRuleException("DELIVERIES_BOOKED","Cancel pending appointments or finish the truck visit before closing this order.");
        if (!List.of("AWAITING_APPROVAL", "APPROVED", "ISSUED").contains(o.status())) {
            throw new BusinessRuleException("WRONG_STATUS", o.poNo() + " is \"" + PurchaseRules.words(PurchaseRules.ORDER_WORDS, o.status()).toLowerCase()
                    + "\" and cannot be cancelled.");
        }
        if (jdbc.sql("SELECT count(*) FROM procurement.receipts WHERE order_id = :id").param("id", id).query(Long.class).single() > 0) {
            throw new BusinessRuleException("HAS_RECEIPTS", o.poNo() + " already has deliveries recorded. Close it short instead.");
        }
        String reason = PurchaseRules.text(in == null ? null : in.note(), 3, 500, "Say why it is cancelled (3 to 500 characters).");
        CurrentUser me = access.user();
        changed(jdbc.sql("""
                UPDATE procurement.orders SET status = 'CANCELLED', cancel_reason = :r, cancelled_by = :by, cancelled_name = :name, cancelled_at = :now,
                    version = version + 1, updated_at = :now WHERE id = :id AND status = :old
                """).param("r", reason).param("by", me.id()).param("name", me.label()).param("now", clock.now()).param("id", id).param("old", o.status()).update(), o);
        audit.record("procurement.order_cancelled", "procurement_order", id, Map.of("status", o.status()), Map.of("status", "CANCELLED", "reason", reason));
        syncRequisition(o.requisitionId());
        return get(id);
    }

    PurchaseOrderView close(UUID id, PurchaseNote in) {
        access.require(Permission.PROCUREMENT_MANAGE, "close purchase orders");
        Row o = lock(id);
        if (jdbc.sql("SELECT count(*) FROM procurement.delivery_appointments WHERE order_id=:o AND status IN ('SCHEDULED','AWAITING_EXCEPTION','ARRIVED','RECEIVED')")
                .param("o",id).query(Long.class).single()>0) throw new BusinessRuleException("DELIVERIES_BOOKED","Cancel pending appointments or finish the truck visit before closing this order.");
        requireStatus(o, "PART_RECEIVED");
        String reason = PurchaseRules.text(in == null ? null : in.note(), 3, 500, "Say why the rest is no longer expected (3 to 500 characters).");
        CurrentUser me = access.user();
        changed(jdbc.sql("""
                UPDATE procurement.orders SET status = 'CLOSED', close_reason = :r, closed_by = :by, closed_name = :name, closed_at = :now,
                    version = version + 1, updated_at = :now WHERE id = :id AND status = 'PART_RECEIVED'
                """).param("r", reason).param("by", me.id()).param("name", me.label()).param("now", clock.now()).param("id", id).update(), o);
        audit.record("procurement.order_closed", "procurement_order", id, Map.of("status", o.status()), Map.of("status", "CLOSED", "reason", reason));
        syncRequisition(o.requisitionId());
        return get(id);
    }

    @Transactional(readOnly = true)
    PdfFile pdf(UUID id) {
        CurrentUser me = access.user();
        if (!(me.has(Permission.PROCUREMENT_VIEW) || me.has(Permission.PAYABLES_EDIT))) {
            throw new BusinessRuleException("FORBIDDEN", "Your role does not allow you to open purchase orders.");
        }
        Row o = row(id);
        return new PdfFile(o.poNo() + ".pdf", documents.pdf(id));
    }

    record PdfFile(String name, byte[] bytes) {
    }


    @Transactional(readOnly = true)
    PurchaseOrderView get(UUID id) {
        Row o = row(id);
        requireSee(o);
        return render(o, true);
    }

    @Transactional(readOnly = true)
    List<PurchaseOrderView> list(String view, Integer limit) {
        access.require(Permission.PROCUREMENT_VIEW, "see purchase orders");
        String v = Values.oneOf(view == null ? "OPEN" : view, List.of("TO_APPROVE", "OPEN", "LATE", "DELIVERED", "ALL"),
                "Choose to approve, open, late, delivered or all.");
        String where = switch (v) {
            case "TO_APPROVE" -> "o.status = 'AWAITING_APPROVAL'";
            case "OPEN" -> "o.status IN ('AWAITING_APPROVAL','APPROVED','ISSUED','PART_RECEIVED')";
            case "LATE" -> "o.status IN ('ISSUED','PART_RECEIVED') AND o.deliver_by < :today";
            case "DELIVERED" -> "o.status IN ('RECEIVED','CLOSED')";
            default -> "true";
        };
        var q = jdbc.sql(SELECT + " WHERE " + where + " ORDER BY o.created_at DESC LIMIT :limit").param("limit", Requisitions.cap(limit));
        if ("LATE".equals(v)) {
            q = q.param("today", clock.today());
        }
        return q.query(Row.class).list().stream().map(o -> render(o, false)).toList();
    }

    @Transactional(readOnly = true)
    List<PurchaseOrderView> openFor(boolean weighbridge) {
        String where = "o.status IN ('ISSUED','PART_RECEIVED') AND EXISTS (SELECT 1 FROM procurement.order_lines l WHERE l.order_id = o.id AND l.receive_method "
                + (weighbridge ? "= 'WEIGHBRIDGE'" : "IN ('STORE','SERVICE')") + ")";
        return jdbc.sql(SELECT + " WHERE " + where + " ORDER BY o.deliver_by LIMIT 200").query(Row.class).list().stream().map(o -> render(o, true)).toList();
    }

    List<PurchaseOrderView> delivered() {
        return jdbc.sql(SELECT + """
                 WHERE o.status IN ('RECEIVED','CLOSED')
                 ORDER BY (SELECT max(r.received_on) FROM procurement.receipts r WHERE r.order_id = o.id AND r.voided_at IS NULL) DESC NULLS LAST, o.created_at DESC LIMIT 50
                """).query(Row.class).list().stream().map(o -> render(o, true)).toList();
    }

    Row lock(UUID id) {
        return jdbc.sql(SELECT + " WHERE o.id = :id FOR UPDATE OF o").param("id", id).query(Row.class).optional()
                .orElseThrow(() -> NotFoundException.of("Purchase order", id));
    }

    @Transactional(readOnly = true)
    Row row(UUID id) {
        return jdbc.sql(SELECT + " WHERE o.id = :id").param("id", id).query(Row.class).optional().orElseThrow(() -> NotFoundException.of("Purchase order", id));
    }

    void requireSee(Row o) {
        CurrentUser me = access.user();
        if (!(me.has(Permission.PROCUREMENT_VIEW) || me.has(Permission.PAYABLES_EDIT) || o.requesterId().equals(me.id()))) {
            throw new BusinessRuleException("FORBIDDEN", "Your role does not allow you to open purchase orders.");
        }
    }

    PurchaseOrderView render(Row o, boolean detail) {
        List<PurchaseOrderLineView> lines = detail ? lines(o.id()) : List.of();
        List<PurchaseReceiptView> receipts = detail ? receipts(o.id()) : List.of();
        List<PurchaseInvoiceView> invoices = detail ? invoices("o.id = :key AND i.status <> 'REJECTED'", o.id()) : List.of();
        boolean late = List.of("ISSUED", "PART_RECEIVED").contains(o.status()) && o.deliverBy().isBefore(clock.today());
        boolean pdf = !List.of("AWAITING_APPROVAL", "APPROVED", "REJECTED").contains(o.status()) && documents.latest(o.id()).isPresent();
        return new PurchaseOrderView(o.id(), o.poNo(), o.requisitionId(), o.reqNo(), o.title(), o.department(), o.category(), o.requesterId(), o.supplierId(),
                o.supplierName(), o.status(), PurchaseRules.words(PurchaseRules.ORDER_WORDS, o.status()), late, o.currency(), o.fxRate(), o.subtotal(),
                o.vatRate(), o.vatAmount(), o.total(), o.totalGhs(), o.estimateGhs(), o.deliverySite(), o.deliverBy(), o.incoterm(), o.paymentTermsDays(),
                o.advancePct(), o.terms(), o.directReason(), o.awardReason(), o.createdName(), o.createdAt(), o.decidedName(), o.decidedAt(), o.decisionNote(),
                o.issuedAt(), o.cancelReason(), o.closeReason(), pdf, lines, receipts, invoices);
    }

    @Transactional(readOnly = true)
    List<PurchaseOrderLineView> lines(UUID orderId) {
        return jdbc.sql("""
                SELECT ol.id, ol.line_no, ol.requisition_line_id, ol.description, ol.quantity, ol.unit, ol.unit_price, ol.net, ol.item_id, i.code AS item_code,
                       ol.receive_method,
                       coalesce((SELECT sum(rl.received) FROM procurement.receipt_lines rl JOIN procurement.receipts r ON r.id = rl.receipt_id
                                 WHERE rl.order_line_id = ol.id AND r.voided_at IS NULL), 0) AS received,
                       coalesce((SELECT sum(%s) FROM procurement.receipt_lines rl JOIN procurement.receipts r ON r.id = rl.receipt_id
                                 WHERE rl.order_line_id = ol.id AND r.voided_at IS NULL), 0) AS rejected
                FROM procurement.order_lines ol LEFT JOIN inventory.items i ON i.id = ol.item_id WHERE ol.order_id = :id ORDER BY ol.line_no
                """.formatted(PurchaseRules.REJECTED_QTY)).param("id", orderId).query((rs, n) -> {
                    BigDecimal quantity = rs.getBigDecimal("quantity");
                    BigDecimal received = rs.getBigDecimal("received");
                    BigDecimal rejected = rs.getBigDecimal("rejected");
                    BigDecimal accepted = received.subtract(rejected);
                    return new PurchaseOrderLineView(rs.getObject("id", UUID.class), rs.getInt("line_no"), rs.getObject("requisition_line_id", UUID.class),
                            rs.getString("description"), quantity, rs.getString("unit"), rs.getBigDecimal("unit_price"), rs.getBigDecimal("net"),
                            rs.getObject("item_id", UUID.class), rs.getString("item_code"), rs.getString("receive_method"), received, rejected, accepted,
                            quantity.subtract(accepted).max(BigDecimal.ZERO));
                }).list();
    }

    @Transactional(readOnly = true)
    List<PurchaseReceiptView> receipts(UUID orderId) {
        Map<UUID, List<PurchaseReceiptLineView>> byReceipt = new LinkedHashMap<>();
        jdbc.sql("""
                SELECT rl.id, rl.receipt_id, rl.order_line_id, ol.description, rl.received, %s AS rejected, rl.reject_reason, %s AS lab_rejected, rl.invoice_id
                FROM procurement.receipt_lines rl JOIN procurement.receipts r ON r.id = rl.receipt_id JOIN procurement.order_lines ol ON ol.id = rl.order_line_id
                WHERE r.order_id = :id ORDER BY ol.line_no
                """.formatted(PurchaseRules.REJECTED_QTY, PurchaseRules.LAB_REJECTED)).param("id", orderId).query().listOfRows().forEach(r -> {
                    BigDecimal received = (BigDecimal) r.get("received");
                    BigDecimal rejected = (BigDecimal) r.get("rejected");
                    boolean lab = Boolean.TRUE.equals(r.get("lab_rejected"));
                    byReceipt.computeIfAbsent((UUID) r.get("receipt_id"), k -> new ArrayList<>()).add(new PurchaseReceiptLineView((UUID) r.get("id"),
                            (UUID) r.get("order_line_id"), (String) r.get("description"), received, rejected, received.subtract(rejected),
                            lab ? "Rejected by the laboratory" : (String) r.get("reject_reason"), lab, (UUID) r.get("invoice_id")));
                });
        return jdbc.sql("""
                SELECT id, grn_no, kind, ticket_no, delivery_note, received_on, note, voided_at, void_reason, created_name, created_at
                FROM procurement.receipts WHERE order_id = :id ORDER BY created_at
                """).param("id", orderId).query((rs, n) -> new PurchaseReceiptView(rs.getObject("id", UUID.class), rs.getString("grn_no"), rs.getString("kind"),
                rs.getString("ticket_no"), rs.getString("delivery_note"), rs.getObject("received_on", LocalDate.class), rs.getString("note"),
                rs.getObject("voided_at") != null, rs.getString("void_reason"), rs.getString("created_name"), rs.getObject("created_at", OffsetDateTime.class),
                byReceipt.getOrDefault(rs.getObject("id", UUID.class), List.of()))).list();
    }

    @Transactional(readOnly = true)
    List<PurchaseInvoiceView> invoices(String where, Object key) {
        return jdbc.sql("""
                SELECT i.id, i.order_id, o.po_no, s.name AS supplier_name, i.invoice_no, i.invoice_date, i.printed_total, i.net_total, i.vat_total, o.currency,
                       i.bill_id, i.bill_no, i.match_note, i.created_name, i.created_at, i.status, i.hold_reasons, i.superseded_at, i.superseded_reason
                FROM procurement.invoices i JOIN procurement.orders o ON o.id = i.order_id JOIN payables.suppliers s ON s.id = i.supplier_id
                WHERE %s ORDER BY i.created_at DESC LIMIT 500
                """.formatted(where)).param("key", key).query().listOfRows().stream().map(r -> {
                    UUID billId = (UUID) r.get("bill_id");
                    var state = billId == null ? java.util.Optional.<PayablesApi.BillState>empty() : payables.billState(billId);
                    String status = state.map(PayablesApi.BillState::status).orElse(null);
                    return new PurchaseInvoiceView((UUID) r.get("id"), (UUID) r.get("order_id"), (String) r.get("po_no"), (String) r.get("supplier_name"),
                            (String) r.get("invoice_no"), ((java.sql.Date) r.get("invoice_date")).toLocalDate(), (BigDecimal) r.get("printed_total"),
                            (BigDecimal) r.get("net_total"), (BigDecimal) r.get("vat_total"), (String) r.get("currency"), billId, (String) r.get("bill_no"),
                            status, status == null ? null : PurchaseRules.words(PurchaseRules.BILL_WORDS, status),
                            state.map(PayablesApi.BillState::total).orElse(null), state.map(PayablesApi.BillState::paidTotal).orElse(null),
                            state.map(PayablesApi.BillState::creditedTotal).orElse(null),
                            state.map(s -> List.of("REJECTED", "VOID").contains(s.status()) ? BigDecimal.ZERO : s.total().subtract(s.paidTotal()).subtract(s.creditedTotal()).max(BigDecimal.ZERO)).orElse(null),
                            state.map(PayablesApi.BillState::dueDate).orElse(null), (String) r.get("match_note"), (String) r.get("created_name"),
                            r.get("created_at") instanceof java.sql.Timestamp t ? t.toInstant().atZone(clock.zone()).toOffsetDateTime()
                                    : (OffsetDateTime) r.get("created_at"), (String) r.get("status"), (String) r.get("hold_reasons"),
                            r.get("superseded_at") instanceof java.sql.Timestamp st ? st.toInstant().atZone(clock.zone()).toOffsetDateTime()
                                    : (OffsetDateTime) r.get("superseded_at"), (String) r.get("superseded_reason"),
                            jdbc.sql("""
                              SELECT DISTINCT a.id,a.appointment_no,a.vehicle_reg,rec.ticket_no,rec.grn_no
                              FROM procurement.receipt_lines rl JOIN procurement.receipts rec ON rec.id=rl.receipt_id
                              JOIN procurement.delivery_appointments a ON a.id=rec.delivery_appointment_id
                              WHERE rl.invoice_id=:i ORDER BY a.appointment_no
                              """).param("i",r.get("id")).query(com.pms.finance.procurement.ProcurementViews.PurchaseDeliveryRef.class).list());
                }).toList();
    }


    void refresh(UUID orderId) {
        Row o = lock(orderId);
        if (!List.of("ISSUED", "PART_RECEIVED", "RECEIVED").contains(o.status())) {
            return;
        }
        List<PurchaseOrderLineView> lines = lines(orderId);
        boolean any = lines.stream().anyMatch(l -> l.accepted().signum() > 0);
        boolean all = !lines.isEmpty() && lines.stream().allMatch(l -> l.accepted().compareTo(l.quantity()) >= 0);
        String status = all ? "RECEIVED" : any ? "PART_RECEIVED" : "ISSUED";
        if (!status.equals(o.status())
                && jdbc.sql("UPDATE procurement.orders SET status = :s, version = version + 1, updated_at = :now WHERE id = :id AND status = :old")
                        .param("s", status).param("now", clock.now()).param("id", orderId).param("old", o.status()).update() == 1) {
            audit.record("procurement.order_delivery_status", "procurement_order", orderId, Map.of("status", o.status()), Map.of("status", status));
            syncRequisition(o.requisitionId());
        }
    }

    @Transactional(readOnly = true)
    List<UUID> awaitingDeliveryCheck() {
        return jdbc.sql("""
                SELECT o.id FROM procurement.orders o WHERE o.status IN ('ISSUED','PART_RECEIVED','RECEIVED')
                  AND EXISTS (SELECT 1 FROM procurement.receipts r WHERE r.order_id = o.id AND r.kind = 'WEIGHBRIDGE') ORDER BY o.created_at LIMIT 500
                """).query(UUID.class).list();
    }

    void syncRequisition(UUID requisitionId) {
        String current = jdbc.sql("SELECT status FROM procurement.requisitions WHERE id = :id").param("id", requisitionId).query(String.class).single();
        if (!List.of("APPROVED", "ORDERED", "DONE").contains(current)) {
            return;
        }
        List<String> live = jdbc.sql("SELECT status FROM procurement.orders WHERE requisition_id = :id AND status NOT IN ('REJECTED','CANCELLED')")
                .param("id", requisitionId).query(String.class).list();
        String status = live.isEmpty() ? "APPROVED"
                : live.stream().allMatch(s -> List.of("RECEIVED", "CLOSED").contains(s)) ? "DONE"
                : live.stream().anyMatch(s -> !"AWAITING_APPROVAL".equals(s)) ? "ORDERED" : "APPROVED";
        if (!status.equals(current)
                && jdbc.sql("UPDATE procurement.requisitions SET status = :s, version = version + 1, updated_at = :now WHERE id = :id AND status = :old")
                        .param("s", status).param("now", clock.now()).param("id", requisitionId).param("old", current).update() == 1) {
            audit.record("procurement.requisition_status", "procurement_requisition", requisitionId, Map.of("status", current), Map.of("status", status));
        }
    }

    private void requireStatus(Row o, String status) {
        if (!status.equals(o.status())) {
            throw new BusinessRuleException("WRONG_STATUS", o.poNo() + " is \"" + PurchaseRules.words(PurchaseRules.ORDER_WORDS, o.status()).toLowerCase()
                    + "\", so this cannot be done now.");
        }
    }

    private void decide(Row o, String status, CurrentUser gm, String note) {
        changed(jdbc.sql("""
                UPDATE procurement.orders SET status = :status, decided_by = :by, decided_name = :name, decided_at = :now, decision_note = :note,
                    version = version + 1, updated_at = :now WHERE id = :id AND status = :old
                """).param("status", status).param("by", gm.id()).param("name", gm.label()).param("now", clock.now()).param("note", note).param("id", o.id())
                .param("old", o.status()).update(), o);
    }

    private void changed(int rows, Row o) {
        if (rows != 1) {
            throw new BusinessRuleException("WRONG_STATUS", o.poNo() + " was just changed by someone else. Open it again.");
        }
    }
}
