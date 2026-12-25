// HSE against a real PostgreSQL: staff reports, incident closing rules, permits to work, hazards, inspections, environment, rates and files.
package com.pms.finance.hse.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.staff.StaffApi;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.platform.security.Permission;
import com.pms.finance.platform.security.RoleGrants;
import com.pms.finance.platform.security.Roles;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@SpringBootTest
@ActiveProfiles("test")
class HseIntegrationTest {

    static final CurrentUser OFFICER = person("t-hse", "Esi Quaye", Roles.HSE_OFFICER);
    static final CurrentUser MANAGER = person("t-hsemanager", "Kweku Annan", Roles.HSE_MANAGER);
    static final CurrentUser OTHER_MANAGER = person("t-hsemanager2", "Abena Owusu", Roles.HSE_MANAGER);
    static final CurrentUser GATE = person("t-gate-" + UUID.randomUUID().toString().substring(0, 8), "Kofi Boakye", Roles.WEIGHBRIDGE_OPERATOR);
    static final CurrentUser LAB = person("t-lab", "Efua Sarpong", Roles.LAB_ANALYST);
    static final CurrentUser SUPERVISOR = person("t-supervisor", "Akosua Darko", Roles.OPERATIONS_SUPERVISOR);
    static final CurrentUser LOGISTICS = person("t-logistics", "Yaw Ofori", Roles.APPOINTMENT_OFFICER);
    static final String LESSON = "Guards go back on before a line restarts; the packing supervisor checks it";

    @Autowired Incidents incidents;
    @Autowired Permits permits;
    @Autowired Registers registers;
    @Autowired Monitoring monitoring;
    @Autowired HseFiles files;
    @Autowired HseDashboard dashboard;
    @Autowired HseEscalation escalation;
    @Autowired JdbcClient jdbc;
    @MockitoBean HrDirectory directory;
    @Autowired DocumentRegister documents;
    @Autowired HseKpis kpis;
    @Autowired EmergencyContacts contacts;
    @Autowired Spills spills;
    @Autowired WasteLoads waste;
    @Autowired EnvironmentReport environment;

    @Test
    void everyoneSeesWhoToCallAndOnlyTheHseTeamKeepsTheList() {
        assertThat(as(GATE, () -> contacts.list())).filteredOn(EmergencyContacts.ContactView::service).extracting(EmergencyContacts.ContactView::role)
                .contains("Ghana National Fire Service, Devtraco", "National Ambulance Service, Sege", "Ghana Police Service, Tsopoli");
        assertThat(as(person("t-office", "Kwabena Ofori", Roles.CORPORATE_AFFAIRS_HEAD), () -> contacts.list())).isNotEmpty();
        assertThat(Roles.ALL).filteredOn(r -> !Roles.isPortal(r)).allMatch(r -> RoleGrants.permissionsFor(Set.of(r)).contains(Permission.SAFETY_REPORT));
        assertThat(RoleGrants.permissionsFor(Set.of(Roles.DISTRIBUTOR, Roles.RETAILER))).doesNotContain(Permission.SAFETY_REPORT);
        var input = new EmergencyContacts.ContactInput(false, "HSE Head", "Kweku Annan", "024 412 3456", "hse@example.com", 1);
        assertRule(() -> as(GATE, () -> contacts.save(null, input)), "FORBIDDEN");
        assertRule(() -> as(MANAGER, () -> contacts.save(null, new EmergencyContacts.ContactInput(false, "HSE Head", null, "call me", null, 1))), "BAD_PHONE");
        var head = as(MANAGER, () -> contacts.save(null, input));
        assertThat(as(GATE, () -> contacts.list())).extracting(EmergencyContacts.ContactView::id).contains(head.id());
        as(MANAGER, () -> {
            contacts.remove(head.id());
            return null;
        });
        assertThat(as(GATE, () -> contacts.list())).extracting(EmergencyContacts.ContactView::id).doesNotContain(head.id());
    }

    @Test
    void theDailySiteInspectionUsesThePlanChecklistAndSkipsWhatDoesNotApply() {
        List<String> items = Registers.CHECKLISTS.get("DAILY_SITE");
        assertThat(items).hasSize(15).first().isEqualTo("Site induction, authorisation cards and attendance checked");
        List<Registers.InspectionItem> marks = new java.util.ArrayList<>();
        for (int n = 0; n < items.size(); n++) {
            marks.add(n == 5 ? new Registers.InspectionItem(items.get(n), null, null, true)
                    : n == 3 ? new Registers.InspectionItem(items.get(n), false, "Two fitters without safety glasses", null)
                    : new Registers.InspectionItem(items.get(n), true, null, null));
        }
        var done = as(OFFICER, () -> registers.inspect(new Registers.InspectionInput("DAILY_SITE", "Cement mill area", null, marks, "Sunny")));
        assertThat(done.checked()).isEqualTo(14);
        assertThat(done.failed()).isEqualTo(1);
        List<Registers.InspectionItem> none = items.stream().map(i -> new Registers.InspectionItem(i, null, null, true)).toList();
        assertRule(() -> as(OFFICER, () -> registers.inspect(new Registers.InspectionInput("DAILY_SITE", "Packing plant", null, none, null))), "REQUIRED");
    }
    @Autowired com.pms.finance.platform.FinanceClock clock;

    @Test
    void theDocumentRegisterKeepsEachReviewAndShowsWhatIsDue() {
        String name = "Test housekeeping policy " + System.nanoTime();
        var input = new DocumentRegister.DocumentInput("POLICY", name, 12, false, "HSE & Sr Management", true);
        assertRule(() -> as(GATE, () -> documents.save(null, input)), "FORBIDDEN");
        var policy = as(MANAGER, () -> documents.save(null, input));
        assertThat(policy.status()).isEqualTo("NOT_REVIEWED");
        assertRule(() -> as(MANAGER, () -> documents.save(null, input)), "DUPLICATE");
        LocalDate today = clock.today();
        LocalDate first = today.minusMonths(11).minusDays(20);
        var reviewed = as(MANAGER, () -> documents.review(policy.id(), new DocumentRegister.ReviewInput(first, 1, "Nil", "Group HSE Practitioner")));
        assertThat(reviewed.document().version()).isEqualTo(1);
        assertThat(reviewed.document().nextReviewOn()).isEqualTo(first.plusMonths(12));
        assertThat(reviewed.document().status()).isEqualTo("DUE_SOON");
        assertThat(as(OFFICER, () -> documents.list(null, "DUE", false))).extracting(DocumentRegister.DocumentView::id).contains(policy.id());
        assertRule(() -> as(MANAGER, () -> documents.review(policy.id(), new DocumentRegister.ReviewInput(today, 0, "Nil", null))), "BAD_NUMBER");
        assertRule(() -> as(MANAGER, () -> documents.review(policy.id(), new DocumentRegister.ReviewInput(first.minusDays(1), 1, "Nil", null))), "BAD_DATE");
        var current = as(MANAGER, () -> documents.review(policy.id(), new DocumentRegister.ReviewInput(today, 2, "Added the dust mask section", null)));
        assertThat(current.document().status()).isEqualTo("CURRENT");
        assertThat(current.document().lastChange()).isEqualTo("Added the dust mask section");
        assertThat(current.reviews()).hasSize(2);
        assertThat(as(OFFICER, () -> documents.list("POLICY", "DUE", false))).extracting(DocumentRegister.DocumentView::id).doesNotContain(policy.id());
        assertThat(as(OFFICER, () -> documents.excel()).body()).isNotEmpty();
        assertThatThrownBy(() -> jdbc.sql("DELETE FROM hse.document_reviews WHERE document_id = :id").param("id", policy.id()).update())
                .hasMessageContaining("kept as recorded");
    }

    @Test
    void theKpiTrackerCountsEachMonthFromTheRecordsKept() {
        var year = as(OFFICER, () -> kpis.year(null));
        assertThat(year.rows()).extracting(HseKpis.KpiRow::kpi).containsExactly("Fatalities", "Lost time injuries", "Recordable injuries",
                "Near misses reported", "Inspections done", "Corrective actions closed on time", "Toolbox talks", "Workers inducted", "Emergency drills",
                "Hours worked");
        assertThat(year.rows()).allSatisfy(r -> assertThat(r.months()).hasSize(12));
        assertRule(() -> as(OFFICER, () -> kpis.year(clock.today().getYear() + 1)), "BAD_YEAR");
        assertThat(as(OFFICER, () -> kpis.excel(null)).body()).isNotEmpty();
    }
    @MockitoBean StaffApi staff;

    @Test
    void aStaffReportReachesTheInboxAndASeriousIncidentClosesOnlyWithItsRootCauseAndNoOpenActions() {
        OffsetDateTime now = OffsetDateTime.now();
        assertRule(() -> as(GATE, () -> incidents.report(incident("LOST_TIME", now, "Kojo Mensah", "EMPLOYEE", 2))), "BAD_CHOICE");
        assertRule(() -> as(GATE, () -> incidents.report(incident("FATALITY", now, null, null, null))), "REQUIRED");
        assertThat(as(GATE, () -> incidents.report(incident("FATALITY", now.minusMinutes(20), "Yaw Boadu", "CONTRACTOR", null))).kind()).isEqualTo("FATALITY");
        var report = as(GATE, () -> incidents.report(incident("NEAR_MISS", now.minusHours(1), null, null, null)));
        assertThat(report.fromStaff()).isTrue();
        assertThat(report.incidentNo()).startsWith("INC-");
        assertThat(as(OFFICER, () -> incidents.list("NEW", null, 30))).extracting(Incidents.IncidentView::id).contains(report.id());
        assertThat((long) as(OFFICER, dashboard::summary).get("newReports")).isPositive();
        assertThat(as(GATE, incidents::mine)).extracting(Incidents.IncidentView::id).contains(report.id());

        var injury = as(OFFICER, () -> incidents.record(incident("LOST_TIME", now.minusDays(1), "Kojo Mensah", "EMPLOYEE", 3)));
        assertThat(injury.fromStaff()).isFalse();
        assertThat(injury.daysLost()).isEqualTo(3);
        assertRule(() -> as(OFFICER, () -> incidents.record(incident("FIRST_AID", now, null, null, null))), "REQUIRED");
        var action = as(OFFICER, () -> incidents.addAction(new Incidents.ActionInput("INCIDENT", injury.id(), "Fit a guard on the bag conveyor",
                "Yaw Darko", LocalDate.now().plusDays(7), "HIGH", null)));
        assertThat(action.sourceNo()).isEqualTo(injury.incidentNo());
        assertThat(action.priority()).isEqualTo("HIGH");
        assertRule(() -> as(OFFICER, () -> incidents.close(injury.id(), new Incidents.CloseInput("Dealt with", "Missing guard", LESSON))), "FORBIDDEN");
        assertRule(() -> as(MANAGER, () -> incidents.close(injury.id(), new Incidents.CloseInput("Dealt with", null, LESSON))), "ROOT_CAUSE_REQUIRED");
        assertRule(() -> as(MANAGER, () -> incidents.close(injury.id(), new Incidents.CloseInput("Dealt with", "Missing guard", null))), "LESSONS_REQUIRED");
        assertRule(() -> as(MANAGER, () -> incidents.close(injury.id(), new Incidents.CloseInput("Dealt with", "Missing guard", LESSON))), "OPEN_ACTIONS");
        as(OFFICER, () -> incidents.completeAction(action.id(), "Guard fitted and checked"));
        assertRule(() -> as(MANAGER, () -> incidents.close(injury.id(), new Incidents.CloseInput("Dealt with", "Missing guard", LESSON))),
                "UNVERIFIED_ACTIONS");
        assertRule(() -> as(OFFICER, () -> incidents.verifyAction(action.id(), new Incidents.VerifyInput(true, null, null))), "OWN_ACTION");
        var verified = as(MANAGER, () -> incidents.verifyAction(action.id(), new Incidents.VerifyInput(true, "Guard seen in place", null)));
        assertThat(verified.status()).isEqualTo("VERIFIED");
        assertThat(incidents.get(injury.id()).classLevel()).isEqualTo(4);
        assertRule(() -> as(person("t-gm", "Kwame Asante", Roles.GENERAL_MANAGER), () -> incidents.notice(injury.id(),
                new Incidents.NoticeInput("DFI", LocalDate.now(), null))), "NOT_EXTERNAL");
        var closed = as(MANAGER, () -> incidents.close(injury.id(), new Incidents.CloseInput("Guard fitted, toolbox talk held", "Missing guard", LESSON)));
        assertThat(closed.status()).isEqualTo("CLOSED");
        assertThat(closed.rootCause()).isEqualTo("Missing guard");
        assertThat(as(GATE, incidents::lessons)).anySatisfy(l -> assertThat(l.incidentNo()).isEqualTo(injury.incidentNo()))
                .allSatisfy(l -> assertThat(l.lessons()).isNotBlank());
        assertRule(() -> as(MANAGER, () -> incidents.close(injury.id(), new Incidents.CloseInput("Again", null, null))), "CLOSED");
        assertThat(as(OFFICER, () -> incidents.comment(injury.id(), "Guard checked again a week after closing.")).authorRole()).isEqualTo("HSE officer");
    }

    @Test
    void truckAndDriverPapersDueSoonShowOnTheDashboardAndTheHseTeamIsToldOnce() {
        String tag = UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        UUID truck = UUID.randomUUID();
        UUID retired = UUID.randomUUID();
        UUID driver = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO fleet.vehicles (id, fleet_no, reg_no, kind, capacity_t, roadworthy_until, insurance_until, status)
                VALUES (:id, :fleet, :reg, 'TIPPER', 30, CURRENT_DATE + 12, CURRENT_DATE + 200, 'AVAILABLE'),
                       (:old, :fleet2, :reg2, 'TIPPER', 30, CURRENT_DATE - 3, CURRENT_DATE - 3, 'RETIRED')
                """).param("id", truck).param("fleet", "T-" + tag).param("reg", "GT " + tag)
                .param("old", retired).param("fleet2", "R-" + tag).param("reg2", "GR " + tag).update();
        jdbc.sql("INSERT INTO fleet.drivers (id, name, licence_no, licence_until) VALUES (:id, :name, :no, CURRENT_DATE - 1)")
                .param("id", driver).param("name", "Kofi Driver " + tag).param("no", "DL-" + tag).update();
        List<HseDashboard.Paper> due = as(OFFICER, dashboard::papers);
        assertThat(due).anySatisfy(p -> {
            assertThat(p.holderId()).isEqualTo(truck);
            assertThat(p.paper()).isEqualTo("ROADWORTHY");
            assertThat(p.daysLeft()).isEqualTo(12);
        });
        assertThat(due).noneMatch(p -> p.holderId().equals(truck) && p.paper().equals("INSURANCE"));
        assertThat(due).noneMatch(p -> p.holderId().equals(retired));
        assertThat(due).anySatisfy(p -> {
            assertThat(p.holderId()).isEqualTo(driver);
            assertThat(p.paper()).isEqualTo("LICENCE");
            assertThat(p.daysLeft()).isEqualTo(-1);
        });
        assertThat(((Number) as(OFFICER, dashboard::summary).get("papersDue")).intValue()).isPositive();
        assertThat((List<?>) as(OFFICER, dashboard::overview).get("papers")).isNotEmpty();

        when(staff.withRole(Roles.HSE_OFFICER)).thenReturn(List.of(member("t-hse", "Esi Quaye", "hse.officer@example.test")));
        when(staff.withRole(Roles.HSE_MANAGER)).thenReturn(List.of(member("t-hsemanager", "Kweku Annan", "hse.manager@example.test")));
        List<HseDashboard.Paper> mine = due.stream().filter(p -> p.holderId().equals(truck) || p.holderId().equals(driver)).toList();
        assertThat(escalation.paperAlerts(mine)).isEqualTo(2);
        escalation.paperAlerts(mine);
        assertThat(jdbc.sql("SELECT count(*) FROM notifications.outbox WHERE related_id IN (:ids)").param("ids", List.of(truck, driver))
                .query(Long.class).single()).isEqualTo(4);
    }

    @Test
    void trainingKeepsWhoAttendedHowAndAToolboxTalksTasksWithTheirHazards() {
        String tag = UUID.randomUUID().toString().substring(0, 8);
        when(directory.person("EMPLOYEE", "7")).thenReturn(java.util.Optional.of(new HrDirectory.Person("7", "Ama Serwaa " + tag, null, null, null,
                "Packing", null)));
        var induction = as(OFFICER, () -> monitoring.addTraining(new Monitoring.TrainingInput("INDUCTION", "Site induction " + tag, LocalDate.now(),
                "Esi Quaye", 50, null, null, "CLASSROOM", List.of(new Monitoring.Attendee("7", null, null), new Monitoring.Attendee(null, "Kofi Mensah " + tag,
                "Maintenance"), new Monitoring.Attendee(null, "kofi mensah " + tag, null)), null)));
        assertThat(induction.method()).isEqualTo("CLASSROOM");
        assertThat(induction.attendees()).isEqualTo(2);
        assertThat(induction.named()).isEqualTo(2);
        assertRule(() -> as(OFFICER, () -> monitoring.addTraining(new Monitoring.TrainingInput("INDUCTION", "Induction", LocalDate.now(), "Esi Quaye",
                10, null, null, "BY_POST", null, null))), "BAD_CHOICE");
        assertRule(() -> as(OFFICER, () -> monitoring.addTraining(new Monitoring.TrainingInput("TOOLBOX_TALK", "Silo cleaning", LocalDate.now(),
                "Esi Quaye", 8, null, null, "BRIEFING", null, null))), "TASKS_REQUIRED");
        var talk = as(OFFICER, () -> monitoring.addTraining(new Monitoring.TrainingInput("TOOLBOX_TALK", "Silo cleaning " + tag, LocalDate.now(),
                "Esi Quaye", 8, null, List.of("PRODUCTION"), "BRIEFING", null, List.of(
                new Monitoring.ToolboxTask("Enter the silo", "Engulfment, low oxygen", "Gas test, harness and standby man"),
                new Monitoring.ToolboxTask("Knock down build-up", "Falling material", "Work from the top, never below")))));
        assertThat(talk.tasks()).isEqualTo(2);
        @SuppressWarnings("unchecked")
        List<Monitoring.ToolboxTask> tasks = (List<Monitoring.ToolboxTask>) as(OFFICER, () -> monitoring.training(talk.id())).get("tasks");
        assertThat(tasks).extracting(Monitoring.ToolboxTask::task).containsExactly("Enter the silo", "Knock down build-up");
        assertThat(as(OFFICER, () -> monitoring.records(tag, 30))).extracting(Monitoring.TrainingRecord::name)
                .containsExactlyInAnyOrder("Ama Serwaa " + tag, "Kofi Mensah " + tag);
        assertThat(as(OFFICER, () -> monitoring.records("Ama Serwaa " + tag, 30))).singleElement()
                .satisfies(r -> {
                    assertThat(r.department()).isEqualTo("Packing");
                    assertThat(r.kind()).isEqualTo("INDUCTION");
                    assertThat(r.method()).isEqualTo("CLASSROOM");
                });
    }

    @Test
    void thePersonIsPickedFromStaffClientsOrVisitorsAndHseSeesHowToReachThem() {
        OffsetDateTime now = OffsetDateTime.now();
        when(directory.person("EMPLOYEE", "41")).thenReturn(java.util.Optional.of(new HrDirectory.Person("41", "Kojo Mensah", "024 555 0101",
                "kojo@example.test", null, "Packing", "Ama Mensah, wife, 024 555 0102")));
        var injury = as(GATE, () -> incidents.report(new Incidents.IncidentInput(null, now, "Packing house", "Hand caught in the bagger", null,
                "A typed name", "EMPLOYEE", null, null, "PRODUCTION", null, null, null, List.of("FIRST_AID"), null, null, "41", null, null)));
        assertThat(injury.personName()).isEqualTo("Kojo Mensah");
        assertThat(injury.personPhone()).isEqualTo("024 555 0101");
        assertThat(injury.personEmail()).isEqualTo("kojo@example.test");
        assertThat(injury.personDepartment()).isEqualTo("Packing");
        assertThat(injury.personEmergency()).isEqualTo("Ama Mensah, wife, 024 555 0102");
        assertRule(() -> as(GATE, () -> incidents.report(new Incidents.IncidentInput(null, now, "Packing house", "Hand caught in the bagger", null,
                null, "EMPLOYEE", null, null, "PRODUCTION", null, null, null, List.of("FIRST_AID"), null, null, "999", null, null))), "BAD_PERSON");
        var contractor = as(GATE, () -> incidents.report(new Incidents.IncidentInput(null, now, "Kiln platform", "Cut his hand on a sheet", null,
                "Yaw Asare", "CONTRACTOR", null, null, "MAINTENANCE", null, null, null, List.of("FIRST_AID"), null, null, null, "020 111 2222",
                "Volta Electrical Ltd")));
        assertThat(contractor.personName()).isEqualTo("Yaw Asare");
        assertThat(contractor.personPhone()).isEqualTo("020 111 2222");
        assertThat(contractor.personCompany()).isEqualTo("Volta Electrical Ltd");
        assertRule(() -> as(GATE, () -> incidents.report(new Incidents.IncidentInput(null, now, "Kiln platform", "Cut his hand on a sheet", null,
                "Yaw Asare", "THIRD_PARTY", null, null, "MAINTENANCE", null, null, null, List.of("FIRST_AID"), null, null, null, null, null))), "BAD_CHOICE");
    }

    @Test
    void aMajorIncidentGoesOutsideOnlyThroughTheGeneralManagerAndItsDepartmentHeadReviewsIt() {
        CurrentUser gm = person("t-gm", "Kwame Asante", Roles.GENERAL_MANAGER);
        CurrentUser quality = person("t-quality", "Yaw Boateng", Roles.QUALITY_MANAGER);
        OffsetDateTime now = OffsetDateTime.now();
        var fire = as(OFFICER, () -> incidents.record(new Incidents.IncidentInput(null, now.minusHours(1), "Coal mill", "Fire in the coal mill bag filter",
                "Put out by the crew", null, null, null, null, "PRODUCTION", null, null, null, List.of("FIRE"), null, null, null, null, null)));
        assertThat(fire.classLevel()).isEqualTo(2);
        assertRule(() -> as(gm, () -> incidents.notice(fire.id(), new Incidents.NoticeInput("GNFS", LocalDate.now(), null))), "NOT_EXTERNAL");
        assertRule(() -> as(OFFICER, () -> incidents.potential(fire.id(), "CATASTROPHIC")), "BAD_CHOICE");
        assertThat(as(OFFICER, () -> incidents.potential(fire.id(), "MAJOR")).classLevel()).isEqualTo(5);
        assertRule(() -> as(MANAGER, () -> incidents.notice(fire.id(), new Incidents.NoticeInput("GNFS", LocalDate.now(), null))), "FORBIDDEN");
        assertRule(() -> as(gm, () -> incidents.notice(fire.id(), new Incidents.NoticeInput("GNFS", LocalDate.now().plusDays(1), null))), "BAD_DATE");
        assertRule(() -> as(gm, () -> incidents.notice(fire.id(), new Incidents.NoticeInput("EPA", LocalDate.now(), null))), "BAD_CHOICE");
        var gnfs = as(gm, () -> incidents.notice(fire.id(), new Incidents.NoticeInput("GNFS", LocalDate.now(), "GNFS/TEMA/26/31")));
        assertThat(gnfs.recordedName()).isEqualTo("Kwame Asante");
        assertRule(() -> as(gm, () -> incidents.notice(fire.id(), new Incidents.NoticeInput("GNFS", LocalDate.now(), null))), "ALREADY_NOTIFIED");
        as(gm, () -> incidents.notice(fire.id(), new Incidents.NoticeInput("DFI", LocalDate.now(), null)));
        assertThat(incidents.get(fire.id()).notices()).isEqualTo(2);
        assertThat((List<?>) as(OFFICER, () -> incidents.detail(fire.id())).get("notices")).hasSize(2);
        assertThatThrownBy(() -> jdbc.sql("DELETE FROM hse.incident_notices WHERE incident_id = :id").param("id", fire.id()).update())
                .hasMessageContaining("never changed or deleted");

        assertThat(as(SUPERVISOR, incidents::forMyReview)).extracting(Incidents.IncidentView::id).contains(fire.id());
        assertThat(as(quality, incidents::forMyReview)).extracting(Incidents.IncidentView::id).doesNotContain(fire.id());
        assertThatThrownBy(() -> as(quality, () -> incidents.forReview(fire.id()))).isInstanceOf(NotFoundException.class);
        assertThat(as(SUPERVISOR, () -> incidents.comment(fire.id(), "The filter bags were due for a change.")).authorRole()).isEqualTo("Department head");
        assertRule(() -> as(quality, () -> incidents.comment(fire.id(), "Not my department")), "FORBIDDEN");
        assertRule(() -> as(quality, () -> incidents.submitReview(fire.id(), "Reviewed")), "FORBIDDEN");
        var reviewed = as(SUPERVISOR, () -> incidents.submitReview(fire.id(), "Bag change moved to weekly; the crew was briefed."));
        assertThat(reviewed.headReviewName()).isEqualTo("Akosua Darko");
        assertThat(reviewed.headReviewAt()).isNotNull();
        assertRule(() -> as(SUPERVISOR, () -> incidents.submitReview(fire.id(), "Again")), "ALREADY_REVIEWED");
        var office = as(GATE, () -> incidents.report(new Incidents.IncidentInput(null, now, "Accounts office", "Loose carpet by the door",
                null, null, null, null, null, "OFFICES", null, null, null, List.of("OBSERVATION"), null, null, null, null, null)));
        assertThat(as(MANAGER, incidents::forMyReview)).extracting(Incidents.IncidentView::id).contains(office.id());
        assertThat(as(SUPERVISOR, incidents::forMyReview)).extracting(Incidents.IncidentView::id).doesNotContain(office.id());
    }

    @Test
    void aReportCarriesEveryKindTickedTheMostSeriousIsItsClassAndCorrectionsAreComments() {
        OffsetDateTime now = OffsetDateTime.now();
        assertRule(() -> as(GATE, () -> incidents.report(new Incidents.IncidentInput(null, now, "Kiln platform", "Slipped on the ladder and the drum spilled",
                null, "Kofi Boakye", "EMPLOYEE", null, null, null, null, null, null, List.of("FIRST_AID", "ENVIRONMENTAL"), null, null, null, null, null))), "BAD_CHOICE");
        assertRule(() -> as(GATE, () -> incidents.report(new Incidents.IncidentInput(null, now, "Kiln platform", "Slipped on the ladder and the drum spilled",
                null, "Kofi Boakye", "EMPLOYEE", null, null, "PRODUCTION", null, null, null, List.of("LOST_TIME"), null, null, null, null, null))), "BAD_CHOICE");
        var report = as(GATE, () -> incidents.report(new Incidents.IncidentInput(null, now, "Kiln platform", "Slipped on the ladder and the drum spilled",
                null, "Kofi Boakye", "EMPLOYEE", null, null, "PRODUCTION", null, null, null, List.of("OTHER", "FIRST_AID", "ENVIRONMENTAL", "FIRST_AID"),
                null, null, null, null, null)));
        assertThat(report.kind()).isEqualTo("ENVIRONMENTAL");
        assertThat(report.kinds()).containsExactly("ENVIRONMENTAL", "FIRST_AID", "OTHER");
        assertThat(report.department()).isEqualTo("PRODUCTION");
        assertThat(as(OFFICER, () -> incidents.list("ALL", "FIRST_AID", 30))).extracting(Incidents.IncidentView::id).contains(report.id());

        var restricted = as(OFFICER, () -> incidents.record(new Incidents.IncidentInput(null, now.minusHours(2), "Packing house",
                "Strained his back lifting bags", "Rested in the clinic", "Ama Owusu", "EMPLOYEE", null, null, "PRODUCTION", null, null, null,
                List.of("NEAR_MISS", "RESTRICTED_WORK"), new BigDecimal("16"), LocalDate.now().plusDays(14), null, null, null)));
        assertThat(restricted.kind()).isEqualTo("RESTRICTED_WORK");
        assertThat(restricted.hoursOff()).isEqualByComparingTo("16");
        assertThat(restricted.monitoringUntil()).isEqualTo(LocalDate.now().plusDays(14));
        var later = as(OFFICER, () -> incidents.caseDetails(restricted.id(), new Incidents.CaseInput(null, new BigDecimal("24.5"), LocalDate.now().plusDays(21))));
        assertThat(later.hoursOff()).isEqualByComparingTo("24.5");
        assertThat(later.monitoringUntil()).isEqualTo(LocalDate.now().plusDays(21));
        assertRule(() -> as(OFFICER, () -> incidents.caseDetails(restricted.id(), new Incidents.CaseInput(null, new BigDecimal("2000.5"), null))), "BAD_NUMBER");
        assertRule(() -> as(OFFICER, () -> incidents.caseDetails(report.id(), new Incidents.CaseInput(2, null, null))), "NO_CASE_DETAILS");

        assertRule(() -> as(OFFICER, () -> incidents.investigator(report.id(), "Esi Quaye")), "NOT_INVESTIGATING");
        assertThat(as(OFFICER, () -> incidents.investigate(report.id(), "Kweku Annan")).investigatorName()).isEqualTo("Kweku Annan");
        assertThat(as(OFFICER, () -> incidents.investigator(report.id(), "Esi Quaye")).investigatorName()).isEqualTo("Esi Quaye");
        assertThat(as(OFFICER, () -> incidents.investigate(restricted.id(), null)).investigatorName()).isEqualTo("Esi Quaye");

        var note = as(MANAGER, () -> incidents.comment(report.id(), "The drum was not strapped: check the store rules."));
        assertThat(note.authorRole()).isEqualTo("HSE manager");
        assertThat(note.authorName()).isEqualTo("Kweku Annan");
        assertRule(() -> as(GATE, () -> incidents.comment(report.id(), "I saw it too")), "FORBIDDEN");
        assertRule(() -> as(MANAGER, () -> incidents.comment(report.id(), " ")), "REQUIRED");
        var gm = person("t-gm", "Kwame Asante", Roles.GENERAL_MANAGER);
        assertThat(as(gm, () -> incidents.comment(report.id(), "Noted: keep me posted.")).authorRole()).isEqualTo("General manager");
        assertThat((List<?>) as(OFFICER, () -> incidents.detail(report.id())).get("comments")).hasSize(2);
        assertThat(incidents.get(report.id()).comments()).isEqualTo(2);
        assertThatThrownBy(() -> jdbc.sql("UPDATE hse.incident_comments SET body = 'Changed' WHERE id = :id").param("id", note.id()).update())
                .hasMessageContaining("never changed or deleted");
    }

    @Test
    void dangerIsEscalatedAtOnceWorkStopsAndADepartmentDoesItsOwnActionUntilHseFindsItWorked() {
        when(staff.withRole(Roles.HSE_MANAGER)).thenReturn(List.of(member("t-hsemanager", "Kweku Annan", "hse.manager@example.test")));
        when(staff.withRole(Roles.HSE_OFFICER)).thenReturn(List.of(member("t-hse", "Esi Quaye", "hse.officer@example.test")));
        when(staff.withRole(Roles.QUALITY_MANAGER)).thenReturn(List.of(member("t-quality", "Yaw Boateng", "lab.manager@example.test")));
        when(staff.withRole(Roles.OPERATIONS_SUPERVISOR)).thenReturn(List.of(member("t-supervisor", "Akosua Darko", "supervisor@example.test")));
        when(staff.withRole(Roles.EXECUTIVE)).thenReturn(List.of(member("t-exec", "Nana Mensah", "md@example.test")));
        when(staff.withRole(Roles.GENERAL_MANAGER)).thenReturn(List.of(member("t-gm", "Kwame Asante", "gm@example.test")));
        OffsetDateTime now = OffsetDateTime.now();

        var report = as(LAB, () -> incidents.report(new Incidents.IncidentInput("UNSAFE_EQUIPMENT", now.minusMinutes(5), "Lab crusher room",
                "Crusher guard cracked, fingers can reach the jaws", "Crusher switched off and tagged", null, null, null, null, "LABORATORY", true,
                "MAJOR", true, null, null, null, null, null, null)));
        assertThat(report.dangerNow()).isTrue();
        assertThat(report.potential()).isNull();
        assertThat(report.workStoppedAt()).isNotNull();
        assertThat(report.escalatedAt()).isNotNull();
        List<String> told = told(report.id());
        assertThat(told).contains("hse.manager@example.test", "hse.officer@example.test", "lab.manager@example.test")
                .doesNotContain("supervisor@example.test", "md@example.test", "gm@example.test");
        as(OFFICER, () -> {
            escalation.incident(incidents.get(report.id()));
            return null;
        });
        assertThat(told(report.id())).hasSameSizeAs(told);

        assertRule(() -> as(OFFICER, () -> incidents.stopWork(report.id(), "Stop the crusher")), "ALREADY_STOPPED");
        assertRule(() -> as(OFFICER, () -> incidents.resumeWork(report.id(), "Guard replaced")), "FORBIDDEN");
        assertRule(() -> as(OFFICER, () -> incidents.close(report.id(), new Incidents.CloseInput("Fixed", "Tray dropped on the guard", LESSON))),
                "FORBIDDEN");

        var fix = as(OFFICER, () -> incidents.addAction(new Incidents.ActionInput("INCIDENT", report.id(), "Replace the crusher guard",
                "Lab technician", LocalDate.now().plusDays(3), "HIGH", null)));
        assertThat(fix.department()).isEqualTo("LABORATORY");
        assertThat(as(LAB, incidents::departmentActions)).extracting(Incidents.ActionView::id).contains(fix.id());
        assertThat(as(GATE, incidents::departmentActions)).isEmpty();
        assertRule(() -> as(GATE, () -> incidents.completeAction(fix.id(), "Done")), "FORBIDDEN");
        as(LAB, () -> incidents.completeAction(fix.id(), "New guard fitted by the supplier"));
        var back = as(OFFICER, () -> incidents.verifyAction(fix.id(), new Incidents.VerifyInput(false, "Guard fitted but the interlock is not wired",
                LocalDate.now().plusDays(2))));
        assertThat(back.status()).isEqualTo("OPEN");
        assertThat(back.reworks()).isEqualTo(1);
        assertThat(back.doneBy()).isNull();
        as(LAB, () -> incidents.completeAction(fix.id(), "Interlock wired and tested"));
        assertThat(as(OFFICER, () -> incidents.verifyAction(fix.id(), new Incidents.VerifyInput(true, null, null))).status()).isEqualTo("VERIFIED");

        assertRule(() -> as(MANAGER, () -> incidents.close(report.id(), new Incidents.CloseInput("Fixed", "Tray dropped on the guard", LESSON))),
                "WORK_STOPPED");
        as(MANAGER, () -> incidents.resumeWork(report.id(), "New guard with a wired interlock, tested by the lab"));
        assertThat(as(MANAGER, () -> incidents.close(report.id(), new Incidents.CloseInput("Guard replaced", "Tray dropped on the guard",
                LESSON))).status()).isEqualTo("CLOSED");

        var late = as(OFFICER, () -> incidents.addAction(new Incidents.ActionInput("OTHER", null, "Fit a barrier at the kiln inlet stairs",
                "Maintenance planner", LocalDate.now().plusDays(1), "HIGH", "MAINTENANCE")));
        jdbc.sql("UPDATE hse.actions SET due_on = :due WHERE id = :id").param("due", LocalDate.now().minusDays(8)).param("id", late.id()).update();
        as(OFFICER, escalation::overdueActions);
        assertThat(as(OFFICER, () -> incidents.action(late.id())).escalation()).isEqualTo(2);
        assertThat(told(late.id())).contains("md@example.test", "gm@example.test", "supervisor@example.test", "hse.manager@example.test");
        int sent = told(late.id()).size();
        as(OFFICER, escalation::overdueActions);
        assertThat(told(late.id())).hasSize(sent);

        var lab = as(OFFICER, () -> registers.inspect(new Registers.InspectionInput("LABORATORY", "Main laboratory", LocalDate.now(),
                List.of(new Registers.InspectionItem("Fume cupboard working", true, null)), null)));
        assertThat(lab.kind()).isEqualTo("LABORATORY");
    }

    @Test
    void aPermitIsApprovedByAnotherManagerAndAConfinedSpaceNeedsItsGasTest() {
        OffsetDateTime now = OffsetDateTime.now();
        assertRule(() -> as(OFFICER, () -> permits.request(permit("ELECTRICAL_ISOLATION", now, now.plusHours(4)))), "REQUIRED");
        assertRule(() -> as(OFFICER, () -> permits.request(permit("HOT_WORK", now, now.plusHours(30)))), "BAD_DATE");
        var permit = as(MANAGER, () -> permits.request(permit("CONFINED_SPACE", now, now.plusHours(8))));
        assertThat(permit.state()).isEqualTo("REQUESTED");
        assertRule(() -> as(MANAGER, () -> permits.approve(permit.id(), null)), "OWN_REQUEST");
        assertRule(() -> as(OFFICER, () -> permits.approve(permit.id(), null)), "NOT_APPROVER");
        assertRule(() -> as(OTHER_MANAGER, () -> permits.approve(permit.id(), null)), "GAS_TEST_REQUIRED");
        var approved = as(OTHER_MANAGER, () -> permits.approve(permit.id(), new Permits.PermitDecisionInput(null, "O2 20.9%, LEL 0%, CO 0 ppm, H2S 0 ppm")));
        assertThat(approved.status()).isEqualTo("APPROVED");
        assertThat(approved.state()).isEqualTo("LIVE");
        assertRule(() -> as(OTHER_MANAGER, () -> permits.reject(permit.id(), new Permits.PermitDecisionInput("Too late", null))), "WRONG_STATUS");
        var closed = as(OFFICER, () -> permits.close(permit.id(), "Work done, manhole closed, area safe"));
        assertThat(closed.status()).isEqualTo("CLOSED");
    }

    @Test
    void anExternalContractorsPermitWaitsForTheirDocumentsAndKeepsItsStepsInOrder() {
        OffsetDateTime now = OffsetDateTime.now();
        List<String> steps = List.of("Switch off the feeder at MCC 3", "Lock out and tag the breaker", "Try out: press start and confirm nothing runs");
        assertRule(() -> as(OFFICER, () -> permits.request(new Permits.PermitInput("ELECTRICAL_ISOLATION", "Raw mill feeder", "Replace the feeder motor",
                "Volta Electrical crew", "Isolate, lock, tag and try out", "MCC 3 breaker 12, lock 7", null, now, now.plusHours(6), steps, "EXTERNAL", null))),
                "REQUIRED");
        assertRule(() -> as(OFFICER, () -> permits.request(new Permits.PermitInput("ELECTRICAL_ISOLATION", "Raw mill feeder", "Replace the feeder motor",
                "Volta Electrical crew", "Isolate, lock, tag and try out", "MCC 3 breaker 12, lock 7", null, now, now.plusHours(6),
                java.util.Collections.nCopies(31, "A step"), "OUR_STAFF", null))), "TOO_MANY_STEPS");
        var permit = as(OFFICER, () -> permits.request(new Permits.PermitInput("ELECTRICAL_ISOLATION", "Raw mill feeder", "Replace the feeder motor",
                "Volta Electrical crew", "Isolate, lock, tag and try out", "MCC 3 breaker 12, lock 7", null, now, now.plusHours(6),
                List.of("  Switch off the feeder at MCC 3 ", "", "Lock out and tag the breaker", "Try out: press start and confirm nothing runs"),
                "EXTERNAL", "Volta Electrical Ltd")));
        assertThat(permit.scope()).isEqualTo("EXTERNAL");
        assertThat(permit.contractor()).isEqualTo("Volta Electrical Ltd");
        assertThat(permit.stepCount()).isEqualTo(3);
        assertThat(permits.steps(permit.id())).containsExactlyElementsOf(steps);
        assertRule(() -> as(MANAGER, () -> permits.approve(permit.id(), null)), "DOCUMENTS_REQUIRED");
        as(OFFICER, () -> files.upload("PERMIT", permit.id(), new MockMultipartFile("file", "method-statement.pdf", "application/pdf",
                "%PDF-1.4\n%method statement\n".getBytes())));
        assertThat(as(MANAGER, () -> permits.approve(permit.id(), null)).status()).isEqualTo("APPROVED");
        var ours = as(OFFICER, () -> permits.request(permit("HOT_WORK", now, now.plusHours(2))));
        assertThat(ours.scope()).isEqualTo("OUR_STAFF");
        assertThat(ours.contractor()).isNull();
        assertThat(permits.steps(ours.id())).isEmpty();
    }

    @Test
    void lawsStandardsAndTrainingsBelongToTheirDepartmentsOrToAll() {
        String tag = UUID.randomUUID().toString().substring(0, 8);
        var lab = as(OFFICER, () -> monitoring.addStandard(new Monitoring.StandardInput("Lab Act " + tag, "Laboratory safety code", "EPA",
                "Fume cupboards tested yearly", null, null, null, null, null, List.of("LABORATORY"))));
        var everyone = as(OFFICER, () -> monitoring.addStandard(new Monitoring.StandardInput("Labour Act " + tag, "Labour Act 2003 (Act 651)",
                "Labour Department", "Report accidents within seven days", null, null, null, null, null, null)));
        var allTicked = as(OFFICER, () -> monitoring.addStandard(new Monitoring.StandardInput("Factories Act " + tag, "Factories, Offices and Shops Act",
                "DFI", "Register the premises", null, null, null, null, null, List.of("PRODUCTION", "LABORATORY", "MAINTENANCE", "WAREHOUSE",
                "WEIGHBRIDGE_GATE", "FLEET", "OFFICES"))));
        assertThat(lab.departments()).containsExactly("LABORATORY");
        assertThat(everyone.departments()).isEmpty();
        assertThat(allTicked.departments()).isEmpty();
        assertRule(() -> as(OFFICER, () -> monitoring.addStandard(new Monitoring.StandardInput("Bad Act " + tag, "Bad", "X", "Something",
                null, null, null, null, null, List.of("KITCHEN")))), "BAD_CHOICE");
        assertThat(as(OFFICER, () -> monitoring.standards("LABORATORY"))).extracting(Monitoring.StandardView::id).contains(lab.id(), everyone.id());
        assertThat(as(OFFICER, () -> monitoring.standards("FLEET"))).extracting(Monitoring.StandardView::id).contains(everyone.id())
                .doesNotContain(lab.id());
        var moved = as(OFFICER, () -> monitoring.assess(lab.id(), new Monitoring.StandardInput(null, null, null, null, "Tested in March", "COMPLIANT",
                null, null, null, List.of("LABORATORY", "MAINTENANCE"))));
        assertThat(moved.departments()).containsExactly("LABORATORY", "MAINTENANCE");
        assertThat(as(OFFICER, () -> monitoring.assess(lab.id(), new Monitoring.StandardInput(null, null, null, null, null, "COMPLIANT", null, null,
                null, null))).departments()).containsExactly("LABORATORY", "MAINTENANCE");

        var drill = as(OFFICER, () -> monitoring.addTraining(new Monitoring.TrainingInput("FIRE_DRILL", "Packing house evacuation " + tag,
                LocalDate.now(), "Esi Quaye", 24, null, List.of("WAREHOUSE", "PRODUCTION"), null, null, null)));
        assertThat(drill.departments()).containsExactly("PRODUCTION", "WAREHOUSE");
        assertThat(as(OFFICER, () -> monitoring.trainings(30, "WAREHOUSE"))).extracting(Monitoring.TrainingView::id).contains(drill.id());
        assertThat(as(OFFICER, () -> monitoring.trainings(30, "OFFICES"))).extracting(Monitoring.TrainingView::id).doesNotContain(drill.id());
    }

    @Test
    void hazardsInspectionsReadingsAndTheLostTimeRate() {
        assertRule(() -> as(OFFICER, () -> registers.addRisk(risk(3, 3, 4, 4))), "RESIDUAL_HIGHER");
        var risk = as(OFFICER, () -> registers.addRisk(risk(4, 5, 2, 5)));
        assertThat(risk.score()).isEqualTo(20);
        assertThat(risk.rating()).isEqualTo("EXTREME");
        assertThat(risk.aspect()).isEqualTo("SAFETY");
        assertThat(risk.occasion()).isEqualTo("NON_ROUTINE");
        assertThat(risk.residualRating()).isEqualTo("HIGH");
        var retired = as(OFFICER, () -> registers.retireRisk(risk.id(), "Conveyor replaced by an enclosed one"));
        assertThat(retired.status()).isEqualTo("RETIRED");

        assertRule(() -> as(OFFICER, () -> registers.inspect(inspection(List.of(new Registers.InspectionItem("Hard hats worn", false, null))))), "REQUIRED");
        var inspection = as(OFFICER, () -> registers.inspect(inspection(List.of(new Registers.InspectionItem("Hard hats worn", true, null),
                new Registers.InspectionItem("Safety boots worn", false, "Two loaders in sandals")))));
        assertThat(inspection.checked()).isEqualTo(2);
        assertThat(inspection.failed()).isEqualTo(1);
        assertThat((List<?>) as(OFFICER, () -> registers.inspectionDetail(inspection.id())).get("items")).hasSize(2);

        BigDecimal limit = as(OFFICER, monitoring::limits).stream().filter(l -> l.parameter().equals("PM10")).findFirst().orElseThrow().limitValue();
        var high = as(OFFICER, () -> monitoring.addReading(new Monitoring.ReadingInput("PM10", "North fenceline", OffsetDateTime.now().minusHours(2),
                limit.add(new BigDecimal("25.5")), null)));
        assertThat(high.exceeded()).isTrue();
        assertThat(high.limitValue()).isEqualByComparingTo(limit);
        var low = as(OFFICER, () -> monitoring.addReading(new Monitoring.ReadingInput("PM10", "North fenceline", OffsetDateTime.now().minusHours(1),
                limit.subtract(BigDecimal.ONE), null)));
        assertThat(low.exceeded()).isFalse();
        assertRule(() -> as(OFFICER, () -> monitoring.setLimit("PM10", new Monitoring.EnvLimitInput(new BigDecimal("60"), null, "Permit"))), "FORBIDDEN");

        as(OFFICER, () -> monitoring.setHours(new Monitoring.HoursInput(LocalDate.now(), new BigDecimal("100000"), BigDecimal.ZERO)));
        as(OFFICER, () -> incidents.record(incident("LOST_TIME", OffsetDateTime.now().minusDays(2), "Kwame Asante", "CONTRACTOR", 1)));
        @SuppressWarnings("unchecked")
        Map<String, Object> rates = (Map<String, Object>) as(OFFICER, dashboard::overview).get("rates");
        assertThat((BigDecimal) rates.get("ltifr")).isNotNull().isPositive();
        assertThat(as(OFFICER, dashboard::overview).get("daysWithoutLti")).isNotNull();

        String reference = "Test Act " + UUID.randomUUID().toString().substring(0, 8);
        var act = new Monitoring.StandardInput(reference, "A test act", "Test authority", "Keep a register", null, null, null, null, null, null);
        var added = as(OFFICER, () -> monitoring.addStandard(act));
        assertRule(() -> as(OFFICER, () -> { monitoring.removeStandard(added.id(), " "); return null; }), "REQUIRED");
        as(OFFICER, () -> { monitoring.removeStandard(added.id(), "Entered by mistake"); return null; });
        assertThat(as(OFFICER, () -> monitoring.standards(null))).noneMatch(x -> x.id().equals(added.id()));
        assertThatThrownBy(() -> as(OFFICER, () -> { monitoring.removeStandard(added.id(), "Again"); return null; }))
                .isInstanceOf(NotFoundException.class);
        assertThat(jdbc.sql("SELECT remove_reason FROM hse.standards WHERE id = :id").param("id", added.id()).query(String.class).single())
                .isEqualTo("Entered by mistake");
        assertThat(as(OFFICER, () -> monitoring.addStandard(act)).reference()).isEqualTo(reference);
    }

    @Test
    void groundwaterIsCheckedAgainstTheRangeHseSetsAndASpillGoesInTheRegister() {
        String tag = UUID.randomUUID().toString().substring(0, 6);
        assertRule(() -> as(OFFICER, () -> monitoring.setLimit("GW_PH", new Monitoring.EnvLimitInput(new BigDecimal("8.5"), new BigDecimal("6.5"),
                "Ghana EPA"))), "FORBIDDEN");
        assertRule(() -> as(MANAGER, () -> monitoring.setLimit("GW_PH", new Monitoring.EnvLimitInput(new BigDecimal("6.5"), new BigDecimal("8.5"),
                "Ghana EPA"))), "BAD_RANGE");
        var ph = as(MANAGER, () -> monitoring.setLimit("GW_PH", new Monitoring.EnvLimitInput(new BigDecimal("8.5"), new BigDecimal("6.5"),
                "Ghana EPA groundwater guideline")));
        assertThat(ph.medium()).isEqualTo("GROUNDWATER");
        assertThat(ph.limitMin()).isEqualByComparingTo("6.5");
        var acid = as(OFFICER, () -> monitoring.addReading(new Monitoring.ReadingInput("GW_PH", "Borehole " + tag, OffsetDateTime.now().minusHours(3),
                new BigDecimal("5.9"), null)));
        var fine = as(OFFICER, () -> monitoring.addReading(new Monitoring.ReadingInput("GW_PH", "Borehole " + tag, OffsetDateTime.now().minusHours(2),
                new BigDecimal("7.2"), null)));
        assertThat(acid.exceeded()).isTrue();
        assertThat(acid.limitMin()).isEqualByComparingTo("6.5");
        assertThat(fine.exceeded()).isFalse();
        var nitrate = as(OFFICER, () -> monitoring.addReading(new Monitoring.ReadingInput("GW_NITRATE", "Borehole " + tag,
                OffsetDateTime.now().minusHours(1), new BigDecimal("80"), null)));
        assertThat(nitrate.limitValue()).isNull();
        assertThat(nitrate.exceeded()).isFalse();
        assertThat(as(OFFICER, () -> monitoring.readings(null, true, 1))).extracting(Monitoring.ReadingView::id).contains(acid.id(), fine.id());
        assertThat(as(OFFICER, () -> monitoring.readings(null, true, 1))).allMatch(r -> r.medium().equals("GROUNDWATER"));
        assertThat(as(OFFICER, () -> monitoring.readings(null, false, 1))).extracting(Monitoring.ReadingView::id).doesNotContain(acid.id());

        var input = new Spills.SpillInput(OffsetDateTime.now().minusHours(1), "Diesel bay " + tag, "DIESEL", new BigDecimal("40"), "LITRE",
                "Hose split at the coupling", "Sand and absorbent pads, then to the waste contractor", true, false);
        assertRule(() -> as(GATE, () -> spills.record(input)), "FORBIDDEN");
        assertRule(() -> as(OFFICER, () -> spills.record(new Spills.SpillInput(input.occurredAt(), input.location(), "DIESEL", new BigDecimal("40"),
                null, null, input.cleanup(), false, false))), "REQUIRED");
        assertRule(() -> as(OFFICER, () -> spills.record(new Spills.SpillInput(OffsetDateTime.now().plusHours(2), input.location(), "DIESEL", null,
                null, null, input.cleanup(), false, false))), "BAD_DATE");
        var spill = as(OFFICER, () -> spills.record(input));
        assertThat(spill.spillNo()).startsWith("SPL-");
        assertThat(spill.reachedWater()).isTrue();
        assertThat(as(OFFICER, () -> spills.list(null, null))).extracting(Spills.SpillView::id).contains(spill.id());
        assertRule(() -> as(OFFICER, () -> spills.list(clock.today(), clock.today().minusDays(1))), "BAD_DATE");
    }

    @Test
    void logisticsBookAWasteTruckTheWeighbridgeWeighsItAndTheReportCarriesItsNetWeight() throws Exception {
        String tag = UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        LocalDate today = clock.today();
        var booking = new WasteLoads.Booking("INDUSTRIAL", "Spent refractory bricks " + tag, today, "CONTRACTOR", null, "gr  2231-" + tag.substring(0, 2),
                "Zoomlion Ghana", "Kojo Mensah", "Kpone landfill", null);
        assertRule(() -> as(OFFICER, () -> waste.book(booking)), "FORBIDDEN");
        assertRule(() -> as(LOGISTICS, () -> waste.book(new WasteLoads.Booking("INDUSTRIAL", booking.description(), today.minusDays(1), "CONTRACTOR",
                null, "GR 2231", "Zoomlion Ghana", null, "Kpone landfill", null))), "BAD_DATE");
        assertRule(() -> as(LOGISTICS, () -> waste.book(new WasteLoads.Booking("INDUSTRIAL", booking.description(), today, "CONTRACTOR",
                null, "GR 2231", null, null, "Kpone landfill", null))), "REQUIRED");
        var load = as(LOGISTICS, () -> waste.book(booking));
        assertThat(load.status()).isEqualTo("BOOKED");
        assertThat(load.loadNo()).startsWith("WST-");
        assertThat(load.vehicleReg()).isEqualTo("GR 2231-" + tag.substring(0, 2));

        assertRule(() -> as(LOGISTICS, () -> waste.weighIn(load.id(), new WasteLoads.Weight(new BigDecimal("9120")))), "FORBIDDEN");
        assertRule(() -> as(GATE, () -> waste.weighOut(load.id(), new WasteLoads.Weight(new BigDecimal("15000")))), "BAD_STATUS");
        assertThat(as(GATE, () -> waste.list(null, null, "OPEN"))).extracting(WasteLoads.LoadView::id).contains(load.id());
        var in = as(GATE, () -> waste.weighIn(load.id(), new WasteLoads.Weight(new BigDecimal("9120"))));
        assertThat(in.status()).isEqualTo("WEIGHED_IN");
        assertThat(in.weighedInName()).isEqualTo("Kofi Boakye");
        assertRule(() -> as(LOGISTICS, () -> waste.cancel(load.id(), "Changed plans")), "BAD_STATUS");
        assertRule(() -> as(GATE, () -> waste.weighOut(load.id(), new WasteLoads.Weight(new BigDecimal("9000")))), "BAD_WEIGHT");
        var out = as(GATE, () -> waste.weighOut(load.id(), new WasteLoads.Weight(new BigDecimal("15360.5"))));
        assertThat(out.status()).isEqualTo("DONE");
        assertThat(out.netKg()).isEqualByComparingTo("6240.5");
        assertThat(as(GATE, () -> waste.list(null, null, "OPEN"))).extracting(WasteLoads.LoadView::id).doesNotContain(load.id());
        assertThat(as(OFFICER, () -> waste.list(null, null, null))).extracting(WasteLoads.LoadView::id).contains(load.id());

        UUID truck = UUID.randomUUID();
        UUID broken = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO fleet.vehicles (id, fleet_no, reg_no, kind, capacity_t, status)
                VALUES (:id, :fleet, :reg, 'TIPPER', 30, 'AVAILABLE'), (:broken, :fleet2, :reg2, 'TIPPER', 30, 'BROKEN_DOWN')
                """).param("id", truck).param("fleet", "W-" + tag).param("reg", "GW " + tag).param("broken", broken).param("fleet2", "B-" + tag)
                .param("reg2", "GB " + tag).update();
        assertRule(() -> as(LOGISTICS, () -> waste.book(new WasteLoads.Booking("OFFICE", "Paper and canteen waste " + tag, today, "COMPANY", broken,
                null, null, null, "Municipal dump", null))), "TRUCK_UNAVAILABLE");
        var office = as(LOGISTICS, () -> waste.book(new WasteLoads.Booking("OFFICE", "Paper and canteen waste " + tag, today.plusDays(2), "COMPANY",
                truck, "IGNORED", "Ignored", null, "Municipal dump", null)));
        assertThat(office.vehicleReg()).isEqualTo("GW " + tag);
        assertThat(office.contractor()).isNull();
        var cancelled = as(LOGISTICS, () -> waste.cancel(office.id(), "Truck needed for clinker"));
        assertThat(cancelled.status()).isEqualTo("CANCELLED");
        assertThat(as(GATE, waste::trucks)).extracting(WasteLoads.TruckOption::id).contains(truck, broken);
        var lastWeek = as(OFFICER, () -> waste.record(new WasteLoads.Recorded("INDUSTRIAL", "Kiln dust bags " + tag, today.minusDays(6), "COMPANY",
                broken, null, null, null, "Kpone landfill", new BigDecimal("2150"), null)));
        assertThat(lastWeek.vehicleReg()).isEqualTo("GB " + tag);

        var recorded = new WasteLoads.Recorded("OFFICE", "Office bins " + tag, today, "CONTRACTOR", null, "GT 455-23", "City Waste", null,
                "Kpone landfill", new BigDecimal("320"), "Ticket 8812");
        assertRule(() -> as(LOGISTICS, () -> waste.record(recorded)), "FORBIDDEN");
        var bins = as(OFFICER, () -> waste.record(recorded));
        assertThat(bins.status()).isEqualTo("RECORDED");
        assertThat(bins.netKg()).isEqualByComparingTo("320");
        assertThat(as(OFFICER, () -> waste.excel(null, null)).body()).isNotEmpty();

        var spill = as(OFFICER, () -> spills.record(new Spills.SpillInput(OffsetDateTime.now().minusMinutes(30), "Packing house " + tag, "CEMENT", null,
                null, null, "Swept and returned to the silo", false, false)));
        var book = as(OFFICER, () -> environment.excel(today.minusDays(7), today));
        assertThat(book.fileName()).startsWith("environment-report-");
        try (var wb = new org.apache.poi.xssf.usermodel.XSSFWorkbook(new java.io.ByteArrayInputStream(book.body()))) {
            assertThat(List.of(wb.getSheetName(0), wb.getSheetName(1), wb.getSheetName(2), wb.getSheetName(3), wb.getSheetName(4)))
                    .containsExactly("Summary", "Measures", "Readings", "Spills", "Waste");
        }
        byte[] pdf = as(OFFICER, () -> environment.pdf(today.minusDays(7), today));
        try (var doc = org.apache.pdfbox.Loader.loadPDF(pdf)) {
            String text = new org.apache.pdfbox.text.PDFTextStripper().getText(doc);
            assertThat(text).contains("Environment report").contains(spill.spillNo()).contains(load.loadNo()).contains(bins.loadNo())
                    .doesNotContain(office.loadNo());
        }
    }

    @Test
    void onlyARealPdfOrPhotoIsAttachedAndItComesBackAsADownload() {
        var report = as(GATE, () -> incidents.report(new Incidents.IncidentInput("OBSERVATION", OffsetDateTime.now(), "Silo 2 stairs",
                "Loose handrail on the second landing", null, null, null, null, null, "PRODUCTION", null, null, null, null, null, null, null, null, null)));
        var fake = new MockMultipartFile("file", "photo.jpg", "image/jpeg", "<script>alert(1)</script>".getBytes());
        assertRule(() -> as(GATE, () -> files.uploadToOwnReport(report.id(), fake)), "FILE_TYPE");
        var pdf = new MockMultipartFile("file", "../../etc/handrail.pdf", "application/pdf", "%PDF-1.4\n%test\n".getBytes());
        var stored = as(GATE, () -> files.uploadToOwnReport(report.id(), pdf));
        assertThat(stored.fileName()).isEqualTo("handrail.pdf");
        assertRule(() -> as(person("t-other", "Ama Serwaa", Roles.WEIGHBRIDGE_OPERATOR), () -> files.uploadToOwnReport(report.id(), pdf)), "NOT_YOURS");
        var download = as(OFFICER, () -> files.download(stored.id()));
        assertThat(download.getHeaders().getFirst("Content-Disposition")).startsWith("attachment");
        assertThat(download.getHeaders().getFirst("X-Content-Type-Options")).isEqualTo("nosniff");
    }

    private static Incidents.IncidentInput incident(String kind, OffsetDateTime at, String person, String type, Integer days) {
        return new Incidents.IncidentInput(kind, at, "Packing house", "Hand caught in the bag conveyor", "First aid given, line stopped", person, type,
                days, null, "PRODUCTION", null, null, null, null, null, null, null, null, null);
    }

    private static Permits.PermitInput permit(String kind, OffsetDateTime from, OffsetDateTime to) {
        return new Permits.PermitInput(kind, "Cement silo 2", "Inspect the silo liner", "Maintenance crew A", "Isolate the feed, ventilate, standby man",
                null, null, from, to, null, null, null);
    }

    private static Registers.RiskInput risk(int l, int s, int rl, int rs) {
        return new Registers.RiskInput("Packing house", "Clearing a jammed bag spout", "Rotating packer", "Crushed hand", l, s,
                "Lockout before clearing, guard on the spout", "ENGINEERING", rl, rs, "Packing supervisor", LocalDate.now().plusMonths(6), "SAFETY",
                "NON_ROUTINE");
    }

    private static Registers.InspectionInput inspection(List<Registers.InspectionItem> items) {
        return new Registers.InspectionInput("PPE", "Packing house", LocalDate.now(), items, null);
    }

    private List<String> told(java.util.UUID id) {
        return jdbc.sql("SELECT recipient FROM notifications.outbox WHERE related_id = :id").param("id", id).query(String.class).list();
    }

    private static StaffApi.Member member(String id, String name, String email) {
        return new StaffApi.Member(id, id, name, email, true);
    }

    static CurrentUser person(String id, String name, String role) {
        Set<String> roles = Set.of(role);
        return new CurrentUser(id, id, name, null, roles, RoleGrants.permissionsFor(roles), Set.of(), null, "test", "2", false);
    }

    private static <T> T as(CurrentUser user, Supplier<T> work) {
        return CurrentUserProvider.runAs(user, work);
    }

    private static void assertRule(Runnable r, String code) {
        assertThatThrownBy(r::run).isInstanceOf(BusinessRuleException.class)
                .satisfies(e -> assertThat(((BusinessRuleException) e).code()).isEqualTo(code));
    }
}
