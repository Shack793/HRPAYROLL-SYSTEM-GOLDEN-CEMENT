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
    void aLicenceDueForRenewalShowsOnTheDashboardAndThePillarApproverIsTheDefault() {
        String name = "Test permit " + System.nanoTime();
        var licence = as(OFFICER, () -> licences.add(new Licences.LicenceInput(name, "Test authority", null, "REF-1", LocalDate.now().minusYears(1),
                LocalDate.now().plusDays(30), 60, "Akua Mensah", null)));
        assertThat(licence.state()).isEqualTo("DUE");
        assertThat(licence.daysLeft()).isEqualTo(30);
        assertRule(() -> as(OFFICER, () -> licences.add(new Licences.LicenceInput(name.toUpperCase(), "X", null, null, null, null, null, null, null))),
                "DUPLICATE");

        assertRule(() -> as(OFFICER, () -> dashboard.setApprover("GOVERNMENT", EXECUTIVE.id())), "FORBIDDEN");
        as(HEAD, () -> dashboard.setApprover("GOVERNMENT", EXECUTIVE.id()));
        var renewal = as(OFFICER, () -> requests.create(new Requests.ComplianceRequestInput("GOVERNMENT", "ALERT", "Renew " + name, "The permit expires in 30 days.",
                null, null, LocalDate.now().plusDays(20), licence.id())));
        assertThat(renewal.approverName()).isEqualTo(EXECUTIVE.label());
        assertThat(as(OFFICER, () -> licences.get(licence.id())).openRequestNo()).isEqualTo(renewal.requestNo());
        @SuppressWarnings("unchecked")
        var due = (List<Licences.LicenceView>) as(OFFICER, () -> dashboard.overview(null)).get("licencesDue");
        assertThat(due).anyMatch(l -> l.id().equals(licence.id()));
        assertRule(() -> as(OFFICER, () -> dashboard.overview("2026-Q5")), "BAD_CYCLE");
        as(HEAD, () -> dashboard.setApprover("GOVERNMENT", null));
    }

    private int progress(String pillar) {
        @SuppressWarnings("unchecked")
        var pillars = (List<CorporateDashboard.PillarView>) as(OFFICER, () -> dashboard.overview(null)).get("pillars");
        return pillars.stream().filter(p -> p.pillar().equals(pillar)).findFirst().orElseThrow().progressPct();
    }

    private static Requests.ComplianceRequestInput input(String approverId, String ownerId) {
        return new Requests.ComplianceRequestInput("GOVERNMENT", "REQUEST", "Tax clearance certificate renewal", "Renew the GRA tax clearance certificate for 2027.",
                ownerId, approverId, LocalDate.now().plusDays(14), null);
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
