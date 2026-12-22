package com.pms.finance.reporting.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.security.*;
import java.math.BigDecimal;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest @AutoConfigureMockMvc @ActiveProfiles("test") @Transactional
class ExecutiveWebTest {
    @Autowired MockMvc mvc; @Autowired JdbcClient jdbc; @Autowired FinanceClock clock; @Autowired ExecutiveService service;
    private static RequestPostProcessor as(String role) {
        var authorities=RoleGrants.permissionsFor(Set.of(role)).stream().map(p->new SimpleGrantedAuthority(p.authority())).toList();
        return jwt().jwt(j->j.subject("executive-test").claim("preferred_username","leadership-test").claim("realm_access",Map.of("roles",List.of(role))))
            .authorities(authorities.toArray(SimpleGrantedAuthority[]::new));
    }
    private UUID[] fixture() {
        UUID c=UUID.randomUUID(), i=UUID.randomUUID();
        jdbc.sql("INSERT INTO customers.customers(id,code,name,segment,category,account_type,credit_limit) VALUES(:id,:code,'Executive <test> customer','CONTRACTOR','CONSTRUCTION','ACCOUNT',1000)").params(Map.of("id",c,"code","EXEC-"+c)).update();
        jdbc.sql("INSERT INTO billing.invoices(id,invoice_no,kind,customer_id,bill_date,invoice_date,due_date,subtotal,tax_total,total,status) VALUES(:id,:no,'INVOICE',:c,:today,:today,:due,100,0,100,'ISSUED')")
            .params(Map.of("id",i,"no","INV-EXEC-"+i,"c",c,"today",clock.today(),"due",clock.today().minusDays(5))).update();
        return new UUID[]{c,i};
    }
    @Test void onlyLeadershipCanReadTheExecutiveSnapshot() throws Exception {
        mvc.perform(get("/api/v1/executive").with(as(Roles.EXECUTIVE))).andExpect(status().isOk()).andExpect(jsonPath("$.forecast.weeks.length()").value(13)).andExpect(jsonPath("$.briefing.length()").value(3));
        mvc.perform(get("/api/v1/executive").with(as(Roles.FINANCE_OFFICER))).andExpect(status().isForbidden());
        // The cockpit is the executive's alone: not even finance supervisors and managers open it.
        mvc.perform(get("/api/v1/executive").with(as(Roles.FINANCE_SUPERVISOR))).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/executive").with(as(Roles.FINANCE_MANAGER))).andExpect(status().isForbidden());
        String t = clock.today().toString();
        mvc.perform(get("/api/v1/executive/board-pack.pdf").param("from", t).param("to", t).with(as(Roles.FINANCE_MANAGER))).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/executive").with(as(Roles.CUSTOMER))).andExpect(status().isForbidden());
    }
    @Test void evidenceFiltersToTheRequestedCustomerAndUnknownKindsFailSafely() throws Exception {
        var ids=fixture();String t=clock.today().toString();
        mvc.perform(get("/api/v1/executive/evidence").param("kind","invoices").param("customerId",ids[0].toString()).param("from",t).param("to",t).with(as(Roles.EXECUTIVE)))
            .andExpect(status().isOk()).andExpect(jsonPath("$.rows.length()").value(1)).andExpect(jsonPath("$.rows[0].id").value(ids[1].toString()));
        mvc.perform(get("/api/v1/executive/evidence").param("kind","arbitrary").param("from",t).param("to",t).with(as(Roles.EXECUTIVE))).andExpect(status().is4xxClientError());
    }
    @Test void executiveCannotClaimCasesAndManagerChangesAreAuditedWithoutSettlingInvoices() throws Exception {
        var ids=fixture();String t=clock.today().toString();String body="{\"key\":\"overdue:"+ids[1]+"\",\"dueDate\":\""+t+"\",\"nextAction\":\"Confirm payment date with customer\",\"status\":\"IN_PROGRESS\"}";
        mvc.perform(post("/api/v1/executive/exceptions/ownership").contentType("application/json").content(body).with(as(Roles.EXECUTIVE))).andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/executive/exceptions/ownership").contentType("application/json").content(body).with(as(Roles.FINANCE_MANAGER))).andExpect(status().isOk());
        mvc.perform(post("/api/v1/executive/exceptions/ownership").contentType("application/json").content(body.replace("IN_PROGRESS","ACKNOWLEDGED")).with(as(Roles.FINANCE_MANAGER))).andExpect(status().isOk());
        assertThat(jdbc.sql("SELECT status FROM billing.invoices WHERE id=:id").param("id",ids[1]).query(String.class).single()).isEqualTo("ISSUED");
        assertThat(jdbc.sql("SELECT count(*) FROM platform.audit_log WHERE action='executive.exception_owned' AND entity_id=:key").param("key","overdue:"+ids[1]).query(Integer.class).single()).isEqualTo(2);
    }
    @Test void boardPackIsARealPdfAndQuestionsReturnEvidenceWithoutInventingAnswers() throws Exception {
        fixture();String t=clock.today().toString();
        byte[] pdf=mvc.perform(get("/api/v1/executive/board-pack.pdf").param("from",t).param("to",t).with(as(Roles.EXECUTIVE))).andExpect(status().isOk()).andExpect(content().contentType("application/pdf")).andReturn().getResponse().getContentAsByteArray();
        assertThat(new String(pdf,0,4,java.nio.charset.StandardCharsets.US_ASCII)).isEqualTo("%PDF");
        String fields="\",\"from\":\""+t+"\",\"to\":\""+t+"\",\"delayDays\":0,\"collectionPercent\":100}";
        mvc.perform(post("/api/v1/executive/ask").contentType("application/json").content("{\"question\":\"How much did we collect?"+fields).with(as(Roles.EXECUTIVE))).andExpect(status().isOk()).andExpect(jsonPath("$.evidence").value("receipts"));
        mvc.perform(post("/api/v1/executive/ask").contentType("application/json").content("{\"question\":\"Invent tomorrow's market price"+fields).with(as(Roles.EXECUTIVE))).andExpect(status().isOk()).andExpect(jsonPath("$.supported").value(false));
    }
    @Test void impossibleScenariosAreRejected() throws Exception {
        mvc.perform(get("/api/v1/executive").param("delayDays","-1").with(as(Roles.EXECUTIVE))).andExpect(status().is4xxClientError());
        mvc.perform(get("/api/v1/executive").param("from","2027-01-01").param("to","2026-01-01").with(as(Roles.EXECUTIVE))).andExpect(status().is4xxClientError());
    }
    @Test void everyEvidenceCategoryExecutesAgainstTheDatabaseAndSourceFiltersDoNotLeakOtherRows() throws Exception {
        var ids=fixture();String t=clock.today().toString();
        for(String kind:List.of("invoices","overdue","receipts","dispatch","unbilled","bank","reconciled","margin","cash","promises"))
            mvc.perform(get("/api/v1/executive/evidence").param("kind",kind).param("from",t).param("to",t).with(as(Roles.EXECUTIVE))).andExpect(status().isOk());
        mvc.perform(get("/api/v1/executive/evidence").param("kind","invoices").param("sourceId",ids[1].toString()).param("from",t).param("to",t).with(as(Roles.EXECUTIVE)))
            .andExpect(status().isOk()).andExpect(jsonPath("$.rows.length()").value(1));
    }
}
