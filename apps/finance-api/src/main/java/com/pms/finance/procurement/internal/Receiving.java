// Receiving: procurement marks what suppliers delivered, and weighbridge tickets attach to the supplier's open order by themselves.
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
    private final PurchaseSettings settings;
    private final DeliveryAppointments appointments;

    Receiving(JdbcClient jdbc, AuditService audit, OperationsAccess access, FinanceClock clock, NumberSeries numbers, InventoryApi inventory,
              PayablesApi payables, Orders orders, PurchaseSettings settings, DeliveryAppointments appointments) {
        this.appointments = appointments;
        this.jdbc = jdbc;
        this.audit = audit;
        this.access = access;
        this.clock = clock;
        this.numbers = numbers;
        this.inventory = inventory;
        this.payables = payables;
        this.orders = orders;
        this.settings = settings;
    }

    PurchaseOrderView receive(UUID orderId, PurchaseReceiptInput in) {
        access.require(Permission.PROCUREMENT_MANAGE, "mark deliveries");
        CurrentUser me = access.user();
        Orders.Row o = orders.lock(orderId);
        if (!List.of("ISSUED", "PART_RECEIVED").contains(o.status())) {
            throw new BusinessRuleException("WRONG_STATUS", o.poNo() + " is \"" + PurchaseRules.words(PurchaseRules.ORDER_WORDS, o.status()).toLowerCase()
                    + "\", so nothing can be marked as delivered on it now.");
        }
        if (in == null || in.lines() == null || in.lines().isEmpty()) {
            throw new BusinessRuleException("REQUIRED", "Enter what was delivered.");
        }
        Map<UUID, PurchaseOrderLineView> lines = new LinkedHashMap<>();
        orders.lines(orderId).forEach(l -> lines.put(l.id(), l));
        Set<UUID> seen = new HashSet<>();
        for (PurchaseReceiptLineInput l : in.lines()) {
            if (l == null || l.orderLineId() == null || !lines.containsKey(l.orderLineId()) || !seen.add(l.orderLineId())) {
                throw new BusinessRuleException("BAD_LINES", "Each line must be one of the order's items, once.");
            }
            if ("WEIGHBRIDGE".equals(lines.get(l.orderLineId()).receiveMethod())) {
                throw new BusinessRuleException("BAD_LINES", "Loads over the weighbridge are added to the order by themselves. Use the ticket link if one did not attach.");
            }
        }
        LocalDate today = clock.today();
        String note = OperationsAccess.text(in.deliveryNote(), 60, "The delivery note");
        LocalDate on = in.receivedOn() == null ? today : Values.day(in.receivedOn(), today.minusDays(30), today, "The date delivered is within the last 30 days, not in the future.");
        String remarks = OperationsAccess.text(in.note(), 500, "The note");
        List<Object[]> rows = new ArrayList<>();
        for (PurchaseReceiptLineInput l : in.lines()) {
            PurchaseOrderLineView ol = lines.get(l.orderLineId());
            BigDecimal received = Values.decimal(l.received() == null ? BigDecimal.ZERO : l.received(), BigDecimal.ZERO, PurchaseRules.MAX_QUANTITY, 3,
                    "Enter how much of \"" + ol.description() + "\" was delivered (up to 3 decimals).");
            BigDecimal rejected = Values.decimal(l.rejected() == null ? BigDecimal.ZERO : l.rejected(), BigDecimal.ZERO, PurchaseRules.MAX_QUANTITY, 3,
                    "Enter how much of \"" + ol.description() + "\" was not accepted (up to 3 decimals).");
            if (rejected.compareTo(received) > 0) {
                throw new BusinessRuleException("BAD_REJECTED", "More of \"" + ol.description() + "\" was not accepted than was delivered.");
            }
            String reason = OperationsAccess.text(l.rejectReason(), 300, "The reason");
            if (rejected.signum() > 0 && reason == null) {
                throw new BusinessRuleException("REASON_REQUIRED", "Say why \"" + ol.description() + "\" was not accepted.");
            }
            BigDecimal accepted = received.subtract(rejected);
            if (ol.accepted().add(accepted).compareTo(ol.quantity()) > 0) {
                throw new BusinessRuleException("OVER_ORDERED", "\"" + ol.description() + "\": only " + Amounts.quantityText(ol.quantity().subtract(ol.accepted()))
                        + " still to come.");
            }
            rows.add(new Object[]{ol, received, rejected, rejected.signum() > 0 ? reason : null});
        }
        if (rows.stream().noneMatch(r -> ((BigDecimal) r[1]).signum() > 0)) {
            throw new BusinessRuleException("NOTHING_RECEIVED", "Enter a quantity delivered on at least one line.");
        }
        if(in.deliveryAppointmentId()==null) {
            var ids=rows.stream().filter(r -> ((BigDecimal)r[1]).signum()>0).map(r -> ((PurchaseOrderLineView)r[0]).id()).toList();
            if(jdbc.sql("SELECT count(*) FROM procurement.delivery_appointments WHERE order_id=:o AND order_line_id IN (:ids) AND status='ARRIVED'")
                    .param("o",orderId).param("ids",ids).query(Long.class).single()>0)
                throw new BusinessRuleException("DELIVERY_APPOINTMENT_REQUIRED","Select the arrived truck's appointment so its receipt and gate visit stay connected.");
        }
        if (in.deliveryAppointmentId() != null) {
            var supplied = rows.stream().filter(r -> ((BigDecimal)r[1]).signum()>0).toList();
            if(supplied.size()!=1) throw new BusinessRuleException("ONE_BOOKED_LINE","Record this truck's booked PO line separately.");
            var r=supplied.getFirst();
            appointments.storeReceived(in.deliveryAppointmentId(),orderId,((PurchaseOrderLineView)r[0]).id(),(BigDecimal)r[1],
                    ((BigDecimal)r[1]).subtract((BigDecimal)r[2]));
        }
        for (String kind : List.of("STORE", "SERVICE")) {
            List<Object[]> mine = rows.stream().filter(r -> kind.equals(((PurchaseOrderLineView) r[0]).receiveMethod()) && ((BigDecimal) r[1]).signum() > 0).toList();
            if (!mine.isEmpty()) {
                UUID receiptId=record(orderId, o, kind, note, on, remarks, mine, me, today);
                if (in.deliveryAppointmentId() != null) jdbc.sql("UPDATE procurement.receipts SET delivery_appointment_id=:a WHERE id=:id")
                        .param("a",in.deliveryAppointmentId()).param("id",receiptId).update();
            }
        }
        orders.refresh(orderId);
        return orders.get(orderId);
    }

    private UUID record(UUID orderId, Orders.Row o, String kind, String note, LocalDate on, String remarks, List<Object[]> rows, CurrentUser me, LocalDate today) {
        UUID id = Ids.newId();
        String grn = numbers.next("GRN", today.getYear());
        jdbc.sql("""
                INSERT INTO procurement.receipts (id, grn_no, order_id, kind, delivery_note, received_on, note, created_by, created_name)
                VALUES (:id, :grn, :order, :kind, :dn, :on, :note, :by, :name)
                """).param("id", id).param("grn", grn).param("order", orderId).param("kind", kind).param("dn", note).param("on", on).param("note", remarks)
                .param("by", me.id()).param("name", me.label()).update();
        for (Object[] r : rows) {
            insertLine(id, ((PurchaseOrderLineView) r[0]).id(), (BigDecimal) r[1], (BigDecimal) r[2], (String) r[3]);
        }
        if ("STORE".equals(kind)) {
            stockIn(id, grn, o, on, rows);
        }
        accrue(grn, o, on, rows);
        audit.record("procurement.goods_received", "procurement_receipt", id, null, Map.of("grn", grn, "order", o.poNo(), "kind", kind));
        return id;
    }

    private void insertLine(UUID receiptId, UUID orderLineId, BigDecimal received, BigDecimal rejected, String reason) {
        jdbc.sql("""
                INSERT INTO procurement.receipt_lines (id, receipt_id, order_line_id, received, rejected, reject_reason)
                VALUES (:id, :r, :l, :rec, :rej, :reason)
                """).param("id", Ids.newId()).param("r", receiptId).param("l", orderLineId).param("rec", received).param("rej", rejected).param("reason", reason)
                .update();
    }

    private void accrue(String grn, Orders.Row o, LocalDate on, List<Object[]> rows) {
        String fallback = settings.accountFor(o.category());
        for (Object[] r : rows) {
            PurchaseOrderLineView ol = (PurchaseOrderLineView) r[0];
            BigDecimal accepted = ((BigDecimal) r[1]).subtract((BigDecimal) r[2]);
            if (accepted.signum() <= 0 || ol.unitPrice().signum() <= 0) {
                continue;
            }
            String account = fallback;
            String sku = null;
            if (ol.itemId() != null) {
                InventoryApi.Item item = inventory.item(ol.itemId()).orElseThrow(() -> NotFoundException.of("Stock item", ol.itemId()));
                sku = item.code();
                account = "RAW_MATERIAL".equals(item.kind()) ? "RAW" : "PACKAGING".equals(item.kind()) ? "PACKAGING" : fallback;
            }
            if (account != null) {
                payables.receiveGoods(new PayablesApi.GoodsReceived(PurchaseRules.grnRef(grn, ol.lineNo()), o.poNo(), o.supplierId().toString(), on, o.currency(), account,
                        List.of(new PayablesApi.GoodsReceived.ReceivedLine(sku, ol.description(), accepted, ol.unit(), ol.unitPrice()))));
            }
        }
    }

    /**
     * A weighed load linked to a priced order is valued in Finance at once, as a store delivery is: Dr inventory / Cr GRNI
     * at the order's price per tonne, on the weighbridge's goods received note (GRN-&lt;ticket&gt;) that the bill later clears.
     */
    private void accrueWeighed(Orders.Row o, PurchaseOrderLineView ol, String ticketNo, BigDecimal tonnes, LocalDate on) {
        if (ol.unitPrice() == null || ol.unitPrice().signum() <= 0 || !"TONNE".equalsIgnoreCase(ol.unit())) {
            return;
        }
        String account = settings.accountFor(o.category());
        String sku = ol.itemCode();
        if (ol.itemId() != null) {
            InventoryApi.Item item = inventory.item(ol.itemId()).orElseThrow(() -> NotFoundException.of("Stock item", ol.itemId()));
            sku = item.code();
            account = "RAW_MATERIAL".equals(item.kind()) ? "RAW" : "PACKAGING".equals(item.kind()) ? "PACKAGING" : account;
        }
        if (account != null) {
            payables.receiveGoods(new PayablesApi.GoodsReceived("GRN-" + ticketNo, o.poNo(), o.supplierId().toString(), on, o.currency(), account,
                    List.of(new PayablesApi.GoodsReceived.ReceivedLine(sku, ol.description() + ", weighbridge ticket " + ticketNo, tonnes, "TONNE", ol.unitPrice())),
                    ticketNo));
        }
    }

    private void stockIn(UUID receiptId, String grn, Orders.Row o, LocalDate on, List<Object[]> rows) {
        Map<String, InventoryApi.Posting.Line> stock = new LinkedHashMap<>();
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
        }
        if (!stock.isEmpty()) {
            inventory.post(new InventoryApi.Posting("RECEIPT", "PROCUREMENT_RECEIPT", receiptId, grn, clock.now(), "From " + o.supplierName() + ", " + o.poNo(),
                    new ArrayList<>(stock.values())));
        }
    }


    Optional<UUID> attach(UUID ticketId, String ticketNo, UUID supplierId, String itemCode, BigDecimal tonnes, LocalDate receivedOn) {
        if (supplierId == null || itemCode == null || tonnes == null || tonnes.signum() <= 0) {
            return Optional.empty();
        }
        if (jdbc.sql("SELECT count(*) FROM procurement.receipts WHERE ticket_id = :t").param("t", ticketId).query(Long.class).single() > 0) {
            return Optional.empty();
        }
        var booked = jdbc.sql("SELECT a.order_id,a.order_line_id,a.id FROM weighbridge.tickets t JOIN procurement.delivery_appointments a ON a.id=t.delivery_appointment_id WHERE t.id=:t")
                .param("t",ticketId).query().listOfRows();
        if (!booked.isEmpty()) {
            var a=booked.getFirst();
            return Optional.of(attachTo((UUID)a.get("order_id"),ticketId,ticketNo,itemCode,tonnes,receivedOn,
                    (UUID)a.get("order_line_id"),(UUID)a.get("id")));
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
            if (List.of("ISSUED", "PART_RECEIVED").contains(orders.row(candidate).status())
                    && availableLine(candidate, itemCode, tonnes).isPresent()) {
                return Optional.of(attachTo(candidate, ticketId, ticketNo, itemCode, tonnes, receivedOn));
            }
        }
        return Optional.empty();
    }

    private Optional<UUID> availableLine(UUID orderId, String itemCode, BigDecimal tonnes) {
        return orders.lines(orderId).stream()
                .filter(l -> "WEIGHBRIDGE".equals(l.receiveMethod()) && itemCode.strip().equalsIgnoreCase(l.itemCode())
                        && l.quantity().subtract(l.accepted()).compareTo(tonnes) >= 0)
                .map(PurchaseOrderLineView::id).findFirst();
    }

    private UUID attachTo(UUID orderId, UUID ticketId, String ticketNo, String itemCode, BigDecimal tonnes, LocalDate receivedOn) {
        return attachTo(orderId,ticketId,ticketNo,itemCode,tonnes,receivedOn,null,null);
    }

    private UUID attachTo(UUID orderId, UUID ticketId, String ticketNo, String itemCode, BigDecimal tonnes, LocalDate receivedOn,
                          UUID bookedLine, UUID appointmentId) {
        Orders.Row o = orders.lock(orderId);
        var existingTicket=jdbc.sql("SELECT id FROM procurement.receipts WHERE ticket_id=:t").param("t",ticketId).query(UUID.class).optional();
        if(existingTicket.isPresent()) return existingTicket.get();
        if (!List.of("ISSUED", "PART_RECEIVED").contains(o.status())) {
            throw new BusinessRuleException("WRONG_STATUS", o.poNo() + " is not waiting for deliveries.");
        }
        UUID line = (bookedLine == null ? availableLine(orderId,itemCode,tonnes) : orders.lines(orderId).stream()
                .filter(l -> l.id().equals(bookedLine) && "WEIGHBRIDGE".equals(l.receiveMethod()) && itemCode.equalsIgnoreCase(l.itemCode())
                        && l.quantity().subtract(l.accepted()).compareTo(tonnes) >= 0).map(PurchaseOrderLineView::id).findFirst()).orElseThrow(() -> new BusinessRuleException("OVER_ORDERED",
                "This weighed load exceeds the remaining quantity on a matching line of " + o.poNo()
                        + ". Review the purchase order or choose the correct order before linking it."));
        CurrentUser me = access.user();
        UUID id = Ids.newId();
        String grn = numbers.next("GRN", clock.today().getYear());
        jdbc.sql("""
                INSERT INTO procurement.receipts (id, grn_no, order_id, kind, ticket_id, ticket_no, received_on, created_by, created_name)
                VALUES (:id, :grn, :order, 'WEIGHBRIDGE', :ticket, :no, :on, :by, :name)
                """).param("id", id).param("grn", grn).param("order", orderId).param("ticket", ticketId).param("no", ticketNo).param("on", receivedOn)
                .param("by", me.id()).param("name", me.label()).update();
        jdbc.sql("UPDATE procurement.receipts SET delivery_appointment_id=:a WHERE id=:id").param("a",appointmentId).param("id",id).update();
        insertLine(id, line, tonnes.setScale(3, RoundingMode.HALF_UP), BigDecimal.ZERO, null);
        accrueWeighed(o, orders.lines(orderId).stream().filter(l -> l.id().equals(line)).findFirst().orElseThrow(), ticketNo,
                tonnes.setScale(3, RoundingMode.HALF_UP), receivedOn);
        audit.record("procurement.ticket_attached", "procurement_receipt", id, null, Map.of("grn", grn, "ticket", ticketNo, "order", o.poNo(), "tonnes", tonnes));
        orders.refresh(orderId);
        return id;
    }

    PurchaseOrderView linkTicket(UUID orderId, PurchaseTicketInput in) {
        CurrentUser me = access.user();
        access.require(Permission.PROCUREMENT_MANAGE, "link weighbridge tickets to orders");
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
        var booked = jdbc.sql("SELECT a.order_id,a.order_line_id,a.id FROM weighbridge.tickets t JOIN procurement.delivery_appointments a ON a.id=t.delivery_appointment_id WHERE t.id=:t")
                .param("t",in.ticketId()).query().listOfRows();
        if (!booked.isEmpty() && !booked.getFirst().get("order_id").equals(orderId)) throw new BusinessRuleException("BOOKED_PO","This ticket belongs to its appointment's purchase order.");
        String code = (String) t.get("item_code");
        if (code == null || orders.lines(orderId).stream().noneMatch(l -> "WEIGHBRIDGE".equals(l.receiveMethod()) && code.equals(l.itemCode()))) {
            throw new BusinessRuleException("WRONG_MATERIAL", "That ticket's material is not on " + o.poNo() + " for the weighbridge.");
        }
        BigDecimal tonnes = ((BigDecimal) t.get("net_kg")).divide(new BigDecimal("1000"), 3, RoundingMode.HALF_UP);
        LocalDate on = ((OffsetDateTime) toOffset(t.get("weighed_at"))).atZoneSameInstant(clock.zone()).toLocalDate();
        if(booked.isEmpty()) attachTo(orderId, in.ticketId(), (String) t.get("ticket_no"), code, tonnes, on);
        else attachTo(orderId,in.ticketId(),(String)t.get("ticket_no"),code,tonnes,on,
                (UUID)booked.getFirst().get("order_line_id"),(UUID)booked.getFirst().get("id"));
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
        access.require(Permission.PROCUREMENT_VIEW, "see deliveries");
        return new PurchaseReceivingView(orders.openFor(false), orders.delivered(), orders.openFor(true), looseTickets());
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
