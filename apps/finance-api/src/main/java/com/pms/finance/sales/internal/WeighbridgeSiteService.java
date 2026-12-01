package com.pms.finance.sales.internal;

import com.pms.finance.platform.*;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.*;
import com.pms.finance.platform.security.CurrentUserProvider;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Site weighing is a movement ledger, never a sales delivery or an automatic inventory valuation. */
@Service
@Transactional
public class WeighbridgeSiteService {
    private final JdbcClient db;
    private final Json json;
    private final AuditService audit;
    private final WeighbridgeTickets tickets;

    public WeighbridgeSiteService(JdbcClient db, Json json, AuditService audit, WeighbridgeTickets tickets) {
        this.db=db; this.json=json; this.audit=audit; this.tickets=tickets;
    }

    @io.swagger.v3.oas.annotations.media.Schema(name="WeighbridgeOpenTrip")
    public record OpenTrip(String tripNo, String movement, String vehicle, String material, String counterparty, String purpose,
                           String supplierWaybillRef, BigDecimal supplierNetKg, Map<String,String> metadata) {
        public OpenTrip(String tripNo,String movement,String vehicle,String material,String counterparty,String purpose){this(tripNo,movement,vehicle,material,counterparty,purpose,null,null,Map.of());}
    }
    @io.swagger.v3.oas.annotations.media.Schema(name="WeighbridgeWeightEvent")
    public record WeightEvent(String eventKey, String type, BigDecimal weightKg, OffsetDateTime at,
                              String operator, String captureMethod, String evidenceRef) {}
    @io.swagger.v3.oas.annotations.media.Schema(name="WeighbridgeApproval")
    public record Approval(String reason, BigDecimal storedTareKg) {}
    @io.swagger.v3.oas.annotations.media.Schema(name="WeighbridgeConfirmation")
    public record Confirmation(String reference) {}
    @io.swagger.v3.oas.annotations.media.Schema(name="WeighbridgeAdjustment")
    public record Adjustment(String entryKey, BigDecimal deltaKg, String reason) {}
    @io.swagger.v3.oas.annotations.media.Schema(name="WeighbridgePolicy")
    public record Policy(int openTripHours, BigDecimal tareAlertKg, boolean requireLoaderConfirmation) {}

    static String required(String value, String label, int max) {
        if(value==null||value.isBlank()||value.length()>max) throw new BusinessRuleException("FIELD_REQUIRED",label+" is required (maximum "+max+" characters).");
        return value.trim();
    }
    static String vehicle(String value) { return required(value,"Vehicle",40).toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]",""); }
    static void weight(BigDecimal value) {
        if(value==null||value.signum()<=0||value.compareTo(new BigDecimal("2000000"))>0||value.scale()>3)
            throw new BusinessRuleException("WEIGHT","Use a positive weight in kilograms, maximum 2,000,000 and three decimal places.");
    }
    static void lockVehicle(JdbcClient db,String registration) {
        db.sql("SELECT pg_advisory_xact_lock(hashtextextended(:v,0))").param("v",registration).query((rs,n)->true).single();
    }
    private void noOpenSales(String vehicle) {
        if(db.sql("""
                SELECT count(*) FROM sales.weighbridge_tickets t LEFT JOIN sales.weighbridge_gate_exits g ON g.ticket_id=t.id
                WHERE regexp_replace(upper(coalesce(t.payload->>'gh_truck_no','')),'[^A-Z0-9]','','g')=:v
                AND t.status IN ('WEIGHED_IN','AWAITING_LOADING','HELD','DISPATCHED','CORRECTION_REQUIRED') AND g.ticket_id IS NULL
                """).param("v",vehicle).query(Long.class).single()>0)
            throw new BusinessRuleException("OPEN_TRIP","Truck has an unresolved cement ticket or has not cleared the gate.");
    }
    public Map<String,Object> open(String source,OpenTrip in) {
        tickets.source(source,true);
        String tripNo=required(in.tripNo(),"Trip number",100), v=vehicle(in.vehicle());
        if(v.isEmpty()) throw new BusinessRuleException("VEHICLE","Use a valid truck registration.");
        if(!Set.of("SUPPLIER_RECEIPT","COMPANY_COLLECTION","NON_MATERIAL").contains(Objects.toString(in.movement(),"")))
            throw new BusinessRuleException("MOVEMENT_TYPE","Use SUPPLIER_RECEIPT, COMPANY_COLLECTION or NON_MATERIAL. Cement uses the ticket API.");
        String purpose=required(in.purpose(),"Trip purpose",250);
        if(!"NON_MATERIAL".equals(in.movement())) {
            if(!Set.of("CLINKER","LIMESTONE","GYPSUM").contains(Objects.toString(in.material(),""))) throw new BusinessRuleException("MATERIAL","Choose CLINKER, LIMESTONE or GYPSUM.");
            required(in.counterparty(),"Supplier / collection origin",200);
        } else if(in.material()!=null) throw new BusinessRuleException("NON_MATERIAL","Non-material trips cannot carry a stock material.");
        if(in.supplierNetKg()!=null) {
            weight(in.supplierNetKg());required(in.supplierWaybillRef(),"Supplier waybill reference",200);
            if("NON_MATERIAL".equals(in.movement()))throw new BusinessRuleException("NON_MATERIAL","Non-material trips cannot have supplier weights.");
        }
        Map<String,String> metadata=in.metadata()==null?Map.of():in.metadata();
        if(metadata.size()>32||metadata.entrySet().stream().anyMatch(e->e.getKey()==null||e.getKey().length()>64||e.getValue()==null||e.getValue().length()>500))throw new BusinessRuleException("METADATA","Use at most 32 short text metadata fields (64-character keys; 500-character values). No embedded files.");
        lockVehicle(db,v);
        var existing=db.sql("SELECT id FROM sales.weighbridge_trips WHERE source=:s AND trip_no=:t").param("s",source).param("t",tripNo).query(UUID.class).optional();
        if(existing.isPresent()) {
            Map<String,Object> row=trip(source,tripNo,false);
            if(!Objects.equals(row.get("movement"),in.movement())||!Objects.equals(row.get("vehicle"),v)||!Objects.equals(row.get("material"),in.material())||!Objects.equals(row.get("counterparty"),in.counterparty())||!Objects.equals(row.get("purpose"),purpose)||!Objects.equals(row.get("supplier_waybill_ref"),in.supplierWaybillRef())||!equalWeight((BigDecimal)row.get("supplier_net_kg"),in.supplierNetKg())||!Objects.equals(json.readMap(row.get("metadata").toString()),metadata))
                throw new BusinessRuleException("TRIP_CONFLICT","Trip identity is immutable. Use a new trip number or the controlled exception workflow.");
            return detail(source,tripNo,false);
        }
        if(db.sql("SELECT count(*) FROM sales.weighbridge_trips WHERE vehicle=:v AND closed_at IS NULL").param("v",v).query(Long.class).single()>0) throw new BusinessRuleException("OPEN_TRIP","Resolve the truck's existing open trip before opening another.");
        noOpenSales(v);
        UUID id=Ids.newId();
        db.sql("""
                INSERT INTO sales.weighbridge_trips(id,source,trip_no,movement,vehicle,material,counterparty,purpose,supplier_waybill_ref,supplier_net_kg,metadata)
                VALUES(:id,:s,:t,:m,:v,:mat,:c,:p,:waybill,:supplierNet,CAST(:meta AS jsonb))
                """).param("id",id).param("s",source).param("t",tripNo).param("m",in.movement()).param("v",v).param("mat",in.material()).param("c",in.counterparty()).param("p",purpose).param("waybill",in.supplierWaybillRef()).param("supplierNet",in.supplierNetKg()).param("meta",json.write(metadata)).update();
        audit.record("weighbridge.trip_opened","weighbridge_trip",id,null,in);
        return detail(source,tripNo,false);
    }

    public Map<String,Object> receive(String source,String tripNo,WeightEvent in) {
        tickets.source(source,false);
        Map<String,Object> row=trip(source,tripNo,true); UUID trip=(UUID)row.get("id");
        required(in.eventKey(),"Unique source event key",100);
        if(!Set.of("FIRST_WEIGHT","SECOND_WEIGHT").contains(Objects.toString(in.type(),""))) throw new BusinessRuleException("EVENT_TYPE","Use FIRST_WEIGHT or SECOND_WEIGHT.");
        weight(in.weightKg()); required(in.operator(),"Source operator",150);required(in.evidenceRef(),"Scale ticket / evidence reference",250);
        if(in.at()==null||in.at().isAfter(OffsetDateTime.now().plusMinutes(5))) throw new BusinessRuleException("WEIGHED_AT","Send the actual source time with UTC offset; future weights are not accepted.");
        if(!Set.of("SCALE","MANUAL").contains(Objects.toString(in.captureMethod(),""))) throw new BusinessRuleException("CAPTURE_METHOD","Use SCALE or MANUAL. Manual capture requires local supervisor approval.");
        String payload=json.write(in), hash=Ids.sha256Hex(payload);
        var previous=db.sql("SELECT fingerprint FROM sales.weighbridge_trip_events WHERE trip_id=:id AND event_key=:k").param("id",trip).param("k",in.eventKey()).query(String.class).optional();
        if(previous.isPresent()) {
            if(!previous.get().equals(hash)) throw new BusinessRuleException("EVENT_CONFLICT","A source event is immutable; submit a new event key for a reviewed correction.");
            return detail(source,tripNo,false);
        }
        if(row.get("closed_at")!=null||row.get("second_at")!=null) throw new BusinessRuleException("TRIP_CLOSED","Weighing is already completed. Use an approved stock adjustment; original weights stay unchanged.");
        UUID event=Ids.newId();
        db.sql("INSERT INTO sales.weighbridge_trip_events(id,trip_id,event_key,fingerprint,payload,status) VALUES(:id,:t,:k,:h,CAST(:p AS jsonb),'RECEIVED')")
            .param("id",event).param("t",trip).param("k",in.eventKey()).param("h",hash).param("p",payload).update();
        if("MANUAL".equals(in.captureMethod())) pending(event,"Manual scale entry needs a platform supervisor's approval.");
        else apply(row,event,in,null);
        return detail(source,tripNo,false);
    }
    private void pending(UUID event,String reason) {
        db.sql("UPDATE sales.weighbridge_trip_events SET status='REVIEW_REQUIRED',message=:m WHERE id=:id").param("m",reason).param("id",event).update();
    }
    private boolean equalWeight(BigDecimal a,BigDecimal b){return a==null?b==null:b!=null&&a.compareTo(b)==0;}
    private BigDecimal decimal(Map<String,Object> row,String key) {return (BigDecimal)row.get(key);}
    private void apply(Map<String,Object> row,UUID event,WeightEvent in,BigDecimal storedTare) {
        UUID id=(UUID)row.get("id");String movement=(String)row.get("movement");
        if("NON_MATERIAL".equals(movement)) {pending(event,"Non-material trips have no stock weighing; close with a supervisor's reason.");return;}
        boolean first="FIRST_WEIGHT".equals(in.type()), company="COMPANY_COLLECTION".equals(movement);
        if(first) {
            if(row.get("first_at")!=null) {pending(event,"First weight already recorded; original capture cannot be overwritten.");return;}
            String column=company?"tare_kg":"gross_kg";
            db.sql("UPDATE sales.weighbridge_trips SET "+column+"=:w,first_at=:at,state='AWAITING_SECOND' WHERE id=:id").param("w",in.weightKg()).param("at",in.at()).param("id",id).update();
        } else {
            if(row.get("first_at")==null&&(!company||storedTare==null)) {pending(event,"No first weighing. A company return may use a supervisor-approved stored tare; otherwise obtain the missing scale evidence.");return;}
            if(row.get("first_at")!=null) {
                OffsetDateTime firstAt=((java.sql.Timestamp)row.get("first_at")).toInstant().atOffset(java.time.ZoneOffset.UTC);
                if(in.at().isBefore(firstAt)) {pending(event,"Second weighing predates the first weighing.");return;}
            }
            BigDecimal tare=company?(storedTare!=null?storedTare:decimal(row,"tare_kg")):in.weightKg();
            BigDecimal gross=company?in.weightKg():decimal(row,"gross_kg");
            if(gross.compareTo(tare)<=0) {pending(event,"Loaded gross must exceed empty tare.");return;}
            db.sql("UPDATE sales.weighbridge_trips SET tare_kg=:t,gross_kg=:g,net_kg=:n,second_at=:at,state='PROVISIONAL' WHERE id=:id")
                .param("t",tare).param("g",gross).param("n",gross.subtract(tare)).param("at",in.at()).param("id",id).update();
        }
        db.sql("UPDATE sales.weighbridge_trip_events SET status='APPLIED',message=NULL WHERE id=:id").param("id",event).update();
        audit.record("weighbridge.weight_applied","weighbridge_trip",id,null,in);
    }
    public Map<String,Object> approve(String source,String tripNo,UUID event,Approval in) {
        required(in.reason(),"Approval reason",500);
        Map<String,Object> row=trip(source,tripNo,true);
        if(row.get("closed_at")!=null||row.get("second_at")!=null) throw new BusinessRuleException("TRIP_CLOSED","Weighing is already complete.");
        Map<String,Object> e=db.sql("SELECT payload::text AS payload,status FROM sales.weighbridge_trip_events WHERE id=:id AND trip_id=:trip FOR UPDATE").param("id",event).param("trip",row.get("id")).query(new org.springframework.jdbc.core.ColumnMapRowMapper()).optional().orElseThrow(()->NotFoundException.of("Trip event",event));
        if(!"REVIEW_REQUIRED".equals(e.get("status"))) throw new BusinessRuleException("EVENT_STATE","Only review-required events can be approved.");
        WeightEvent capture=json.read((String)e.get("payload"),WeightEvent.class);
        if(in.storedTareKg()!=null) {
            weight(in.storedTareKg());
            if(!"COMPANY_COLLECTION".equals(row.get("movement"))||!"SECOND_WEIGHT".equals(capture.type())||row.get("first_at")!=null) throw new BusinessRuleException("STORED_TARE","Stored tare is only allowed for a company return missing its departure weighing.");
        }
        db.sql("UPDATE sales.weighbridge_trip_events SET approved_by=:u,approval_reason=:r WHERE id=:id").param("u",CurrentUserProvider.current().id()).param("r",in.reason()).param("id",event).update();
        apply(row,event,capture,in.storedTareKg());
        audit.record("weighbridge.capture_approved","weighbridge_trip",row.get("id"),null,Map.of("event",event,"approval",in));
        return detail(source,tripNo,false);
    }
    public Map<String,Object> confirm(String source,String tripNo,Confirmation in) {
        String ref=required(in.reference(),"Warehouse offload / receipt reference",250);
        Map<String,Object> row=trip(source,tripNo,true);
        if("CONFIRMED".equals(row.get("state"))) {
            if(!ref.equals(row.get("confirmation_ref"))) throw new BusinessRuleException("CONFIRMATION_CONFLICT","Receipt already confirmed under another reference.");
            return detail(source,tripNo,false);
        }
        if(!"PROVISIONAL".equals(row.get("state"))) throw new BusinessRuleException("NOT_PROVISIONAL","Complete both weighings before confirming offload.");
        ledger((UUID)row.get("id"),"offload","RECEIPT",decimal(row,"net_kg"),ref);
        db.sql("UPDATE sales.weighbridge_trips SET state='CONFIRMED',confirmed_at=now(),confirmed_by=:u,confirmation_ref=:r,closed_at=now() WHERE id=:id")
            .param("u",CurrentUserProvider.current().id()).param("r",ref).param("id",row.get("id")).update();
        audit.record("weighbridge.offload_confirmed","weighbridge_trip",row.get("id"),null,in);
        return detail(source,tripNo,false);
    }
    public Map<String,Object> adjust(String source,String tripNo,Adjustment in) {
        required(in.entryKey(),"Adjustment idempotency key",100);required(in.reason(),"Adjustment evidence and reason",500);
        if(in.deltaKg()==null||in.deltaKg().signum()==0||in.deltaKg().abs().compareTo(new BigDecimal("2000000"))>0||in.deltaKg().scale()>3) throw new BusinessRuleException("ADJUSTMENT","Use a nonzero adjustment in kg with at most three decimal places.");
        Map<String,Object> row=trip(source,tripNo,true);
        if(!"CONFIRMED".equals(row.get("state"))) throw new BusinessRuleException("NOT_CONFIRMED","Only confirmed material receipts can be adjusted.");
        var existing=db.sql("SELECT quantity_kg,reason,kind FROM sales.weighbridge_receipt_ledger WHERE trip_id=:t AND entry_key=:k").param("t",row.get("id")).param("k",in.entryKey()).query(new org.springframework.jdbc.core.ColumnMapRowMapper()).optional();
        if(existing.isPresent()) {
            if(!"ADJUSTMENT".equals(existing.get().get("kind"))||((BigDecimal)existing.get().get("quantity_kg")).compareTo(in.deltaKg())!=0||!in.reason().equals(existing.get().get("reason"))) throw new BusinessRuleException("ADJUSTMENT_CONFLICT","Adjustment key is already used with different details.");
            return detail(source,tripNo,false);
        }
        BigDecimal balance=db.sql("SELECT coalesce(sum(quantity_kg),0) FROM sales.weighbridge_receipt_ledger WHERE trip_id=:t").param("t",row.get("id")).query(BigDecimal.class).single();
        if(balance.add(in.deltaKg()).signum()<0) throw new BusinessRuleException("NEGATIVE_RECEIPT","Adjustment cannot make the receipt negative.");
        ledger((UUID)row.get("id"),in.entryKey(),"ADJUSTMENT",in.deltaKg(),in.reason());
        audit.record("weighbridge.receipt_adjusted","weighbridge_trip",row.get("id"),null,in);
        return detail(source,tripNo,false);
    }
    private void ledger(UUID trip,String key,String kind,BigDecimal quantity,String reason) {
        db.sql("INSERT INTO sales.weighbridge_receipt_ledger(id,trip_id,entry_key,kind,quantity_kg,reason,actor) VALUES(:id,:t,:k,:kind,:q,:r,:u)")
            .param("id",Ids.newId()).param("t",trip).param("k",key).param("kind",kind).param("q",quantity).param("r",reason).param("u",CurrentUserProvider.current().id()).update();
    }
    public Map<String,Object> close(String source,String tripNo,Confirmation in) {
        required(in.reference(),"Closure reason",500);Map<String,Object> row=trip(source,tripNo,true);
        if("CONFIRMED".equals(row.get("state"))||"PROVISIONAL".equals(row.get("state"))) throw new BusinessRuleException("RECEIPT_EXISTS","Confirm offload or adjust the receipt; closing cannot discard a material receipt.");
        if(row.get("closed_at")==null) {
            db.sql("UPDATE sales.weighbridge_trips SET closed_at=now(),state='CLOSED' WHERE id=:id").param("id",row.get("id")).update();
            audit.record("weighbridge.trip_closed","weighbridge_trip",row.get("id"),row,in);
        }
        return detail(source,tripNo,false);
    }
    private Map<String,Object> trip(String source,String no,boolean lock) {
        return db.sql("SELECT * FROM sales.weighbridge_trips WHERE source=:s AND trip_no=:t"+(lock?" FOR UPDATE":"")).param("s",source).param("t",no).query(new org.springframework.jdbc.core.ColumnMapRowMapper()).optional().orElseThrow(()->NotFoundException.of("Site trip",no));
    }
    public Map<String,Object> detail(String source,String no,boolean service) {
        if(service)tickets.source(source,false);
        Map<String,Object> out=new LinkedHashMap<>(trip(source,no,false));
        out.put("metadata",json.readMap(out.get("metadata").toString()));
        out.put("events",db.sql("SELECT id,event_key,payload::text AS payload,status,message,approved_by,approval_reason,received_at FROM sales.weighbridge_trip_events WHERE trip_id=:t ORDER BY received_at,id").param("t",out.get("id")).query().listOfRows());
        @SuppressWarnings("unchecked") var events=(List<Map<String,Object>>)out.get("events");
        events.forEach(e->e.put("payload",json.readMap((String)e.get("payload"))));
        out.put("receiptLedger",db.sql("SELECT * FROM sales.weighbridge_receipt_ledger WHERE trip_id=:t ORDER BY created_at DESC,id DESC").param("t",out.get("id")).query().listOfRows());
        out.put("confirmedReceiptKg",db.sql("SELECT coalesce(sum(quantity_kg),0) FROM sales.weighbridge_receipt_ledger WHERE trip_id=:t").param("t",out.get("id")).query(BigDecimal.class).single());
        out.put("tareDifferenceAlert",tareAlert(out));
        out.put("supplierDifferenceKg",out.get("net_kg")==null||out.get("supplier_net_kg")==null?null:decimal(out,"net_kg").subtract(decimal(out,"supplier_net_kg")));
        return out;
    }
    private Object tareAlert(Map<String,Object> row) {
        if(row.get("tare_kg")==null)return null;
        var prior=db.sql("SELECT tare_kg FROM sales.weighbridge_trips WHERE vehicle=:v AND id<>:id AND tare_kg IS NOT NULL AND created_at<:at ORDER BY created_at DESC,id DESC LIMIT 1")
            .param("v",row.get("vehicle")).param("id",row.get("id")).param("at",row.get("created_at")).query(BigDecimal.class).optional();
        if(prior.isEmpty())return null;
        BigDecimal diff=decimal(row,"tare_kg").subtract(prior.get());
        BigDecimal limit=db.sql("SELECT tare_alert_kg FROM sales.weighbridge_site_policy WHERE id=true").query(BigDecimal.class).single();
        return Map.of("differenceKg",diff,"thresholdKg",limit,"reviewRequired",diff.abs().compareTo(limit)>0,"automaticStockAdjustment",false);
    }
    public List<Map<String,Object>> list(String source,boolean overdue,boolean service) {
        if(service)tickets.source(source,false);
        return db.sql("SELECT * FROM sales.weighbridge_trips WHERE source=:s"+(overdue?" AND closed_at IS NULL AND created_at < now() - (SELECT open_trip_hours FROM sales.weighbridge_site_policy WHERE id=true)*interval '1 hour'":"")+" ORDER BY created_at DESC,id DESC LIMIT 100")
            .param("s",source).query().listOfRows();
    }
    public List<Map<String,Object>> receiptSummary(String source,boolean service){
        if(service)tickets.source(source,false);
        return db.sql("SELECT t.material,sum(l.quantity_kg) AS confirmed_received_kg FROM sales.weighbridge_receipt_ledger l JOIN sales.weighbridge_trips t ON t.id=l.trip_id WHERE t.source=:s GROUP BY t.material ORDER BY t.material").param("s",source).query().listOfRows();
    }
    public Map<String,Object> policy() {return db.sql("SELECT * FROM sales.weighbridge_site_policy WHERE id=true").query().singleRow();}
    public Map<String,Object> policy(Policy in) {
        if(in.openTripHours()<1||in.openTripHours()>720||in.tareAlertKg()==null||in.tareAlertKg().signum()<0||in.tareAlertKg().compareTo(new BigDecimal("2000000"))>0) throw new BusinessRuleException("POLICY","Open trip hours must be 1–720; tare alert is a nonnegative kg threshold.");
        var before=policy();
        db.sql("UPDATE sales.weighbridge_site_policy SET open_trip_hours=:h,tare_alert_kg=:t,require_loader_confirmation=:l,approved_by=:u,approved_at=now() WHERE id=true")
            .param("h",in.openTripHours()).param("t",in.tareAlertKg()).param("l",in.requireLoaderConfirmation()).param("u",CurrentUserProvider.current().id()).update();
        audit.record("weighbridge.policy_changed","weighbridge_policy","site",before,in);return policy();
    }
}
