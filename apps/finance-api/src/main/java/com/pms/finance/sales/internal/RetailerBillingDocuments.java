package com.pms.finance.sales.internal;

import com.pms.finance.documents.DocumentsApi;
import com.pms.finance.documents.DocumentsApi.StoredDocument;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.Json;
import com.pms.finance.platform.error.NotFoundException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@Transactional
public class RetailerBillingDocuments implements DocumentsApi.StatusSource, DocumentsApi.AccessSource {
    private final RetailerBilling billing;
    private final DocumentsApi documents;
    private final JdbcClient jdbc;
    private final Json json;
    private final FinanceClock clock;
    RetailerBillingDocuments(RetailerBilling billing,DocumentsApi documents,JdbcClient jdbc,Json json,FinanceClock clock) {
        this.billing=billing;this.documents=documents;this.jdbc=jdbc;this.json=json;this.clock=clock;
    }
    @Override public boolean supports(String type) { return type.startsWith("RETAILER_"); }
    @Override public void requireRead(StoredDocument doc) {
        switch(doc.docType()) {
            case "RETAILER_INVOICE" -> billing.invoice(doc.subjectId());
            case "RETAILER_RECEIPT" -> billing.payment(doc.subjectId());
            case "RETAILER_CARD" -> billing.accountById(doc.subjectId());
            case "RETAILER_CREDIT_NOTE", "RETAILER_REFUND", "RETAILER_REVERSAL" -> billing.accountById((UUID)request(doc.subjectId()).get("account_id"));
            default -> throw new NotFoundException("This document");
        }
    }
    private Map<String,Object> request(UUID id) {
        return jdbc.sql("SELECT * FROM sales.retailer_billing_requests WHERE id=:id").param("id",id).query().listOfRows().stream().findFirst().orElseThrow(() -> new NotFoundException("This document"));
    }
    public StoredDocument invoice(UUID id) {
        billing.documentLock();
        Map<String,Object> i=billing.invoice(id);
        Map<String,Object> model=base("Retailer sales invoice",(String)i.get("invoice_no"),i.get("seller"),i.get("buyer"));
        List<Map<String,String>> rows=new ArrayList<>();
        for(var l:json.readList(i.get("lines").toString())) rows.add(row((String)l.get("description"),l.get("quantity")+" "+l.get("uom"),RetailerBilling.cash(RetailerBilling.dec(l.get("unit_price"))),RetailerBilling.cash(RetailerBilling.dec(l.get("amount")))));
        model.put("rows",rows);model.put("total",RetailerBilling.cash(RetailerBilling.dec(i.get("total"))));
        model.put("facts",List.of(fact("Invoice date",i.get("invoice_date")),fact("Due date",i.get("due_date")),fact("Order",i.get("order_no")),fact("Terms",i.get("terms"))));
        model.put("note","Pay the distributor named above. This invoice records the original sale; payments and credit notes appear on your account statement. Check the QR code for its current status.");
        return render("RETAILER_INVOICE",id,(String)i.get("invoice_no"),model,(String)i.get("verify_token"),(UUID)i.get("customer_id"),LocalDate.parse(i.get("invoice_date").toString()),RetailerBilling.dec(i.get("total")));
    }
    public StoredDocument receipt(UUID id) {
        billing.documentLock();
        Map<String,Object> p=billing.payment(id);
        if(!List.of("CONFIRMED","REVERSED").contains(p.get("status"))) throw RetailerBilling.rule("RECEIPT_PENDING","A receipt is available after payment is confirmed.");
        Map<String,Object> model=base("Payment receipt",(String)p.get("receipt_no"),p.get("seller"),p.get("buyer"));
        Map<String,Object> snapshot=json.readMap(p.get("receipt_snapshot").toString());
        List<Map<String,String>> rows=new ArrayList<>();
        Object allocations=snapshot.get("allocations");
        if(allocations instanceof List<?> list) for(Object item:list) { Map<?,?> x=(Map<?,?>)item; rows.add(row(x.get("invoice_no").toString(),"Applied at issue","",RetailerBilling.cash(RetailerBilling.dec(x.get("amount"))))); }
        model.put("rows",rows);model.put("total",RetailerBilling.cash(RetailerBilling.dec(p.get("amount"))));
        model.put("facts",List.of(fact("Payment date",p.get("paid_on")),fact("Method",p.get("method")),fact("Reference",p.get("reference")),fact("Received by",p.get("confirmed_name")),fact("Invoice balance at issue",RetailerBilling.cash(RetailerBilling.dec(snapshot.get("accountBalanceAtIssue")))),fact("Unused credit at issue",RetailerBilling.cash(RetailerBilling.dec(snapshot.get("advanceAtIssue"))))));
        model.put("note","Received by the distributor named above. Allocations and balances shown are those at receipt issue. Later allocations appear on the account statement. Check the QR code before relying on this receipt.");
        return render("RETAILER_RECEIPT",id,(String)p.get("receipt_no"),model,(String)p.get("verify_token"),(UUID)p.get("customer_id"),LocalDate.parse(p.get("paid_on").toString()),RetailerBilling.dec(p.get("amount")));
    }
    public StoredDocument correction(UUID id) {
        billing.documentLock();
        Map<String,Object> r=request(id); billing.accountById((UUID)r.get("account_id"));
        if(!List.of("APPROVED","SETTLED").contains(r.get("status"))) throw new NotFoundException("An approved document");
        String kind=(String)r.get("kind"), type="RETAILER_"+kind;
        if(kind.equals("REFUND") && !"SETTLED".equals(r.get("status"))) throw RetailerBilling.rule("REFUND_UNPAID","The refund document is available once the payout is recorded.");
        Map<String,Object> model=base(kind.equals("CREDIT_NOTE")?"Retailer credit note":kind.equals("REFUND")?"Refund payment record":"Payment reversal",(String)r.get("document_no"),r.get("seller"),r.get("buyer"));
        model.put("facts",List.of(fact("Requested by",r.get("requested_name")),fact("Approved by",r.get("decided_name")),fact("Reason",r.get("reason")),fact("Payout method",r.get("settlement_method")),fact("Payout reference",r.get("settlement_reference"))));
        model.put("rows",List.of()); model.put("total",RetailerBilling.cash(RetailerBilling.dec(r.get("amount"))));
        model.put("note",kind.equals("REFUND")?"The distributor has recorded this refund as paid using the method and reference above. This record does not itself initiate a transfer.":"This document adjusts only the named distributor's retailer account. It does not alter Golden Cement's invoices or stock.");
        return render(type,id,(String)r.get("document_no"),model,(String)r.get("verify_token"),(UUID)r.get("customer_id"),LocalDate.parse(r.get(kind.equals("REFUND")?"settled_at":"decided_at").toString().substring(0,10)),RetailerBilling.dec(r.get("amount")));
    }
    public StoredDocument card(String retailer) {
        billing.documentLock();
        Map<String,Object> overview=billing.overview(retailer); Map<String,Object> a=map(overview.get("account"));
        if(a.isEmpty()) throw RetailerBilling.rule("RETAILER","Choose a retailer.");
        Map<String,Object> buyer=map(overview.get("buyer")),seller=map(overview.get("seller")); UUID id=(UUID)a.get("id");
        Map<String,Object> model=base("Official retailer trade card",(String)a.get("account_no"),json.write(seller),json.write(buyer));
        model.put("facts",List.of(fact("Retailer account",a.get("account_no")),fact("Member since",buyer.get("created_at").toString().substring(0,10)),fact("Relationship","Official retailer of "+seller.get("name"))));
        model.put("rows",List.of());model.put("total","");model.put("note","This card identifies a retailer appointed by the distributor named above. It is not a Golden Cement endorsement or a guarantee of credit. Scan to check whether the retailer relationship is active.");
        String token=documents.latest("RETAILER_CARD",id).map(StoredDocument::verifyToken).orElseGet(Ids::newToken);
        // The issued card is retained; the public check always shows the current relationship status.
        return documents.render(new DocumentsApi.RenderRequest("RETAILER_CARD",id,(String)a.get("account_no"),"retailer-billing",model,token,(UUID)a.get("customer_id"),
            new DocumentsApi.Verification("RETAILER_CARD",(String)a.get("account_no"),clock.today(),buyer.get("name").toString(),null,"GHS"),false));
    }
    public byte[] statement(String retailer) {
        Map<String,Object> overview=billing.overview(retailer),a=map(overview.get("account"));
        if(a.isEmpty()) throw RetailerBilling.rule("RETAILER","Choose a retailer.");
        Map<String,Object> model=base("Retailer account statement",(String)a.get("account_no"),json.write(overview.get("seller")),json.write(overview.get("buyer")));
        List<Map<String,String>> rows=new ArrayList<>();
        for(var x:billing.statement(retailer)) rows.add(row(x.get("at").toString().substring(0,10)+" · "+x.get("reference"),x.get("kind").toString(),"Debit "+RetailerBilling.cash(RetailerBilling.dec(x.get("debit")))+" / Credit "+RetailerBilling.cash(RetailerBilling.dec(x.get("credit"))),RetailerBilling.cash(RetailerBilling.dec(x.get("balance")))));
        model.put("rows",rows);model.put("total","");model.put("facts",List.of(fact("As at",clock.today())));model.put("note","Running balance: positive means owed to the distributor; negative means account credit. This statement reflects recorded transactions as at download.");
        return documents.preview("retailer-billing",model,null);
    }
    private StoredDocument render(String type,UUID id,String no,Map<String,Object> model,String token,UUID c,LocalDate date,BigDecimal amount) {
        Map<String,Object> b=map(model.get("buyer"));
        return documents.render(new DocumentsApi.RenderRequest(type,id,no,"retailer-billing",model,token,c,
            new DocumentsApi.Verification(type,no,date,b.get("account_no").toString(),amount,"GHS"),false));
    }
    private Map<String,Object> base(String title,String no,Object seller,Object buyer) {
        Map<String,Object> m=new LinkedHashMap<>();m.put("title",title);m.put("number",no);m.put("seller",json.readMap(seller.toString()));m.put("buyer",json.readMap(buyer.toString()));return m;
    }
    @SuppressWarnings("unchecked") private static Map<String,Object> map(Object v) { return v==null?Map.of():(Map<String,Object>)v; }
    private static Map<String,String> row(String name,String quantity,String price,String amount) { return Map.of("name",name,"quantity",quantity,"price",price,"amount",amount); }
    private static Map<String,String> fact(String label,Object value) { return Map.of("label",label,"value",value==null?"—":value.toString()); }
    @Override public Optional<String> status(String type,UUID id) {
        String sql=switch(type) {
            case "RETAILER_INVOICE" -> "SELECT status FROM sales.retailer_invoices WHERE id=:id";
            case "RETAILER_RECEIPT" -> "SELECT status FROM sales.retailer_payments WHERE id=:id";
            case "RETAILER_CARD" -> "SELECT CASE WHEN u.active AND u.deleted_at IS NULL AND u.access<>'OWNER' THEN 'ACTIVE' ELSE 'SUSPENDED' END FROM sales.retailer_accounts a JOIN sales.distributor_users u ON u.customer_id=a.customer_id AND u.user_id=a.retailer_id WHERE a.id=:id";
            default -> "SELECT status FROM sales.retailer_billing_requests WHERE id=:id";
        };
        if(type.equals("RETAILER_INVOICE")) {
            var row=jdbc.sql("SELECT status FROM sales.retailer_invoices WHERE id=:id").param("id",id).query(String.class).optional();
            if(row.isEmpty() || row.get().equals("VOID")) return row;
            BigDecimal balance=jdbc.sql("""
                SELECT i.total-coalesce((SELECT sum(x.amount) FROM sales.retailer_allocations x JOIN sales.retailer_payments p ON p.id=x.payment_id WHERE x.invoice_id=i.id AND p.status='CONFIRMED'),0)
                 -coalesce((SELECT sum(r.amount) FROM sales.retailer_billing_requests r WHERE r.invoice_id=i.id AND r.kind='CREDIT_NOTE' AND r.status='APPROVED'),0)
                FROM sales.retailer_invoices i WHERE i.id=:id
                """).param("id",id).query(BigDecimal.class).single();
            return Optional.of(balance.signum()<=0?"PAID":"ISSUED");
        }
        return jdbc.sql(sql).param("id",id).query(String.class).optional();
    }
    @Override public Optional<String> issuer(String type,UUID id) {
        if(type.equals("RETAILER_CARD")) return jdbc.sql("SELECT c.name FROM sales.retailer_accounts a JOIN customers.customers c ON c.id=a.customer_id WHERE a.id=:id").param("id",id).query(String.class).optional();
        String table=type.equals("RETAILER_INVOICE")?"sales.retailer_invoices":type.equals("RETAILER_RECEIPT")?"sales.retailer_payments":"sales.retailer_billing_requests";
        return jdbc.sql("SELECT seller->>'name' FROM "+table+" WHERE id=:id").param("id",id).query(String.class).optional();
    }
}
