package com.pms.finance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.pms.finance.platform.Ids;
import com.pms.finance.platform.Json;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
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

/**
 * The two scale PCs over HTTP, as the vendor's software would call them: Databridge's own field names, SmartPort's
 * create-then-update and list shape, each PC bound to its own service account, and the plant's screens showing both.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class ScaleWebTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;
    @Autowired Json json;

    static JwtRequestPostProcessor pc(String client) {
        return jwt().jwt(j -> j.subject("service-account-" + client).claim("preferred_username", "service-account-" + client).claim("azp", client))
                .authorities(new SimpleGrantedAuthority("SCOPE_finance.weighbridge.write"));
    }

    static JwtRequestPostProcessor operator() {
        return jwt().jwt(j -> j.subject("operator").claim("realm_access", Map.of("roles", List.of("weighbridge_operator"))))
                .authorities(new SimpleGrantedAuthority("PERM_WEIGHBRIDGE_RECORD"));
    }

    static JwtRequestPostProcessor admin() {
        return jwt().jwt(j -> j.subject("sysadmin")).authorities(new SimpleGrantedAuthority("PERM_SETTINGS_EDIT"));
    }

    @Test
    void theEntryPcSendsADeliveryInDatabridgesOwnFieldNamesAndReadsItBack() throws Exception {
        String suffix = Ids.newToken().substring(0, 8).toUpperCase().replaceAll("[^A-Z0-9]", "X");
        String supplier = "SC-S" + suffix, item = "SC-M" + suffix, no = "TSP" + suffix, reg = "GS " + suffix.substring(0, 4) + "-26";
        jdbc.sql("INSERT INTO payables.suppliers(id,code,name,category) VALUES (:id,:code,'Scale supplier','RAW_MATERIAL')").param("id", Ids.newId()).param("code", supplier).update();
        jdbc.sql("INSERT INTO inventory.items(id,code,name,kind,uom) VALUES (:id,:code,'Scale material','RAW_MATERIAL','TONNE')").param("id", Ids.newId()).param("code", item).update();
        // Ghana time, as the PC's clock shows it, with no time zone.
        String date = LocalDateTime.now(ZoneId.of("Africa/Accra")).minusMinutes(2).format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
        Map<String, Object> body = new LinkedHashMap<>(Map.of("TicketNo", no, "GhTruckNo", reg, "Date", date, "Gross", 40000, "Tare", 0,
                "Operation", "SUPPLIER_RECEIPT", "supplier_code", supplier, "item_code", item, "Status", "Pending"));

        mvc.perform(post("/api/v1/integration/scales/entry/tickets").with(pc("weighbridge-entry")).contentType(MediaType.APPLICATION_JSON).content(json.write(body)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.scaleId").value("entry")).andExpect(jsonPath("$.bridge").value("ENTRY"))
                .andExpect(jsonPath("$.ticketNo").value(no)).andExpect(jsonPath("$.plantTicketNo").value("ENTRY-" + no))
                .andExpect(jsonPath("$.ticket.grossKg").value(40000.0)).andExpect(jsonPath("$.ticket.grossBridge").value("ENTRY"))
                .andExpect(jsonPath("$.ticket.scaleName").value("Entry weighbridge"));
        // The same again changes nothing, and says so.
        mvc.perform(post("/api/v1/integration/scales/entry/tickets").with(pc("weighbridge-entry")).contentType(MediaType.APPLICATION_JSON).content(json.write(body)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.plantTicketNo").value("ENTRY-" + no));
        // An update under the same number, SmartPort's PUT: the software marks it exited.
        body.put("Status", "Exited");
        mvc.perform(put("/api/v1/integration/scales/entry/tickets/" + no).with(pc("weighbridge-entry")).contentType(MediaType.APPLICATION_JSON).content(json.write(body)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.ticket.status").value("EXITED"));
        mvc.perform(put("/api/v1/integration/scales/entry/tickets/OTHER" + no).with(pc("weighbridge-entry")).contentType(MediaType.APPLICATION_JSON).content(json.write(body)))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("SCALE_PAYLOAD"));
        // A weight that comes back different is refused: the record stands.
        body.put("Gross", 40100);
        mvc.perform(post("/api/v1/integration/scales/entry/tickets").with(pc("weighbridge-entry")).contentType(MediaType.APPLICATION_JSON).content(json.write(body)))
                .andExpect(status().isConflict());
        assertThat(jdbc.sql("SELECT count(*) FROM weighbridge.scale_submissions WHERE scale_id = 'entry' AND source_ticket_no = :no").param("no", no)
                .query(Long.class).single()).as("the first post and the status change, kept as sent").isEqualTo(2);

        mvc.perform(get("/api/v1/integration/scales/entry/tickets/" + no).with(pc("weighbridge-entry")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.ticket.vehicleReg").value(reg));
        mvc.perform(get("/api/v1/integration/scales/exit/tickets/" + no).with(pc("weighbridge-exit"))).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/integration/scales/entry/tickets").with(pc("weighbridge-entry")).param("q", no).param("size", "5"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.count").value(1)).andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.size").value(5)).andExpect(jsonPath("$.data[0].ticketNo").value(no));
        mvc.perform(get("/api/v1/integration/scales/entry/tickets").with(pc("weighbridge-entry")).param("size", "500"))
                .andExpect(status().isUnprocessableEntity());
    }

    @Test
    void eachPcIsBoundToItsServiceAccountAndAWrongPayloadIsRefusedWithTheReason() throws Exception {
        String no = "T" + Ids.newToken().substring(0, 6).toUpperCase().replaceAll("[^A-Z0-9]", "X");
        Map<String, Object> body = Map.of("ticketNo", no, "vehicleReg", "GT 1234-26", "operation", "DISPATCH", "tare", 15000);
        String path = "/api/v1/integration/scales/entry/tickets";
        // Only the entry PC's own account sends as the entry scale: not the exit PC, not the shared gateway, not a person.
        for (String other : List.of("weighbridge-exit", "weighbridge-service", "someone-else")) {
            mvc.perform(post(path).with(pc(other)).contentType(MediaType.APPLICATION_JSON).content(json.write(body))).andExpect(status().isForbidden());
        }
        mvc.perform(post(path).with(operator()).contentType(MediaType.APPLICATION_JSON).content(json.write(body))).andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/integration/scales/nowhere/tickets").with(pc("weighbridge-entry")).contentType(MediaType.APPLICATION_JSON)
                .content(json.write(body))).andExpect(status().isNotFound());

        Map<String, Object> unknown = new LinkedHashMap<>(body);
        unknown.put("Container", "CSNU1234567");
        mvc.perform(post(path).with(pc("weighbridge-entry")).contentType(MediaType.APPLICATION_JSON).content(json.write(unknown)))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("SCALE_PAYLOAD"))
                .andExpect(jsonPath("$.detail").value("Unknown field Container. Send only the documented weighing fields."));
        Map<String, Object> typed = new LinkedHashMap<>(body);
        typed.put("Manual", true);
        mvc.perform(post(path).with(pc("weighbridge-entry")).contentType(MediaType.APPLICATION_JSON).content(json.write(typed)))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("MANUAL_SCALE_READING"));
        Map<String, Object> wrongBridge = new LinkedHashMap<>(body);
        wrongBridge.put("bridge", "EXIT");
        mvc.perform(post(path).with(pc("weighbridge-entry")).contentType(MediaType.APPLICATION_JSON).content(json.write(wrongBridge)))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("WRONG_BRIDGE"));
        Map<String, Object> twoNames = new LinkedHashMap<>(body);
        twoNames.put("Tare", 15100);
        mvc.perform(post(path).with(pc("weighbridge-entry")).contentType(MediaType.APPLICATION_JSON).content(json.write(twoNames)))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("SCALE_PAYLOAD"));
        assertThat(jdbc.sql("SELECT count(*) FROM weighbridge.scale_tickets WHERE source_ticket_no = :no").param("no", no).query(Long.class).single())
                .as("nothing refused is kept").isZero();

        // A replacement PC gets its own account: the plant binds it, and the old one can no longer send as the entry scale.
        mvc.perform(patch("/api/v1/operations/weighbridge/scales/entry").with(operator()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"clientId\":\"weighbridge-entry2\"}")).andExpect(status().isForbidden());
        mvc.perform(patch("/api/v1/operations/weighbridge/scales/entry").with(admin()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"clientId\":\"weighbridge-entry2\"}")).andExpect(status().isOk()).andExpect(jsonPath("$.clientId").value("weighbridge-entry2"));
        mvc.perform(get("/api/v1/integration/scales/entry").with(pc("weighbridge-entry"))).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/integration/scales/entry").with(pc("weighbridge-entry2"))).andExpect(status().isOk())
                .andExpect(jsonPath("$.scale.bridge").value("ENTRY")).andExpect(jsonPath("$.serverTime").exists());
        // Switched off, it may still check in, but its tickets are refused until it is switched back on.
        mvc.perform(patch("/api/v1/operations/weighbridge/scales/entry").with(admin()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"enabled\":false}")).andExpect(status().isOk()).andExpect(jsonPath("$.state").value("DISABLED"));
        mvc.perform(post(path).with(pc("weighbridge-entry2")).contentType(MediaType.APPLICATION_JSON).content(json.write(body)))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("SCALE_DISABLED"));
    }

    @Test
    void theScreensShowEachScaleFromItsHeartbeat() throws Exception {
        mvc.perform(post("/api/v1/integration/scales/exit/heartbeat").with(pc("weighbridge-exit")).contentType(MediaType.APPLICATION_JSON)
                .content("{\"sourceReachable\":true,\"pending\":2,\"parked\":1,\"agent\":\"golden-bridge 1.0\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.state").value("ATTENTION")).andExpect(jsonPath("$.agent").value("golden-bridge 1.0"));
        mvc.perform(post("/api/v1/integration/scales/exit/heartbeat").with(pc("weighbridge-exit"))).andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("CONNECTED"));
        mvc.perform(post("/api/v1/integration/scales/exit/heartbeat").with(pc("weighbridge-exit")).contentType(MediaType.APPLICATION_JSON)
                .content("{\"pending\":0,\"parked\":1}")).andExpect(status().isUnprocessableEntity());
        jdbc.sql("UPDATE weighbridge.scales SET last_seen_at = NULL WHERE scale_id = 'entry'").update();
        mvc.perform(get("/api/v1/operations/weighbridge/connection").with(operator())).andExpect(status().isOk())
                .andExpect(jsonPath("$.scales[0].scaleId").value("entry")).andExpect(jsonPath("$.scales[0].state").value("NEVER_CONNECTED"))
                .andExpect(jsonPath("$.scales[1].scaleId").value("exit")).andExpect(jsonPath("$.scales[1].state").value("CONNECTED"));
        jdbc.sql("UPDATE weighbridge.scales SET last_seen_at = now() - interval '3 minutes' WHERE scale_id = 'exit'").update();
        mvc.perform(get("/api/v1/operations/weighbridge/scales").with(operator())).andExpect(status().isOk())
                .andExpect(jsonPath("$[1].state").value("OFFLINE"));
        mvc.perform(post("/api/v1/integration/scales/exit/heartbeat").with(operator())).andExpect(status().isForbidden());
    }

    @Test
    void anIdempotencyKeyReplaysTheFirstAnswer() throws Exception {
        String no = "K" + Ids.newToken().substring(0, 6).toUpperCase().replaceAll("[^A-Z0-9]", "X");
        String body = json.write(Map.of("ticketNo", no, "vehicleReg", "GK 4321-26", "operation", "DISPATCH", "weight", 15000));
        for (int i = 0; i < 2; i++) {
            mvc.perform(post("/api/v1/integration/scales/entry/tickets").with(pc("weighbridge-entry")).header("Idempotency-Key", no + ":tare")
                            .contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().is(i == 0 ? 201 : 200)).andExpect(header().string("Idempotent-Replayed", String.valueOf(i == 1)))
                    .andExpect(jsonPath("$.ticket.tareKg").value(15000.0)).andExpect(jsonPath("$.ticket.tareBridge").value("ENTRY"));
        }
    }
}
