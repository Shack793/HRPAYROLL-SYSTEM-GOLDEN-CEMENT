package com.pms.finance.sales.internal;

import com.pms.finance.platform.*;
import com.pms.finance.platform.error.BusinessRuleException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@Service
@Transactional
public class SalesIntelligence {
 private final JdbcClient db; private final SalesAccess access; private final Json json; private final FinanceClock clock;
 public SalesIntelligence(JdbcClient db,SalesAccess access,Json json,FinanceClock clock){this.db=db;this.access=access;this.json=json;this.clock=clock;}
 private static final String SCOPE=" (:manager OR EXISTS(SELECT 1 FROM sales.assignments a WHERE a.customer_id=o.customer_id AND a.officer_id=:me)) ";
 private JdbcClient.StatementSpec query(String sql){return db.sql(sql).param("manager",access.isManager()).param("me",access.user().id());}
 public Map<String,Object> hub(){
  Map<String,Object> out=new LinkedHashMap<>();LocalDate month=clock.today().withDayOfMonth(1);
  out.put("today",clock.today());out.put("manager",access.isManager());
  out.put("pipeline",query("SELECT o.status,count(*) AS orders,coalesce(sum(o.tonnes),0) AS tonnes,coalesce(sum(o.total),0) AS value,coalesce(max(extract(epoch FROM now()-o.updated_at)/3600),0) AS oldest_hours FROM sales.orders o WHERE "+SCOPE+" AND o.status NOT IN ('CLOSED','CANCELLED','REJECTED','DRAFT') GROUP BY o.status").query().listOfRows());
  out.put("forecast",query("""
   SELECT coalesce(sum(o.tonnes) FILTER(WHERE o.status IN ('CONFIRMED','LOADING','DISPATCHED','DELIVERED','CLOSED')),0) AS confirmed,
     coalesce(sum(o.tonnes) FILTER(WHERE o.status IN ('APPROVED','CREDIT_HOLD')),0) AS likely,
     coalesce(sum(o.tonnes) FILTER(WHERE o.status='SUBMITTED'),0) AS potential,
     coalesce(sum(o.tonnes) FILTER(WHERE o.status IN ('DISPATCHED','DELIVERED','CLOSED')),0) AS dispatched
   FROM sales.orders o WHERE
   """+SCOPE+" AND coalesce(o.scheduled_date,o.requested_date)>=:month AND coalesce(o.scheduled_date,o.requested_date)<:end")
   .param("month",month).param("end",month.plusMonths(1)).query().singleRow());
  out.put("targets",db.sql("SELECT officer_id,officer_name,tonnes FROM sales.targets WHERE month=:month AND (:manager OR officer_id=:me)").param("month",month).param("manager",access.isManager()).param("me",access.user().id()).query().listOfRows());
  out.put("actions",query("""
   SELECT o.id,o.order_no,c.name AS customer_name,o.customer_id,o.status,o.total,o.updated_at,
    CASE WHEN o.status='CREDIT_HOLD' THEN 'Payment or credit decision needed' WHEN o.status='RETURNED' THEN 'Distributor changes requested' ELSE 'Approval waiting' END AS reason
   FROM sales.orders o JOIN customers.customers c ON c.id=o.customer_id WHERE
   """+SCOPE+" AND o.status IN ('CREDIT_HOLD','RETURNED','SUBMITTED') ORDER BY CASE o.status WHEN 'CREDIT_HOLD' THEN 0 WHEN 'RETURNED' THEN 1 ELSE 2 END,o.updated_at LIMIT 50").query().listOfRows());
  out.put("followUps",db.sql("SELECT t.*,c.name AS customer_name FROM sales.activities t JOIN customers.customers c ON c.id=t.customer_id WHERE NOT t.done AND (:manager OR t.officer_id=:me) ORDER BY t.due_on NULLS LAST LIMIT 50").param("manager",access.isManager()).param("me",access.user().id()).query().listOfRows());
  out.put("health",query("""
   SELECT c.id,c.name,c.code,c.phone,a.officer_id,a.officer_name,
    coalesce(sum(o.tonnes) FILTER(WHERE o.created_at>=now()-interval '30 days'),0) AS recent_tonnes,
    coalesce(sum(o.tonnes) FILTER(WHERE o.created_at>=now()-interval '60 days' AND o.created_at<now()-interval '30 days'),0) AS previous_tonnes,
    max(o.created_at) AS last_order,
    (SELECT count(*) FROM sales.claims k JOIN sales.orders x ON x.id=k.order_id WHERE x.customer_id=c.id AND k.status='OPEN') AS open_claims
   FROM customers.customers c LEFT JOIN sales.assignments a ON a.customer_id=c.id
   LEFT JOIN sales.orders o ON o.customer_id=c.id AND o.status NOT IN ('DRAFT','CANCELLED','REJECTED')
   WHERE (:manager OR a.officer_id=:me) GROUP BY c.id,c.name,c.code,c.phone,a.officer_id,a.officer_name
   ORDER BY max(o.created_at) ASC NULLS FIRST LIMIT 100
   """).query().listOfRows());
  out.put("prospects",db.sql("SELECT * FROM sales.prospects WHERE (:manager OR owner_id=:me) ORDER BY due_on NULLS LAST,updated_at DESC LIMIT 200").param("manager",access.isManager()).param("me",access.user().id()).query().listOfRows());
  out.put("coaching",db.sql("SELECT * FROM sales.coaching WHERE (:manager AND manager_id=:me) OR officer_id=:me ORDER BY done,due_on LIMIT 100").param("manager",access.isManager()).param("me",access.user().id()).query().listOfRows());
  out.put("team",db.sql("""
   SELECT a.officer_id,max(a.officer_name) AS name,count(*) AS distributors,
     (SELECT count(DISTINCT o.customer_id) FROM sales.orders o JOIN sales.assignments x ON x.customer_id=o.customer_id WHERE x.officer_id=a.officer_id AND o.status IN ('CONFIRMED','LOADING','DISPATCHED','DELIVERED','CLOSED') AND o.created_at>=now()-interval '30 days') AS active_accounts,
     (SELECT count(*) FROM sales.activities t WHERE t.officer_id=a.officer_id AND t.done AND t.created_at>=now()-interval '30 days') AS completed_activities,
     (SELECT count(*) FROM sales.activities t WHERE t.officer_id=a.officer_id AND NOT t.done AND t.due_on<CURRENT_DATE) AS overdue_actions,
     (SELECT count(*) FROM sales.prospects p WHERE p.owner_id=a.officer_id AND p.stage IN ('FIRST_ORDER','REPEAT')) AS converted_prospects,
     (SELECT count(*) FROM sales.prospects p WHERE p.owner_id=a.officer_id) AS prospects
   FROM sales.assignments a WHERE (:manager OR a.officer_id=:me) GROUP BY a.officer_id
   """).param("manager",access.isManager()).param("me",access.user().id()).query().listOfRows());
  out.put("history",db.sql("SELECT f.*,(SELECT coalesce(sum(o.tonnes),0) FROM sales.orders o WHERE o.status IN ('DISPATCHED','DELIVERED','CLOSED') AND coalesce(o.scheduled_date,o.requested_date)>=f.month AND coalesce(o.scheduled_date,o.requested_date)<f.month+interval '1 month' AND (:manager OR EXISTS(SELECT 1 FROM sales.assignments a WHERE a.customer_id=o.customer_id AND a.officer_id=:me))) AS actual FROM sales.forecast_snapshots f WHERE f.owner_id=:me ORDER BY f.created_at DESC LIMIT 12").param("manager",access.isManager()).param("me",access.user().id()).query().listOfRows());
  out.put("preferences",preferences());return out;
 }
 public Map<String,Object> preferences(){return db.sql("SELECT preferences::text FROM sales.staff_preferences WHERE user_id=:me").param("me",access.user().id()).query(String.class).optional().map(json::readMap).orElse(Map.of());}
 public Map<String,Object> preferences(Map<String,Object> value){
  if(value.containsKey("readIds")&&(!(value.get("readIds") instanceof List<?> ids)||ids.size()>200||ids.stream().anyMatch(x->!(x instanceof String))))throw new BusinessRuleException("PREFERENCES","Choose up to 200 notification identifiers.");
  if(value.containsKey("views")){
   if(!(value.get("views") instanceof List<?> views)||views.size()>12)throw new BusinessRuleException("PREFERENCES","Save up to 12 views.");
   for(Object item:(List<?>)value.get("views"))if(!(item instanceof Map<?,?> v)||!(v.get("name") instanceof String name)||name.isBlank()||name.length()>60||!(v.get("tab") instanceof String)||!(v.get("query") instanceof String))throw new BusinessRuleException("PREFERENCES","Enter a valid named view.");
  }

  if(json.write(value).length()>16000 || !Set.of("readIds","views").containsAll(value.keySet()))throw new BusinessRuleException("PREFERENCES","Choose supported preferences within the size limit.");
  db.sql("INSERT INTO sales.staff_preferences(user_id,preferences) VALUES(:me,CAST(:v AS jsonb)) ON CONFLICT(user_id) DO UPDATE SET preferences=sales.staff_preferences.preferences || EXCLUDED.preferences").param("me",access.user().id()).param("v",json.write(value)).update();return preferences();
 }
 public record Prospect(UUID id,String name,String phone,String stage,BigDecimal expectedTonnes,String nextAction,LocalDate dueOn,String lostReason,UUID customerId){}
 public UUID prospect(Prospect p){
  if(p.name()==null||p.name().isBlank()||p.name().length()>120||!Set.of("CONTACT","QUALIFIED","APPLICATION","FIRST_ORDER","REPEAT","LOST").contains(p.stage())||p.expectedTonnes()==null||p.expectedTonnes().signum()<0||p.expectedTonnes().compareTo(new BigDecimal("1000000"))>0)throw new BusinessRuleException("PROSPECT","Enter a name, stage and valid expected volume.");
  if("LOST".equals(p.stage())&&(p.lostReason()==null||p.lostReason().isBlank()))throw new BusinessRuleException("PROSPECT","Record why the opportunity was lost.");
  if(p.customerId()!=null)access.requireCustomer(p.customerId());
  UUID id=p.id()==null?Ids.newId():p.id();
  if(p.id()!=null && db.sql("SELECT count(*) FROM sales.prospects WHERE id=:id AND (:manager OR owner_id=:me)").param("id",id).param("manager",access.isManager()).param("me",access.user().id()).query(Long.class).single()==0)throw new BusinessRuleException("PROSPECT","This prospect is not in your portfolio.");
  db.sql("""
   INSERT INTO sales.prospects(id,owner_id,name,phone,stage,expected_tonnes,next_action,due_on,lost_reason,customer_id)
   VALUES(:id,:me,:name,:phone,:stage,:tonnes,:action,:due,:reason,:customer)
   ON CONFLICT(id) DO UPDATE SET name=EXCLUDED.name,phone=EXCLUDED.phone,stage=EXCLUDED.stage,expected_tonnes=EXCLUDED.expected_tonnes,next_action=EXCLUDED.next_action,due_on=EXCLUDED.due_on,lost_reason=EXCLUDED.lost_reason,customer_id=EXCLUDED.customer_id,updated_at=now()
   """).param("id",id).param("me",access.user().id()).param("name",p.name().trim()).param("phone",p.phone()).param("stage",p.stage()).param("tonnes",p.expectedTonnes()).param("action",p.nextAction()).param("due",p.dueOn()).param("reason",p.lostReason()).param("customer",p.customerId()).update();return id;
 }
 public record Coaching(String officerId,String note,String nextAction,LocalDate dueOn){}
 public UUID coach(Coaching p){
  if(!access.isManager()||p.officerId()==null||p.note()==null||p.note().isBlank()||p.note().length()>2000||p.nextAction()==null||p.nextAction().isBlank()||p.dueOn()==null)throw new BusinessRuleException("COACHING","Choose an officer and record a note, next action and due date.");
  if(db.sql("SELECT count(*) FROM sales.assignments WHERE officer_id=:id").param("id",p.officerId()).query(Long.class).single()==0)throw new BusinessRuleException("COACHING","Choose an assigned sales officer.");
  UUID id=Ids.newId();db.sql("INSERT INTO sales.coaching(id,manager_id,officer_id,note,next_action,due_on) VALUES(:id,:me,:officer,:note,:action,:due)").param("id",id).param("me",access.user().id()).param("officer",p.officerId()).param("note",p.note()).param("action",p.nextAction()).param("due",p.dueOn()).update();return id;
 }
 public void complete(UUID id){if(db.sql("UPDATE sales.coaching SET done=true WHERE id=:id AND (officer_id=:me OR manager_id=:me)").param("id",id).param("me",access.user().id()).update()==0)throw new BusinessRuleException("COACHING","This action is not assigned to you.");}
 public void snapshot(){Map<String,Object> f=(Map<String,Object>)hub().get("forecast");db.sql("INSERT INTO sales.forecast_snapshots(id,owner_id,month,confirmed,likely,potential) VALUES(:id,:me,:month,:c,:l,:p)").param("id",Ids.newId()).param("me",access.user().id()).param("month",clock.today().withDayOfMonth(1)).param("c",f.get("confirmed")).param("l",f.get("likely")).param("p",f.get("potential")).update();}
 public void reschedule(UUID id,LocalDate due,boolean done){
  if(due==null)throw new BusinessRuleException("ACTION","Choose a follow-up day.");
  if(db.sql("UPDATE sales.activities SET due_on=:due,done=:done WHERE id=:id AND (:manager OR officer_id=:me)").param("due",due).param("done",done).param("id",id).param("manager",access.isManager()).param("me",access.user().id()).update()==0)throw new BusinessRuleException("ACTION","This action is not in your portfolio.");
 }
 /** Photos one field visit can carry. */
 static final int MAX_VISIT_PHOTOS=6;
 public UUID field(UUID customer,String note,LocalDate due,Double latitude,Double longitude,org.springframework.web.multipart.MultipartFile file) throws java.io.IOException {
  return field(customer,note,due,latitude,longitude,file==null?List.of():List.of(file));
 }
 public UUID field(UUID customer,String note,LocalDate due,Double latitude,Double longitude,List<org.springframework.web.multipart.MultipartFile> files) throws java.io.IOException {
  access.requireCustomer(customer);
  if(note==null||note.isBlank()||note.length()>2000||(latitude!=null&&(latitude < -90||latitude>90||!Double.isFinite(latitude)))||(longitude!=null&&(longitude < -180||longitude>180||!Double.isFinite(longitude)))||((latitude==null)!=(longitude==null)))throw new BusinessRuleException("VISIT","Enter visit notes and a valid optional location.");
  List<org.springframework.web.multipart.MultipartFile> photos=(files==null?List.<org.springframework.web.multipart.MultipartFile>of():files).stream().filter(f->f!=null&&!f.isEmpty()).toList();
  if(photos.size()>MAX_VISIT_PHOTOS)throw new BusinessRuleException("PHOTO","Attach up to "+MAX_VISIT_PHOTOS+" photos.");
  List<byte[]> bytes=new java.util.ArrayList<>();List<String> types=new java.util.ArrayList<>();
  for(var f:photos){
   byte[] b=f.getBytes();String type=f.getContentType();
   if(b.length>5242880||!Set.of("image/jpeg","image/png").contains(type==null?"":type)||!plausiblePhoto(b,type))throw new BusinessRuleException("PHOTO","Attach JPEG or PNG photos up to 5 MB each.");
   com.pms.finance.platform.files.FileGuard.check(f.getOriginalFilename(),b,Set.of("image/jpeg","image/png"),5242880L);
   bytes.add(b);types.add(type);
  }
  UUID id=Ids.newId();db.sql("INSERT INTO sales.activities(id,customer_id,officer_id,officer_name,kind,note,due_on,done,latitude,longitude) VALUES(:id,:c,:me,:name,'VISIT',:note,:due,:done,:lat,:lon)").param("id",id).param("c",customer).param("me",access.user().id()).param("name",access.user().label()).param("note",note).param("due",due).param("done",due==null).param("lat",latitude).param("lon",longitude).update();
  for(int i=0;i<bytes.size();i++)db.sql("INSERT INTO sales.activity_attachments(id,activity_id,filename,content_type,bytes) VALUES(:id,:a,:name,:type,:bytes)").param("id",Ids.newId()).param("a",id).param("name","visit-photo-"+(i+1)).param("type",types.get(i)).param("bytes",bytes.get(i)).update();
  return id;
 }
 public List<Map<String,Object>> timeline(UUID customer){
  access.requireCustomer(customer);
  return db.sql("""
   SELECT 'activity-'||t.id AS id,t.created_at AS at,t.kind,t.note AS description,t.officer_name AS actor,NULL::text AS order_id,
    (SELECT x.id::text FROM sales.activity_attachments x WHERE x.activity_id=t.id ORDER BY x.id LIMIT 1) AS attachment,
    (SELECT string_agg(x.id::text,',' ORDER BY x.id) FROM sales.activity_attachments x WHERE x.activity_id=t.id) AS attachments,t.latitude,t.longitude
   FROM sales.activities t WHERE t.customer_id=:c
   UNION ALL SELECT 'event-'||e.id,e.at,e.kind,coalesce(e.note,o.order_no),e.actor_name,o.id::text,NULL,NULL,NULL,NULL
   FROM sales.order_events e JOIN sales.orders o ON o.id=e.order_id WHERE o.customer_id=:c AND """+Sales.SENT+"""
    AND e.kind NOT IN (:hidden)
   ORDER BY at DESC LIMIT 100
   """).param("c",customer).param("hidden",Sales.DISTRIBUTOR_ONLY_EVENTS).query().listOfRows();
 }
 public Map<String,Object> attachment(UUID id){
  Map<String,Object> row=db.sql("SELECT a.*,t.customer_id FROM sales.activity_attachments a JOIN sales.activities t ON t.id=a.activity_id WHERE a.id=:id").param("id",id).query().listOfRows().stream().findFirst()
    .orElseThrow(()->com.pms.finance.platform.error.NotFoundException.of("Visit photo",id));
  access.requireCustomer((UUID)row.get("customer_id"));return row;
 }
 /**
  * A real JPEG or PNG of sensible size, judged from its signature and header only. The pixels are
  * never decoded, so a small file that claims enormous dimensions can't exhaust the server's memory.
  */
 static boolean plausiblePhoto(byte[] b,String type){
  boolean png=b.length>8&&(b[0]&0xFF)==0x89&&b[1]=='P'&&b[2]=='N'&&b[3]=='G';
  boolean jpeg=b.length>3&&(b[0]&0xFF)==0xFF&&(b[1]&0xFF)==0xD8;
  if(!("image/png".equals(type)?png:jpeg))return false;
  try(var in=javax.imageio.ImageIO.createImageInputStream(new java.io.ByteArrayInputStream(b))){
   var readers=javax.imageio.ImageIO.getImageReaders(in);
   if(!readers.hasNext())return false;
   var reader=readers.next();
   try{reader.setInput(in,true,true);long px=(long)reader.getWidth(0)*reader.getHeight(0);return px>0&&px<=40_000_000L;}finally{reader.dispose();}
  }catch(java.io.IOException|RuntimeException e){return false;}
 }
 @RestController @RequestMapping("/api/v1/sales/intelligence") @PreAuthorize("hasAuthority('PERM_SALES_ORDERS')")
 public static class Controller {
  private final SalesIntelligence service;public Controller(SalesIntelligence service){this.service=service;}
  @PostMapping("/actions/{id}") public void action(@PathVariable UUID id,@RequestBody Map<String,String> in){try{service.reschedule(id,LocalDate.parse(in.get("dueOn")),Boolean.parseBoolean(in.getOrDefault("done","false")));}catch(java.time.format.DateTimeParseException|NullPointerException ex){throw new BusinessRuleException("ACTION","Choose a valid follow-up date.");}}
  @GetMapping("/timeline/{customer}") public List<Map<String,Object>> timeline(@PathVariable UUID customer){return service.timeline(customer);}
  @PostMapping(path="/visits",consumes="multipart/form-data") public Map<String,Object> field(@RequestParam UUID customerId,@RequestParam String note,@RequestParam(required=false) LocalDate dueOn,@RequestParam(required=false) Double latitude,@RequestParam(required=false) Double longitude,@RequestPart(required=false) org.springframework.web.multipart.MultipartFile file,@RequestPart(required=false) List<org.springframework.web.multipart.MultipartFile> files) throws java.io.IOException {List<org.springframework.web.multipart.MultipartFile> all=new java.util.ArrayList<>(files==null?List.of():files);if(file!=null)all.add(file);return Map.of("id",service.field(customerId,note,dueOn,latitude,longitude,all));}
  @GetMapping("/attachments/{id}") public org.springframework.http.ResponseEntity<byte[]> attachment(@PathVariable UUID id){Map<String,Object> row=service.attachment(id);return org.springframework.http.ResponseEntity.ok().header("Content-Disposition","inline; filename="+row.get("filename")).contentType(org.springframework.http.MediaType.parseMediaType((String)row.get("content_type"))).body((byte[])row.get("bytes"));}
  @GetMapping public Map<String,Object> hub(){return service.hub();}
  @PutMapping("/preferences") public Map<String,Object> preferences(@RequestBody Map<String,Object> in){return service.preferences(in);}
  @PostMapping("/prospects") public Map<String,Object> prospect(@RequestBody Prospect p){return Map.of("id",service.prospect(p));}
  @PostMapping("/coaching") @PreAuthorize("hasAuthority('PERM_SALES_APPROVE')") public Map<String,Object> coach(@RequestBody Coaching p){return Map.of("id",service.coach(p));}
  @PostMapping("/coaching/{id}/done") public void done(@PathVariable UUID id){service.complete(id);}
  @PostMapping("/snapshots") public void snapshot(){service.snapshot();}
 }
}
