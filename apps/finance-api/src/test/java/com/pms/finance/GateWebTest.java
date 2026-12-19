package com.pms.finance;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.security.RoleGrants;
import com.pms.finance.platform.security.Roles;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class GateWebTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;
    @Test void onlyWeighbridgeOperatorsRecordGateMovements() throws Exception {
        String input="{\"purpose\":\"OTHER\",\"vehicleReg\":\"GW 9922-26\",\"note\":\"Site visitor\"}";
        for(String role:List.of(Roles.OPERATIONS_SUPERVISOR,Roles.OPERATIONS_VIEWER)) {
            mvc.perform(get("/api/v1/operations/gate/on-site").with(token(role))).andExpect(status().isOk());
            mvc.perform(post("/api/v1/operations/gate/other").with(token(role)).contentType("application/json").content(input)).andExpect(status().isForbidden());
            mvc.perform(post("/api/v1/operations/gate/passes/"+UUID.randomUUID()+"/exit").with(token(role)).contentType("application/json").content("{}")).andExpect(status().isForbidden());
        }
        for(String role:List.of(Roles.FINANCE_OFFICER,Roles.DISTRIBUTOR)) {
            mvc.perform(get("/api/v1/operations/gate/on-site").with(token(role))).andExpect(status().isForbidden());
            mvc.perform(post("/api/v1/operations/gate/other").with(token(role)).contentType("application/json").content(input)).andExpect(status().isForbidden());
        }
        // The weighbridge operator runs the gate: there is no separate gate sign-in any more.
        mvc.perform(get("/api/v1/operations/gate/on-site").with(token(Roles.WEIGHBRIDGE_OPERATOR))).andExpect(status().isOk());
        mvc.perform(post("/api/v1/operations/gate/passes/"+UUID.randomUUID()+"/exit").with(token(Roles.WEIGHBRIDGE_OPERATOR)).contentType("application/json").content("{}"))
            .andExpect(status().isNotFound());
    }
    @Test void entryValidationAndLiveClearanceAreEnforcedThroughTheRealWebLayer() throws Exception {
        mvc.perform(post("/api/v1/operations/gate/other").with(token(Roles.WEIGHBRIDGE_OPERATOR)).contentType("application/json").content("{\"purpose\":\"SUPPLIER_DELIVERY\",\"vehicleReg\":\"GW 9922-26\"}"))
            .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("PARTY_REQUIRED"));
        mvc.perform(get("/api/v1/operations/gate/passes/"+UUID.randomUUID()+"/exit-check").with(token(Roles.WEIGHBRIDGE_OPERATOR))).andExpect(status().isNotFound());
        mvc.perform(post("/api/v1/operations/gate/cement").with(token(Roles.WEIGHBRIDGE_OPERATOR)).contentType("application/json").content("{\"ref\":null}"))
            .andExpect(status().isNotFound());
    }
    @Test void originalLoadingSlipQrTokensStillVerifyPublicly() throws Exception {
        // An original slip token: 18 random bytes, URL-safe base64 (24 characters, mixed case). Fresh each run, so earlier runs never answer.
        byte[] bytes=new byte[18]; new java.security.SecureRandom().nextBytes(bytes);
        String legacy=java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        String no="LS-QR-AUDIT-"+Ids.newToken();
        jdbc.sql("""
            INSERT INTO documents.documents(id,doc_type,subject_id,doc_no,version,storage_key,sha256,size_bytes,content_type,verify_token,verification)
            VALUES(:id,'LOADING_SLIP',:subject,:no,1,:key,:sha,1,'application/pdf',:token,
              CAST(:facts AS jsonb))
            """).param("id",Ids.newId()).param("subject",Ids.newId()).param("no",no).param("key","test-qr-"+Ids.newToken()).param("sha","0".repeat(64)).param("token",legacy)
            .param("facts","{\"docType\":\"LOADING_SLIP\",\"docNo\":\""+no+"\",\"docDate\":\"2026-12-06\",\"partyName\":\"QR audit\",\"amount\":null,\"currency\":null}").update();
        mvc.perform(get("/api/v1/public/verify/"+legacy)).andExpect(status().isOk()).andExpect(jsonPath("$.docNo").value(no));
    }
    private static RequestPostProcessor token(String role) {
        return jwt().jwt(j->j.subject("gate-web-"+role).claim("preferred_username","gate-web-"+role).claim("realm_access",Map.of("roles",List.of(role))))
            .authorities(RoleGrants.permissionsFor(Set.of(role)).stream().map(p->(org.springframework.security.core.GrantedAuthority)new SimpleGrantedAuthority("PERM_"+p.name())).toList());
    }
}
