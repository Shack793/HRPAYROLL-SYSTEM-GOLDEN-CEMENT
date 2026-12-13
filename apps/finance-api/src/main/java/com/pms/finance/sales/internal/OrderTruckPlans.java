package com.pms.finance.sales.internal;

import com.pms.finance.platform.Amounts;
import com.pms.finance.platform.error.*;
import java.math.*;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
public class OrderTruckPlans {
 private final JdbcClient db;
 public OrderTruckPlans(JdbcClient db){this.db=db;}
 @io.swagger.v3.oas.annotations.media.Schema(name="OrderTruckSelection")
 public record Selection(String sku,int loadIndex,UUID truckId){}
 @io.swagger.v3.oas.annotations.media.Schema(name="PlannedOrderTruck")
 public record PlannedTruck(String sku,int loadIndex,UUID truckId,String vehicleReg,String driverName,String driverPhone,String kind,BigDecimal capacityT){}
 public record Vehicle(UUID id,String vehicleReg,String driverName,String driverPhone,String kind,BigDecimal capacityT){}
 public List<PlannedTruck> get(UUID order){return db.sql("SELECT p.sku,p.load_index,p.truck_id,t.reg_no AS vehicle_reg,t.driver_name,t.driver_phone,t.kind,t.capacity_t FROM sales.order_trucks p JOIN sales.trucks t ON t.id=p.truck_id WHERE p.order_id=:o ORDER BY p.sku,p.load_index").param("o",order).query(PlannedTruck.class).list();}
 private Vehicle validate(UUID customer,UUID truck,String uom,BigDecimal tonnes){
  Vehicle v=db.sql("SELECT id,reg_no AS vehicle_reg,driver_name,driver_phone,kind,capacity_t FROM sales.trucks WHERE id=:t AND customer_id=:c AND active")
   .param("t",truck).param("c",customer).query(Vehicle.class).optional().orElseThrow(()->new BusinessRuleException("TRUCK_UNAVAILABLE","Choose an active truck saved on this distributor's account."));
  if(!("TONNE".equals(uom)?"TANKER":"FLATBED").equals(v.kind()))throw new BusinessRuleException("TRUCK_KIND","Choose a flatbed for bags or a tanker for bulk cement.");
  if(v.capacityT()==null||v.capacityT().compareTo(tonnes)<0)throw new BusinessRuleException("TRUCK_CAPACITY",v.vehicleReg()+" cannot carry this load of "+Amounts.quantityText(tonnes)+" tonnes.");
  return v;
 }
 public void save(UUID order,UUID customer,List<Selection> requested,List<Sales.PricedLine> lines){
  Map<String,Sales.PricedLine> products=new HashMap<>();lines.stream().filter(l->"PRODUCT".equals(l.kind())).forEach(l->products.put(l.sku(),l));
  List<Selection> selections=requested;
  if(selections==null)selections=get(order).stream().filter(p->{var l=products.get(p.sku());return l!=null&&p.loadIndex()<=l.quantity().divide(l.perTruck(),0,RoundingMode.CEILING).intValue();}).map(p->new Selection(p.sku(),p.loadIndex(),p.truckId())).toList();
  if(selections.size()>200)throw new BusinessRuleException("TRUCK_SELECTIONS","Select at most 200 truckloads.");
  Set<String> slots=new HashSet<>(),vehicles=new HashSet<>();
  for(Selection selection:selections){
   if(selection==null||selection.truckId()==null)throw new BusinessRuleException("TRUCK_REQUIRED","Choose a saved truck or leave this load to be assigned later.");
   var l=products.get(selection.sku());
   if(l==null||selection.loadIndex()<1||selection.loadIndex()>l.quantity().divide(l.perTruck(),0,RoundingMode.CEILING).intValue())throw new BusinessRuleException("TRUCK_LOAD","The selected truck must belong to an actual product load in this order.");
   if(!slots.add(selection.sku()+":"+selection.loadIndex()))throw new BusinessRuleException("DUPLICATE_LOAD","Choose only one truck per load.");
   BigDecimal quantity=l.quantity().subtract(l.perTruck().multiply(BigDecimal.valueOf(selection.loadIndex()-1))).min(l.perTruck());
   BigDecimal tonnes=l.tonnes().multiply(quantity).divide(l.quantity(),3,RoundingMode.HALF_UP);
   Vehicle v=validate(customer,selection.truckId(),l.uom(),tonnes);
   if(!vehicles.add(v.vehicleReg().toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]","")))throw new BusinessRuleException("DUPLICATE_TRUCK","Choose different trucks for the loads in this order.");
  }
  db.sql("DELETE FROM sales.order_trucks WHERE order_id=:o").param("o",order).update();
  for(Selection s:selections)db.sql("INSERT INTO sales.order_trucks(order_id,sku,load_index,truck_id) VALUES(:o,:sku,:n,:t)").param("o",order).param("sku",s.sku()).param("n",s.loadIndex()).param("t",s.truckId()).update();
 }
 public Vehicle forLoad(UUID order,UUID customer,String sku,int index,String uom,BigDecimal tonnes){
  var selected=db.sql("SELECT truck_id FROM sales.order_trucks WHERE order_id=:o AND sku=:sku AND load_index=:n").param("o",order).param("sku",sku).param("n",index).query(UUID.class).optional();
  return selected.map(id->validate(customer,id,uom,tonnes)).orElse(null);
 }
}
