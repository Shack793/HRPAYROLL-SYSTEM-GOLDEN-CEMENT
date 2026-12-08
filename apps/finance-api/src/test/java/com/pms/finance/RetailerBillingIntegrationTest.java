package com.pms.finance;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

import com.pms.finance.customers.CustomersApi.CustomerView;
import com.pms.finance.customers.internal.CustomerService;
import com.pms.finance.documents.DocumentsApi;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.security.*;
import com.pms.finance.pricing.internal.PricingService;
import com.pms.finance.sales.internal.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class RetailerBillingIntegrationTest {
    @Autowired RetailerBilling billing;
    @Autowired RetailerOrders orders;
    @Autowired RetailerBillingDocuments pdf;
    @Autowired DistributorStock stock;
    @Autowired CustomerService customers;
    @Autowired PricingService pricing;
    @Autowired JdbcClient jdbc;
    @Autowired DocumentsApi docs;
    @Autowired MockMvc mvc;
    CustomerView c; CurrentUser owner,checker,retailer,other;
    static final String SKU="BILL-RETAIL-50";
    @BeforeEach void prepare() {
        CurrentUser finance=user("Finance",null,Roles.FINANCE_OFFICER);
        c=as(finance,()->{
            pricing.upsertProduct(new PricingService.ProductInput(SKU,"Retail billing cement","CEMENT_BAGGED","BAG",new BigDecimal("50"),null,"STD",true,"LOCAL"));
            return customers.create(new CustomerService.CustomerInput(null,"Trade distributor "+Ids.newToken().substring(0,6),null,"DISTRIBUTOR","ACCOUNT",30,new BigDecimal("1000000"),"PER_DELIVERY",null,true,false,false,null,null,null,"Greater Accra",null,null,null));
        });
        owner=user("Trade Owner",c.id(),Roles.DISTRIBUTOR); checker=user("Second Owner",c.id(),Roles.DISTRIBUTOR);
        retailer=user("Efua Shop",c.id(),Roles.RETAILER); other=user("Other Shop",c.id(),Roles.RETAILER);
        for(CurrentUser u:List.of(owner,checker,retailer,other)) jdbc.sql("INSERT INTO sales.distributor_users(user_id,customer_id,name,email,access,retailer_role_at) VALUES(:id,:c,:n,:email,:a,now())")
            .param("id",u.id()).param("c",c.id()).param("n",u.label()).param("email",u.id()+"@test.invalid").param("a",u.hasRole(Roles.RETAILER)?"BUYER":"OWNER").update();
        as(owner,()->stock.count(new DistributorStock.CountInput(List.of(new DistributorStock.CountLine(SKU,new BigDecimal("1000"))),"Opening")));
        as(owner,()->stock.save(SKU,new DistributorStock.SettingInput(new BigDecimal("95"),BigDecimal.ZERO,null)));
    }
    @Test void prepaidInvoiceRequiresConfirmedFundsAndRetainsDistributorIdentity() {
        UUID order=order(10); Map<String,Object> detail=as(owner,()->orders.approve(order));
        UUID invoice=id(map(detail.get("invoice")));
        rule(()->as(owner,()->orders.handOver(order)),"RETAILER_PAYMENT_REQUIRED");
        var i=as(retailer,()->billing.invoiceDetail(invoice));
        assertThat(map(i.get("seller")).get("name")).isEqualTo(c.name());
        assertThat(map(i.get("buyer")).get("account_no").toString()).startsWith(c.code()+"-R-");
        assertThat(map(i.get("invoice")).get("invoice_no").toString()).startsWith(c.code()+"-INV-");
        var payment=as(retailer,()->billing.report(pay(invoice,"950","BANK","TX-"+Ids.newToken())));
        rule(()->as(owner,()->orders.handOver(order)),"RETAILER_PAYMENT_REQUIRED");
        as(owner,()->billing.decidePayment(id(payment),true,null));
        as(owner,()->orders.handOver(order));
        assertThat(jdbc.sql("SELECT status FROM sales.retailer_orders WHERE id=:id").param("id",order).query(String.class).single()).isEqualTo("DELIVERED");
        assertThat(jdbc.sql("SELECT count(*) FROM receivables.receipts WHERE customer_id=:c").param("c",c.id()).query(Long.class).single()).isZero();
        var doc=as(retailer,()->pdf.invoice(invoice));
        assertThat(docs.content(doc.id())).startsWith("%PDF".getBytes());
        try (var parsed=org.apache.pdfbox.Loader.loadPDF(docs.content(doc.id()))) {
            String text=new org.apache.pdfbox.text.PDFTextStripper().getText(parsed);
            assertThat(text).contains("Official retailer of "+c.name(),"Efua Shop",c.code()+"-INV-",c.code()+"-R-","Seller and payment recipient");
        } catch (java.io.IOException e) { throw new java.io.UncheckedIOException(e); }
        assertThat(as(retailer,()->pdf.receipt(id(payment))).docNo()).startsWith(c.code()+"-RCT-");
    }
    @Test void partialPaymentsOverpaymentsAndAllocationsAreBoundedAndIdempotent() {
        UUID first=invoice(10),second=invoice(5); UUID key=UUID.randomUUID();
        var in=new RetailerBilling.PaymentInput(retailer.id(),first,new BigDecimal("1000"),"MOMO","MO-"+Ids.newToken(),null,null,key);
        var p=as(retailer,()->billing.report(in)); assertThat(as(retailer,()->billing.report(in)).get("id")).isEqualTo(p.get("id"));
        as(owner,()->billing.decidePayment(id(p),true,null));
        assertThat(balance(first)).isEqualByComparingTo("0");
        assertThat(advance()).isEqualByComparingTo("50");
        rule(()->as(owner,()->billing.allocate(id(p),List.of(new RetailerBilling.Allocation(second,new BigDecimal("51"))))),"ALLOCATION_AMOUNT");
        as(owner,()->billing.allocate(id(p),List.of(new RetailerBilling.Allocation(second,new BigDecimal("50")))));
        assertThat(balance(second)).isEqualByComparingTo("425"); assertThat(advance()).isZero();
        assertThatThrownBy(()->as(other,()->billing.invoiceDetail(first))).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(()->as(other,()->billing.decidePayment(id(p),true,null))).isInstanceOf(BusinessRuleException.class);
        var repeated=new RetailerBilling.PaymentInput(retailer.id(),first,new BigDecimal("1000"),"MOMO",in.reference(),null,null,UUID.randomUUID());
        rule(()->as(retailer,()->billing.report(repeated)),"DUPLICATE_PAYMENT");
    }
    @Test void creditNotesAndRefundsRequireAnotherOwnerAndPreserveHistory() {
        UUID invoice=invoice(10); var p=as(owner,()->billing.report(pay(invoice,"950","CASH",null)));as(owner,()->billing.decidePayment(id(p),true,null));
        var credit=as(owner,()->billing.request(new RetailerBilling.RequestInput(retailer.id(),"CREDIT_NOTE",invoice,null,new BigDecimal("200"),"Agreed damaged bags allowance")));
        rule(()->as(owner,()->billing.decideRequest(id(credit),true,null)),"SECOND_OWNER");
        as(checker,()->billing.decideRequest(id(credit),true,null)); assertThat(advance()).isEqualByComparingTo("200");
        assertThat(jdbc.sql("SELECT count(*) FROM sales.retailer_allocations WHERE invoice_id=:i AND amount<0").param("i",invoice).query(Long.class).single()).isEqualTo(1);
        var refund=as(owner,()->billing.request(new RetailerBilling.RequestInput(retailer.id(),"REFUND",null,null,new BigDecimal("150"),"Return unused credit")));
        as(checker,()->billing.decideRequest(id(refund),true,null)); assertThat(advance()).isEqualByComparingTo("50");
        rule(()->as(owner,()->pdf.correction(id(refund))),"REFUND_UNPAID");
        as(owner,()->billing.settleRefund(id(refund),new RetailerBilling.SettlementInput("MOMO","REF-001")));
        assertThat(as(retailer,()->pdf.correction(id(refund))).docType()).isEqualTo("RETAILER_REFUND");
        var statement=as(retailer,()->billing.statement(null));
        assertThat((BigDecimal)statement.getLast().get("balance")).isEqualByComparingTo("-50");
    }
    @Test void reversalReopensInvoiceAndQrStatusWithoutChangingOriginalReceipt() {
        UUID invoice=invoice(10); var p=as(owner,()->billing.report(pay(invoice,"950","CASH",null)));as(owner,()->billing.decidePayment(id(p),true,null));
        var receipt=as(retailer,()->pdf.receipt(id(p))); byte[] original=docs.content(receipt.id());
        var request=as(owner,()->billing.request(new RetailerBilling.RequestInput(retailer.id(),"REVERSAL",null,id(p),new BigDecimal("950"),"Payment entered in error")));
        as(checker,()->billing.decideRequest(id(request),true,null)); assertThat(balance(invoice)).isEqualByComparingTo("950");
        assertThat(pdf.status("RETAILER_RECEIPT",id(p))).contains("REVERSED");
        assertThat(as(retailer,()->pdf.receipt(id(p))).id()).isEqualTo(receipt.id());assertThat(docs.content(receipt.id())).isEqualTo(original);
    }
    @Test void creditTermsEnforceLimitsAndDueDatesAndDepositDoesNotPermitUnpaidHandover() {
        as(owner,()->billing.saveTerms(retailer.id(),new RetailerBilling.TermsInput("CREDIT",new BigDecimal("1000"))));
        UUID order=order(10); as(owner,()->orders.approve(order)); as(owner,()->orders.handOver(order));
        UUID next=order(1); rule(()->as(owner,()->orders.approve(next)),"RETAILER_CREDIT_LIMIT");
        UUID inv=jdbc.sql("SELECT id FROM sales.retailer_invoices WHERE order_id=:o").param("o",order).query(UUID.class).single();
        jdbc.sql("UPDATE sales.retailer_invoices SET due_date=:d WHERE id=:i").param("d",LocalDate.now().minusDays(1)).param("i",inv).update();
        as(owner,()->billing.saveTerms(retailer.id(),new RetailerBilling.TermsInput("CREDIT",new BigDecimal("2000"))));
        as(owner,()->orders.approve(next));rule(()->as(owner,()->orders.handOver(next)),"RETAILER_OVERDUE");
        as(owner,()->billing.saveTerms(retailer.id(),new RetailerBilling.TermsInput("DEPOSIT",BigDecimal.ZERO)));
        UUID depositOrder=order(2); var d=as(owner,()->orders.approve(depositOrder)); UUID di=id(map(d.get("invoice")));
        var p=as(owner,()->billing.report(pay(di,"57","CASH",null)));as(owner,()->billing.decidePayment(id(p),true,null));
        assertThat(map(as(owner,()->orders.detail(depositOrder)).get("payment")).get("depositMet")).isEqualTo(true);
        rule(()->as(owner,()->orders.handOver(depositOrder)),"RETAILER_PAYMENT_REQUIRED");
    }
    @Test void cancellationReleasesPaidCreditAndTheStatementStaysBalancedAfterCreditNotes() {
        UUID order=order(10); var approved=as(owner,()->orders.approve(order));UUID inv=id(map(approved.get("invoice")));
        var p=as(owner,()->billing.report(pay(inv,"950","CASH",null)));as(owner,()->billing.decidePayment(id(p),true,null));
        var cn=as(owner,()->billing.request(new RetailerBilling.RequestInput(retailer.id(),"CREDIT_NOTE",inv,null,new BigDecimal("100"),"Trade discount")));as(checker,()->billing.decideRequest(id(cn),true,null));
        as(owner,()->orders.cancel(order,"Retailer cancelled before collection"));
        assertThat(advance()).isEqualByComparingTo("950");
        assertThat((BigDecimal)as(retailer,()->billing.statement(null)).getLast().get("balance")).isEqualByComparingTo("-950");
    }
    @Test void simultaneousConfirmationCannotCreateTwoReceiptsOrDoubleAllocate() {
        UUID invoice=invoice(10); var p=as(owner,()->billing.report(pay(invoice,"950","BANK","RACE-"+Ids.newToken())));
        try(var executor=java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var one=executor.submit(()->as(owner,()->billing.decidePayment(id(p),true,null)));
            var two=executor.submit(()->as(owner,()->billing.decidePayment(id(p),true,null)));
            assertThat(one.get().get("receiptNo")).isEqualTo(two.get().get("receiptNo"));
        } catch(Exception e) { throw new RuntimeException(e); }
        assertThat(balance(invoice)).isZero();
        assertThat(jdbc.sql("SELECT count(*) FROM sales.retailer_allocations WHERE payment_id=:p").param("p",id(p)).query(Long.class).single()).isEqualTo(1);
    }
    @Test void genericDocumentDownloadsCannotLeakOtherRetailersDocuments() throws Exception {
        UUID invoice=invoice(10); var doc=as(retailer,()->pdf.invoice(invoice));
        mvc.perform(get("/api/v1/documents/"+doc.id()+"/pdf").with(jwt().jwt(j -> j.subject(other.id()).claim("customer_id",c.id().toString()).claim("realm_access",Map.of("roles",List.of(Roles.RETAILER))))
            .authorities(new SimpleGrantedAuthority("PERM_PORTAL_SELF")))).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/portal/retailer-billing/invoices/"+invoice).with(jwt().jwt(j -> j.subject(retailer.id()).claim("customer_id",c.id().toString()).claim("realm_access",Map.of("roles",List.of(Roles.RETAILER))))
            .authorities(new SimpleGrantedAuthority("PERM_PORTAL_SELF"))))
            .andExpect(status().isOk()).andExpect(jsonPath("$.invoice.balance").value("950.00"))
            .andExpect(jsonPath("$.invoice.invoice_no").isNotEmpty()).andExpect(jsonPath("$.lines[0].unit_price").value("95.00"));
        var card=as(retailer,()->pdf.card(null)); assertThat(pdf.status("RETAILER_CARD",card.subjectId())).contains("ACTIVE");
        jdbc.sql("UPDATE sales.distributor_users SET active=false WHERE user_id=:u").param("u",retailer.id()).update();
        assertThat(pdf.status("RETAILER_CARD",card.subjectId())).contains("SUSPENDED");
    }
    UUID order(int bags) { return id(map(as(retailer,()->orders.place(new RetailerOrders.OrderInput(List.of(new RetailerOrders.LineInput(SKU,BigDecimal.valueOf(bags))),"COLLECT",null,LocalDate.now(),null))).get("order"))); }
    UUID invoice(int bags) { UUID o=order(bags);return id(map(as(owner,()->orders.approve(o)).get("invoice"))); }
    RetailerBilling.PaymentInput pay(UUID i,String amount,String method,String ref) { return new RetailerBilling.PaymentInput(retailer.id(),i,new BigDecimal(amount),method,ref,null,null,UUID.randomUUID()); }
    BigDecimal balance(UUID i) {return (BigDecimal)map(as(retailer,()->billing.invoiceDetail(i)).get("invoice")).get("balance");}
    BigDecimal advance() {return (BigDecimal)map(as(retailer,()->billing.overview(null)).get("totals")).get("advance");}
    static UUID id(Map<String,Object> m) {return (UUID)m.get("id");}
    @SuppressWarnings("unchecked") static Map<String,Object> map(Object o) {return (Map<String,Object>)o;}
    static <T>T as(CurrentUser u,Supplier<T> f) {return CurrentUserProvider.runAs(u,f);}
    static CurrentUser user(String name,UUID c,String role) {String id="billing-"+Ids.newToken().substring(0,12);return new CurrentUser(id,id,name,null,Set.of(role),RoleGrants.permissionsFor(Set.of(role)),Set.of(),c,"finance-web","1",false);}
    static void rule(Runnable r,String code) {assertThatThrownBy(r::run).isInstanceOf(BusinessRuleException.class).satisfies(e->assertThat(((BusinessRuleException)e).code()).isEqualTo(code));}
}
