package com.pms.finance.sales.internal;

import com.pms.finance.platform.*;
import com.pms.finance.platform.error.*;
import com.pms.finance.platform.security.CurrentUserProvider;
import java.math.BigDecimal;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Durable ticket inbox. Only an explicit loading-slip reference can cause dispatch or billing. */
@Service
@Transactional
public class WeighbridgeTickets {
 private final JdbcClient db;private final Json json;private final LoadingService loading;private final OrderService orders;private final com.pms.finance.platform.audit.AuditService audit;
 public WeighbridgeTickets(JdbcClient db,Json json,LoadingService loading,OrderService orders,com.pms.finance.platform.audit.AuditService audit){this.db=db;this.json=json;this.loading=loading;this.orders=orders;this.audit=audit;}
 public record Intake(String phase,String loadingSlipRef,Map<String,Object> ticket){}
 public record Result(UUID id,String source,String ticketNo,String status,String message,String slipRef,UUID slipId,boolean duplicate,Map<String,Object> ticket,Map<String,Object> latestTicket,String currentSlipStatus){}
 private record Stored(UUID id,String source,String ticketNo,String payload,String fingerprint,String slipRef,String phase,String status,String message,UUID slipId,String latestPayload,String latestFingerprint){}
 private void source(String source){source(source,true);}
 void source(String source,boolean register){
  if(source==null||!source.matches("[a-zA-Z0-9_-]{1,60}"))throw new BusinessRuleException("SOURCE","Use a source identifier of up to 60 letters, digits, underscores or hyphens.");
  String client=CurrentUserProvider.current().clientId();
  if(register)db.sql("INSERT INTO sales.weighbridge_sources(source,client_id) VALUES(:s,:c) ON CONFLICT DO NOTHING").param("s",source).param("c",client).update();
  if(!db.sql("SELECT client_id FROM sales.weighbridge_sources WHERE source=:s").param("s",source).query(String.class).optional().orElse("").equals(client))throw new BusinessRuleException("SOURCE_OWNER","This source belongs to another integration client.");
 }
 public Result intake(String source,Intake in){
  source(source);Map<String,Object> t=normalise(in.ticket());String ticket=text(t,"ticket_no");
  if(ticket==null||ticket.length()>100)throw new BusinessRuleException("TICKET_REQUIRED","Send a ticket number of up to 100 characters.");
  if(!Set.of("WEIGHED_IN","COMPLETED").contains(in.phase()==null?"":in.phase()))throw new BusinessRuleException("PHASE_REQUIRED","phase is WEIGHED_IN or COMPLETED. Exited describes gate status, not a weighing phase.");
  if(json.write(t).length()>100000)throw new BusinessRuleException("TICKET_TOO_LARGE","Ticket metadata must be under 100 KB. Do not embed files.");
  String ref=in.loadingSlipRef()==null?null:in.loadingSlipRef().trim();if(ref!=null&&(ref.isEmpty()||ref.length()>150))throw new BusinessRuleException("SLIP_REF","Send a valid loading-slip number or QR token.");
  String hash=Ids.sha256Hex(json.write(new TreeMap<>(t))+"|"+in.phase()+"|"+ref);
  UUID id=Ids.newId();db.sql("INSERT INTO sales.weighbridge_tickets(id,source,ticket_no,payload,fingerprint,slip_ref,phase,status) VALUES(:id,:s,:t,CAST(:p AS jsonb),:h,:r,:phase,'RECEIVED') ON CONFLICT(source,ticket_no) DO NOTHING").param("id",id).param("s",source).param("t",ticket).param("p",json.write(t)).param("h",hash).param("r",ref).param("phase",in.phase()).update();
  Stored row=load(source,ticket,true);
  db.sql("INSERT INTO sales.weighbridge_ticket_events(ticket_id,fingerprint,payload) VALUES(:id,:h,CAST(:p AS jsonb)) ON CONFLICT DO NOTHING").param("id",row.id()).param("h",hash).param("p",json.write(t)).update();
  if(!row.id().equals(id)){
   if(row.fingerprint().equals(hash)||hash.equals(row.latestFingerprint()))return result(row,true);
   if("COMPLETED".equals(row.phase())&&"WEIGHED_IN".equals(in.phase()))throw new BusinessRuleException("PHASE_REGRESSION","A completed ticket cannot revert to an empty weighing.");
   if(Set.of("DISPATCHED","HELD","CORRECTION_REQUIRED").contains(row.status())){
    db.sql("UPDATE sales.weighbridge_tickets SET latest_payload=CAST(:p AS jsonb),latest_fingerprint=:h,status='CORRECTION_REQUIRED',message='Upstream ticket changed after processing. Review the source and use the controlled correction process.',updated_at=now() WHERE id=:id").param("id",row.id()).param("p",json.write(t)).param("h",hash).update();return result(load(source,ticket,false),false);
   }
   if("COMPLETED".equals(row.phase())&&"WEIGHED_IN".equals(in.phase()))throw new BusinessRuleException("PHASE_REGRESSION","A completed ticket cannot revert to an empty weighing.");
   db.sql("UPDATE sales.weighbridge_tickets SET payload=CAST(:p AS jsonb),fingerprint=:h,slip_ref=:r,phase=:phase,status='RECEIVED',message=NULL,updated_at=now() WHERE id=:id").param("p",json.write(t)).param("h",hash).param("r",ref!=null?ref:row.slipRef()).param("phase",in.phase()).param("id",row.id()).update();
  }
  return result(load(source,ticket,false),false);
 }
 public Result processTicket(String source,String ticket){Stored row=load(source,ticket,true);if(Set.of("DISPATCHED","HELD","CORRECTION_REQUIRED").contains(row.status()))return result(row,true);return process(row);}
 public Result error(String source,String ticket,String message){Stored row=load(source,ticket,true);if(Set.of("DISPATCHED","HELD","CORRECTION_REQUIRED").contains(row.status()))return result(row,true);return status(row,"REVIEW_REQUIRED",message,null);}
 private Result process(Stored row){
  Map<String,Object> t=json.readMap(row.payload());
  if("true".equalsIgnoreCase(text(t,"is_voided"))||text(t,"voided_at")!=null||text(t,"deleted_at")!=null||text(t,"corrects_ticket_no")!=null)return status(row,"REVIEW_REQUIRED","Voided, deleted or correction tickets require review; no automatic financial reversal.",null);
  if(("true".equalsIgnoreCase(text(t,"is_manual"))||Set.of("yes","true","1").contains(Objects.toString(text(t,"manual"),"").toLowerCase(Locale.ROOT)))&&!"Approved".equalsIgnoreCase(text(t,"review_status")))return status(row,"REVIEW_REQUIRED","Manual tickets need source supervisor approval.",null);
  if("Flagged".equalsIgnoreCase(text(t,"status"))||"REJECTED".equalsIgnoreCase(text(t,"review_status")))return status(row,"REVIEW_REQUIRED","The source flagged this ticket for review.",null);
  BigDecimal tare=number(t,"tare"),gross=number(t,"gross"),net=number(t,"net");String vehicle=text(t,"gh_truck_no");
  if((text(t,"gross")!=null&&gross==null)||(text(t,"net")!=null&&net==null))return status(row,"INVALID","Gross and net must be numeric kilograms when supplied.",null);
  if(vehicle!=null&&(vehicle.length()>40||norm(vehicle).isEmpty()))return status(row,"INVALID","Use a valid truck registration up to 40 characters.",null);
  if(tare==null||tare.signum()<=0||vehicle==null)return status(row,"INVALID","Send a truck registration and positive tare weight in kilograms.",null);
  if((gross!=null&&gross.signum()<0)||(net!=null&&net.signum()<0))return status(row,"INVALID","Weights cannot be negative.",null);
  if(tare.compareTo(new BigDecimal("2000000"))>0||(gross!=null&&gross.compareTo(new BigDecimal("2000000"))>0))return status(row,"INVALID","Weights exceed the 2,000,000 kg intake safety limit.",null);
  if("COMPLETED".equals(row.phase())&&(gross==null||gross.compareTo(tare)<=0))return status(row,"INVALID","Completed weighing requires gross greater than tare, in kilograms.",null);
  if("COMPLETED".equals(row.phase())&&net!=null&&net.subtract(gross.subtract(tare)).abs().compareTo(new BigDecimal("1.0"))>0)return status(row,"INVALID","Net weight differs from gross minus tare by more than 1 kg.",null);
  if(!"CEMENT_DISPATCH".equals(text(t,"movement_type")))return status(row,"REVIEW_REQUIRED","Explicit movement_type=CEMENT_DISPATCH is required. Raw material and non-material trips use the separate trips API.",null);
  if(row.slipRef()==null)return status(row,"UNMATCHED","Ticket received. Link its explicit loading-slip reference before processing.",null);
  String vehicleKey=norm(vehicle);
  WeighbridgeSiteService.lockVehicle(db,vehicleKey);
  if(db.sql("SELECT count(*) FROM sales.weighbridge_trips WHERE vehicle=:v AND closed_at IS NULL").param("v",vehicleKey).query(Long.class).single()>0)return status(row,"REVIEW_REQUIRED","Truck already has an open site trip.",null);
  if(db.sql("SELECT count(*) FROM sales.weighbridge_tickets t LEFT JOIN sales.weighbridge_gate_exits g ON g.ticket_id=t.id WHERE t.id<>:id AND regexp_replace(upper(coalesce(t.payload->>'gh_truck_no','')),'[^A-Z0-9]','','g')=:v AND t.status IN ('WEIGHED_IN','AWAITING_LOADING','HELD','DISPATCHED','CORRECTION_REQUIRED') AND g.ticket_id IS NULL").param("id",row.id()).param("v",vehicleKey).query(Long.class).single()>0)return status(row,"REVIEW_REQUIRED","Resolve the truck's existing weighing or gate exit before opening another.",null);
  Sales.SlipView slip;
  try{slip=loading.find(row.slipRef());}catch(NotFoundException ex){return status(row,"UNMATCHED","Loading-slip reference was not found.",null);}
  // Serialize tickets for the same slip before checking its association.
  db.sql("SELECT id FROM sales.loading_slips WHERE id=:id FOR UPDATE").param("id",slip.id()).query(UUID.class).single();
  if(db.sql("SELECT count(*) FROM sales.weighbridge_tickets WHERE slip_id=:id AND id<>:current AND status IN ('DISPATCHED','HELD','CORRECTION_REQUIRED')").param("id",slip.id()).param("current",row.id()).query(Long.class).single()>0)return status(row,"REVIEW_REQUIRED","Another ticket has already completed this loading slip.",null);
  if("DISPATCHED".equals(slip.status()))return status(row,"REVIEW_REQUIRED","The slip was already dispatched outside this ticket. Review before linking.",null);
  if(slip.vehicleReg()!=null&&!norm(slip.vehicleReg()).equals(norm(vehicle)))return status(row,"REVIEW_REQUIRED","Truck registration does not match the loading slip.",null);
  if(slip.tareKg()!=null&&slip.tareKg().subtract(tare).abs().compareTo(new BigDecimal("1.0"))>0)return status(row,"REVIEW_REQUIRED","Tare differs from the recorded empty weighing.",null);
  if(!Set.of("ISSUED","WEIGHED_IN","LOADED").contains(slip.status()))return status(row,"REVIEW_REQUIRED","Loading slip is not open for weighing.",null);
  if("ISSUED".equals(slip.status())){
   // Sales releases an order to the plant; until then the ticket waits and can be retried.
   var order=orders.get(slip.orderId());
   if("CONFIRMED".equals(order.status()))return status(row,"AWAITING_RELEASE","Order "+order.orderNo()+" hasn't been sent for loading yet. Retry this ticket once sales sends it.",slip.id());
   loading.weighedIn(row.slipRef(),new LoadingService.WeighIn(vehicle,tare,row.ticketNo(),null));
  }
  if("WEIGHED_IN".equals(row.phase()))return status(row,"WEIGHED_IN","Empty weighing recorded.",slip.id());
  boolean required=db.sql("SELECT require_loader_confirmation FROM sales.weighbridge_site_policy WHERE id=true").query(Boolean.class).single();
  slip=loading.find(row.slipRef());
  if(required&&!"TONNE".equals(slip.uom())&&!"LOADED".equals(slip.status()))return status(row,"AWAITING_LOADING","Final weight saved; packing must confirm bags loaded before this ticket can dispatch. Retry this ticket after loading confirmation.",slip.id());
  LoadingService.WeighOutResult out=loading.weighedOut(row.slipRef(),new LoadingService.WeighOut(gross,tare,row.ticketNo(),null));
  return status(row,out.held()?"HELD":"DISPATCHED",out.held()?out.holdReason():"Completed weighing accepted; normal sales dispatch and billing flow applied.",slip.id());
 }
 public Map<String,Object> gateExit(String source,String ticket,String reference){
  WeighbridgeSiteService.required(reference,"Checked waybill / exit document reference",250);
  Stored row=load(source,ticket,true);
  if(row.slipId()==null||!"DISPATCHED".equals(loading.get(row.slipId()).status())||"CORRECTION_REQUIRED".equals(row.status()))throw new BusinessRuleException("GATE_HOLD","Only a dispatched, unresolved-correction-free loading slip may clear the gate.");
  var existing=db.sql("SELECT * FROM sales.weighbridge_gate_exits WHERE ticket_id=:id").param("id",row.id()).query(new org.springframework.jdbc.core.ColumnMapRowMapper()).optional();
  if(existing.isPresent()){
   if(!reference.trim().equals(existing.get().get("document_ref")))throw new BusinessRuleException("GATE_CONFLICT","Gate exit already recorded against another document.");
   return existing.get();
  }
  db.sql("INSERT INTO sales.weighbridge_gate_exits(ticket_id,document_ref,actor) VALUES(:id,:r,:u)").param("id",row.id()).param("r",reference.trim()).param("u",CurrentUserProvider.current().id()).update();
  audit.record("weighbridge.gate_exit","weighbridge_ticket",row.id(),null,Map.of("documentRef",reference.trim()));
  return db.sql("SELECT * FROM sales.weighbridge_gate_exits WHERE ticket_id=:id").param("id",row.id()).query().singleRow();
 }
 public Result link(String source,String ticket,String ref){Stored row=load(source,ticket,true);if(!"CEMENT_DISPATCH".equals(text(json.readMap(row.payload()),"movement_type")))throw new BusinessRuleException("MOVEMENT_TYPE","Only explicitly classified cement dispatch tickets may link to sales slips.");if(Set.of("DISPATCHED","HELD","CORRECTION_REQUIRED").contains(row.status()))throw new BusinessRuleException("ALREADY_PROCESSED","Processed tickets require the controlled correction workflow.");if(ref==null||ref.isBlank()||ref.length()>150)throw new BusinessRuleException("SLIP_REF","Send a loading-slip reference.");db.sql("UPDATE sales.weighbridge_tickets SET slip_ref=:r,updated_at=now() WHERE id=:id").param("r",ref.trim()).param("id",row.id()).update();return result(load(source,ticket,false),false);}
 public Result get(String source,String ticket,boolean service){if(service)source(source,false);return result(load(source,ticket,false),false);}
 public List<Map<String,Object>> list(String source,String status,boolean service){if(service)source(source,false);return db.sql("SELECT id,source,ticket_no,slip_ref,phase,status,message,slip_id,received_at,updated_at,payload->>'gh_truck_no' AS vehicle,payload->>'tare' AS tare_kg,payload->>'gross' AS gross_kg,payload->>'net' AS net_kg,payload->>'date' AS weighed_at FROM sales.weighbridge_tickets WHERE source=:s AND (CAST(:status AS text) IS NULL OR status=:status) ORDER BY received_at DESC, id DESC LIMIT 100").param("s",source).param("status",status).query().listOfRows();}
 private Stored load(String s,String t,boolean lock){return db.sql("SELECT id,source,ticket_no,payload::text,fingerprint,slip_ref,phase,status,message,slip_id,latest_payload::text AS latest_payload,latest_fingerprint FROM sales.weighbridge_tickets WHERE source=:s AND ticket_no=:t"+(lock?" FOR UPDATE":"")).param("s",s).param("t",t).query(Stored.class).optional().orElseThrow(()->NotFoundException.of("Weighbridge ticket",t));}
 private Result status(Stored r,String status,String message,UUID slip){db.sql("UPDATE sales.weighbridge_tickets SET status=:status,message=:message,slip_id=coalesce(:slip,slip_id),updated_at=now() WHERE id=:id").param("status",status).param("message",message).param("slip",slip).param("id",r.id()).update();return result(load(r.source(),r.ticketNo(),false),false);}
 private Result result(Stored r,boolean duplicate){return new Result(r.id(),r.source(),r.ticketNo(),r.status(),r.message(),r.slipRef(),r.slipId(),duplicate,json.readMap(r.payload()),r.latestPayload()==null?null:json.readMap(r.latestPayload()),r.slipId()==null?null:db.sql("SELECT status FROM sales.loading_slips WHERE id=:id").param("id",r.slipId()).query(String.class).optional().orElse(null));}
 private static String norm(String v){return v.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]","");}
 private static String text(Map<String,Object> t,String key){Object v=t.get(key);return v==null||v.toString().isBlank()?null:v.toString().trim();}
 private static BigDecimal number(Map<String,Object> t,String key){try{String v=text(t,key);return v==null?null:new BigDecimal(v);}catch(NumberFormatException ex){return null;}}
 static Map<String,Object> normalise(Map<String,Object> input){if(input==null)throw new BusinessRuleException("TICKET_REQUIRED","Send ticket metadata.");Map<String,String> aliases=Map.ofEntries(Map.entry("TicketNo","ticket_no"),Map.entry("GhTruckNo","gh_truck_no"),Map.entry("Gross","gross"),Map.entry("Tare","tare"),Map.entry("Net","net"),Map.entry("Date","date"),Map.entry("Operation","operation"),Map.entry("Status","status"));Map<String,Object> out=new TreeMap<>();input.forEach((k,v)->{if(!Set.of("file_base64","FileBase64","Attachment").contains(k)){String key=aliases.getOrDefault(k,k);if(out.containsKey(key)&&!Objects.equals(out.get(key),v))throw new BusinessRuleException("ALIAS_CONFLICT","Conflicting ticket aliases were supplied.");out.put(key,v);}});return out;}
}
