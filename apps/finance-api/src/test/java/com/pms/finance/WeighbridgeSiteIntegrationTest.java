package com.pms.finance;

import static org.assertj.core.api.Assertions.*;
import com.pms.finance.platform.security.*;
import com.pms.finance.sales.internal.WeighbridgeSiteService;
import com.pms.finance.sales.internal.WeighbridgeSiteService.*;
import com.pms.finance.sales.internal.WeighbridgeTickets;
import com.pms.finance.platform.error.BusinessRuleException;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest @ActiveProfiles("test")
class WeighbridgeSiteIntegrationTest {
 @Autowired WeighbridgeSiteService site;
 @Autowired WeighbridgeTickets tickets;
 @Autowired JdbcClient db;
 private static final CurrentUser BRIDGE=new CurrentUser("site-test","service-account-site-test","Bridge",null,Set.of(),Set.of(),Set.of("finance.billable-events.write"),null,"site-test","0",true);
 private <T>T run(java.util.function.Supplier<T> work){return CurrentUserProvider.runAs(BRIDGE,work);}
 private String source(){return "site-"+UUID.randomUUID();}
 private WeightEvent event(String key,String type,String kg,String capture){return new WeightEvent(key,type,new BigDecimal(kg),OffsetDateTime.now().minusMinutes(type.equals("FIRST_WEIGHT")?10:5),"Scale operator",capture,"scale-slip-"+key);}
 private Map<String,Object> open(String source,String no,String movement,String vehicle){return run(()->site.open(source,new OpenTrip(no,movement,vehicle,movement.equals("NON_MATERIAL")?null:"CLINKER",movement.equals("NON_MATERIAL")?null:"Supplier A",movement.equals("NON_MATERIAL")?"Repairs":"Raw material collection")));}
 @SuppressWarnings("unchecked") private UUID eventId(Map<String,Object> r){return (UUID)((List<Map<String,Object>>)r.get("events")).getFirst().get("id");}
 @Test void companyTripReceiptsAreProvisionalUntilOffloadAndAdjustmentsNeverRewriteWeights(){
  String source=source(),v="GC"+UUID.randomUUID();
  open(source,"TRIP-1","COMPANY_COLLECTION",v);
  var first=event("one","FIRST_WEIGHT","14000","SCALE");
  run(()->site.receive(source,"TRIP-1",first));
  assertThatThrownBy(()->open(source,"TRIP-2","COMPANY_COLLECTION",v)).isInstanceOf(BusinessRuleException.class).hasMessageContaining("open trip");
  var complete=run(()->site.receive(source,"TRIP-1",event("two","SECOND_WEIGHT","44200","SCALE")));
  assertThat(complete.get("state")).isEqualTo("PROVISIONAL");assertThat((BigDecimal)complete.get("confirmedReceiptKg")).isEqualByComparingTo("0");
  var confirmed=site.confirm(source,"TRIP-1",new Confirmation("WH-1"));
  assertThat((BigDecimal)confirmed.get("confirmedReceiptKg")).isEqualByComparingTo("30200");
  site.confirm(source,"TRIP-1",new Confirmation("WH-1"));
  var correction=new Adjustment("adjust-1",new BigDecimal("-150"),"Verified retained material; warehouse evidence WH-2");
  var adjusted=site.adjust(source,"TRIP-1",correction);site.adjust(source,"TRIP-1",correction);
  assertThat((BigDecimal)adjusted.get("confirmedReceiptKg")).isEqualByComparingTo("30050");assertThat((BigDecimal)adjusted.get("net_kg")).isEqualByComparingTo("30200");
  assertThatThrownBy(()->site.adjust(source,"TRIP-1",new Adjustment("adjust-1",BigDecimal.ONE,"different"))).isInstanceOf(BusinessRuleException.class);
  assertThatThrownBy(()->site.adjust(source,"TRIP-1",new Adjustment("negative",new BigDecimal("-99999"),"invalid"))).isInstanceOf(BusinessRuleException.class);
  open(source,"TRIP-2","COMPANY_COLLECTION",v);
  var next=run(()->site.receive(source,"TRIP-2",event("three","FIRST_WEIGHT","14150","SCALE")));
  assertThat(((Map<?,?>)next.get("tareDifferenceAlert")).get("differenceKg")).isEqualTo(new BigDecimal("150.000"));
  assertThat((BigDecimal)site.detail(source,"TRIP-1",false).get("confirmedReceiptKg")).isEqualByComparingTo("30050");
  long billables=db.sql("SELECT count(*) FROM billing.billable_items WHERE source_ref=:r").param("r","TRIP-1").query(Long.class).single();assertThat(billables).isZero();
 }
 @Test void supplierGrossComesFirstAndReplaysCannotCountTwice(){
  String source=source();open(source,"SUP-1","SUPPLIER_RECEIPT","SUP"+UUID.randomUUID());
  var first=event("first","FIRST_WEIGHT","45000","SCALE");
  run(()->site.receive(source,"SUP-1",first));run(()->site.receive(source,"SUP-1",first));
  var second=event("second","SECOND_WEIGHT","15000","SCALE");run(()->site.receive(source,"SUP-1",second));
  var complete=run(()->site.receive(source,"SUP-1",second));assertThat((BigDecimal)complete.get("net_kg")).isEqualByComparingTo("30000");
  site.confirm(source,"SUP-1",new Confirmation("OFFLOAD-1"));
  var replay=run(()->site.receive(source,"SUP-1",second));assertThat(replay.get("state")).isEqualTo("CONFIRMED");
  assertThatThrownBy(()->run(()->site.receive(source,"SUP-1",event("first","FIRST_WEIGHT","46000","SCALE")))).isInstanceOf(BusinessRuleException.class).hasMessageContaining("immutable");
 }
 @Test void manualCaptureNeedsLocalApprovalAndMissingDepartureRequiresExplicitStoredTare(){
  String source=source();open(source,"MAN-1","COMPANY_COLLECTION","MAN"+UUID.randomUUID());
  var pending=run(()->site.receive(source,"MAN-1",event("m1","FIRST_WEIGHT","14000","MANUAL")));
  assertThat(pending.get("tare_kg")).isNull();
  var approved=site.approve(source,"MAN-1",eventId(pending),new Approval("Checked scale paper and supervisor evidence",null));
  assertThat((BigDecimal)approved.get("tare_kg")).isEqualByComparingTo("14000");
  open(source,"MISSING","COMPANY_COLLECTION","MISS"+UUID.randomUUID());
  var missing=run(()->site.receive(source,"MISSING",event("return","SECOND_WEIGHT","44200","SCALE")));
  assertThat(missing.get("net_kg")).isNull();
  var resolved=site.approve(source,"MISSING",eventId(missing),new Approval("Departure unavailable; verified stored tare certificate ABC",new BigDecimal("14000")));
  assertThat(resolved.get("state")).isEqualTo("PROVISIONAL");assertThat((BigDecimal)resolved.get("net_kg")).isEqualByComparingTo("30200");
 }
 @Test void nonMaterialTripsAndOverdueTripsDoNotCreateStockAndAreSourceScoped(){
  String source=source();var trip=open(source,"REPAIR","NON_MATERIAL","REP"+UUID.randomUUID());
  db.sql("UPDATE sales.weighbridge_trips SET created_at=now()-interval '40 days' WHERE id=:id").param("id",trip.get("id")).update();
  assertThat(run(()->site.list(source,true,true))).hasSize(1);
  assertThatThrownBy(()->site.confirm(source,"REPAIR",new Confirmation("invalid"))).isInstanceOf(BusinessRuleException.class);
  var closed=site.close(source,"REPAIR",new Confirmation("Repairs complete; returned to depot"));
  assertThat((BigDecimal)closed.get("confirmedReceiptKg")).isEqualByComparingTo("0");
  assertThat(run(()->site.list(source,true,true))).isEmpty();
  CurrentUser other=new CurrentUser("other","service-account-other","Other",null,Set.of(),Set.of(),Set.of(),null,"other","0",true);
  assertThatThrownBy(()->CurrentUserProvider.runAs(other,()->site.detail(source,"REPAIR",true))).isInstanceOf(BusinessRuleException.class);
 }
 @Test void rawMaterialCannotBeLinkedToSalesEvenWithARealisticSlipReference(){
  String source=source();
  var in=new WeighbridgeTickets.Intake("COMPLETED","LS-FAKE",Map.of("ticket_no","RAW-1","movement_type","SUPPLIER_RECEIPT","gh_truck_no","RAW-"+UUID.randomUUID(),"tare","15000","gross","45000"));
  run(()->tickets.intake(source,in));
  assertThat(run(()->tickets.processTicket(source,"RAW-1")).status()).isEqualTo("REVIEW_REQUIRED");
  assertThatThrownBy(()->tickets.link(source,"RAW-1","LS-OTHER")).isInstanceOf(BusinessRuleException.class).hasMessageContaining("cement");
 }
 @Test void concurrentSourcesCannotOpenTheSameTruckTwice()throws Exception{
  String v="GC"+UUID.randomUUID();
  try(var pool=java.util.concurrent.Executors.newFixedThreadPool(2)){
   var start=new java.util.concurrent.CountDownLatch(1);
   java.util.concurrent.Callable<Boolean> attempt=()->{start.await();try{open(source(),"CONCURRENT","COMPANY_COLLECTION",v);return true;}catch(BusinessRuleException ex){if(!"OPEN_TRIP".equals(ex.code()))throw ex;return false;}};
   var a=pool.submit(attempt);var b=pool.submit(attempt);start.countDown();
   assertThat(List.of(a.get(),b.get())).containsExactlyInAnyOrder(true,false);
  }
 }
 @Test void supplierDifferenceDoesNotReplaceMeasuredReceiptAndEvidenceIsRetained(){
  String source=source();
  var open=new OpenTrip("WAYBILL","SUPPLIER_RECEIPT","WB"+UUID.randomUUID(),"LIMESTONE","Supplier","Receipt","SUP-123",new BigDecimal("29900"),Map.of("driver","Driver A","trailer_no","TR-123"));
  run(()->site.open(source,open));run(()->site.open(source,open));
  run(()->site.receive(source,"WAYBILL",event("a","FIRST_WEIGHT","45000","SCALE")));
  var complete=run(()->site.receive(source,"WAYBILL",event("b","SECOND_WEIGHT","15000","SCALE")));
  assertThat((BigDecimal)complete.get("supplierDifferenceKg")).isEqualByComparingTo("100");
  site.confirm(source,"WAYBILL",new Confirmation("WH-WAYBILL"));
  assertThat((BigDecimal)site.receiptSummary(source,false).getFirst().get("confirmed_received_kg")).isEqualByComparingTo("30000");
  assertThat(((Map<?,?>)complete.get("metadata")).get("driver")).isEqualTo("Driver A");
 }

}
