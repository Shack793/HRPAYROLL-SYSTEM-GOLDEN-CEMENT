// Corporate affairs against a real PostgreSQL: the request cycle from form to evidence, who may sign, progress by pillar and licence renewals.
package com.pms.finance.compliance.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.platform.security.RoleGrants;
import com.pms.finance.platform.security.Roles;
import com.pms.finance.staff.StaffApi;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@SpringBootTest
@ActiveProfiles("test")
class ComplianceIntegrationTest {

    static final CurrentUser OFFICER = person("t-caofficer", "Akua Mensah", Roles.CORPORATE_AFFAIRS_OFFICER);
    static final CurrentUser HEAD = person("t-cahead", "Kwabena Ofori", Roles.CORPORATE_AFFAIRS_HEAD);
    static final CurrentUser EXECUTIVE = person("t-exec", "Ama Owusu", Roles.EXECUTIVE);

    @Autowired Requests requests;
    @Autowired Licences licences;
    @Autowired CorporateDashboard dashboard;
    @Autowired JdbcClient jdbc;
    @MockitoBean StaffApi staff;

    @BeforeEach
    void people() {
        when(staff.withRole(Roles.CORPORATE_AFFAIRS_OFFICER)).thenReturn(List.of(member(OFFICER)));
        when(staff.withRole(Roles.CORPORATE_AFFAIRS_HEAD)).thenReturn(List.of(member(HEAD)));
        when(staff.withRole(Roles.EXECUTIVE)).thenReturn(List.of(member(EXECUTIVE)));
    }

    @Test
    void aRequestGoesFromTheFormThroughApprovalAndActionToEvidenceAndAddsFivePercent() {
        int before = progress("GOVERNMENT");
        assertRule(() -> as(HEAD, () -> requests.create(input(HEAD.id(), null))), "OWN_REQUEST");
        assertRule(() -> as(OFFICER, () -> requests.create(input("someone-else", null))), "BAD_APPROVER");
        var r = as(OFFICER, () -> requests.create(input(HEAD.id(), null)));
        assertThat(r.status()).isEqualTo("AWAITING_APPROVAL");
        assertThat(r.requestNo()).startsWith("CAC-");
        assertThat((long) as(HEAD, dashboard::summary).get("awaitingMe")).isPositive();

        assertRule(() -> as(EXECUTIVE, () -> requests.approve(r.id(), null)), "NOT_YOUR_APPROVAL");
        assertRule(() -> as(OFFICER, () -> requests.approve(r.id(), null)), "NOT_APPROVER");
        assertRule(() -> as(HEAD, () -> requests.returnToOwner(r.id(), null)), "REQUIRED");
        var returned = as(HEAD, () -> requests.returnToOwner(r.id(), "Attach the GRA reminder letter and give the fee"));
        assertThat(returned.status()).isEqualTo("RETURNED");
        as(OFFICER, () -> requests.change(r.id(), input(HEAD.id(), null)));
        assertThat(as(OFFICER, () -> requests.resubmit(r.id())).status()).isEqualTo("AWAITING_APPROVAL");
        var approved = as(HEAD, () -> requests.approve(r.id(), "Go ahead"));
        assertThat(approved.status()).isEqualTo("IN_PROGRESS");

        var waiting = as(OFFICER, () -> requests.actionDone(r.id(), "Application filed at the GRA office in Tema"));
        assertThat(waiting.status()).isEqualTo("EVIDENCE_NEEDED");
        var fake = new MockMultipartFile("file", "receipt.pdf", "application/pdf", "MZ not a pdf".getBytes());
        assertRule(() -> as(OFFICER, () -> requests.addEvidence(r.id(), "RECEIPT", fake)), "FILE_TYPE");
        as(OFFICER, () -> requests.addEvidence(r.id(), "RECEIPT", new MockMultipartFile("file", "receipt.pdf", "application/pdf", "%PDF-1.7\n".getBytes())));
        var done = as(OFFICER, () -> requests.get(r.id()));
        assertThat(done.status()).isEqualTo("COMPLETED");
        assertThat(progress("GOVERNMENT")).isEqualTo(Math.min(20, before + 5));

        @SuppressWarnings("unchecked")
        var steps = ((List<Requests.RequestEventView>) as(OFFICER, () -> requests.detail(r.id())).get("events")).stream().map(Requests.RequestEventView::step).toList();
        assertThat(steps).containsExactly("SUBMITTED", "RETURNED", "CHANGED", "RESUBMITTED", "APPROVED", "ACTION_DONE", "EVIDENCE_FILED", "COMPLETED");
        as(OFFICER, () -> requests.addEvidence(r.id(), "PHOTO", new MockMultipartFile("file", "a.pdf", "application/pdf", "%PDF-1.7\n".getBytes())));
        assertThat(as(OFFICER, () -> requests.get(r.id()))).satisfies(v -> {
            assertThat(v.status()).isEqualTo("COMPLETED");
            assertThat(v.evidence()).isEqualTo(2);
        });
        assertThat(progress("GOVERNMENT")).isEqualTo(Math.min(20, before + 5));
        assertRule(() -> as(OFFICER, () -> requests.cancel(r.id(), "Too late")), "NOT_OPEN");
    }

    @Test
    void aLicenceKeepsPhotosAndPdfsOfItselfThatShowOrDownload() throws Exception {
        String name = "Test licence with files " + System.nanoTime();
        var licence = as(OFFICER, () -> licences.add(new Licences.LicenceInput(name, "EPA", null, "EPA/2026/77", LocalDate.now().minusMonths(2),
                LocalDate.now().plusYears(1), 60, "Akua Mensah", null, "HSE", null, null)));
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(6, 4, java.awt.image.BufferedImage.TYPE_INT_RGB), "png", out);
        var photo = as(OFFICER, () -> licences.addFile(licence.id(), new MockMultipartFile("file", "permit.png", "image/png", out.toByteArray()), null));
        var pdf = as(OFFICER, () -> licences.addFile(licence.id(), new MockMultipartFile("file", "permit.pdf", "application/pdf",
                "%PDF-1.4\n%licence\n".getBytes()), null));
        assertRule(() -> as(OFFICER, () -> licences.addFile(licence.id(), new MockMultipartFile("file", "permit.jpg", "image/jpeg",
                "<script>alert(1)</script>".getBytes()), null)), "FILE_TYPE");
        assertThat(as(OFFICER, () -> licences.files(licence.id()))).extracting(Licences.LicenceFile::fileName).containsExactly("permit.png", "permit.pdf");
        assertThat(as(OFFICER, () -> licences.get(licence.id())).files()).isEqualTo(2);
        var shown = as(OFFICER, () -> licences.file(photo.id()));
        assertThat(shown.getHeaders().getFirst("Content-Disposition")).startsWith("inline");
        assertThat(shown.getHeaders().getContentType()).hasToString("image/png");
        assertThat(shown.getHeaders().getFirst("X-Content-Type-Options")).isEqualTo("nosniff");
        assertThat(as(OFFICER, () -> licences.file(pdf.id())).getHeaders().getFirst("Content-Disposition")).startsWith("attachment");
        for (int i = 0; i < Licences.MOST_FILES - 2; i++) {
            as(OFFICER, () -> licences.addFile(licence.id(), new MockMultipartFile("file", "copy.pdf", "application/pdf", "%PDF-1.4\n%copy\n".getBytes()), null));
        }
        assertRule(() -> as(OFFICER, () -> licences.addFile(licence.id(), new MockMultipartFile("file", "one-more.pdf", "application/pdf",
                "%PDF-1.4\n%more\n".getBytes()), null)), "TOO_MANY_FILES");
        assertThatThrownBy(() -> jdbc.sql("DELETE FROM compliance.licence_files WHERE id = :id").param("id", photo.id()).update())
                .hasMessageContaining("never changed or deleted");
    }

    @Test
    void aLicenceDueForRenewalShowsOnTheDashboardAndThePillarApproverIsTheDefault() {
        String name = "Test permit " + System.nanoTime();
        var licence = as(OFFICER, () -> licences.add(new Licences.LicenceInput(name, "Test authority", null, "REF-1", LocalDate.now().minusYears(1),
                LocalDate.now().plusDays(30), 60, "Akua Mensah", null, "CORPORATE", null, null)));
        assertThat(licence.state()).isEqualTo("DUE");
        assertThat(licence.daysLeft()).isEqualTo(30);
        assertRule(() -> as(OFFICER, () -> licences.add(new Licences.LicenceInput(name.toUpperCase(), "X", null, null, null, null, null, null, null, "CORPORATE", null, null))),
                "DUPLICATE");

        assertRule(() -> as(OFFICER, () -> approver(EXECUTIVE.id())), "FORBIDDEN");
        as(HEAD, () -> approver(EXECUTIVE.id()));
        var renewal = as(OFFICER, () -> requests.create(new Requests.ComplianceRequestInput("GOVERNMENT", "ALERT", "Renew " + name, "The permit expires in 30 days.",
                null, null, LocalDate.now().plusDays(20), licence.id(), null)));
        assertThat(renewal.approverName()).isEqualTo(EXECUTIVE.label());
        assertThat(as(OFFICER, () -> licences.get(licence.id())).openRequestNo()).isEqualTo(renewal.requestNo());
        assertThat(as(HEAD, () -> requests.list("APPROVALS", null))).anyMatch(x -> x.id().equals(renewal.id()));
        var signed = as(HEAD, () -> requests.approve(renewal.id(), "Signed while the executive is away"));
        assertThat(signed.status()).isEqualTo("IN_PROGRESS");
        assertThat(signed.approverName()).isEqualTo(HEAD.label());
        var own = as(HEAD, () -> requests.create(new Requests.ComplianceRequestInput("GOVERNMENT", "REQUEST", "Head's own request", "Logged by the head.", null,
                EXECUTIVE.id(), LocalDate.now().plusDays(7), null, null)));
        assertRule(() -> as(HEAD, () -> requests.approve(own.id(), null)), "OWN_REQUEST");
        as(HEAD, () -> requests.cancel(own.id(), "Test request, not needed"));
        @SuppressWarnings("unchecked")
        var due = (List<Licences.LicenceView>) as(OFFICER, () -> dashboard.overview(null)).get("licencesDue");
        assertThat(due).anyMatch(l -> l.id().equals(licence.id()));
        assertRule(() -> as(OFFICER, () -> dashboard.overview("2026-Q5")), "BAD_CYCLE");
        as(HEAD, () -> approver(null));
    }

    @Test
    void theHeadKeepsThePillarsAndEachPillarHoldsItsOwnRequests() {
        String name = "Community health " + System.nanoTime();
        var input = new CorporateDashboard.PillarInput(name, "Clinics and health walks near the plant", 10, EXECUTIVE.id());
        assertRule(() -> as(OFFICER, () -> dashboard.addPillar(input)), "FORBIDDEN");
        var pillar = as(HEAD, () -> dashboard.addPillar(input));
        assertThat(pillar.pillar()).startsWith("COMMUNITY_HEALTH_");
        assertThat(pillar.active()).isTrue();
        assertRule(() -> as(HEAD, () -> dashboard.addPillar(new CorporateDashboard.PillarInput(name.toUpperCase(), null, 5, null))), "DUPLICATE");
        assertRule(() -> as(HEAD, () -> dashboard.addPillar(new CorporateDashboard.PillarInput("Other " + System.nanoTime(), null, 0, null))), "BAD_NUMBER");
        @SuppressWarnings("unchecked")
        var shown = (List<CorporateDashboard.PillarView>) as(OFFICER, () -> dashboard.overview(null)).get("pillars");
        assertThat(shown).extracting(CorporateDashboard.PillarView::pillar).contains(pillar.pillar());

        var request = as(OFFICER, () -> requests.create(new Requests.ComplianceRequestInput(pillar.pillar(), "PLAN", "Health walk in Tsopoli",
                "Organise the community health walk.", null, null, LocalDate.now().plusDays(10), null, null)));
        assertThat(request.pillarLabel()).isEqualTo(name);
        assertThat(request.approverName()).isEqualTo(EXECUTIVE.label());
        assertThat(as(OFFICER, () -> requests.list("OPEN", pillar.pillar()))).extracting(Requests.ComplianceRequestView::id).containsExactly(request.id());

        var renamed = as(HEAD, () -> dashboard.savePillar(pillar.pillar(), new CorporateDashboard.PillarInput(name + " and safety",
                "Clinics, health walks and road safety", 15, null)));
        assertThat(renamed.weightPct()).isEqualTo(15);
        assertThat(renamed.approverName()).isNull();
        assertThat(renamed.open()).isEqualTo(1);
        assertThat(as(OFFICER, () -> requests.get(request.id())).pillarLabel()).isEqualTo(name + " and safety");

        assertRule(() -> as(HEAD, () -> dashboard.retirePillar(pillar.pillar())), "OPEN_REQUESTS");
        as(HEAD, () -> requests.cancel(request.id(), "Planned for next quarter"));
        var retired = as(HEAD, () -> dashboard.retirePillar(pillar.pillar()));
        assertThat(retired.active()).isFalse();
        @SuppressWarnings("unchecked")
        var after = (List<CorporateDashboard.PillarView>) as(OFFICER, () -> dashboard.overview(null)).get("pillars");
        assertThat(after).extracting(CorporateDashboard.PillarView::pillar).doesNotContain(pillar.pillar());
        assertRule(() -> as(OFFICER, () -> requests.create(new Requests.ComplianceRequestInput(pillar.pillar(), "PLAN", "Another walk", "Organise it again.",
                null, EXECUTIVE.id(), LocalDate.now().plusDays(10), null, null))), "BAD_CHOICE");
        assertThat(as(OFFICER, () -> requests.list("CANCELLED", pillar.pillar()))).extracting(Requests.ComplianceRequestView::id).contains(request.id());
        assertThat(as(HEAD, () -> dashboard.restorePillar(pillar.pillar())).active()).isTrue();
        as(HEAD, () -> dashboard.retirePillar(pillar.pillar()));
    }

    private CorporateDashboard.PillarView approver(String id) {
        var government = dashboard.allPillars().stream().filter(p -> p.pillar().equals("GOVERNMENT")).findFirst().orElseThrow();
        return dashboard.savePillar("GOVERNMENT", new CorporateDashboard.PillarInput(government.label(), government.description(), government.weightPct(), id));
    }

    @Test
    void licencesAreArrangedByDepartmentWithEvidenceLegalDocumentsAndTheirHistory() throws Exception {
        String tag = String.valueOf(System.nanoTime());
        List<Licences.LicenceType> types = as(OFFICER, licences::types);
        assertThat(types).hasSize(74);
        assertThat(types.stream().map(Licences.LicenceType::department).distinct().toList()).containsExactlyElementsOf(Licences.DEPARTMENTS);
        var fire = types.stream().filter(t -> t.name().equals("Fire Certificate / Fire Permit")).findFirst().orElseThrow();
        assertThat(fire.department()).isEqualTo("HSE");
        assertThat(fire.authority()).isEqualTo("Ghana National Fire Service (GNFS)");
        assertThat(types.stream().filter(t -> t.department().equals("QUALITY")).map(Licences.LicenceType::law)).contains("L.I. 2480");

        assertRule(() -> as(OFFICER, () -> licences.add(licence(fire.name() + " " + tag, null, fire.id()))), "BAD_CHOICE");
        assertRule(() -> as(OFFICER, () -> licences.add(licence(fire.name() + " " + tag, "FINANCE", fire.id()))), "BAD_CHOICE");
        var held = as(OFFICER, () -> licences.add(licence(fire.name() + " " + tag, "HSE", fire.id())));
        assertThat(held.department()).isEqualTo("HSE");
        assertThat(held.about()).isEqualTo(fire.purpose());
        assertThat(as(OFFICER, () -> licences.list("HSE", "IN_FORCE"))).extracting(Licences.LicenceView::id).contains(held.id());
        assertThat(as(OFFICER, () -> licences.list("FINANCE", "IN_FORCE"))).extracting(Licences.LicenceView::id).doesNotContain(held.id());

        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(6, 4, java.awt.image.BufferedImage.TYPE_INT_RGB), "png", out);
        as(OFFICER, () -> licences.addFile(held.id(), new MockMultipartFile("file", "certificate-2026.png", "image/png", out.toByteArray()), "EVIDENCE"));
        as(OFFICER, () -> licences.addFile(held.id(), new MockMultipartFile("file", "fire-act.pdf", "application/pdf", "%PDF-1.4\n%act\n".getBytes()), "LEGAL"));
        assertRule(() -> as(OFFICER, () -> licences.addFile(held.id(), new MockMultipartFile("file", "x.pdf", "application/pdf", "%PDF-1.4\n".getBytes()),
                "RECEIPT")), "BAD_CHOICE");
        assertThat(as(OFFICER, () -> licences.get(held.id()))).satisfies(l -> {
            assertThat(l.files()).isEqualTo(1);
            assertThat(l.legal()).isEqualTo(1);
        });

        assertRule(() -> as(OFFICER, () -> licences.renew(held.id(), new Licences.RenewInput("GNFS/2027/1", LocalDate.now(), LocalDate.now().minusDays(1),
                null))), "BAD_DATE");
        var renewed = as(OFFICER, () -> licences.renew(held.id(), new Licences.RenewInput("GNFS/2027/1", LocalDate.now(), LocalDate.now().plusYears(1),
                "Renewed after the inspection")));
        assertThat(renewed.referenceNo()).isEqualTo("GNFS/2027/1");
        assertThat(renewed.renewals()).isEqualTo(1);
        assertThat(renewed.files()).isZero();
        assertThat(renewed.legal()).isEqualTo(1);
        @SuppressWarnings("unchecked")
        var terms = (List<Licences.TermView>) as(OFFICER, () -> licences.detail(held.id())).get("terms");
        assertThat(terms).singleElement().satisfies(t -> {
            assertThat(t.referenceNo()).isEqualTo("REF-" + tag);
            assertThat(t.files()).extracting(Licences.LicenceFile::fileName).containsExactly("certificate-2026.png");
            assertThat(t.renewedName()).isEqualTo(OFFICER.label());
        });
        assertThat(as(OFFICER, () -> licences.files(held.id()))).extracting(Licences.LicenceFile::kind).containsExactly("LEGAL");
        assertThat(as(OFFICER, () -> licences.history("HSE"))).anySatisfy(h -> {
            assertThat(h.licenceId()).isEqualTo(held.id());
            assertThat(h.kind()).isEqualTo("RENEWED");
        });
        as(OFFICER, () -> licences.setActive(held.id(), false));
        assertRule(() -> as(OFFICER, () -> licences.renew(held.id(), new Licences.RenewInput(null, null, LocalDate.now().plusYears(1), null))), "RETIRED");
        assertThat(as(OFFICER, () -> licences.history(null))).anySatisfy(h -> {
            assertThat(h.licenceId()).isEqualTo(held.id());
            assertThat(h.kind()).isEqualTo("RETIRED");
        });
        assertThatThrownBy(() -> jdbc.sql("DELETE FROM compliance.licence_terms WHERE licence_id = :id").param("id", held.id()).update())
                .hasMessageContaining("never changed or deleted");
        var gm = RoleGrants.permissionsFor(Set.of(Roles.GENERAL_MANAGER));
        assertThat(gm).contains(com.pms.finance.platform.security.Permission.COMPLIANCE_VIEW)
                .doesNotContain(com.pms.finance.platform.security.Permission.COMPLIANCE_MANAGE);
    }

    @Test
    void somethingAlreadyDoneCountsAtOnceWithItsEvidenceAndNoSignature() {
        int before = progress("SUSTAINABILITY");
        assertRule(() -> as(OFFICER, () -> requests.create(done(LocalDate.now().plusDays(1)))), "BAD_DATE");
        assertRule(() -> as(OFFICER, () -> requests.create(done(LocalDate.now().minusYears(2)))), "BAD_DATE");
        var logged = as(OFFICER, () -> requests.create(done(LocalDate.now().minusDays(3))));
        assertThat(logged.status()).isEqualTo("EVIDENCE_NEEDED");
        assertThat(logged.approverId()).isNull();
        assertThat(logged.doneOn()).isEqualTo(LocalDate.now().minusDays(3));
        assertThat(logged.trigger()).isEqualTo("REQUEST");
        assertRule(() -> as(HEAD, () -> requests.approve(logged.id(), null)), "WRONG_STATUS");
        as(OFFICER, () -> requests.addEvidence(logged.id(), "PHOTO", new MockMultipartFile("file", "clean-up.pdf", "application/pdf", "%PDF-1.7\n".getBytes())));
        assertThat(as(OFFICER, () -> requests.get(logged.id())).status()).isEqualTo("COMPLETED");
        assertThat(progress("SUSTAINABILITY")).isEqualTo(Math.min(20, before + 5));
        @SuppressWarnings("unchecked")
        var items = (List<Requests.ComplianceRequestView>) as(OFFICER, () -> dashboard.overview(null)).get("items");
        assertThat(items).extracting(Requests.ComplianceRequestView::id).contains(logged.id());
        @SuppressWarnings("unchecked")
        var steps = ((List<Requests.RequestEventView>) as(OFFICER, () -> requests.detail(logged.id())).get("events")).stream().map(Requests.RequestEventView::step).toList();
        assertThat(steps).containsExactly("SUBMITTED", "ACTION_DONE", "EVIDENCE_FILED", "COMPLETED");
        assertRule(() -> as(OFFICER, () -> requests.change(logged.id(), done(LocalDate.now()))), "NOT_EDITABLE");
    }

    @Test
    void evidenceFiledWithTheRequestSupportsItAndOnlyLaterEvidenceCompletesIt() {
        var r = as(OFFICER, () -> requests.create(input(HEAD.id(), null)));
        as(OFFICER, () -> requests.addEvidence(r.id(), "LETTER", new MockMultipartFile("file", "gra-letter.pdf", "application/pdf", "%PDF-1.7\n".getBytes())));
        assertThat(as(OFFICER, () -> requests.get(r.id()))).satisfies(v -> {
            assertThat(v.status()).isEqualTo("AWAITING_APPROVAL");
            assertThat(v.evidence()).isEqualTo(1);
        });
        as(HEAD, () -> requests.approve(r.id(), null));
        assertThat(as(OFFICER, () -> requests.actionDone(r.id(), "Filed at the GRA office")).status()).isEqualTo("EVIDENCE_NEEDED");
        as(OFFICER, () -> requests.addEvidence(r.id(), "RECEIPT", new MockMultipartFile("file", "receipt.pdf", "application/pdf", "%PDF-1.7\n".getBytes())));
        assertThat(as(OFFICER, () -> requests.get(r.id())).status()).isEqualTo("COMPLETED");
        as(OFFICER, () -> requests.cancel(as(OFFICER, () -> requests.create(input(HEAD.id(), null))).id(), "Not needed"));
    }

    private static Licences.LicenceInput licence(String name, String department, java.util.UUID type) {
        String tag = name.substring(name.lastIndexOf(' ') + 1);
        return new Licences.LicenceInput(name, "Ghana National Fire Service (GNFS)", null, "REF-" + tag, LocalDate.now().minusMonths(6),
                LocalDate.now().plusMonths(6), 60, null, null, department, type, null);
    }

    private static Requests.ComplianceRequestInput done(LocalDate on) {
        return new Requests.ComplianceRequestInput("SUSTAINABILITY", null, "Beach clean-up at Ningo", "Staff cleaned the beach with the community.", null, null,
                null, null, on);
    }

    private int progress(String pillar) {
        @SuppressWarnings("unchecked")
        var pillars = (List<CorporateDashboard.PillarView>) as(OFFICER, () -> dashboard.overview(null)).get("pillars");
        return pillars.stream().filter(p -> p.pillar().equals(pillar)).findFirst().orElseThrow().progressPct();
    }

    private static Requests.ComplianceRequestInput input(String approverId, String ownerId) {
        return new Requests.ComplianceRequestInput("GOVERNMENT", "REQUEST", "Tax clearance certificate renewal", "Renew the GRA tax clearance certificate for 2027.",
                ownerId, approverId, LocalDate.now().plusDays(14), null, null);
    }

    private static StaffApi.Member member(CurrentUser u) {
        return new StaffApi.Member(u.id(), u.username(), u.displayName(), null, true);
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
