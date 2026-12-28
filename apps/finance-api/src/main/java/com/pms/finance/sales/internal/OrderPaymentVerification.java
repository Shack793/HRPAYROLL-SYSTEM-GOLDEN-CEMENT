package com.pms.finance.sales.internal;

import com.pms.finance.platform.Amounts;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.*;
import com.pms.finance.platform.security.*;
import com.pms.finance.receivables.ReceivablesApi;
import java.math.BigDecimal;
import java.time.ZoneOffset;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Cashier verification posts or links real money. A distributor's notice never credits an account. */
@Service
@Transactional
public class OrderPaymentVerification {
    private final JdbcClient db;
    private final OrderService orders;
    private final ReceivablesApi receipts;
    private final AuditService audit;
    private final FinanceClock clock;
    private final SalesNotices notices;
    public OrderPaymentVerification(JdbcClient db,OrderService orders,ReceivablesApi receipts,AuditService audit,FinanceClock clock,SalesNotices notices){
        this.db=db;this.orders=orders;this.receipts=receipts;this.audit=audit;this.clock=clock;this.notices=notices;
    }
    @io.swagger.v3.oas.annotations.media.Schema(name="OrderPaymentVerificationDecision")
    /** The cashier's finding; on a confirmed order payment they may also choose the loading point (none: the least busy). */
    public record Decision(String status, BigDecimal verifiedAmount, String receiptMethod, UUID receiptId, String note, Integer loadingPoint) {
        @com.fasterxml.jackson.annotation.JsonCreator
        public Decision {
        }

        public Decision(String status, BigDecimal verifiedAmount, String receiptMethod, UUID receiptId, String note) {
            this(status, verifiedAmount, receiptMethod, receiptId, note, null);
        }
    }
    private Map<String,Object> row(UUID id,boolean lock){
        return db.sql("SELECT * FROM sales.payment_notices WHERE id=:id"+(lock?" FOR UPDATE":"")).param("id",id)
            .query(new org.springframework.jdbc.core.ColumnMapRowMapper()).optional().orElseThrow(()->NotFoundException.of("Payment notice",id));
    }
    static String referenceKey(String method,String reference){return ("MOMO".equals(method)?"MOMO:":"BANK:")+reference.trim().toUpperCase(Locale.ROOT);}
    static void lockReference(JdbcClient db,String key){db.sql("SELECT pg_advisory_xact_lock(hashtextextended(:k,0))").param("k","order-payment:"+key).query((rs,n)->true).single();}

    public Map<String,Object> decide(UUID id,Decision in){
        if(!CurrentUserProvider.current().has(Permission.RECEIPTS_RECORD))throw new BusinessRuleException("FORBIDDEN","Only accounts or a cashier may verify payments.");
        var preliminary=row(id,false);
        // A wallet top-up pays no order: it belongs to the distributor, and its money goes to their wallet.
        UUID orderId=(UUID)preliminary.get("order_id");
        var order=orderId==null?null:orders.lock(orderId);
        UUID customerId=(UUID)preliminary.get("customer_id");
        String customerName=order!=null?order.customerName():db.sql("SELECT name FROM customers.customers WHERE id=:c").param("c",customerId).query(String.class).single();
        String key=(String)preliminary.get("reference_key");
        lockReference(db,key);
        var n=row(id,true);
        String status=Objects.toString(in.status(),"").toUpperCase(Locale.ROOT);
        if(!Set.of("CONFIRMED","NOT_FOUND").contains(status))throw new BusinessRuleException("BAD_STATUS","Choose found or not found.");
        if(n.get("receipt_id")!=null){
            if(!"POSTED".equals(db.sql("SELECT status FROM receivables.receipts WHERE id=:id").param("id",n.get("receipt_id")).query(String.class).single()))throw new BusinessRuleException("PAYMENT_REVERSED","That receipt was reversed. Submit a new verified payment; do not reuse this notice.");
            if(!"CONFIRMED".equals(status))throw new BusinessRuleException("PAYMENT_ALREADY_POSTED","Reverse the receipt through the controlled finance process; a label cannot undo money.");
            if(in.verifiedAmount()!=null&&((BigDecimal)n.get("verified_amount")).compareTo(in.verifiedAmount())!=0)throw new BusinessRuleException("VERIFICATION_CONFLICT","This payment was already verified for another amount.");
            return result(id);
        }
        String note=in.note()==null?null:in.note().trim();
        if(note!=null&&note.length()>1000)throw new BusinessRuleException("NOTE","Keep the verification note under 1,000 characters.");
        if("NOT_FOUND".equals(status)){
            if(note==null||note.isBlank())throw new BusinessRuleException("NOTE_REQUIRED","Tell the distributor why the payment was not found.");
            if("NOT_FOUND".equals(n.get("status"))&&note.equals(n.get("check_note")))return result(id);
            update(id,status,null,null,note,null);
            if(order!=null)orders.event(order.id(),"PAYMENT_NOT_FOUND",order.status(),order.status(),note,Map.of("noticeId",id));
            audit.record("sales.payment_not_found","payment_notice",id,Map.of("status",n.get("status")),Map.of("status",status,"note",note));
            if(order!=null)notices.paymentChecked(order,id,false,null,null,note);
            else notices.topUpChecked(customerId,id,false,null,null,note);
            return result(id);
        }
        if(order!=null&&!OrderService.INVOICED.contains(order.status()))throw new BusinessRuleException("ORDER_NOT_APPROVED","The sales manager must approve this order before its payment can be verified. Payments already received can be recorded on the customer account through receipts.");
        BigDecimal amount=in.verifiedAmount();
        if(amount==null||amount.signum()<=0||amount.scale()>2||amount.precision()-amount.scale()>17)throw new BusinessRuleException("VERIFIED_AMOUNT","Enter the actual amount found, with at most two decimal places.");
        if(amount.compareTo((BigDecimal)n.get("amount"))!=0&&(note==null||note.isBlank()))throw new BusinessRuleException("NOTE_REQUIRED","Explain the difference between the reported and received amounts.");
        String method=Objects.toString(in.receiptMethod(),"").toUpperCase(Locale.ROOT);
        Set<String> allowed="MOMO".equals(n.get("method"))?Set.of("MTN_MOMO","TELECEL_CASH","AT_MONEY"):Set.of("BANK_TRANSFER");
        if(!allowed.contains(method))throw new BusinessRuleException("RECEIPT_METHOD","Choose the actual bank or mobile-money account used for this payment.");
        // Serialise account funding and its reservation with other receipts/approvals for this customer.
        db.sql("SELECT pg_advisory_xact_lock(hashtext(:k))").param("k","credit:"+customerId).query().listOfRows();
        if(db.sql("SELECT count(*) FROM sales.payment_notices WHERE verified_reference_key=:k AND id<>:id").param("k",key).param("id",id).query(Long.class).single()>0)
            throw new BusinessRuleException("PAYMENT_ALREADY_USED","That payment reference already verifies another notice. Do not record it again.");
        List<Map<String,Object>> candidates=db.sql("SELECT id,customer_id,method,amount,reference,status,receipt_no FROM receivables.receipts WHERE upper(trim(reference))=:r AND method=:m AND status='POSTED'")
            .param("r",((String)n.get("reference")).trim().toUpperCase(Locale.ROOT)).param("m",method).query().listOfRows();
        UUID receiptId=in.receiptId();
        if(receiptId==null&&candidates.size()>1)throw new BusinessRuleException("AMBIGUOUS_RECEIPT","Several receipts use that reference. Accounts must reconcile them and select the correct receipt.");
        if(receiptId==null&&candidates.size()==1)receiptId=(UUID)candidates.getFirst().get("id");
        if(receiptId!=null){
            UUID chosen=receiptId;
            Map<String,Object> existing=db.sql("SELECT id,customer_id,method,amount,reference,status FROM receivables.receipts WHERE id=:id FOR UPDATE").param("id",chosen)
                .query(new org.springframework.jdbc.core.ColumnMapRowMapper()).optional().orElseThrow(()->NotFoundException.of("Receipt",chosen));
            // One bank or mobile-money reference is one payment: if it is already on another distributor's receipt, say so plainly.
            if(in.receiptId()==null&&"POSTED".equals(existing.get("status"))&&!customerId.equals(existing.get("customer_id")))
                throw new BusinessRuleException("REFERENCE_ON_ANOTHER_ACCOUNT","That reference is already recorded as a receipt for another distributor. Check the statement before posting it again.");
            if(!"POSTED".equals(existing.get("status"))||!customerId.equals(existing.get("customer_id"))||!method.equals(existing.get("method"))||amount.compareTo((BigDecimal)existing.get("amount"))!=0||!((String)n.get("reference")).trim().equalsIgnoreCase(Objects.toString(existing.get("reference"),"")))
                throw new BusinessRuleException("RECEIPT_MISMATCH","The receipt must be posted for this distributor, reference, payment method and verified amount.");
            if(db.sql("SELECT count(*) FROM sales.payment_notices WHERE receipt_id=:r AND id<>:id").param("r",chosen).param("id",id).query(Long.class).single()>0)
                throw new BusinessRuleException("RECEIPT_ALREADY_LINKED","This receipt already verifies another payment notice.");
        }else{
            var receipt=receipts.recordReceipt(new ReceivablesApi.RecordReceipt(customerId,method,amount,null,null,null,null,
                (String)n.get("reference"),customerName,((java.sql.Date)n.get("paid_on")).toLocalDate().atStartOfDay(clock.zone()).toOffsetDateTime(),
                "order-notice:"+id,List.of(),null,(order!=null?"Order "+order.orderNo():"Wallet top-up")+"; verified payment notice "+id+(note==null?"":"; "+note)));
            receiptId=receipt.receiptId();
        }
        update(id,"CONFIRMED",receiptId,amount,note,key);
        audit.record("sales.payment_verified","payment_notice",id,Map.of("status",n.get("status")),Map.of("receiptId",receiptId,"amount",amount,"referenceKey",key));
        String no=db.sql("SELECT receipt_no FROM receivables.receipts WHERE id=:id").param("id",receiptId).query(String.class).single();
        if(order==null){
            // A top-up: the receipt is in the wallet now. Wallet and cash orders waiting for payment are paid from it, oldest first;
            // bank transfer and mobile money orders only when the distributor chooses Pay from wallet.
            notices.topUpChecked(customerId,id,true,amount,no,note);
            return result(id);
        }
        orders.event(order.id(),"PAYMENT_CONFIRMED",order.status(),order.status(),"Cashier verified payment and linked the posted receipt",Map.of("noticeId",id,"receiptId",receiptId,"amount",amount));
        // The intended order goes first. Never bypass manager approval, credit holds or a partial payment.
        orders.paymentRecorded(order.id());
        if (in.loadingPoint() != null) {
            orders.loadingPoint(order.id(), in.loadingPoint());
        }
        notices.paymentChecked(orders.get(order.id()),id,true,amount,no,note);
        return result(id);
    }
    @org.springframework.modulith.events.ApplicationModuleListener
    void receiptReversed(com.pms.finance.receivables.ReceivablesEvents.ReceiptReversed event){
        var affected=db.sql("SELECT order_id FROM sales.payment_notices WHERE receipt_id=:id AND order_id IS NOT NULL").param("id",event.receiptId()).query(UUID.class).list();
        for(UUID id:affected){
            orders.paymentReversed(id,event.reason());
            var order=orders.get(id);
            notices.paymentReversed(order,event.receiptNo(),event.reason());
        }
    }

    private void update(UUID id,String status,UUID receipt,BigDecimal amount,String note,String key){
        var actor=CurrentUserProvider.current();
        db.sql("UPDATE sales.payment_notices SET status=:s,receipt_id=:r,verified_amount=:a,checked_by=:by,checked_name=:name,checked_at=now(),check_note=:note,verified_reference_key=:key WHERE id=:id")
            .param("s",status).param("r",receipt).param("a",amount).param("by",actor.id()).param("name",actor.label()).param("note",note).param("key",key).param("id",id).update();
    }
    private Map<String,Object> result(UUID id){
        return db.sql("SELECT n.id,n.status,n.receipt_id,n.verified_amount,n.check_note,r.receipt_no,o.status AS order_status,o.credit_message,n.order_id IS NULL AS top_up FROM sales.payment_notices n LEFT JOIN sales.orders o ON o.id=n.order_id LEFT JOIN receivables.receipts r ON r.id=n.receipt_id WHERE n.id=:id")
            .param("id",id).query().singleRow();
    }
}
