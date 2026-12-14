package com.pms.finance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.pms.finance.fleet.internal.Appointments;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.Json;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.platform.security.RoleGrants;
import com.pms.finance.platform.security.Roles;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

/** The weighbridge and the gate see the truck bookings they handle; booking and moving them along stays with the appointments desk. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class PlantDeskAccessWebTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;
    @Autowired Json json;
    @Autowired FinanceClock clock;
    @Autowired Appointments appointments;

    /** A signed-in person holding exactly what the role grants. */
    static JwtRequestPostProcessor as(String role) {
        List<GrantedAuthority> authorities = RoleGrants.permissionsFor(Set.of(role)).stream()
                .<GrantedAuthority>map(p -> new SimpleGrantedAuthority(p.authority())).toList();
        return jwt().jwt(j -> j.subject("t-" + role).claim("realm_access", Map.of("roles", List.of(role)))).authorities(authorities);
    }

    @Test
    void theWeighbridgeAndTheGateSeeTheBookingsButCannotChangeThem() throws Exception {
        UUID unknown = UUID.randomUUID();
        for (String role : List.of(Roles.WEIGHBRIDGE_OPERATOR, Roles.GATE_OFFICER)) {
            mvc.perform(get("/api/v1/operations/appointments").with(as(role))).andExpect(status().isOk());
            // Past the access check: the booking simply isn't there.
            mvc.perform(get("/api/v1/operations/appointments/" + unknown).with(as(role))).andExpect(status().isNotFound());
            mvc.perform(get("/api/v1/operations/appointments/" + unknown + "/timeline").with(as(role))).andExpect(status().isNotFound());
            mvc.perform(get("/api/v1/operations/appointments/" + unknown + "/loads").with(as(role))).andExpect(status().is(org.hamcrest.Matchers.not(403)));
            mvc.perform(get("/api/v1/operations/appointments/options").with(as(role))).andExpect(status().isForbidden());
            mvc.perform(post("/api/v1/operations/appointments/" + unknown + "/cancel").with(as(role))
                    .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"no\"}")).andExpect(status().isForbidden());
            mvc.perform(post("/api/v1/operations/appointments/" + unknown + "/depart").with(as(role))
                    .contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isForbidden());
            mvc.perform(get("/api/v1/operations/fleet/vehicles").with(as(role))).andExpect(status().isForbidden());
        }
        // Someone with no plant role still sees nothing.
        mvc.perform(get("/api/v1/operations/appointments").with(as(Roles.SALES_OFFICER))).andExpect(status().isForbidden());
    }

    @Test
    void theWeighbridgeSeesEveryTruckWithABookingWhateverItsDate() throws Exception {
        UUID truck = Ids.newId(), driver = Ids.newId();
        String reg = "PD " + Ids.newToken().substring(0, 4).toUpperCase().replaceAll("[^A-Z0-9]", "7") + "-26";
        jdbc.sql("""
                INSERT INTO fleet.vehicles (id, fleet_no, reg_no, kind, capacity_t, roadworthy_until, insurance_until)
                VALUES (:id, :no, :reg, 'TIPPER', 30, :until, :until)
                """).param("id", truck).param("no", "T-" + Ids.newToken().substring(0, 8)).param("reg", reg).param("until", clock.today().plusYears(1)).update();
        jdbc.sql("INSERT INTO fleet.drivers (id, name, phone, licence_no, licence_until) VALUES (:id, 'Driver PD', '+233244555666', :lic, :until)")
                .param("id", driver).param("lic", "DL-" + Ids.newToken().substring(0, 8)).param("until", clock.today().plusYears(2)).update();
        // Two months out: past the appointments desk's usual window of a week back and a month ahead.
        OffsetDateTime leave = clock.today().plusDays(60).atTime(LocalTime.of(8, 0)).atZone(clock.zone()).toOffsetDateTime();
        Set<String> roles = Set.of(Roles.APPOINTMENT_OFFICER);
        CurrentUser desk = new CurrentUser("t-appointments", "t-appointments", "Nana Adjei", null, roles, RoleGrants.permissionsFor(roles), Set.of(), null, "test", "2", false);
        Appointments.AppointmentView booked = CurrentUserProvider.runAs(desk, () -> appointments.book(new Appointments.BookingInput("OTHER", truck, driver,
                leave, leave.plusHours(3), null, null, null, null, null, "Tema", "Tyres", null)));

        mvc.perform(get("/api/v1/operations/appointments").param("all", "true").with(as(Roles.WEIGHBRIDGE_OPERATOR)))
                .andExpect(status().isOk()).andExpect(jsonPath("$[?(@.apptNo == '" + booked.apptNo() + "')].vehicleReg").value(reg));
        mvc.perform(get("/api/v1/operations/appointments").with(as(Roles.WEIGHBRIDGE_OPERATOR)))
                .andExpect(status().isOk()).andExpect(jsonPath("$[?(@.apptNo == '" + booked.apptNo() + "')]").isEmpty());
    }

    @Test
    void aQuietDayInTheRegisterPointsBackToTheLastDayWithAWeighing() throws Exception {
        String suffix = Ids.newToken().substring(0, 8).toUpperCase().replaceAll("[^A-Z0-9]", "X");
        String supplier = "PD-S" + suffix, item = "PD-M" + suffix;
        jdbc.sql("INSERT INTO payables.suppliers(id,code,name,category) VALUES (:id,:code,'Register supplier','RAW_MATERIAL')")
                .param("id", Ids.newId()).param("code", supplier).update();
        jdbc.sql("INSERT INTO inventory.items(id,code,name,kind,uom) VALUES (:id,:code,'Register material','RAW_MATERIAL','TONNE')")
                .param("id", Ids.newId()).param("code", item).update();
        LocalDate yesterday = clock.today().minusDays(1);
        var service = jwt().jwt(j -> j.subject("register-test").claim("azp", "weighbridge-service"))
                .authorities(new SimpleGrantedAuthority("SCOPE_finance.inventory.write"));
        mvc.perform(post("/api/v1/integration/weighbridge/tickets").with(service).header("Idempotency-Key", "TSP-PD-" + suffix + ":gross")
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.write(Map.of("ticketNo", "TSP-PD-" + suffix, "vehicleReg", "PD " + suffix, "operation", "RECEIPT", "gross", "40000",
                        "date", yesterday.atTime(LocalTime.NOON).atZone(clock.zone()).toOffsetDateTime().toString(),
                        "supplierCode", supplier, "itemCode", item, "scaleName", "test-scale"))))
                .andExpect(status().isOk());

        // The day after it names it as the last day with a weighing; the day itself lists it.
        assertThat(jdbc.sql("SELECT count(*) FROM weighbridge.tickets WHERE ticket_no = :no").param("no", "TSP-PD-" + suffix).query(Long.class).single()).isEqualTo(1);
        mvc.perform(get("/api/v1/operations/weighbridge/register").param("date", yesterday.plusDays(1).toString()).with(as(Roles.WEIGHBRIDGE_OPERATOR)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.lastDay").value(yesterday.toString()));
        mvc.perform(get("/api/v1/operations/weighbridge/register").param("date", yesterday.toString()).with(as(Roles.WEIGHBRIDGE_OPERATOR)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.tickets[?(@.ticket_no == 'TSP-PD-" + suffix + "')]").exists());
    }
}
