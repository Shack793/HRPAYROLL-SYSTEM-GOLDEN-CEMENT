// Receiving: the store counts deliveries in, the requester confirms services, and weighbridge tickets attach to the supplier's open order.
package com.pms.finance.procurement.internal;

import com.pms.finance.inventory.InventoryApi;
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
import com.pms.finance.procurement.ProcurementInputs.PurchaseReceiptInput;
import com.pms.finance.procurement.ProcurementInputs.PurchaseReceiptLineInput;
import com.pms.finance.procurement.ProcurementInputs.PurchaseTicketInput;
import com.pms.finance.procurement.ProcurementViews.PurchaseOrderLineView;
import com.pms.finance.procurement.ProcurementViews.PurchaseOrderView;
import com.pms.finance.procurement.ProcurementViews.PurchaseReceivingView;
import com.pms.finance.procurement.ProcurementViews.PurchaseTicketView;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
class Receiving {

    private final JdbcClient jdbc;
    private final AuditService audit;
    private final OperationsAccess access;
    private final FinanceClock clock;
    private final NumberSeries numbers;
    private final InventoryApi inventory;
    private final PayablesApi payables;
    private final Orders orders;

    Receiving(JdbcClient jdbc, AuditService audit, OperationsAccess access, FinanceClock clock, NumberSeries numbers, InventoryApi inventory,
              PayablesApi payables, Orders orders) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.access = access;
        this.clock = clock;
        this.numbers = numbers;
        this.inventory = inventory;
        this.payables = payables;
        this.orders = orders;
    }

    PurchaseOrderView receive(UUID orderId, PurchaseReceiptInput in) {
        CurrentUser me = access.user();
        Orders.Row o = orders.lock(orderId);
        if (!List.of("ISSUED", "PART_RECEIVED").contains(o.status())) {
            throw new BusinessRuleException("WRONG_STATUS", o.poNo() + " is \"" + PurchaseRules.words(PurchaseRules.ORDER_WORDS, o.status()).toLowerCase()
                    + "\", so nothing can be received on it now.");
        }
        if (in == null || in.lines() == null || in.lines().isEmpty()) {
            throw new BusinessRuleException("REQUIRED", "Enter what was received.");
        }
        Map<UUID, PurchaseOrderLineView> lines = new LinkedHashMap<>();
        orders.lines(orderId).forEach(l -> lines.put(l.id(), l));
        Set<UUID> seen = new HashSet<>();
        Set<String> methods = new HashSet<>();
        for (PurchaseReceiptLineInput l : in.lines()) {
            if (l == null || l.orderLineId() == null || !lines.containsKey(l.orderLineId()) || !seen.add(l.orderLineId())) {
                throw new BusinessRuleException("BAD_LINES", "Each line must be one of the order's items, once.");
            }
            methods.add(lines.get(l.orderLineId()).receiveMethod());
        }
        if (methods.size() != 1 || methods.contains("WEIGHBRIDGE")) {
            throw new BusinessRuleException("BAD_LINES", methods.contains("WEIGHBRIDGE")
                    ? "Raw materials arrive over the weighbridge and attach to the order by themselves. Use the weighbridge ticket link if one did not."
                    : "Receive store items and services separately.");
        }
        String kind = methods.iterator().next();
        if ("STORE".equals(kind) && !PurchaseRules.canReceiveInStore(me)) {
            throw new BusinessRuleException("FORBIDDEN", "Your role does not allow you to count deliveries into the store.");
        }
        if ("SERVICE".equals(kind) && !o.requesterId().equals(me.id()) && !me.has(Permission.PROCUREMENT_APPROVE)) {
            throw new BusinessRuleException("FORBIDDEN", "Only the person who asked for the work, or the general manager, confirms it was done.");
        }
        LocalDate today = clock.today();
        String note = "STORE".equals(kind) ? OperationsAccess.requiredText(in.deliveryNote(), 60, "Enter the supplier's delivery note number.")
                : OperationsAccess.text(in.deliveryNote(), 60, "The delivery note");
        LocalDate on = Values.day(in.receivedOn(), today.minusDays(30), today, "The date received is within the last 30 days, not in the future.");
        String remarks = OperationsAccess.text(in.note(), 500, "The note");
        boolean any = false;
        List<Object[]> rows = new ArrayList<>();
        for (PurchaseReceiptLineInput l : in.lines()) {
            PurchaseOrderLineView ol = lines.get(l.orderLineId());
            BigDecimal received = Values.decimal(l.received() == null ? BigDecimal.ZERO : l.received(), BigDecimal.ZERO, PurchaseRules.MAX_QUANTITY, 3,
                    "Enter how much of \"" + ol.description() + "\" was received (up to 3 decimals).");
            BigDecimal rejected = Values.decimal(l.rejected() == null ? BigDecimal.ZERO : l.rejected(), BigDecimal.ZERO, PurchaseRules.MAX_QUANTITY, 3,
                    "Enter how much of \"" + ol.description() + "\" was rejected (up to 3 decimals).");
            if (rejected.compareTo(received) > 0) {
                throw new BusinessRuleException("BAD_REJECTED", "You cannot reject more of \"" + ol.description() + "\" than was received.");
            }
            String reason = OperationsAccess.text(l.rejectReason(), 300, "The reason");
            if (rejected.signum() > 0 && (reason == null || "SERVICE".equals(kind))) {
                throw new BusinessRuleException("REASON_REQUIRED", "SERVICE".equals(kind) ? "Work is confirmed or not: leave nothing rejected."
                        : "Say why \"" + ol.description() + "\" was rejected.");
            }
            BigDecimal accepted = received.subtract(rejected);
            if (ol.accepted().add(accepted).compareTo(ol.quantity()) > 0) {
                throw new BusinessRuleException("OVER_ORDERED", "\"" + ol.description() + "\": " + Amounts.quantityText(ol.accepted()) + " of "
                        + Amounts.quantityText(ol.quantity()) + " already accepted, so " + Amounts.quantityText(accepted) + " more is over the order.");
            }
            any |= received.signum() > 0;
            rows.add(new Object[]{ol, received, rejected, rejected.signum() > 0 ? reason : null});
        }
        if (!any) {
            throw new BusinessRuleException("NOTHING_RECEIVED", "Enter a quantity received on at least one line.");
        }
        UUID id = Ids.newId();
        String grn = numbers.next("GRN", today.getYear());
        jdbc.sql("""
                INSERT INTO procurement.receipts (id, grn_no, order_id, kind, delivery_note, received_on, note, created_by, created_name)
                VALUES (:id, :grn, :order, :kind, :dn, :on, :note, :by, :name)
                """).param("id", id).param("grn", grn).param("order", orderId).param("kind", kind).param("dn", note).param("on", on).param("note", remarks)
                .param("by", me.id()).param("name", me.label()).update();
        for (Object[] r : rows) {
            PurchaseOrderLineView ol = (PurchaseOrderLineView) r[0];
            if (((BigDecimal) r[1]).signum() == 0) {
                continue;
            }
            insertLine(id, ol.id(), (BigDecimal) r[1], (BigDecimal) r[2], (String) r[3]);
        }
        if ("STORE".equals(kind)) {
            stockIn(id, grn, o, on, rows);
        }
        audit.record("procurement.goods_received", "procurement_receipt", id, null, Map.of("grn", grn, "order", o.poNo(), "kind", kind));
        orders.refresh(orderId);
        return orders.get(orderId);
    }

    private void insertLine(UUID receiptId, UUID orderLineId, BigDecimal received, BigDecimal rejected, String reason) {
        jdbc.sql("""
                INSERT INTO procurement.receipt_lines (id, receipt_id, order_line_id, received, rejected, reject_reason)
                VALUES (:id, :r, :l, :rec, :rej, :reason)
                """).param("id", Ids.newId()).param("r", receiptId).param("l", orderLineId).param("rec", received).param("rej", rejected).param("reason", reason)
                .update();
    }

    private void stockIn(UUID receiptId, String grn, Orders.Row o, LocalDate on, List<Object[]> rows) {
        Map<String, InventoryApi.Posting.Line> stock = new LinkedHashMap<>();
        List<PayablesApi.GoodsReceived.ReceivedLine> packaging = new ArrayList<>();
        for (Object[] r : rows) {
            PurchaseOrderLineView ol = (PurchaseOrderLineView) r[0];
            BigDecimal accepted = ((BigDecimal) r[1]).subtract((BigDecimal) r[2]);
            if (ol.itemId() == null || accepted.signum() <= 0) {
                continue;
            }
            InventoryApi.Item item = inventory.item(ol.itemId()).orElseThrow(() -> NotFoundException.of("Stock item", ol.itemId()));
            String place = "SPARE".equals(item.kind()) ? InventoryApi.STORES : InventoryApi.RAW_MATERIALS;
            stock.merge(item.id() + place, new InventoryApi.Posting.Line(item.id(), place, accepted), (a, b) -> new InventoryApi.Posting.Line(a.itemId(), place,
                    a.quantity().add(b.quantity())));
            if ("PACKAGING".equals(item.kind())) {
                packaging.add(new PayablesApi.GoodsReceived.ReceivedLine(item.code(), ol.description(), accepted, item.uom(), ol.unitPrice()));
            }
        }
        if (!stock.isEmpty()) {
            inventory.post(new InventoryApi.Posting("RECEIPT", "PROCUREMENT_RECEIPT", receiptId, grn, clock.now(), "From " + o.supplierName() + ", " + o.poNo(),
                    new ArrayList<>(stock.values())));
        }
        if (!packaging.isEmpty()) {
            payables.receiveGoods(new PayablesApi.GoodsReceived(grn, o.poNo(), o.supplierId().toString(), on, o.currency(), "PACKAGING", packaging));
        }
    }


    Optional<UUID> attach(UUID ticketId, String ticketNo, UUID supplierId, String itemCode, BigDecimal tonnes, LocalDate receivedOn) {
        if (supplierId == null || itemCode == null || tonnes == null || tonnes.signum() <= 0) {
            return Optional.empty();
        }
        if (jdbc.sql("SELECT count(*) FROM procurement.receipts WHERE ticket_id = :t").param("t", ticketId).query(Long.class).single() > 0) {
            return Optional.empty();
        }
        List<UUID> candidates = jdbc.sql("""
                SELECT o.id FROM procurement.orders o
                WHERE o.supplier_id = :s AND o.status IN ('ISSUED','PART_RECEIVED','RECEIVED')
                  AND EXISTS (SELECT 1 FROM procurement.order_lines l JOIN inventory.items i ON i.id = l.item_id
                              WHERE l.order_id = o.id AND l.receive_method = 'WEIGHBRIDGE' AND i.code = :code)
                ORDER BY o.deliver_by, o.created_at LIMIT 20
                """).param("s", supplierId).param("code", itemCode.strip().toUpperCase()).query(UUID.class).list();
        for (UUID candidate : candidates) {
            orders.refresh(candidate);
            if (List.of("ISSUED", "PART_RECEIVED").contains(orders.row(candidate).status())) {
                return Optional.of(attachTo(candidate, ticketId, ticketNo, itemCode, tonnes, receivedOn));
            }
        }
        return Optional.empty();
    }

    private UUID attachTo(UUID orderId, UUID ticketId, String ticketNo, String itemCode, BigDecimal tonnes, LocalDate receivedOn) {
        Orders.Row o = orders.lock(orderId);
        UUID line = jdbc.sql("""
                SELECT l.id FROM procurement.order_lines l JOIN inventory.items i ON i.id = l.item_id
                WHERE l.order_id = :o AND l.receive_method = 'WEIGHBRIDGE' AND i.code = :code ORDER BY l.line_no LIMIT 1
                """).param("o", orderId).param("code", itemCode.strip().toUpperCase()).query(UUID.class).single();
        CurrentUser me = access.user();
        UUID id = Ids.newId();
        String grn = numbers.next("GRN", clock.today().getYear());
        jdbc.sql("""
                INSERT INTO procurement.receipts (id, grn_no, order_id, kind, ticket_id, ticket_no, received_on, created_by, created_name)
                VALUES (:id, :grn, :order, 'WEIGHBRIDGE', :ticket, :no, :on, :by, :name)
                """).param("id", id).param("grn", grn).param("order", orderId).param("ticket", ticketId).param("no", ticketNo).param("on", receivedOn)
                .param("by", me.id()).param("name", me.label()).update();
        insertLine(id, line, tonnes.setScale(3, RoundingMode.HALF_UP), BigDecimal.ZERO, null);
        audit.record("procurement.ticket_attached", "procurement_receipt", id, null, Map.of("grn", grn, "ticket", ticketNo, "order", o.poNo(), "tonnes", tonnes));
        orders.refresh(orderId);
        return id;
    }

    PurchaseOrderView linkTicket(UUID orderId, PurchaseTicketInput in) {
        CurrentUser me = access.user();
        if (!me.has(Permission.PROCUREMENT_MANAGE) && !me.has(Permission.RAW_MATERIALS_MANAGE)) {
            throw new BusinessRuleException("FORBIDDEN", "Your role does not allow you to link weighbridge tickets to orders.");
        }
        Orders.Row o = orders.lock(orderId);
        if (!List.of("ISSUED", "PART_RECEIVED").contains(o.status())) {
            throw new BusinessRuleException("WRONG_STATUS", o.poNo() + " is not waiting for deliveries.");
        }
        if (in == null || in.ticketId() == null) {
            throw new BusinessRuleException("REQUIRED", "Choose the weighbridge ticket.");
        }
        Map<String, Object> t = jdbc.sql("""
                SELECT t.id, t.ticket_no, t.supplier_id, i.code AS item_code, t.net_kg, t.weighed_at
                FROM weighbridge.tickets t LEFT JOIN inventory.items i ON i.id = t.item_id
                WHERE t.id = :id AND t.operation = 'RECEIPT' AND t.outcome = 'RECEIVED' AND t.voided_at IS NULL
                """).param("id", in.ticketId()).query().listOfRows().stream().findFirst()
                .orElseThrow(() -> new BusinessRuleException("BAD_TICKET", "That is not a received, valid weighbridge ticket."));
        if (!o.supplierId().equals(t.get("supplier_id"))) {
            throw new BusinessRuleException("WRONG_SUPPLIER", "That ticket was weighed for another supplier than " + o.supplierName() + ".");
        }
        if (jdbc.sql("SELECT count(*) FROM procurement.receipts WHERE ticket_id = :t").param("t", in.ticketId()).query(Long.class).single() > 0) {
            throw new BusinessRuleException("ALREADY_LINKED", "That ticket is already on an order.");
        }
        String code = (String) t.get("item_code");
        if (code == null || orders.lines(orderId).stream().noneMatch(l -> "WEIGHBRIDGE".equals(l.receiveMethod()) && code.equals(l.itemCode()))) {
            throw new BusinessRuleException("WRONG_MATERIAL", "That ticket's material is not on " + o.poNo() + " for the weighbridge.");
        }
        BigDecimal tonnes = ((BigDecimal) t.get("net_kg")).divide(new BigDecimal("1000"), 3, RoundingMode.HALF_UP);
        LocalDate on = ((OffsetDateTime) toOffset(t.get("weighed_at"))).atZoneSameInstant(clock.zone()).toLocalDate();
        attachTo(orderId, in.ticketId(), (String) t.get("ticket_no"), code, tonnes, on);
        return orders.get(orderId);
    }

    private OffsetDateTime toOffset(Object v) {
        return v instanceof java.sql.Timestamp ts ? ts.toInstant().atZone(clock.zone()).toOffsetDateTime() : (OffsetDateTime) v;
    }

    void voidTicket(UUID ticketId, String reason) {
        Map<String, Object> r = jdbc.sql("SELECT id, order_id FROM procurement.receipts WHERE ticket_id = :t AND voided_at IS NULL").param("t", ticketId).query()
                .listOfRows().stream().findFirst().orElse(null);
        if (r == null) {
            return;
        }
        jdbc.sql("UPDATE procurement.receipts SET voided_at = :now, void_reason = :reason WHERE id = :id").param("now", clock.now())
                .param("reason", reason == null ? "Weighbridge ticket voided" : reason.length() > 300 ? reason.substring(0, 300) : reason).param("id", r.get("id")).update();
        audit.record("procurement.ticket_voided", "procurement_receipt", r.get("id"), null, Map.of("ticket", ticketId.toString()));
        orders.refresh((UUID) r.get("order_id"));
    }


    @Transactional(readOnly = true)
    PurchaseReceivingView view() {
        CurrentUser me = access.user();
        boolean store = PurchaseRules.canReceiveInStore(me);
        boolean buyer = me.has(Permission.PROCUREMENT_VIEW);
        if (!store && !buyer && !PurchaseRules.isStaff(me)) {
            throw new BusinessRuleException("FORBIDDEN", "Your role does not allow you to see deliveries.");
        }
        boolean bridgeRole = buyer || me.has(Permission.RAW_MATERIALS_MANAGE);
        List<PurchaseOrderView> stores = store || buyer ? orders.openFor("STORE", false) : List.of();
        List<PurchaseOrderView> services = orders.openFor("SERVICE", !(buyer || me.has(Permission.PROCUREMENT_APPROVE)));
        List<PurchaseOrderView> bridge = bridgeRole ? orders.openFor("WEIGHBRIDGE", false) : List.of();
        List<PurchaseTicketView> tickets = bridgeRole ? looseTickets() : List.of();
        return new PurchaseReceivingView(stores, services, bridge, tickets);
    }

    @Transactional(readOnly = true)
    List<PurchaseTicketView> looseTickets() {
        return jdbc.sql("""
                SELECT t.id, t.ticket_no, t.supplier_id, p.name, t.material, t.net_kg, t.weighed_at
                FROM weighbridge.tickets t JOIN payables.suppliers p ON p.id = t.supplier_id
                WHERE t.operation = 'RECEIPT' AND t.outcome = 'RECEIVED' AND t.voided_at IS NULL AND t.weighed_at > :since
                  AND NOT EXISTS (SELECT 1 FROM procurement.receipts r WHERE r.ticket_id = t.id)
                  AND EXISTS (SELECT 1 FROM procurement.orders o WHERE o.supplier_id = t.supplier_id AND o.status IN ('ISSUED','PART_RECEIVED'))
                ORDER BY t.weighed_at DESC LIMIT 100
                """).param("since", clock.now().minusDays(30)).query().listOfRows().stream().map(r -> new PurchaseTicketView((UUID) r.get("id"),
                (String) r.get("ticket_no"), (UUID) r.get("supplier_id"), (String) r.get("name"), (String) r.get("material"),
                ((BigDecimal) r.get("net_kg")).divide(new BigDecimal("1000"), 3, RoundingMode.HALF_UP),
                toOffset(r.get("weighed_at")).atZoneSameInstant(clock.zone()).toLocalDate())).toList();
    }
}
