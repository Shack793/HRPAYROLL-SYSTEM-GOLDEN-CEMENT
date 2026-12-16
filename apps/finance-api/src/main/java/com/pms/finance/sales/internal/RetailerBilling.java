package com.pms.finance.sales.internal;

import com.pms.finance.platform.Amounts;
import com.pms.finance.documents.DocumentsApi;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.Json;
import com.pms.finance.platform.NumberSeries;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.NotFoundException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** The distributor's private subledger. All money mutations serialize on their stock/customer lock. */
@Service
@Transactional
public class RetailerBilling {
    private final JdbcClient jdbc;
    private final SalesAccess access;
    private final DistributorStock stock;
    private final NumberSeries numbers;
    private final FinanceClock clock;
    private final Json json;
    private final AuditService audit;
    private final SalesNotices notices;
    private static final Set<String> TERMS = Set.of("PREPAID", "DEPOSIT", "COLLECTION", "CREDIT");
    private static final String INVOICES = """
        SELECT i.*, a.account_no, a.retailer_id, o.order_no, o.retailer_name,
          coalesce((SELECT sum(x.amount) FROM sales.retailer_allocations x JOIN sales.retailer_payments p ON p.id=x.payment_id
            WHERE x.invoice_id=i.id AND p.status='CONFIRMED'),0) AS paid,
          coalesce((SELECT sum(r.amount) FROM sales.retailer_billing_requests r
            WHERE r.invoice_id=i.id AND r.kind='CREDIT_NOTE' AND r.status='APPROVED'),0) AS credited
        FROM sales.retailer_invoices i JOIN sales.retailer_accounts a ON a.id=i.account_id
        JOIN sales.retailer_orders o ON o.id=i.order_id
        """;

    public RetailerBilling(JdbcClient jdbc, SalesAccess access, DistributorStock stock, NumberSeries numbers,
                           FinanceClock clock, Json json, AuditService audit, SalesNotices notices) {
        this.jdbc=jdbc; this.access=access; this.stock=stock; this.numbers=numbers;
        this.clock=clock; this.json=json; this.audit=audit; this.notices=notices;
    }
    public record SettingsInput(String tradingName, String address, String phone, String email, String bankName,
        String bankAccount, String bankHolder, String momoNetwork, String momoNumber, String momoHolder, String paymentNote,
        String defaultTerms, BigDecimal depositPercent, Integer creditDays, Boolean confirmDestinations) {}
    public record TermsInput(String terms, BigDecimal creditLimit) {}
    public record PaymentInput(String retailerId, UUID invoiceId, BigDecimal amount, String method, String reference,
        LocalDate paidOn, String note, UUID requestKey) {}
    public record Allocation(UUID invoiceId, BigDecimal amount) {}
    public record SettlementInput(String method,String reference) {}
    public record RequestInput(String retailerId, String kind, UUID invoiceId, UUID paymentId, BigDecimal amount, String reason) {}

    UUID customer() {
        access.requirePortal(SalesAccess.ORDERING,"open retailer accounts");
        return access.portalCustomer();
    }
    void documentLock() { lock(customer()); }
    boolean owner() { return !access.isRetailer(); }
    private UUID ownerCustomer() { access.requireOwner("manage retailer collections"); return access.portalCustomer(); }
    private void lock(UUID c) { stock.lock(c); }
    private Map<String,Object> one(String sql, Object id) {
        return jdbc.sql(sql).param("id",id).query().listOfRows().stream().findFirst()
            .orElseThrow(() -> NotFoundException.of("Retailer account record",id));
    }
    Map<String,Object> settingsOf(UUID c) {
        Map<String,Object> m=new LinkedHashMap<>(jdbc.sql("SELECT * FROM sales.retailer_billing_settings WHERE customer_id=:c")
            .param("c",c).query().listOfRows().stream().findFirst().orElse(Map.of()));
        m.putIfAbsent("default_terms","PREPAID"); m.putIfAbsent("deposit_percent",new BigDecimal("30")); m.putIfAbsent("credit_days",7);
        return m;
    }
    Map<String,Object> policy(UUID c,String retailer) {
        Map<String,Object> settings=settingsOf(c);
        Map<String,Object> a=jdbc.sql("SELECT terms,credit_limit FROM sales.retailer_accounts WHERE customer_id=:c AND retailer_id=:u")
            .param("c",c).param("u",retailer).query().listOfRows().stream().findFirst().orElse(Map.of());
        return Map.of("terms",a.get("terms")==null?settings.get("default_terms"):a.get("terms"),"depositPercent",settings.get("deposit_percent"),
            "creditDays",settings.get("credit_days"),"creditLimit",a.getOrDefault("credit_limit",BigDecimal.ZERO));
    }
    public Map<String,Object> settings() { return settingsOf(customer()); }
    public Map<String,Object> saveSettings(SettingsInput in) {
        UUID c=ownerCustomer(); lock(c);
        if(in==null) throw rule("SETTINGS","Enter your billing details.");
        String terms=term(in.defaultTerms()); BigDecimal deposit=money(in.depositPercent(),"Deposit percentage");
        if(deposit.compareTo(new BigDecimal("100"))>0) throw rule("DEPOSIT","Use a deposit of up to 100 percent.");
        int days=in.creditDays()==null?7:in.creditDays();
        if(days<0 || days>90) throw rule("CREDIT_DAYS","Credit days must be between 0 and 90.");
        String bank=shortText(in.bankAccount(),80), momo=shortText(in.momoNumber(),40);
        if(bank!=null && (blank(in.bankName()) || blank(in.bankHolder()))) throw rule("BANK_DETAILS","Enter the bank and account holder as well as the account number.");
        if(momo!=null && (blank(in.momoNetwork()) || blank(in.momoHolder()))) throw rule("MOMO_DETAILS","Enter the mobile money network and registered name.");
        if((bank!=null || momo!=null) && !Boolean.TRUE.equals(in.confirmDestinations())) throw rule("CONFIRM_DESTINATIONS","Confirm that these payment destinations belong to your business.");
        jdbc.sql("""
          INSERT INTO sales.retailer_billing_settings(customer_id,trading_name,address,phone,email,bank_name,bank_account,bank_holder,
            momo_network,momo_number,momo_holder,payment_note,default_terms,deposit_percent,credit_days,destinations_confirmed_at,updated_by)
          VALUES(:c,:name,:address,:phone,:email,:bank,:account,:holder,:network,:momo,:mh,:note,:terms,:deposit,:days,now(),:by)
          ON CONFLICT(customer_id) DO UPDATE SET trading_name=:name,address=:address,phone=:phone,email=:email,bank_name=:bank,
            bank_account=:account,bank_holder=:holder,momo_network=:network,momo_number=:momo,momo_holder=:mh,payment_note=:note,
            default_terms=:terms,deposit_percent=:deposit,credit_days=:days,destinations_confirmed_at=now(),updated_at=now(),updated_by=:by
          """).param("c",c).param("name",shortText(in.tradingName(),160)).param("address",shortText(in.address(),400))
          .param("phone",shortText(in.phone(),60)).param("email",shortText(in.email(),160)).param("bank",shortText(in.bankName(),120))
          .param("account",bank).param("holder",shortText(in.bankHolder(),160)).param("network",shortText(in.momoNetwork(),60))
          .param("momo",momo).param("mh",shortText(in.momoHolder(),160)).param("note",shortText(in.paymentNote(),500))
          .param("terms",terms).param("deposit",deposit).param("days",days).param("by",access.user().id()).update();
        audit.record("sales.retailer_billing_settings","customer",c,null,Map.of("terms",terms,"destinationsConfirmed",true));
        return settingsOf(c);
    }
    String prefix(UUID c) {
        String code=jdbc.sql("SELECT code FROM customers.customers WHERE id=:c").param("c",c).query(String.class).single();
        return code.replaceAll("[^A-Za-z0-9-]","").toUpperCase(Locale.ROOT);
    }
    Map<String,Object> account(UUID c,String retailer) {
        if(blank(retailer)) throw rule("RETAILER","Choose a retailer.");
        Map<String,Object> person=jdbc.sql("SELECT name,email,active,deleted_at,created_at FROM sales.distributor_users WHERE customer_id=:c AND user_id=:u AND access<>'OWNER'")
            .param("c",c).param("u",retailer).query().listOfRows().stream().findFirst().orElseThrow(() -> new NotFoundException("This retailer"));
        var found=jdbc.sql("SELECT * FROM sales.retailer_accounts WHERE customer_id=:c AND retailer_id=:u")
            .param("c",c).param("u",retailer).query().listOfRows();
        if(!found.isEmpty()) return found.getFirst();
        lock(c);
        jdbc.sql("INSERT INTO sales.retailer_accounts(id,customer_id,retailer_id,account_no) VALUES(:id,:c,:u,:no) ON CONFLICT(customer_id,retailer_id) DO NOTHING")
            .param("id",Ids.newId()).param("c",c).param("u",retailer).param("no",numbers.nextPlain(prefix(c)+"-R")).update();
        return jdbc.sql("SELECT * FROM sales.retailer_accounts WHERE customer_id=:c AND retailer_id=:u").param("c",c).param("u",retailer).query().singleRow();
    }
    Map<String,Object> accountById(UUID id) {
        Map<String,Object> a=one("SELECT * FROM sales.retailer_accounts WHERE id=:id",id);
        if(!customer().equals(a.get("customer_id")) || (!owner() && !access.user().id().equals(a.get("retailer_id")))) throw new NotFoundException("This retailer account");
        return a;
    }
    private String who(String requested) { return owner()?requested:access.user().id(); }
    public Map<String,Object> saveTerms(String retailer,TermsInput in) {
        UUID c=ownerCustomer(); lock(c); Map<String,Object> a=account(c,retailer);
        if(in==null) throw rule("TERMS","Choose payment terms.");
        String t=term(in.terms()); BigDecimal limit=nonnegative(in.creditLimit());
        if("CREDIT".equals(t) && limit.signum()==0) throw rule("CREDIT_LIMIT","Set a credit limit above zero for approved credit.");
        jdbc.sql("UPDATE sales.retailer_accounts SET terms=:t,credit_limit=:l WHERE id=:id").param("t",t).param("l",limit).param("id",a.get("id")).update();
        audit.record("sales.retailer_terms","retailer_account",(UUID)a.get("id"),Map.of("creditLimit",a.get("credit_limit")),Map.of("terms",t,"creditLimit",limit));
        return account(c,retailer);
    }
    Map<String,Object> seller(UUID c) {
        Map<String,Object> base=jdbc.sql("SELECT name,code,address,phone,email FROM customers.customers WHERE id=:c").param("c",c).query().singleRow();
        Map<String,Object> s=settingsOf(c), out=new LinkedHashMap<>(base);
        for(String k:List.of("address","phone","email")) if(s.get(k)!=null) out.put(k,s.get(k));
        if(s.get("trading_name")!=null) out.put("name",s.get("trading_name"));
        for(String k:List.of("bank_name","bank_account","bank_holder","momo_network","momo_number","momo_holder","payment_note")) out.put(k,s.get(k));
        return out;
    }
    Map<String,Object> buyer(Map<String,Object> a) {
        Map<String,Object> p=jdbc.sql("SELECT name,email,created_at,active,deleted_at FROM sales.distributor_users WHERE customer_id=:c AND user_id=:u")
            .param("c",a.get("customer_id")).param("u",a.get("retailer_id")).query().singleRow();
        Map<String,Object> b=new LinkedHashMap<>(p); b.put("account_no",a.get("account_no")); return b;
    }
    /** Issue once from the accepted prices, retaining seller, buyer, terms and lines as snapshots. */
    Map<String,Object> issue(UUID c,Map<String,Object> order) {
        lock(c); UUID id=(UUID)order.get("id");
        var existing=jdbc.sql("SELECT id FROM sales.retailer_invoices WHERE order_id=:o").param("o",id).query(UUID.class).optional();
        if(existing.isPresent()) return invoice(existing.get());
        BigDecimal total=(BigDecimal)order.get("total");
        if(total==null || total.signum()<=0) throw rule("RETAILER_PRICE_REQUIRED","Set a price for every product before approving this order. Ask the retailer to place a new order at those prices.");
        Map<String,Object> a=account(c,(String)order.get("retailer_id")), settings=settingsOf(c);
        String terms=a.get("terms")==null?(String)settings.get("default_terms"):(String)a.get("terms");
        if("CREDIT".equals(terms) && outstanding((UUID)a.get("id")).add(total).compareTo(dec(a.get("credit_limit")))>0)
            throw rule("RETAILER_CREDIT_LIMIT","This invoice would exceed the retailer's credit limit. Confirm payment or change their terms first.");
        UUID invoice=Ids.newId(); String no=numbers.next(prefix(c)+"-INV",clock.today().getYear());
        List<Map<String,Object>> lines=jdbc.sql("SELECT sku,description,quantity,uom,unit_price,amount,tonnes FROM sales.retailer_order_lines WHERE order_id=:o ORDER BY line_no")
            .param("o",id).query().listOfRows();
        jdbc.sql("""
            INSERT INTO sales.retailer_invoices(id,customer_id,account_id,order_id,invoice_no,invoice_date,due_date,total,terms,deposit_percent,
               seller,buyer,lines,verify_token,created_by)
            VALUES(:id,:c,:a,:o,:no,:date,:due,:total,:terms,:deposit,CAST(:seller AS jsonb),CAST(:buyer AS jsonb),CAST(:lines AS jsonb),:token,:by)
            """).param("id",invoice).param("c",c).param("a",a.get("id")).param("o",id).param("no",no).param("date",clock.today())
            .param("due","CREDIT".equals(terms)?clock.today().plusDays(((Number)settings.get("credit_days")).intValue()):clock.today())
            .param("total",total).param("terms",terms).param("deposit",settings.get("deposit_percent")).param("seller",json.write(seller(c)))
            .param("buyer",json.write(buyer(a))).param("lines",json.write(lines)).param("token",Ids.newToken()).param("by",access.user().id()).update();
        audit.record("sales.retailer_invoice_issued","retailer_invoice",invoice,null,Map.of("invoiceNo",no,"total",total,"terms",terms));
        notices.retailerBilling(c,(String)a.get("retailer_id"),invoice,"invoice","Your distributor invoice "+no,
            "Your order has been invoiced by "+seller(c).get("name")+" for "+cash(total)+". Pay your distributor directly using the details in your trade account.",false);
        return invoice(invoice);
    }
    public Map<String,Object> issueOrder(UUID orderId) {
        UUID c=ownerCustomer(); lock(c);
        Map<String,Object> o=one("SELECT * FROM sales.retailer_orders WHERE id=:id",orderId);
        if(!c.equals(o.get("customer_id"))) throw new NotFoundException("This order");
        if(!Set.of("APPROVED","DELIVERED").contains(o.get("status"))) throw rule("ORDER_NOT_APPROVED","Approve the order before issuing its invoice.");
        return issue(c,o);
    }
    Map<String,Object> invoice(UUID id) {
        Map<String,Object> i=new LinkedHashMap<>(one(INVOICES+" WHERE i.id=:id",id));
        if(!customer().equals(i.get("customer_id")) || (!owner() && !access.user().id().equals(i.get("retailer_id")))) throw new NotFoundException("This invoice");
        i.put("balance", "VOID".equals(i.get("status"))?BigDecimal.ZERO:dec(i.get("total")).subtract(dec(i.get("credited"))).subtract(dec(i.get("paid"))).max(BigDecimal.ZERO));
        i.put("payment_status","VOID".equals(i.get("status"))?"VOID":dec(i.get("balance")).signum()==0?"PAID":dec(i.get("paid")).signum()>0?"PART_PAID":"UNPAID");
        i.put("overdue",!"VOID".equals(i.get("status")) && dec(i.get("balance")).signum()>0 && LocalDate.parse(i.get("due_date").toString()).isBefore(clock.today()));
        return i;
    }
    public Map<String,Object> invoiceDetail(UUID id) {
        Map<String,Object> i=invoice(id); Map<String,Object> out=new LinkedHashMap<>(); out.put("invoice",publicInvoice(i));
        out.put("seller",json.readMap(i.get("seller").toString())); out.put("buyer",json.readMap(i.get("buyer").toString()));
        out.put("lines",json.readList(i.get("lines").toString())); out.put("owner",owner()); out.put("instructions",seller((UUID)i.get("customer_id")));
        out.put("payments",payments((UUID)i.get("account_id"),id)); return out;
    }
    Map<String,Object> publicInvoice(Map<String,Object> in) {
        Map<String,Object> out=new LinkedHashMap<>(in); for(String k:List.of("seller","buyer","lines","verify_token","created_by")) out.remove(k);
        for(String k:List.of("invoice_date","due_date")) if(out.get(k)!=null) out.put(k,out.get(k).toString());
        return out;
    }
    Map<String,Object> forOrder(UUID orderId) {
        return jdbc.sql("SELECT id FROM sales.retailer_invoices WHERE order_id=:o").param("o",orderId).query(UUID.class).optional()
            .map(id -> publicInvoice(invoice(id))).orElse(null);
    }
    void requireRelease(UUID c,Map<String,Object> o) {
        Map<String,Object> i=issue(c,o);
        if("VOID".equals(i.get("status"))) throw rule("INVOICE_VOID","This order's invoice is void. Create a new order.");
        if("CREDIT".equals(i.get("terms"))) {
            Map<String,Object> a=accountById((UUID)i.get("account_id"));
            if(outstanding((UUID)a.get("id")).compareTo(dec(a.get("credit_limit")))>0) throw rule("RETAILER_CREDIT_LIMIT","This retailer is over their credit limit.");
            long overdue=jdbc.sql("""
              SELECT count(*) FROM sales.retailer_invoices i WHERE i.account_id=:a AND i.status='ISSUED' AND i.due_date<:today
              AND i.total > coalesce((SELECT sum(x.amount) FROM sales.retailer_allocations x JOIN sales.retailer_payments p ON p.id=x.payment_id WHERE x.invoice_id=i.id AND p.status='CONFIRMED'),0)
                + coalesce((SELECT sum(r.amount) FROM sales.retailer_billing_requests r WHERE r.invoice_id=i.id AND r.kind='CREDIT_NOTE' AND r.status='APPROVED'),0)
              """).param("a",a.get("id")).param("today",clock.today()).query(Long.class).single();
            if(overdue>0) throw rule("RETAILER_OVERDUE","Clear this retailer's overdue invoices before handing over more stock.");
        } else if(dec(i.get("balance")).signum()>0) throw rule("RETAILER_PAYMENT_REQUIRED","Confirm full payment of "+cash(dec(i.get("balance")))+" before handing over this order.");
    }
    public Map<String,Object> release(UUID orderId) {
        Map<String,Object> i=forOrder(orderId);
        if(i==null) return Map.of("ready",false,"reason","Approve the order to issue its invoice.");
        String t=(String)i.get("terms"); BigDecimal paid=dec(i.get("paid")), net=dec(i.get("total")).subtract(dec(i.get("credited")));
        BigDecimal deposit="DEPOSIT".equals(t)?net.multiply(dec(i.get("deposit_percent"))).divide(new BigDecimal("100"),2,RoundingMode.HALF_UP):BigDecimal.ZERO;
        boolean ready="CREDIT".equals(t)||dec(i.get("balance")).signum()==0;
        return Map.of("ready",ready,"depositRequired",deposit,"depositMet",paid.compareTo(deposit)>=0,"reason",ready?"Payment terms permit handover; stock and credit checks still apply.":"Confirm payment before handing over. Remaining: "+cash(dec(i.get("balance"))));
    }
    void cancelOrder(UUID orderId) {
        jdbc.sql("UPDATE sales.retailer_invoices SET status='VOID' WHERE order_id=:o").param("o",orderId).update();
        var ids=jdbc.sql("SELECT id FROM sales.retailer_invoices WHERE order_id=:o").param("o",orderId).query(UUID.class).optional();
        ids.ifPresent(this::releaseExcess);
    }
    BigDecimal outstanding(UUID account) {
        BigDecimal total=jdbc.sql("SELECT coalesce(sum(total),0) FROM sales.retailer_invoices WHERE account_id=:a AND status='ISSUED'").param("a",account).query(BigDecimal.class).single();
        BigDecimal credits=jdbc.sql("SELECT coalesce(sum(r.amount),0) FROM sales.retailer_billing_requests r JOIN sales.retailer_invoices i ON i.id=r.invoice_id WHERE r.account_id=:a AND r.kind='CREDIT_NOTE' AND r.status='APPROVED' AND i.status='ISSUED'").param("a",account).query(BigDecimal.class).single();
        BigDecimal paid=jdbc.sql("SELECT coalesce(sum(x.amount),0) FROM sales.retailer_allocations x JOIN sales.retailer_payments p ON p.id=x.payment_id JOIN sales.retailer_invoices i ON i.id=x.invoice_id WHERE p.account_id=:a AND p.status='CONFIRMED' AND i.status='ISSUED'").param("a",account).query(BigDecimal.class).single();
        return total.subtract(credits).subtract(paid).max(BigDecimal.ZERO);
    }
    BigDecimal advance(UUID account) {
        BigDecimal received=jdbc.sql("SELECT coalesce(sum(amount),0) FROM sales.retailer_payments WHERE account_id=:a AND status='CONFIRMED'").param("a",account).query(BigDecimal.class).single();
        BigDecimal allocated=jdbc.sql("SELECT coalesce(sum(x.amount),0) FROM sales.retailer_allocations x JOIN sales.retailer_payments p ON p.id=x.payment_id WHERE p.account_id=:a AND p.status='CONFIRMED'").param("a",account).query(BigDecimal.class).single();
        BigDecimal refunded=jdbc.sql("SELECT coalesce(sum(amount),0) FROM sales.retailer_billing_requests WHERE account_id=:a AND kind='REFUND' AND status IN ('APPROVED','SETTLED')").param("a",account).query(BigDecimal.class).single();
        return received.subtract(allocated).subtract(refunded).max(BigDecimal.ZERO);
    }
    List<Map<String,Object>> payments(UUID account,UUID invoice) {
        var rows=jdbc.sql("""
          SELECT p.id,p.account_id,p.invoice_id,p.payment_no,p.receipt_no,p.amount,p.method,p.reference,p.paid_on,p.note,p.status,
            p.reported_name,p.confirmed_name,p.confirmed_at,p.decision_note,p.created_at,a.account_no,u.name AS retailer_name,
            (SELECT count(*) FROM sales.retailer_payment_files f WHERE f.payment_id=p.id) AS files
          FROM sales.retailer_payments p JOIN sales.retailer_accounts a ON a.id=p.account_id
          JOIN sales.distributor_users u ON u.user_id=a.retailer_id AND u.customer_id=a.customer_id
          WHERE p.customer_id=:c AND (CAST(:a AS uuid) IS NULL OR p.account_id=:a)
            AND (CAST(:i AS uuid) IS NULL OR p.invoice_id=:i OR EXISTS(SELECT 1 FROM sales.retailer_allocations x WHERE x.payment_id=p.id AND x.invoice_id=:i))
          ORDER BY p.created_at DESC LIMIT 200
          """).param("c",customer()).param("a",account).param("i",invoice).query().listOfRows();
        for(var p:rows) p.put("paid_on",p.get("paid_on").toString());
        return rows;
    }
    Map<String,Object> payment(UUID id) {
        Map<String,Object> p=one("SELECT * FROM sales.retailer_payments WHERE id=:id",id); accountById((UUID)p.get("account_id")); return p;
    }
    public Map<String,Object> report(PaymentInput in) {
        UUID c=customer(); lock(c);
        if(in==null || in.requestKey()==null) throw rule("PAYMENT_KEY","A unique payment request key is required.");
        var duplicate=jdbc.sql("SELECT id FROM sales.retailer_payments WHERE customer_id=:c AND request_key=:k").param("c",c).param("k",in.requestKey()).query(UUID.class).optional();
        if(duplicate.isPresent()) { Map<String,Object> p=payment(duplicate.get()); return Map.of("id",p.get("id"),"status",p.get("status")); }
        Map<String,Object> a=account(c,who(in.retailerId()));
        String method=in.method()==null?"":in.method().toUpperCase(Locale.ROOT);
        if(!Set.of("BANK","MOMO","CASH").contains(method) || (!owner() && "CASH".equals(method))) throw rule("PAYMENT_METHOD","Report a bank or mobile money transfer. Your distributor records cash collections.");
        String ref=shortText(in.reference(),120); if(!"CASH".equals(method) && (ref==null || ref.length()<3)) throw rule("PAYMENT_REFERENCE","Enter the bank or mobile money transaction reference.");
        if(ref!=null && !"CASH".equals(method) && jdbc.sql("SELECT count(*) FROM sales.retailer_payments WHERE customer_id=:c AND method=:m AND lower(reference)=lower(:ref) AND status IN ('REPORTED','CONFIRMED')").param("c",c).param("m",method).param("ref",ref).query(Long.class).single()>0) throw rule("DUPLICATE_PAYMENT","That transaction reference has already been reported. Open its existing payment.");
        BigDecimal amount=money(in.amount(),"Payment"); LocalDate day=in.paidOn()==null?clock.today():in.paidOn();
        if(day.isAfter(clock.today()) || day.isBefore(clock.today().minusYears(1))) throw rule("PAYMENT_DATE","Use a payment date within the last year, up to today.");
        if(in.invoiceId()!=null) { Map<String,Object> i=invoice(in.invoiceId()); if(!a.get("id").equals(i.get("account_id")) || "VOID".equals(i.get("status"))) throw rule("PAYMENT_INVOICE","Choose an active invoice for this retailer."); }
        UUID id=Ids.newId();
        jdbc.sql("""
          INSERT INTO sales.retailer_payments(id,customer_id,account_id,invoice_id,payment_no,amount,method,reference,paid_on,note,request_key,reported_by,reported_name,verify_token)
          VALUES(:id,:c,:a,:i,:no,:amount,:method,:ref,:day,:note,:key,:by,:name,:token)
          """).param("id",id).param("c",c).param("a",a.get("id")).param("i",in.invoiceId()).param("no",numbers.next(prefix(c)+"-PAY",clock.today().getYear()))
          .param("amount",amount).param("method",method).param("ref",ref).param("day",day).param("note",shortText(in.note(),500)).param("key",in.requestKey())
          .param("by",access.user().id()).param("name",access.user().label()).param("token",Ids.newToken()).update();
        audit.record("sales.retailer_payment_reported","retailer_payment",id,null,Map.of("amount",amount,"method",method));
        notices.retailerBilling(c,(String)a.get("retailer_id"),id,"reported","Retailer payment to check",
            access.user().label()+" reported "+cash(amount)+" by "+method+". Verify the transaction in your own account before confirming it.",true);
        return Map.of("id",id,"status","REPORTED");
    }
    public Map<String,Object> decidePayment(UUID id,boolean confirm,String note) {
        UUID c=ownerCustomer(); lock(c); Map<String,Object> p=payment(id);
        if(confirm && "CONFIRMED".equals(p.get("status"))) return Map.of("id",id,"status","CONFIRMED","receiptNo",p.get("receipt_no"));
        if(!"REPORTED".equals(p.get("status"))) throw rule("PAYMENT_DECIDED","This payment has already been checked.");
        if(!confirm) requireReason(note);
        String no=confirm?numbers.next(prefix(c)+"-RCT",clock.today().getYear()):null;
        Map<String,Object> a=accountById((UUID)p.get("account_id"));
        jdbc.sql("""
          UPDATE sales.retailer_payments SET status=:s,receipt_no=:no,confirmed_by=:by,confirmed_name=:name,confirmed_at=now(),decision_note=:note,
            seller=CAST(:seller AS jsonb),buyer=CAST(:buyer AS jsonb) WHERE id=:id
          """).param("s",confirm?"CONFIRMED":"REJECTED").param("no",no).param("by",access.user().id()).param("name",access.user().label())
          .param("note",shortText(note,500)).param("seller",json.write(seller(c))).param("buyer",json.write(buyer(a))).param("id",id).update();
        if(confirm && p.get("invoice_id")!=null) {
            Map<String,Object> i=invoice((UUID)p.get("invoice_id"));
            if(!"VOID".equals(i.get("status"))) allocateInternal(p,i,dec(p.get("amount")).min(dec(i.get("balance"))));
        }
        if(confirm) {
            Map<String,Object> snapshot=new LinkedHashMap<>(); snapshot.put("allocations",allocationRows(id));
            snapshot.put("accountBalanceAtIssue",outstanding((UUID)a.get("id"))); snapshot.put("advanceAtIssue",advance((UUID)a.get("id")));
            jdbc.sql("UPDATE sales.retailer_payments SET receipt_snapshot=CAST(:s AS jsonb) WHERE id=:id").param("s",json.write(snapshot)).param("id",id).update();
        }
        audit.record(confirm?"sales.retailer_payment_confirmed":"sales.retailer_payment_rejected","retailer_payment",id,Map.of("status","REPORTED"),Map.of("status",confirm?"CONFIRMED":"REJECTED"));
        notices.retailerBilling(c,(String)a.get("retailer_id"),id,confirm?"confirmed":"rejected",confirm?"Your distributor receipt is ready":"Your payment could not be confirmed",
            confirm?"Your distributor confirmed "+cash(dec(p.get("amount")))+". Receipt "+no+" is available in your trade account.":"Your distributor could not confirm this payment: "+note,false);
        return Map.of("id",id,"status",confirm?"CONFIRMED":"REJECTED","receiptNo",no==null?"":no);
    }
    private List<Map<String,Object>> allocationRows(UUID id) {
        return jdbc.sql("SELECT i.invoice_no,sum(x.amount) AS amount FROM sales.retailer_allocations x JOIN sales.retailer_invoices i ON i.id=x.invoice_id WHERE x.payment_id=:p GROUP BY i.invoice_no HAVING sum(x.amount)<>0 ORDER BY i.invoice_no").param("p",id).query().listOfRows();
    }
    private void allocateInternal(Map<String,Object> p,Map<String,Object> i,BigDecimal amount) {
        if(amount.signum()==0) return;
        jdbc.sql("INSERT INTO sales.retailer_allocations(payment_id,invoice_id,amount,created_by) VALUES(:p,:i,:a,:by)")
            .param("p",p.get("id")).param("i",i.get("id")).param("a",amount).param("by",access.user().id()).update();
    }
    public Map<String,Object> allocate(UUID paymentId,List<Allocation> input) {
        UUID c=ownerCustomer(); lock(c); Map<String,Object> p=payment(paymentId);
        if(!"CONFIRMED".equals(p.get("status"))) throw rule("PAYMENT_NOT_CONFIRMED","Confirm this payment first.");
        if(input==null || input.isEmpty() || input.size()>100) throw rule("ALLOCATIONS","Choose up to 100 invoices.");
        BigDecimal used=jdbc.sql("SELECT coalesce(sum(amount),0) FROM sales.retailer_allocations WHERE payment_id=:p").param("p",paymentId).query(BigDecimal.class).single();
        BigDecimal available=dec(p.get("amount")).subtract(used).min(advance((UUID)p.get("account_id")));
        for(Allocation x:input) {
            Map<String,Object> i=invoice(x.invoiceId()); BigDecimal amount=money(x.amount(),"Allocation");
            if(!p.get("account_id").equals(i.get("account_id")) || "VOID".equals(i.get("status"))) throw rule("ALLOCATION_ACCOUNT","Allocate only to active invoices for this retailer.");
            if(amount.compareTo(available)>0 || amount.compareTo(dec(i.get("balance")))>0) throw rule("ALLOCATION_AMOUNT","The amount exceeds the payment's available credit or the invoice balance.");
            allocateInternal(p,i,amount); available=available.subtract(amount);
        }
        audit.record("sales.retailer_payment_allocated","retailer_payment",paymentId,null,Map.of("invoices",input.size()));
        return Map.of("allocations",allocationRows(paymentId));
    }
    public Map<String,Object> request(RequestInput in) {
        UUID c=ownerCustomer(); lock(c);
        if(in==null || !Set.of("CREDIT_NOTE","REFUND","REVERSAL").contains(in.kind())) throw rule("REQUEST_KIND","Choose a credit note, refund or payment reversal.");
        requireReason(in.reason()); Map<String,Object> a=account(c,in.retailerId()); BigDecimal amount=money(in.amount(),"Amount");
        if("CREDIT_NOTE".equals(in.kind())) {
            Map<String,Object> i=invoice(in.invoiceId()); if(!a.get("id").equals(i.get("account_id")) || "VOID".equals(i.get("status"))) throw rule("CREDIT_INVOICE","Choose this retailer's active invoice.");
            if(amount.compareTo(dec(i.get("total")).subtract(dec(i.get("credited"))))>0) throw rule("CREDIT_AMOUNT","The credit exceeds the invoice's remaining value.");
        }
        if("REVERSAL".equals(in.kind())) {
            Map<String,Object> p=payment(in.paymentId()); if(!a.get("id").equals(p.get("account_id")) || !"CONFIRMED".equals(p.get("status"))) throw rule("REVERSAL_PAYMENT","Choose this retailer's confirmed payment.");
            amount=dec(p.get("amount"));
        }
        if("REFUND".equals(in.kind()) && amount.compareTo(advance((UUID)a.get("id")))>0) throw rule("REFUND_AMOUNT","Only unused account credit can be refunded. Credit the invoice first if needed.");
        UUID id=Ids.newId();
        jdbc.sql("""
          INSERT INTO sales.retailer_billing_requests(id,customer_id,account_id,kind,invoice_id,payment_id,amount,reason,requested_by,requested_name,verify_token)
          VALUES(:id,:c,:a,:k,:i,:p,:amount,:reason,:by,:name,:token)
          """).param("id",id).param("c",c).param("a",a.get("id")).param("k",in.kind()).param("i","CREDIT_NOTE".equals(in.kind())?in.invoiceId():null)
          .param("p","REVERSAL".equals(in.kind())?in.paymentId():null).param("amount",amount).param("reason",shortText(in.reason(),500))
          .param("by",access.user().id()).param("name",access.user().label()).param("token",Ids.newToken()).update();
        audit.record("sales.retailer_billing_requested","retailer_billing_request",id,null,Map.of("kind",in.kind(),"amount",amount));
        return Map.of("id",id,"status","PENDING");
    }
    public Map<String,Object> decideRequest(UUID id,boolean approve,String note) {
        UUID c=ownerCustomer(); lock(c); Map<String,Object> r=one("SELECT * FROM sales.retailer_billing_requests WHERE id=:id",id);
        if(!c.equals(r.get("customer_id"))) throw new NotFoundException("This request");
        if(!"PENDING".equals(r.get("status"))) throw rule("REQUEST_DECIDED","This request has already been decided.");
        if(access.user().id().equals(r.get("requested_by"))) throw rule("SECOND_OWNER","Another account owner must review this request. You cannot approve or reject your own request.");
        if(!approve) requireReason(note);
        UUID account=(UUID)r.get("account_id"); String kind=(String)r.get("kind"); BigDecimal amount=dec(r.get("amount"));
        if(approve) {
            if("REFUND".equals(kind) && amount.compareTo(advance(account))>0) throw rule("REFUND_AMOUNT","That credit is no longer available for a refund.");
            if("CREDIT_NOTE".equals(kind)) {
                Map<String,Object> i=invoice((UUID)r.get("invoice_id"));
                if("VOID".equals(i.get("status")) || amount.compareTo(dec(i.get("total")).subtract(dec(i.get("credited"))))>0) throw rule("CREDIT_AMOUNT","The invoice changed; this credit cannot be approved.");
            }
            if("REVERSAL".equals(kind)) {
                Map<String,Object> p=payment((UUID)r.get("payment_id"));
                if(!"CONFIRMED".equals(p.get("status"))) throw rule("PAYMENT_REVERSED","This payment is no longer confirmed.");
                BigDecimal allocated=jdbc.sql("SELECT coalesce(sum(amount),0) FROM sales.retailer_allocations WHERE payment_id=:p").param("p",p.get("id")).query(BigDecimal.class).single();
                if(amount.subtract(allocated).compareTo(advance(account))>0) throw rule("REVERSAL_REFUND","Some of this payment's unused credit has been refunded or spent. Resolve that first.");
                jdbc.sql("UPDATE sales.retailer_payments SET status='REVERSED',decision_note=:note WHERE id=:id").param("note",r.get("reason")).param("id",p.get("id")).update();
            }
        }
        Map<String,Object> a=accountById(account);
        String no=approve?numbers.next(prefix(c)+("CREDIT_NOTE".equals(kind)?"-CN":"REFUND".equals(kind)?"-RF":"-REV"),clock.today().getYear()):null;
        jdbc.sql("""
          UPDATE sales.retailer_billing_requests SET status=:s,decided_by=:by,decided_name=:name,decided_at=now(),decision_note=:note,
            document_no=:no,seller=CAST(:seller AS jsonb),buyer=CAST(:buyer AS jsonb) WHERE id=:id
          """).param("s",approve?"APPROVED":"REJECTED").param("by",access.user().id()).param("name",access.user().label()).param("note",shortText(note,500))
          .param("no",no).param("seller",json.write(seller(c))).param("buyer",json.write(buyer(a))).param("id",id).update();
        if(approve && "CREDIT_NOTE".equals(kind)) releaseExcess((UUID)r.get("invoice_id"));
        audit.record("sales.retailer_billing_decided","retailer_billing_request",id,Map.of("status","PENDING"),Map.of("status",approve?"APPROVED":"REJECTED","kind",kind));
        return Map.of("id",id,"status",approve?"APPROVED":"REJECTED");
    }
    public Map<String,Object> settleRefund(UUID id,SettlementInput in) {
        UUID c=ownerCustomer(); lock(c); Map<String,Object> r=one("SELECT * FROM sales.retailer_billing_requests WHERE id=:id",id);
        if(!c.equals(r.get("customer_id"))) throw new NotFoundException("This refund");
        if(!"REFUND".equals(r.get("kind")) || !"APPROVED".equals(r.get("status"))) throw rule("REFUND_STATUS","Only an approved, unpaid refund can be marked paid.");
        if(in==null || !Set.of("BANK","MOMO","CASH").contains(in.method())) throw rule("REFUND_METHOD","Choose how you returned the money.");
        requireReason(in.reference());
        jdbc.sql("UPDATE sales.retailer_billing_requests SET status='SETTLED',settled_at=now(),settled_by=:by,settlement_method=:m,settlement_reference=:ref WHERE id=:id")
            .param("by",access.user().id()).param("m",in.method()).param("ref",shortText(in.reference(),120)).param("id",id).update();
        audit.record("sales.retailer_refund_paid","retailer_billing_request",id,Map.of("status","APPROVED"),Map.of("status","SETTLED","reference",in.reference()));
        return Map.of("id",id,"status","SETTLED");
    }
    /** Release credit from a cancelled or credited invoice using compensating allocation entries. */
    private void releaseExcess(UUID id) {
        Map<String,Object> i=invoice(id); BigDecimal net="VOID".equals(i.get("status"))?BigDecimal.ZERO:dec(i.get("total")).subtract(dec(i.get("credited")));
        BigDecimal release=dec(i.get("paid")).subtract(net).max(BigDecimal.ZERO);
        var rows=jdbc.sql("SELECT p.id,sum(x.amount) AS amount FROM sales.retailer_allocations x JOIN sales.retailer_payments p ON p.id=x.payment_id WHERE x.invoice_id=:i AND p.status='CONFIRMED' GROUP BY p.id ORDER BY p.id")
            .param("i",id).query().listOfRows();
        for(var p:rows) { BigDecimal take=dec(p.get("amount")).max(BigDecimal.ZERO).min(release); if(take.signum()>0) allocateInternal(p,i,take.negate()); release=release.subtract(take); }
    }
    public Map<String,Object> overview(String retailer) {
        UUID c=customer(); lock(c); String user=who(retailer);
        Map<String,Object> a=user==null?null:account(c,user); UUID account=a==null?null:(UUID)a.get("id");
        if(a!=null) accountById(account);
        List<Map<String,Object>> invoices=jdbc.sql(INVOICES+" WHERE i.customer_id=:c AND (CAST(:a AS uuid) IS NULL OR i.account_id=:a) ORDER BY i.invoice_date DESC,i.created_at DESC LIMIT 200")
            .param("c",c).param("a",account).query().listOfRows().stream().map(i -> publicInvoice(invoice((UUID)i.get("id")))).toList();
        List<Map<String,Object>> accounts=jdbc.sql("""
          SELECT a.*,u.name,u.email,u.active,u.deleted_at FROM sales.retailer_accounts a JOIN sales.distributor_users u
            ON u.customer_id=a.customer_id AND u.user_id=a.retailer_id
          WHERE a.customer_id=:c AND (CAST(:a AS uuid) IS NULL OR a.id=:a) ORDER BY u.name
          """).param("c",c).param("a",account).query().listOfRows();
        if(owner() && a==null) {
            var missing=jdbc.sql("SELECT user_id FROM sales.distributor_users WHERE customer_id=:c AND access<>'OWNER' AND deleted_at IS NULL AND NOT EXISTS(SELECT 1 FROM sales.retailer_accounts a WHERE a.customer_id=:c AND a.retailer_id=user_id)").param("c",c).query(String.class).list();
            for(String u:missing) account(c,u);
            if(!missing.isEmpty()) return overview(retailer);
        }
        BigDecimal owed=BigDecimal.ZERO,credit=BigDecimal.ZERO;
        for(var x:accounts) { BigDecimal due=outstanding((UUID)x.get("id")), adv=advance((UUID)x.get("id")); x.put("outstanding",due); x.put("advance",adv); owed=owed.add(due); credit=credit.add(adv); }
        Map<String,Object> out=new LinkedHashMap<>(); out.put("owner",owner()); out.put("me",access.user().id()); out.put("seller",seller(c));
        out.put("accounts",accounts); out.put("account",a); out.put("buyer",a==null?null:buyer(a)); out.put("invoices",invoices); out.put("payments",payments(account,null));
        out.put("requests",jdbc.sql("""
          SELECT r.id,r.account_id,r.kind,r.invoice_id,r.payment_id,r.amount,r.reason,r.status,r.requested_by,r.requested_name,r.decided_name,
            r.decision_note,r.document_no,r.created_at,r.decided_at,r.settled_at,r.settlement_method,r.settlement_reference,a.account_no,u.name AS retailer_name
          FROM sales.retailer_billing_requests r JOIN sales.retailer_accounts a ON a.id=r.account_id
          JOIN sales.distributor_users u ON u.user_id=a.retailer_id AND u.customer_id=a.customer_id
          WHERE r.customer_id=:c AND (CAST(:a AS uuid) IS NULL OR r.account_id=:a) ORDER BY r.created_at DESC LIMIT 200
          """).param("c",c).param("a",account).query().listOfRows());
        long pending=jdbc.sql("SELECT count(*) FROM sales.retailer_payments WHERE customer_id=:c AND status='REPORTED' AND (CAST(:a AS uuid) IS NULL OR account_id=:a)")
            .param("c",c).param("a",account).query(Long.class).single();
        BigDecimal overdue=jdbc.sql("""
            SELECT coalesce(sum(greatest(0,i.total
              -coalesce((SELECT sum(x.amount) FROM sales.retailer_allocations x JOIN sales.retailer_payments p ON p.id=x.payment_id WHERE x.invoice_id=i.id AND p.status='CONFIRMED'),0)
              -coalesce((SELECT sum(r.amount) FROM sales.retailer_billing_requests r WHERE r.invoice_id=i.id AND r.kind='CREDIT_NOTE' AND r.status='APPROVED'),0))),0)
            FROM sales.retailer_invoices i WHERE i.customer_id=:c AND i.status='ISSUED' AND i.due_date<:today AND (CAST(:a AS uuid) IS NULL OR i.account_id=:a)
            """).param("c",c).param("today",clock.today()).param("a",account).query(BigDecimal.class).single();
        out.put("totals",Map.of("outstanding",owed,"advance",credit,"pending",pending,"overdue",overdue));
        out.put("settings",settingsOf(c)); return out;
    }
    public List<Map<String,Object>> statement(String retailer) {
        Map<String,Object> a=account(customer(),who(retailer)); accountById((UUID)a.get("id"));
        List<Map<String,Object>> rows=jdbc.sql("""
          SELECT created_at AS at,invoice_no AS reference,'INVOICE' AS kind,total AS debit,0::numeric AS credit,status
            FROM sales.retailer_invoices WHERE account_id=:a
          UNION ALL SELECT coalesce(confirmed_at,created_at),receipt_no,'PAYMENT',0,amount,'CONFIRMED'
            FROM sales.retailer_payments WHERE account_id=:a AND status IN ('CONFIRMED','REVERSED')
          UNION ALL SELECT CASE WHEN kind='REFUND' THEN settled_at ELSE decided_at END,document_no,kind,CASE WHEN kind IN ('REFUND','REVERSAL') THEN amount ELSE 0 END,
            CASE WHEN kind='CREDIT_NOTE' THEN amount ELSE 0 END,status FROM sales.retailer_billing_requests WHERE account_id=:a AND (status='APPROVED' AND kind<>'REFUND' OR status='SETTLED' AND kind='REFUND')
          UNION ALL SELECT o.cancelled_at,i.invoice_no,'VOID',0,i.total-coalesce((SELECT sum(r.amount) FROM sales.retailer_billing_requests r WHERE r.invoice_id=i.id AND r.kind='CREDIT_NOTE' AND r.status='APPROVED'),0),'VOID' FROM sales.retailer_invoices i JOIN sales.retailer_orders o ON o.id=i.order_id
            WHERE i.account_id=:a AND i.status='VOID'
          ORDER BY at,reference,kind
          """).param("a",a.get("id")).query().listOfRows();
        BigDecimal running=BigDecimal.ZERO;
        for(var row:rows) { running=running.add(dec(row.get("debit"))).subtract(dec(row.get("credit"))); row.put("balance",running); }
        return rows;
    }
    public Map<String,Object> addFile(UUID paymentId,String filename,String type,byte[] bytes) {
        UUID c=customer(); lock(c); Map<String,Object> p=payment(paymentId);
        if(!"REPORTED".equals(p.get("status"))) throw rule("PAYMENT_CHECKED","Evidence can only be added before this payment is checked.");
        if(bytes==null || bytes.length==0 || bytes.length>5242880) throw rule("EVIDENCE_SIZE","Choose a JPEG, PNG or PDF up to 5 MB.");
        boolean pdf=bytes.length>4 && bytes[0]=='%' && bytes[1]=='P' && bytes[2]=='D' && bytes[3]=='F';
        boolean png=bytes.length>8 && bytes[0]==(byte)137 && bytes[1]=='P' && bytes[2]=='N' && bytes[3]=='G';
        boolean jpg=bytes.length>3 && bytes[0]==(byte)255 && bytes[1]==(byte)216 && bytes[2]==(byte)255;
        if(!(pdf||png||jpg)) throw rule("EVIDENCE_TYPE","Upload a JPEG, PNG or PDF file.");
        com.pms.finance.platform.files.FileGuard.check(filename,bytes,java.util.Set.of("image/jpeg","image/png","application/pdf"),5242880L);
        long n=jdbc.sql("SELECT count(*) FROM sales.retailer_payment_files WHERE payment_id=:p").param("p",paymentId).query(Long.class).single();
        if(n>=5) throw rule("EVIDENCE_COUNT","Up to five files are allowed for a payment.");
        UUID id=Ids.newId();
        jdbc.sql("INSERT INTO sales.retailer_payment_files(id,payment_id,filename,content_type,content) VALUES(:id,:p,:f,:t,:b)")
            .param("id",id).param("p",paymentId).param("f",DistributorService.safeName(filename)).param("t",pdf?"application/pdf":png?"image/png":"image/jpeg").param("b",bytes).update();
        audit.record("sales.retailer_payment_evidence","retailer_payment",paymentId,null,Map.of("fileId",id)); return Map.of("id",id);
    }
    public List<Map<String,Object>> files(UUID paymentId) {
        payment(paymentId); return jdbc.sql("SELECT id,filename,content_type FROM sales.retailer_payment_files WHERE payment_id=:p ORDER BY created_at").param("p",paymentId).query().listOfRows();
    }
    public Map<String,Object> file(UUID paymentId,UUID file) {
        payment(paymentId); return jdbc.sql("SELECT filename,content_type,content FROM sales.retailer_payment_files WHERE payment_id=:p AND id=:f").param("p",paymentId).param("f",file)
            .query().listOfRows().stream().findFirst().orElseThrow(() -> new NotFoundException("This evidence file"));
    }
    static BigDecimal dec(Object n) { return n==null?BigDecimal.ZERO:n instanceof BigDecimal b?b:new BigDecimal(n.toString()); }
    static String cash(BigDecimal n) { return "GHS "+Amounts.moneyText(n); }
    private static boolean blank(String s) { return s==null || s.isBlank(); }
    static String shortText(String s,int max) { if(blank(s)) return null; if(s.trim().length()>max) throw rule("TEXT_TOO_LONG","Keep this text under "+max+" characters."); return s.trim(); }
    static BigDecimal money(BigDecimal n,String label) { if(n==null || n.signum()<=0 || n.stripTrailingZeros().scale()>2 || n.compareTo(new BigDecimal("999999999999.99"))>0) throw rule("AMOUNT",label+" must be above zero with at most two decimal places."); return n.setScale(2); }
    private static BigDecimal nonnegative(BigDecimal n) { if(n==null || n.signum()==0) return BigDecimal.ZERO; return money(n,"Credit limit"); }
    private static String term(String s) { if(s==null || !TERMS.contains(s)) throw rule("TERMS","Choose prepaid, deposit, pay on collection or approved credit."); return s; }
    private static void requireReason(String s) { if(blank(s) || s.trim().length()<3) throw rule("REASON","Enter a reason of at least three characters."); shortText(s,500); }
    static BusinessRuleException rule(String code,String text) { return new BusinessRuleException(code,text); }
}
