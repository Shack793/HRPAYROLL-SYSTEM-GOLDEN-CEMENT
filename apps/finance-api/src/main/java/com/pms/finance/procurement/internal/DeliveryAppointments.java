package com.pms.finance.procurement.internal;

import com.pms.finance.operations.OperationsAccess;
import com.pms.finance.operations.SupplierDeliveryApi;
import com.pms.finance.platform.Amounts;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.NumberSeries;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.security.Permission;
import com.pms.finance.procurement.ProcurementViews.PurchaseOrderLineView;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
class DeliveryAppointments implements SupplierDeliveryApi {
    private static final String SELECT = """
        SELECT a.id, a.appointment_no, a.order_id, o.po_no, a.order_line_id, o.supplier_id, s.name AS supplier_name,
               l.item_id, i.code AS item_code, l.description, l.receive_method, l.unit, a.expected_quantity,
               a.vehicle_reg, a.driver_name, a.driver_phone, a.arrival_from, a.arrival_to, a.status,
               (a.exception_approved_at IS NOT NULL AND a.exception_approved_at >= now() - interval '24 hours') AS exception_approved, o.currency,
               a.gate_pass_id, a.ticket_id, a.received_quantity, a.exception_reason, a.exception_approved_name AS exception_approved_by_name, a.exception_approved_at, a.cancellation_reason,
               a.refusal_reason, a.refused_at, a.gate_counted_quantity, a.gate_counted_at, a.gate_counted_name
        FROM procurement.delivery_appointments a JOIN procurement.orders o ON o.id=a.order_id
        JOIN procurement.order_lines l ON l.id=a.order_line_id JOIN payables.suppliers s ON s.id=o.supplier_id
        LEFT JOIN inventory.items i ON i.id=l.item_id
        """;
    private final JdbcClient jdbc;
    private final Orders orders;
    private final OperationsAccess access;
    private final FinanceClock clock;
    private final NumberSeries numbers;
    private final AuditService audit;

    DeliveryAppointments(JdbcClient jdbc, Orders orders, OperationsAccess access, FinanceClock clock, NumberSeries numbers, AuditService audit) {
        this.jdbc=jdbc;this.orders=orders;this.access=access;this.clock=clock;this.numbers=numbers;this.audit=audit;
    }

    record SupplierDeliveryBooking(UUID orderId, UUID orderLineId, String vehicleReg, String driverName, String driverPhone,
                   BigDecimal expectedQuantity, OffsetDateTime arrivalFrom, OffsetDateTime arrivalTo, String exceptionReason) {}

    private void see() {
        var u=access.user();
        if (!(u.has(Permission.PROCUREMENT_VIEW)||u.has(Permission.GATE_RECORD)||u.has(Permission.OPERATIONS_OVERSIGHT)
                ||u.has(Permission.PAYABLES_EDIT)||u.has(Permission.PAYABLES_MANAGE)||u.has(Permission.WEIGHBRIDGE_RECORD)||u.has(Permission.WAREHOUSE_RECEIVE)||u.has(Permission.APPOINTMENTS_MANAGE)))
            throw new BusinessRuleException("FORBIDDEN","Your role does not allow you to see supplier delivery appointments.");
    }
    List<SupplierDeliveryArrival> list(UUID orderId, String q) {
        see();
        String search=q==null?"":q.strip();
        return jdbc.sql(SELECT+"""
          WHERE (CAST(:o AS uuid) IS NULL OR a.order_id=:o)
            AND (:q='' OR a.appointment_no ILIKE :like OR a.vehicle_reg ILIKE :like OR a.vehicle_key=:key
                 OR o.po_no ILIKE :like OR s.name ILIKE :like)
          ORDER BY a.arrival_from DESC, a.id DESC LIMIT 300
          """).param("o",orderId).param("q",search).param("like","%"+search+"%").param("key",OperationsAccess.regKey(search))
                .query(SupplierDeliveryArrival.class).list();
    }
    SupplierDeliveryArrival get(UUID id) { see();return raw(id); }
    private SupplierDeliveryArrival raw(UUID id) {
        return jdbc.sql(SELECT+" WHERE a.id=:id").param("id",id).query(SupplierDeliveryArrival.class).optional()
                .orElseThrow(()->NotFoundException.of("Supplier delivery appointment",id));
    }
    SupplierDeliveryArrival create(SupplierDeliveryBooking in) {
        access.require(Permission.PROCUREMENT_MANAGE,"book supplier deliveries");
        if(in==null||in.orderId()==null||in.orderLineId()==null)throw new BusinessRuleException("REQUIRED","Choose an issued PO and delivery line.");
        String plate=OperationsAccess.requiredText(in.vehicleReg(),20,"Enter the truck registration.").toUpperCase(java.util.Locale.ROOT);
        if(!plate.matches("^[A-Z0-9][A-Z0-9 -]{1,18}[A-Z0-9]$"))throw new BusinessRuleException("BAD_REG","Enter the truck's registration as on the plate.");
        // A stable vehicle lock prevents overlapping bookings for different orders.
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtext(:k))").param("k","supplier-appointment."+OperationsAccess.regKey(plate)).query().listOfRows();
        var o=orders.lock(in.orderId());
        if(!List.of("ISSUED","PART_RECEIVED").contains(o.status()))throw new BusinessRuleException("NOT_ISSUED","Only an issued PO awaiting deliveries can be booked.");
        PurchaseOrderLineView line=orders.lines(o.id()).stream().filter(l->l.id().equals(in.orderLineId())).findFirst()
                .orElseThrow(()->new BusinessRuleException("BAD_LINE","Choose a line on this purchase order."));
        if("SERVICE".equals(line.receiveMethod()))throw new BusinessRuleException("NOT_A_DELIVERY","Services are accepted in Receiving; book physical supplier deliveries here.");
        String driver=OperationsAccess.requiredText(in.driverName(),120,"Enter the driver's name.");
        String phone=OperationsAccess.requiredText(in.driverPhone(),24,"Enter the driver's phone number.");
        if(!phone.matches("^\\+?[0-9 ()-]{7,24}$"))throw new BusinessRuleException("BAD_PHONE","Enter a valid driver phone number.");
        BigDecimal qty=OperationsAccess.positive(in.expectedQuantity(),PurchaseRules.MAX_QUANTITY,"Enter the expected quantity above zero (up to 3 decimals).");
        if(in.arrivalFrom()==null||in.arrivalTo()==null||!in.arrivalTo().isAfter(in.arrivalFrom())
                ||in.arrivalTo().isAfter(in.arrivalFrom().plusDays(1))||in.arrivalTo().isBefore(clock.now())
                ||in.arrivalFrom().isAfter(clock.now().plusDays(90)))throw new BusinessRuleException("BAD_WINDOW","Choose a future arrival window of up to 24 hours, within the next 90 days.");
        BigDecimal reserved=jdbc.sql("""
          SELECT coalesce(sum(CASE WHEN status IN ('SCHEDULED','AWAITING_EXCEPTION','ARRIVED') THEN expected_quantity
            WHEN status='RECEIVED' AND NOT EXISTS (SELECT 1 FROM procurement.receipts r WHERE r.delivery_appointment_id=a.id AND r.voided_at IS NULL)
            THEN coalesce(received_quantity,0) ELSE 0 END),0)
          FROM procurement.delivery_appointments a WHERE order_line_id=:l
          """).param("l",line.id()).query(BigDecimal.class).single();
        if(qty.add(reserved).compareTo(line.quantity().subtract(line.accepted()))>0)
            throw new BusinessRuleException("OVER_BOOKED","This exceeds the PO quantity left after accepted deliveries and existing appointments.");
        if(jdbc.sql("""
          SELECT count(*) FROM procurement.delivery_appointments WHERE vehicle_key=:k
          AND status IN ('SCHEDULED','AWAITING_EXCEPTION','ARRIVED','RECEIVED')
          AND arrival_from<:t AND arrival_to>:f
          """).param("k",OperationsAccess.regKey(plate)).param("f",in.arrivalFrom()).param("t",in.arrivalTo()).query(Long.class).single()>0)
            throw new BusinessRuleException("TRUCK_ALREADY_BOOKED","This truck already has an overlapping supplier appointment.");
        String reason=OperationsAccess.text(in.exceptionReason(),500,"The exception reason");
        UUID id=Ids.newId();var me=access.user();String no=numbers.next("DAP",clock.today().getYear());
        jdbc.sql("""
          INSERT INTO procurement.delivery_appointments(id,appointment_no,order_id,order_line_id,vehicle_reg,driver_name,driver_phone,
            expected_quantity,arrival_from,arrival_to,status,exception_reason,exception_requested_by,created_by,created_name)
          VALUES(:id,:no,:o,:l,:reg,:driver,:phone,:qty,:f,:t,:st,:why,:exceptionBy,:by,:name)
          """).param("id",id).param("no",no).param("o",o.id()).param("l",line.id()).param("reg",plate).param("driver",driver).param("phone",phone)
                .param("qty",qty).param("f",in.arrivalFrom()).param("t",in.arrivalTo()).param("st",reason==null?"SCHEDULED":"AWAITING_EXCEPTION")
                .param("why",reason).param("exceptionBy",reason==null?null:me.id()).param("by",me.id()).param("name",me.label()).update();
        audit.record("procurement.delivery_booked","delivery_appointment",id,null,Map.of("appointment",no,"po",o.poNo(),"truck",plate));
        return raw(id);
    }
    SupplierDeliveryArrival requestException(UUID id,String reason) {
        access.require(Permission.PROCUREMENT_MANAGE,"request a supplier arrival exception");
        lock(id);var a=raw(id);
        if(!"SCHEDULED".equals(a.status()))throw new BusinessRuleException("WRONG_STATUS","Only a scheduled appointment can request an arrival exception.");
        String why=OperationsAccess.requiredText(reason,500,"Explain the unscheduled or out-of-window arrival.");
        jdbc.sql("UPDATE procurement.delivery_appointments SET status='AWAITING_EXCEPTION',exception_reason=:why,exception_approved_at=NULL,exception_approved_by=NULL,exception_approved_name=NULL,exception_requested_by=:by WHERE id=:id")
                .param("why",why).param("by",access.user().id()).param("id",id).update();
        audit.record("procurement.delivery_exception_requested","delivery_appointment",id,null,Map.of("reason",why));return raw(id);
    }
    SupplierDeliveryArrival approveException(UUID id) {
        lock(id);var a=raw(id);
        String requester=jdbc.sql("SELECT coalesce(exception_requested_by,created_by) FROM procurement.delivery_appointments WHERE id=:id").param("id",id).query(String.class).single();
        var u=access.user();
        Permission permission=u.has(Permission.PROCUREMENT_APPROVE)?Permission.PROCUREMENT_APPROVE:Permission.OPERATIONS_APPROVE;
        access.decider(permission,requester,"GM or operations supervisor");
        if(!"AWAITING_EXCEPTION".equals(a.status()))throw new BusinessRuleException("WRONG_STATUS","This appointment is not awaiting exception approval.");
        jdbc.sql("UPDATE procurement.delivery_appointments SET status='SCHEDULED',exception_approved_at=:at,exception_approved_by=:by,exception_approved_name=:name WHERE id=:id")
                .param("at",clock.now()).param("by",u.id()).param("name",u.label()).param("id",id).update();
        audit.record("procurement.delivery_exception_approved","delivery_appointment",id,null,Map.of("reason",a.exceptionReason()));return raw(id);
    }
    SupplierDeliveryArrival cancel(UUID id,String reason) {
        access.require(Permission.PROCUREMENT_MANAGE,"cancel supplier appointments");lock(id);var a=raw(id);
        if(!List.of("SCHEDULED","AWAITING_EXCEPTION").contains(a.status()))throw new BusinessRuleException("WRONG_STATUS","Only an appointment that has not arrived can be cancelled.");
        String why=OperationsAccess.requiredText(reason,500,"Explain the cancellation.");
        jdbc.sql("UPDATE procurement.delivery_appointments SET status='CANCELLED',cancellation_reason=:why WHERE id=:id").param("why",why).param("id",id).update();
        audit.record("procurement.delivery_cancelled","delivery_appointment",id,null,Map.of("reason",why));return raw(id);
    }
    private void lock(UUID id) {
        var a=raw(id);orders.lock(a.orderId());
        jdbc.sql("SELECT id FROM procurement.delivery_appointments WHERE id=:id FOR UPDATE").param("id",id).query(UUID.class).single();
    }
    @Override public Optional<SupplierDeliveryArrival> find(String value) {
        if(value==null||value.isBlank())return Optional.empty();String q=value.strip();
        return jdbc.sql(SELECT+"""
          WHERE a.id::text=:q OR upper(a.appointment_no)=upper(:q) OR
            (a.vehicle_key=:k AND a.status IN ('SCHEDULED','AWAITING_EXCEPTION','ARRIVED','RECEIVED'))
          ORDER BY CASE WHEN upper(a.appointment_no)=upper(:q) THEN 0 ELSE 1 END,
            CASE WHEN a.status IN ('ARRIVED','RECEIVED') THEN 0 ELSE 1 END, a.arrival_from LIMIT 1
          """).param("q",q).param("k",OperationsAccess.regKey(q)).query(SupplierDeliveryArrival.class).optional();
    }
    @Override public Optional<SupplierDeliveryArrival> forVisit(UUID gatePassId) {
        if(gatePassId==null)return Optional.empty();return jdbc.sql(SELECT+" WHERE a.gate_pass_id=:p").param("p",gatePassId).query(SupplierDeliveryArrival.class).optional();
    }
    @Override public SupplierDeliveryArrival admit(UUID id,UUID passId,String plate,BigDecimal gateCount) {
        lock(id);var a=raw(id);
        if(!"SCHEDULED".equals(a.status()))throw new BusinessRuleException("APPOINTMENT_NOT_SCHEDULED","This appointment is "+a.status().toLowerCase().replace('_',' ')+" and cannot admit a truck.");
        var o=orders.row(a.orderId());
        if(!List.of("ISSUED","PART_RECEIVED").contains(o.status()))throw new BusinessRuleException("PO_NOT_OPEN","The booked PO is no longer awaiting delivery.");
        if(!OperationsAccess.regKey(plate).equals(OperationsAccess.regKey(a.vehicleReg())))throw new BusinessRuleException("WRONG_TRUCK","This appointment is for "+a.vehicleReg()+".");
        if(!a.exceptionApproved()&&(clock.now().isBefore(a.arrivalFrom().minusMinutes(30))||clock.now().isAfter(a.arrivalTo().plusMinutes(30))))
            throw new BusinessRuleException("OUTSIDE_ARRIVAL_WINDOW","This arrival is outside its booking window. Procurement must request a GM or operations supervisor exception.");
        var line=orders.lines(a.orderId()).stream().filter(l->l.id().equals(a.orderLineId())).findFirst().orElseThrow();
        if(a.expectedQuantity().compareTo(line.quantity().subtract(line.accepted()))>0)throw new BusinessRuleException("OVER_ORDERED","The booking exceeds the PO quantity still to be accepted.");
        // Other goods aren't weighed: the gate counts what the truck brought before it comes in. Nothing more than
        // booked comes in; a short count is let in and recorded, and caps what can be received.
        BigDecimal counted=null;
        if("STORE".equals(a.receiveMethod())){
            String unit=a.unit()==null?"":" "+a.unit().toLowerCase(java.util.Locale.ROOT);
            if(gateCount==null)throw new BusinessRuleException("GATE_COUNT_REQUIRED","Count what "+plate+" brought: "
                    +Amounts.quantityText(a.expectedQuantity())+unit+" of "+a.description()+" are booked.");
            counted=OperationsAccess.positive(gateCount,PurchaseRules.MAX_QUANTITY,"Enter what you counted, above zero (up to 3 decimals). If nothing came, don't let the truck in.");
            if(counted.compareTo(a.expectedQuantity())>0)throw new BusinessRuleException("MORE_THAN_BOOKED","Only "
                    +Amounts.quantityText(a.expectedQuantity())+unit+" are booked on this truck. Let in what was booked and send the rest back.");
        }
        var me=access.user();
        jdbc.sql("UPDATE procurement.delivery_appointments SET status='ARRIVED',gate_pass_id=:p,arrived_at=:at,gate_counted_quantity=:c,gate_counted_at=:cat,gate_counted_name=:cn WHERE id=:id")
                .param("p",passId).param("at",clock.now()).param("c",counted).param("cat",counted==null?null:clock.now())
                .param("cn",counted==null?null:me.label()).param("id",id).update();
        audit.record("procurement.delivery_arrived","delivery_appointment",id,null,counted==null?Map.of("pass",passId,"truck",plate)
                :Map.of("pass",passId,"truck",plate,"counted",counted,"booked",a.expectedQuantity()));return raw(id);
    }
    @Override @Transactional(noRollbackFor=com.pms.finance.platform.error.BusinessRuleException.class) public void weighed(UUID id,UUID ticketId,BigDecimal qty) {
        lock(id);var a=raw(id);
        if(ticketId.equals(a.ticketId())&&List.of("RECEIVED","COMPLETED").contains(a.status()))return;
        if(!"ARRIVED".equals(a.status()))throw new BusinessRuleException("APPOINTMENT_NOT_ARRIVED","The supplier truck must enter on its appointment before receiving.");
        if(!"WEIGHBRIDGE".equals(a.receiveMethod()))throw new BusinessRuleException("WRONG_RECEIVING_METHOD","This appointment is received in Procurement Receiving, not over the weighbridge.");
        checkQuantity(a,qty);
        jdbc.sql("UPDATE procurement.delivery_appointments SET status='RECEIVED',ticket_id=:t,received_quantity=:q,received_at=:at WHERE id=:id")
                .param("t",ticketId).param("q",qty).param("at",clock.now()).param("id",id).update();
        audit.record("procurement.delivery_weighed","delivery_appointment",id,null,Map.of("ticket",ticketId,"quantity",qty));
    }
    void storeReceived(UUID id,UUID orderId,UUID lineId,BigDecimal delivered,BigDecimal accepted) {
        lock(id);var a=raw(id);
        if(!"ARRIVED".equals(a.status())||!orderId.equals(a.orderId())||!lineId.equals(a.orderLineId())||!"STORE".equals(a.receiveMethod()))
            throw new BusinessRuleException("BAD_DELIVERY_APPOINTMENT","Choose an arrived store-delivery appointment for this PO line.");
        checkQuantity(a,delivered);
        if(a.gateCountedQuantity()!=null&&delivered.compareTo(a.gateCountedQuantity())>0)
            throw new BusinessRuleException("MORE_THAN_GATE_COUNT","The gate counted "+Amounts.quantityText(a.gateCountedQuantity())
                    +(a.unit()==null?"":" "+a.unit().toLowerCase(java.util.Locale.ROOT))+" on "+a.vehicleReg()+": you can't receive more than that.");
        jdbc.sql("UPDATE procurement.delivery_appointments SET status='RECEIVED',received_quantity=:q,received_at=:at WHERE id=:id")
                .param("q",accepted).param("at",clock.now()).param("id",id).update();
        audit.record("procurement.delivery_received","delivery_appointment",id,null,Map.of("accepted",accepted,"delivered",delivered));
    }
    private void checkQuantity(SupplierDeliveryArrival a,BigDecimal qty) {
        var line=orders.lines(a.orderId()).stream().filter(l->l.id().equals(a.orderLineId())).findFirst().orElseThrow();
        if(qty==null||qty.signum()<=0||qty.compareTo(a.expectedQuantity())>0||qty.compareTo(line.quantity().subtract(line.accepted()))>0)
            throw new BusinessRuleException("DELIVERY_QUANTITY","The delivered load exceeds its booking or the remaining PO quantity. Resolve it before receiving.");
    }
    @Override @Transactional(readOnly=true) public Optional<OrderTrucks> trucks(String poNo) {
        if(poNo==null||poNo.isBlank())return Optional.empty();
        return jdbc.sql("""
          SELECT o.po_no, o.status,
            count(a.id) FILTER (WHERE a.status<>'CANCELLED') AS trucks,
            count(a.id) FILTER (WHERE a.status IN ('RECEIVED','COMPLETED','REFUSED','VOIDED')) AS finished,
            count(a.id) FILTER (WHERE a.status='ARRIVED') AS at_plant,
            string_agg(a.vehicle_reg, ', ' ORDER BY a.arrived_at) FILTER (WHERE a.status='ARRIVED') AS plates
          FROM procurement.orders o LEFT JOIN procurement.delivery_appointments a ON a.order_id=o.id
          WHERE upper(o.po_no)=upper(:po) AND o.status NOT IN ('DRAFT','CANCELLED')
            AND EXISTS (SELECT 1 FROM procurement.order_lines l WHERE l.order_id=o.id AND l.receive_method IN ('WEIGHBRIDGE','STORE'))
          GROUP BY o.po_no, o.status
          """).param("po",poNo.strip()).query((rs,n)->{
            String po=rs.getString("po_no");
            boolean delivered=List.of("RECEIVED","CLOSED").contains(rs.getString("status"));
            int trucks=rs.getInt("trucks"),finished=rs.getInt("finished"),here=rs.getInt("at_plant");
            String counts=trucks==0?"":" "+finished+" of "+trucks+" truck"+(trucks==1?"":"s")+" in.";
            String message=here>0?"Waiting for trucks on "+po+": "+rs.getString("plates")+(here==1?" is":" are")
                    +" still at the plant, not offloaded and confirmed yet."+counts
                    :!delivered?"Waiting for trucks on "+po+": the order isn't fully delivered yet."+counts
                    +" Procurement can close the rest of the order short."
                    :trucks==0?po+" is fully delivered.":"All "+trucks+" truck"+(trucks==1?"":"s")+" on "+po+" offloaded and confirmed.";
            return new OrderTrucks(po,delivered&&here==0,delivered,trucks,finished,here,message);
        }).optional();
    }
    @Override public void departed(UUID passId) {
        var a=forVisit(passId);if(a.isEmpty())return;lock(a.get().id());
        if("REFUSED".equals(raw(a.get().id()).status())){
            // Left with the refused load: the booking stays refused, closed with the time the truck went.
            jdbc.sql("UPDATE procurement.delivery_appointments SET departed_at=:at WHERE id=:id").param("at",clock.now()).param("id",a.get().id()).update();
            audit.record("procurement.delivery_departed_refused","delivery_appointment",a.get().id(),null,Map.of("pass",passId));
            return;
        }
        if(!"RECEIVED".equals(raw(a.get().id()).status()))throw new BusinessRuleException("DELIVERY_NOT_RECEIVED","Complete this appointment's receipt before gate exit.");
        jdbc.sql("UPDATE procurement.delivery_appointments SET status='COMPLETED',departed_at=:at WHERE id=:id")
                .param("at",clock.now()).param("id",a.get().id()).update();
        audit.record("procurement.delivery_departed","delivery_appointment",a.get().id(),null,Map.of("pass",passId));
    }
    @Override public void refused(UUID passId,String reason) {
        var a=forVisit(passId);if(a.isEmpty())return;lock(a.get().id());
        var cur=raw(a.get().id());
        if("REFUSED".equals(cur.status()))return;
        if(!"ARRIVED".equals(cur.status()))throw new BusinessRuleException("APPOINTMENT_NOT_ARRIVED","This delivery's booking is "+cur.status().toLowerCase().replace('_',' ')+": it can't be refused now.");
        jdbc.sql("UPDATE procurement.delivery_appointments SET status='REFUSED',refusal_reason=:why,refused_at=:at WHERE id=:id")
                .param("why",reason).param("at",clock.now()).param("id",cur.id()).update();
        audit.record("procurement.delivery_refused","delivery_appointment",cur.id(),Map.of("status",cur.status()),Map.of("status","REFUSED","reason",reason));
    }
    @Override public void refusalUndone(UUID passId) {
        var a=forVisit(passId);if(a.isEmpty())return;lock(a.get().id());
        var cur=raw(a.get().id());
        if(!"REFUSED".equals(cur.status()))return;
        jdbc.sql("UPDATE procurement.delivery_appointments SET status='ARRIVED',refusal_reason=NULL,refused_at=NULL WHERE id=:id AND departed_at IS NULL")
                .param("id",cur.id()).update();
        audit.record("procurement.delivery_refusal_undone","delivery_appointment",cur.id(),Map.of("status","REFUSED"),Map.of("status","ARRIVED"));
    }
    @Override public void voidReceipt(UUID ticketId) {
        jdbc.sql("""
          UPDATE procurement.delivery_appointments SET status=CASE WHEN departed_at IS NULL THEN 'ARRIVED' ELSE 'VOIDED' END,
          ticket_id=NULL,received_quantity=NULL,received_at=NULL WHERE ticket_id=:t RETURNING id
          """).param("t",ticketId).query(UUID.class).list().forEach(id -> audit.record("procurement.delivery_receipt_voided","delivery_appointment",id,null,Map.of("ticket",ticketId)));
    }
}
