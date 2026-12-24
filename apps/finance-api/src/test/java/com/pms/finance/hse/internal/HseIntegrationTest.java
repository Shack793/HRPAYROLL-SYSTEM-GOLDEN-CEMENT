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
    static final CurrentUser GATE = person("t-gate", "Kofi Boakye", Roles.WEIGHBRIDGE_OPERATOR);
    static final CurrentUser LAB = person("t-lab", "Efua Sarpong", Roles.LAB_ANALYST);
    static final CurrentUser SUPERVISOR = person("t-supervisor", "Akosua Darko", Roles.OPERATIONS_SUPERVISOR);
    static final String LESSON = "Guards go back on before a line restarts; the packing supervisor checks it";

    @Autowired Incidents incidents;
    @Autowired Permits permits;
    @Autowired Registers registers;
    @Autowired Monitoring monitoring;
    @Autowired HseFiles files;
    @Autowired HseDashboard dashboard;
    @Autowired HseEscalation escalation;
    @Autowired JdbcClient jdbc;
    @Autowired DocumentRegister documents;
    @Autowired HseKpis kpis;
    @Autowired EmergencyContacts contacts;

    @Test
    void everyoneSeesWhoToCallAndOnlyTheHseTeamKeepsTheList() {
        assertThat(as(GATE, () -> contacts.list())).filteredOn(EmergencyContacts.ContactView::service).extracting(EmergencyContacts.ContactView::role)
                .contains("Ghana National Fire Service, Devtraco", "National Ambulance Service, Sege", "Ghana Police Service, Tsopoli");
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
        assertRule(() -> as(MANAGER, () -> incidents.close(injury.id(), new Incidents.CloseInput("Dealt with", "Missing guard", LESSON))),
                "AUTHORITY_REQUIRED");
        assertRule(() -> as(OFFICER, () -> incidents.notifyAuthority(injury.id(), new Incidents.AuthorityInput("Factories Inspectorate",
                LocalDate.now().plusDays(1), null))), "BAD_DATE");
        var told = as(OFFICER, () -> incidents.notifyAuthority(injury.id(), new Incidents.AuthorityInput("Factories Inspectorate", LocalDate.now(),
                "FI/2026/118")));
        assertThat(told.authorityRef()).isEqualTo("FI/2026/118");
        var closed = as(MANAGER, () -> incidents.close(injury.id(), new Incidents.CloseInput("Guard fitted, toolbox talk held", "Missing guard", LESSON)));
        assertThat(closed.status()).isEqualTo("CLOSED");
        assertThat(closed.rootCause()).isEqualTo("Missing guard");
        assertThat(as(GATE, incidents::lessons)).anySatisfy(l -> assertThat(l.incidentNo()).isEqualTo(injury.incidentNo()))
                .allSatisfy(l -> assertThat(l.lessons()).isNotBlank());
        assertRule(() -> as(MANAGER, () -> incidents.close(injury.id(), new Incidents.CloseInput("Again", null, null))), "CLOSED");
        assertRule(() -> as(OFFICER, () -> incidents.change(injury.id(), incident("LOST_TIME", now, "Kojo Mensah", "EMPLOYEE", 1))), "CLOSED");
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
                "MAJOR", true)));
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
        assertRule(() -> as(OFFICER, () -> monitoring.setLimit("PM10", new Monitoring.EnvLimitInput(new BigDecimal("60"), "Permit"))), "FORBIDDEN");

        as(OFFICER, () -> monitoring.setHours(new Monitoring.HoursInput(LocalDate.now(), new BigDecimal("100000"), BigDecimal.ZERO)));
        as(OFFICER, () -> incidents.record(incident("LOST_TIME", OffsetDateTime.now().minusDays(2), "Kwame Asante", "CONTRACTOR", 1)));
        @SuppressWarnings("unchecked")
        Map<String, Object> rates = (Map<String, Object>) as(OFFICER, dashboard::overview).get("rates");
        assertThat((BigDecimal) rates.get("ltifr")).isNotNull().isPositive();
        assertThat(as(OFFICER, dashboard::overview).get("daysWithoutLti")).isNotNull();

        String reference = "Test Act " + UUID.randomUUID().toString().substring(0, 8);
        var act = new Monitoring.StandardInput(reference, "A test act", "Test authority", "Keep a register", null, null, null, null, null);
        var added = as(OFFICER, () -> monitoring.addStandard(act));
        assertRule(() -> as(OFFICER, () -> { monitoring.removeStandard(added.id(), " "); return null; }), "REQUIRED");
        as(OFFICER, () -> { monitoring.removeStandard(added.id(), "Entered by mistake"); return null; });
        assertThat(as(OFFICER, monitoring::standards)).noneMatch(x -> x.id().equals(added.id()));
        assertThatThrownBy(() -> as(OFFICER, () -> { monitoring.removeStandard(added.id(), "Again"); return null; }))
                .isInstanceOf(NotFoundException.class);
        assertThat(jdbc.sql("SELECT remove_reason FROM hse.standards WHERE id = :id").param("id", added.id()).query(String.class).single())
                .isEqualTo("Entered by mistake");
        assertThat(as(OFFICER, () -> monitoring.addStandard(act)).reference()).isEqualTo(reference);
    }

    @Test
    void onlyARealPdfOrPhotoIsAttachedAndItComesBackAsADownload() {
        var report = as(GATE, () -> incidents.report(new Incidents.IncidentInput("OBSERVATION", OffsetDateTime.now(), "Silo 2 stairs",
                "Loose handrail on the second landing", null, null, null, null, null, null, null, null, null)));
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
                days, null, null, null, null, null);
    }

    private static Permits.PermitInput permit(String kind, OffsetDateTime from, OffsetDateTime to) {
        return new Permits.PermitInput(kind, "Cement silo 2", "Inspect the silo liner", "Maintenance crew A", "Isolate the feed, ventilate, standby man",
                null, null, from, to);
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
