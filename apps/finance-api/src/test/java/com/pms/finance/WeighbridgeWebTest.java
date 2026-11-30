package com.pms.finance;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

@SpringBootTest @AutoConfigureMockMvc @ActiveProfiles("test")
class WeighbridgeWebTest {
 @Autowired MockMvc mvc;
 private RequestPostProcessor service(String client,String... scopes){return jwt().jwt(j->j.subject(client).claim("azp",client).claim("preferred_username","service-account-"+client)).authorities(Arrays.stream(scopes).map(SimpleGrantedAuthority::new).toArray(SimpleGrantedAuthority[]::new));}
 @Test void integrationsRequireExplicitScopeAndCannotClaimAnotherSourcesTickets()throws Exception{
  String source="web-"+UUID.randomUUID();String path="/api/v1/integration/weighbridge/"+source+"/tickets";
  String body="{\"phase\":\"COMPLETED\",\"ticket\":{\"movement_type\":\"CEMENT_DISPATCH\",\"ticket_no\":\"WB-HTTP-1\",\"gh_truck_no\":\"GR 1234-26\",\"tare\":15000,\"gross\":45000,\"net\":30000}}";
  mvc.perform(post(path).contentType("application/json").content(body).with(service("none"))).andExpect(status().isForbidden());
  mvc.perform(post(path).contentType("application/json").content(body).with(service("bridge-web","SCOPE_finance.billable-events.write"))).andExpect(status().isAccepted()).andExpect(jsonPath("$.status").value("UNMATCHED"));
  mvc.perform(post(path).contentType("application/json").content(body).with(service("bridge-web","SCOPE_finance.billable-events.write"))).andExpect(status().isOk()).andExpect(jsonPath("$.duplicate").value(true));
  mvc.perform(get(path).with(service("bridge-web","SCOPE_finance.read"))).andExpect(status().isOk()).andExpect(jsonPath("$[0].ticket_no").value("WB-HTTP-1"));
  mvc.perform(get(path).with(service("different-bridge","SCOPE_finance.read"))).andExpect(status().is4xxClientError());
  mvc.perform(post(path).contentType("application/json").content(body.replace("WB-HTTP-1","WB-BAD-NET").replace("\"net\":30000","\"net\":\"invalid\"")).with(service("bridge-web","SCOPE_finance.billable-events.write"))).andExpect(status().isAccepted()).andExpect(jsonPath("$.status").value("INVALID"));
  mvc.perform(post(path+"/WB-HTTP-1/link").contentType("application/json").content("{\"loadingSlipRef\":\"LS-UNKNOWN\"}").with(service("bridge-web","SCOPE_finance.billable-events.write"))).andExpect(status().isForbidden());
 }
 @Test void siteRoleBoundariesAndHttpReceiptContract()throws Exception{
  String source="http-site-"+UUID.randomUUID(),path="/api/v1/integration/weighbridge/"+source+"/trips";
  var writer=service("bridge-site-web","SCOPE_finance.billable-events.write");
  String body="{\"tripNo\":\"SUP-HTTP\",\"movement\":\"SUPPLIER_RECEIPT\",\"vehicle\":\""+UUID.randomUUID()+"\",\"material\":\"GYPSUM\",\"counterparty\":\"Supplier\",\"purpose\":\"Gypsum delivery\"}";
  mvc.perform(post(path).contentType("application/json").content(body).with(writer)).andExpect(status().isAccepted());
  String eventPath=path+"/SUP-HTTP/events";
  String at=java.time.OffsetDateTime.now().minusMinutes(10).toString();
  String first="{\"eventKey\":\"first\",\"type\":\"FIRST_WEIGHT\",\"weightKg\":45000,\"at\":\""+at+"\",\"operator\":\"Scale A\",\"captureMethod\":\"SCALE\",\"evidenceRef\":\"WB-HTTP\"}";
  mvc.perform(post(eventPath).contentType("application/json").content(first).with(writer)).andExpect(status().isAccepted()).andExpect(jsonPath("$.state").value("AWAITING_SECOND")).andExpect(jsonPath("$.events[0].payload.weightKg").value("45000"));
  String second=first.replace("first","second").replace("FIRST_WEIGHT","SECOND_WEIGHT").replace("45000","15000");
  mvc.perform(post(eventPath).contentType("application/json").content(second).with(writer)).andExpect(status().isAccepted()).andExpect(jsonPath("$.state").value("PROVISIONAL"));
  String confirm=path+"/SUP-HTTP/confirm-offload";
  mvc.perform(post(confirm).contentType("application/json").content("{\"reference\":\"WH-HTTP\"}").with(writer)).andExpect(status().isForbidden());
  mvc.perform(post(confirm).contentType("application/json").content("{\"reference\":\"WH-HTTP\"}").with(staff("warehouse_officer","WAREHOUSE_RECEIVE"))).andExpect(status().isOk()).andExpect(jsonPath("$.state").value("CONFIRMED")).andExpect(jsonPath("$.confirmedReceiptKg").value("30000.000"));
  mvc.perform(post(path+"/SUP-HTTP/adjustments").contentType("application/json").content("{\"entryKey\":\"adj\",\"deltaKg\":-100,\"reason\":\"Verified spillage\"}").with(staff("warehouse_officer","WAREHOUSE_RECEIVE"))).andExpect(status().isForbidden());
  mvc.perform(post(path+"/SUP-HTTP/adjustments").contentType("application/json").content("{\"entryKey\":\"adj\",\"deltaKg\":-100,\"reason\":\"Verified spillage\"}").with(staff("weighbridge_supervisor","WEIGHBRIDGE_APPROVE"))).andExpect(status().isOk()).andExpect(jsonPath("$.confirmedReceiptKg").value("29900.000"));
  mvc.perform(put("/api/v1/integration/weighbridge/site-policy").contentType("application/json").content("{\"openTripHours\":24,\"tareAlertKg\":100,\"requireLoaderConfirmation\":true}").with(writer)).andExpect(status().isForbidden());
  mvc.perform(post("/api/v1/integration/weighbridge/"+source+"/tickets/NOPE/gate-exit").contentType("application/json").content("{\"reference\":\"WAYBILL\"}").with(writer)).andExpect(status().isForbidden());
 }
 private RequestPostProcessor staff(String role,String permission){return jwt().jwt(j->j.subject(role).claim("azp","finance-web").claim("realm_access",Map.of("roles",List.of(role)))).authorities(new SimpleGrantedAuthority("PERM_"+permission));}

}
