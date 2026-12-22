package com.pms.finance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.pms.finance.platform.Ids;
import com.pms.finance.platform.Json;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class GatewayWebTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;
    @Autowired Json json;

    JwtRequestPostProcessor service() {
        return jwt().jwt(j -> j.subject("gateway-test").claim("azp", "weighbridge-service"))
                .authorities(new SimpleGrantedAuthority("SCOPE_finance.inventory.write"));
    }
    JwtRequestPostProcessor operator() {
        return jwt().jwt(j -> j.subject("operator").claim("realm_access", Map.of("roles", List.of("weighbridge_operator"))))
                .authorities(new SimpleGrantedAuthority("PERM_WEIGHBRIDGE_RECORD"));
    }

    @Test
    void heartbeatReportsQueueHealthAndDetectsStaleAndUnavailableSources() throws Exception {
        String source = "health-" + Ids.newToken().substring(0,8);
        mvc.perform(post("/api/v1/integration/weighbridge/heartbeat").with(service()).contentType(MediaType.APPLICATION_JSON)
                .content(json.write(Map.of("source",source,"sourceReachable",true,"pending",2,"parked",1,"scanErrors",0))))
                .andExpect(status().isNoContent());
        assertThat(state(source)).isEqualTo("ATTENTION");
        jdbc.sql("UPDATE weighbridge.gateways SET pending=0,parked=0 WHERE source=:s").param("s",source).update();
        assertThat(state(source)).isEqualTo("CONNECTED");
        jdbc.sql("UPDATE weighbridge.gateways SET source_reachable=false WHERE source=:s").param("s",source).update();
        assertThat(state(source)).isEqualTo("SOURCE_UNAVAILABLE");
        jdbc.sql("UPDATE weighbridge.gateways SET last_seen_at=now()-interval '3 minutes' WHERE source=:s").param("s",source).update();
        assertThat(state(source)).isEqualTo("OFFLINE");
    }

    String state(String source) throws Exception {
        var response = mvc.perform(get("/api/v1/operations/weighbridge/connection").with(operator())).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        var root = new tools.jackson.databind.ObjectMapper().readTree(response);
        for (var gateway : root.get("gateways")) if (gateway.get("source").asText().equals(source)) return gateway.get("state").asText();
        throw new AssertionError("Gateway missing");
    }

    @Test
    void aTicketFromTheWeighbridgeSoftwareIsVisibleInIntakeAndARetryDoesNotDuplicateIt() throws Exception {
        String suffix = Ids.newToken().substring(0,8).toUpperCase().replaceAll("[^A-Z0-9]","X");
        String supplier = "GW-S" + suffix, item = "GW-M" + suffix, no = "TSP-GW-" + suffix;
        jdbc.sql("INSERT INTO payables.suppliers(id,code,name,category) VALUES (:id,:code,'Gateway supplier','RAW_MATERIAL')").param("id",Ids.newId()).param("code",supplier).update();
        jdbc.sql("INSERT INTO inventory.items(id,code,name,kind,uom) VALUES (:id,:code,'Gateway material','RAW_MATERIAL','TONNE')").param("id",Ids.newId()).param("code",item).update();
        String payload = json.write(Map.of("ticketNo",no,"vehicleReg","GW " + suffix,"operation","RECEIPT","gross","40000","date",OffsetDateTime.now().toString(),
                "supplierCode",supplier,"itemCode",item,"scaleName","test-scale"));
        for (int i=0;i<2;i++) mvc.perform(post("/api/v1/integration/weighbridge/tickets").with(service()).header("Idempotency-Key",no + ":gross")
                .contentType(MediaType.APPLICATION_JSON).content(payload))
                .andExpect(status().isOk()).andExpect(header().string("Idempotent-Replayed",String.valueOf(i==1)))
                .andExpect(jsonPath("$.ticketNo").value(no)).andExpect(jsonPath("$.outcome").value("RECORDED"));
        assertThat(jdbc.sql("SELECT count(*) FROM weighbridge.tickets WHERE ticket_no=:no").param("no",no).query(Long.class).single()).isEqualTo(1);
        // A newer ticket must move below this one when the first truck returns for its second weight.
        mvc.perform(post("/api/v1/integration/weighbridge/tickets").with(service()).contentType(MediaType.APPLICATION_JSON)
                .content(json.write(Map.of("ticketNo",no + "-NEXT","vehicleReg","GN " + suffix,"operation","RECEIPT","gross","39000","date",OffsetDateTime.now().toString(),
                        "supplierCode",supplier,"itemCode",item))))
                .andExpect(status().isOk());
        mvc.perform(post("/api/v1/integration/weighbridge/tickets").with(service()).contentType(MediaType.APPLICATION_JSON)
                .content(json.write(Map.of("ticketNo",no,"vehicleReg","GW " + suffix,"operation","RECEIPT","tare","15000","status","Exited"))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.outcome").value("NOT_CLEARED")).andExpect(jsonPath("$.netKg").value(25000.0));
        assertThat(jdbc.sql("SELECT count(*) FROM inventory.movements WHERE source_type='WEIGHBRIDGE_TICKET' AND source_id=(SELECT id FROM weighbridge.tickets WHERE ticket_no=:no)")
                .param("no",no).query(Long.class).single()).isZero();
        mvc.perform(post("/api/v1/integration/weighbridge/tickets").with(service()).contentType(MediaType.APPLICATION_JSON)
                .content(json.write(Map.of("ticketNo",no,"vehicleReg","GW " + suffix,"operation","RECEIPT","tare","15100"))))
                .andExpect(status().isConflict());
        mvc.perform(get("/api/v1/operations/weighbridge/connection").with(operator())).andExpect(status().isOk())
                .andExpect(jsonPath("$.recent[0].ticketNo").value(no));
        mvc.perform(post("/api/v1/integration/weighbridge/tickets").with(operator()).contentType(MediaType.APPLICATION_JSON).content(payload))
                .andExpect(status().isForbidden());
    }

    @Test
    void gatewayAccessAndQueueValidationAreEnforced() throws Exception {
        mvc.perform(post("/api/v1/integration/weighbridge/heartbeat").with(operator()).contentType(MediaType.APPLICATION_JSON).content("{\"source\":\"scale\",\"sourceReachable\":true,\"pending\":0,\"parked\":0,\"scanErrors\":0}"))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/operations/weighbridge/connection").with(jwt().authorities(new SimpleGrantedAuthority("PERM_GATE_RECORD"))))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/integration/weighbridge/heartbeat").with(service()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"source\":\"scale\",\"sourceReachable\":true,\"pending\":0,\"parked\":1,\"scanErrors\":0}"))
                .andExpect(status().isUnprocessableEntity());
    }
}
