package com.pms.finance.staff.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.pms.finance.approvals.ApprovalsApi;
import com.pms.finance.customers.CustomersApi;
import com.pms.finance.customers.CustomersApi.CustomerView;
import com.pms.finance.notifications.NotificationsApi;
import com.pms.finance.platform.FinanceProperties;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.platform.security.RoleGrants;
import com.pms.finance.platform.security.Roles;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** The staff rules, against an in-memory directory: nobody locks themselves or the plant out. */
class StaffServiceTest {

    private final FakeDirectory directory = new FakeDirectory();
    private final CustomersApi customers = mock(CustomersApi.class);
    private final AuditService audit = mock(AuditService.class);
    private final ApprovalsApi approvals = mock(ApprovalsApi.class);
    private final NotificationsApi notifications = mock(NotificationsApi.class);
    private final StaffService staff = new StaffService(directory, customers, audit, approvals, notifications, properties(false));
    private final UUID customerId = UUID.randomUUID();
    private String adminId;

    @BeforeEach
    void setUp() {
        adminId = directory.add("sysadmin", Set.of(Roles.SYSTEM_ADMIN), true);
        CustomerView c = mock(CustomerView.class);
        when(c.name()).thenReturn("Tema Depot Distributors");
        when(c.code()).thenReturn("CUS-00001");
        when(c.status()).thenReturn("ACTIVE");
        when(customers.find(customerId)).thenReturn(Optional.of(c));
        when(approvals.submit(any())).thenReturn(new ApprovalsApi.Ticket(UUID.randomUUID(), "APR-2026-000042", "PENDING", Roles.FINANCE_MANAGER));
        when(approvals.pending(any())).thenReturn(List.of());
    }

    @Test
    void everyRoleIsListedWithItsOwnNameAndDescription() {
        // The staff form builds its role choices from this list; one role without text once emptied it.
        List<StaffService.RoleInfo> roles = staff.roles();
        assertThat(roles).extracting(StaffService.RoleInfo::name).containsExactlyElementsOf(Roles.ALL);
        assertThat(roles).allSatisfy(role -> {
            assertThat(role.label()).as(role.name()).isNotBlank().isNotEqualTo(role.name());
            assertThat(role.description()).as(role.name()).isNotBlank();
        });
        assertThat(roles).filteredOn(r -> List.of(Roles.PROCUREMENT_OFFICER, Roles.GENERAL_MANAGER).contains(r.name()))
                .extracting(StaffService.RoleInfo::label, StaffService.RoleInfo::kind)
                .containsExactly(tuple("Procurement officer", "STAFF"), tuple("General manager", "STAFF"));
    }

    @Test
    void everyRoleAnAdministratorGivesOnCreationAppliesAtOnce() {
        directory.add("manager", Set.of(Roles.FINANCE_MANAGER), true);
        StaffService.Created created = asAdmin(() -> staff.create(
                input("efua.mensah", List.of(Roles.FINANCE_MANAGER, Roles.SYSTEM_ADMIN, Roles.AUDITOR), null, false)));
        assertThat(directory.byUsername("efua.mensah").roles)
                .containsExactlyInAnyOrder(Roles.FINANCE_MANAGER, Roles.SYSTEM_ADMIN, Roles.AUDITOR, Roles.EMPLOYEE);
        assertThat(created.member().roles()).containsExactlyInAnyOrder(Roles.FINANCE_MANAGER, Roles.SYSTEM_ADMIN, Roles.AUDITOR, Roles.EMPLOYEE);
        assertThat(created.member().pendingRoles()).isEmpty();
        verify(approvals, never()).submit(any());
        verify(audit).record(eq("staff.privileged_granted"), eq("user"), any(), any(), any());
    }

    @Test
    void everyRoleAnAdministratorGivesOnUpdateAppliesAtOnce() {
        directory.add("manager", Set.of(Roles.FINANCE_MANAGER), true);
        String id = directory.add("kojo", Set.of(Roles.CASHIER), true);
        StaffService.StaffMember member = asAdmin(() -> staff.update(id,
                new StaffService.UpdateInput("Kojo", "Antwi", "kojo@pms.local", List.of(Roles.CASHIER, Roles.FINANCE_MANAGER, Roles.SYSTEM_ADMIN), null)));
        assertThat(directory.entries.get(id).roles).containsExactlyInAnyOrder(Roles.CASHIER, Roles.FINANCE_MANAGER, Roles.SYSTEM_ADMIN, Roles.EMPLOYEE);
        assertThat(member.pendingRoles()).isEmpty();
        verify(approvals, never()).submit(any());
        verify(audit).record(eq("staff.privileged_granted"), eq("user"), eq(id), any(), any());

        // Ordinary roles don't get the extra audit line.
        String other = directory.add("ama", Set.of(Roles.CASHIER), true);
        asAdmin(() -> staff.update(other, new StaffService.UpdateInput("Ama", "Owusu", "ama@pms.local", List.of(Roles.CASHIER, Roles.AUDITOR), null)));
        verify(audit, never()).record(eq("staff.privileged_granted"), eq("user"), eq(other), any(), any());
    }

    @Test
    void requestsLeftWaitingAreGivenAndClosed() {
        String waiting = directory.add("rich", Set.of(Roles.AUDITOR), true);
        String suspended = directory.add("yaw", Set.of(Roles.CASHIER), false);
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        UUID third = UUID.randomUUID();
        when(approvals.pending("STAFF_ROLE_GRANT")).thenReturn(List.of(
                new ApprovalsApi.Pending(first, "APR-2026-000032", null, "rich", Map.of("userId", waiting, "roles", List.of(Roles.SYSTEM_ADMIN))),
                new ApprovalsApi.Pending(second, "APR-2026-000033", null, "yaw", Map.of("userId", suspended, "roles", List.of(Roles.FINANCE_MANAGER))),
                new ApprovalsApi.Pending(third, "APR-2026-000034", null, "gone", Map.of("userId", "no-such-person", "roles", List.of(Roles.SYSTEM_ADMIN)))));

        assertThat(asAdmin(staff::settleWaitingRoleRequests)).isEqualTo(3);

        assertThat(directory.entries.get(waiting).roles).containsExactlyInAnyOrder(Roles.AUDITOR, Roles.SYSTEM_ADMIN);
        assertThat(directory.entries.get(suspended).roles).containsExactly(Roles.CASHIER);
        verify(approvals).withdraw(eq(first), contains("no longer need approval"));
        verify(approvals).withdraw(eq(second), contains("suspended"));
        verify(approvals).withdraw(eq(third), contains("no longer exists"));
        verify(audit).record(eq("staff.role_granted"), eq("user"), eq(waiting), any(), any());
    }

    @Test
    void whenStepUpIsEnforcedChangesNeedASecondFactor() {
        StaffService strict = new StaffService(directory, customers, audit, approvals, notifications, properties(true));
        String id = directory.add("kwame", Set.of(Roles.CASHIER), true);
        Set<String> roles = Set.of(Roles.SYSTEM_ADMIN);
        CurrentUser passwordOnly = new CurrentUser(adminId, "user", "User", null, roles, RoleGrants.permissionsFor(roles), Set.of(), null, "test", "1", false);
        assertThatThrownBy(() -> CurrentUserProvider.runAs(passwordOnly, () -> strict.resetPassword(id)))
                .isInstanceOf(BusinessRuleException.class).extracting("code").isEqualTo("STEP_UP_REQUIRED");
        assertThat(asAdmin(() -> strict.resetPassword(id)).temporaryPassword()).hasSize(16); // acr 2
    }

    @Test
    void peopleAreToldWhenTheirAccessChanges() {
        String id = directory.add("kwame", Set.of(Roles.CASHIER), true);
        asAdmin(() -> staff.suspend(id, "on leave"));
        ArgumentCaptor<NotificationsApi.Message> sent = ArgumentCaptor.forClass(NotificationsApi.Message.class);
        verify(notifications).queue(sent.capture());
        assertThat(sent.getValue().recipient()).isEqualTo("kwame@pms.local");
        assertThat(sent.getValue().subject()).contains("suspended");
    }

    @Test
    void theSecurityWatchRaisesTheRightAlerts() {
        Instant t = Instant.parse("2026-11-25T10:00:00Z");
        String manager = UUID.randomUUID().toString();
        List<IdentityDirectory.SignInEvent> events = new ArrayList<>();
        events.add(new IdentityDirectory.SignInEvent("USER_DISABLED_BY_TEMPORARY_LOCKOUT", manager, "manager", t, "41.66.1.9", null));
        events.add(new IdentityDirectory.SignInEvent("USER_DISABLED_BY_TEMPORARY_LOCKOUT", "someone-else", "cashier", t, "41.66.1.9", null));
        for (int i = 0; i < StaffSecurityJobs.BURST; i++) {
            events.add(new IdentityDirectory.SignInEvent("LOGIN_ERROR", null, "user" + i, t, "102.176.4.20", "invalid_user_credentials"));
        }
        List<IdentityDirectory.AdminChange> changes = List.of(
                new IdentityDirectory.AdminChange(t, "CREATE", "REALM_ROLE_MAPPING", "users/x/role-mappings/realm", "c", "the-app", "10.0.0.5"),
                new IdentityDirectory.AdminChange(t, "UPDATE", "USER", "users/y", "c", "someone-in-the-console", "10.0.0.9"));
        List<String> alerts = StaffSecurityJobs.assess(events, changes, Set.of(manager), "the-app");
        assertThat(alerts).hasSize(3);
        assertThat(alerts.get(0)).startsWith("privileged-lockout").contains("manager");
        assertThat(alerts.get(1)).startsWith("sign-in-burst").contains("102.176.4.20");
        assertThat(alerts.get(2)).startsWith("console-change").contains("users/y");
    }

    @Test
    void createsStaffAndEmailsThemALinkToChooseTheirOwnPassword() {
        StaffService.Created created = asAdmin(() -> staff.create(input("ama.owusu", List.of(Roles.CASHIER), null, true)));
        assertThat(created.member().roles()).containsExactlyInAnyOrder(Roles.CASHIER, Roles.EMPLOYEE);
        assertThat(created.member().type()).isEqualTo("STAFF");
        assertThat(created.member().status()).isEqualTo("SETUP_PENDING");
        assertThat(created.invitationSent()).isTrue();
        assertThat(created.temporaryPassword()).isNull();
        FakeDirectory.Entry e = directory.byUsername("ama.owusu");
        assertThat(e.person.requiredActions()).containsExactly("UPDATE_PASSWORD", "CONFIGURE_TOTP");
        assertThat(e.password).isNull();
        assertThat(directory.emailed).containsExactly(e.person.id());
        ArgumentCaptor<Object> after = ArgumentCaptor.forClass(Object.class);
        verify(audit).record(eq("staff.created"), eq("user"), eq(e.person.id()), any(), after.capture());
        assertThat(after.getValue().toString()).contains("invitationEmailed=true");
    }

    @Test
    void givesATemporaryPasswordWhenTheSetPasswordEmailCantBeSent() {
        directory.failEmails = true;
        StaffService.Created created = asAdmin(() -> staff.create(input("kojo.mensah", List.of(Roles.CASHIER), null, false)));
        assertThat(created.invitationSent()).isFalse();
        assertThat(created.temporaryPassword()).hasSize(16);
        FakeDirectory.Entry e = directory.byUsername("kojo.mensah");
        assertThat(e.password).isEqualTo(created.temporaryPassword());
        assertThat(e.temporary).isTrue();
        ArgumentCaptor<Object> after = ArgumentCaptor.forClass(Object.class);
        verify(audit).record(eq("staff.created"), eq("user"), eq(e.person.id()), any(), after.capture());
        assertThat(after.getValue().toString()).doesNotContain(created.temporaryPassword()).contains("invitationEmailed=false");
    }

    @Test
    void refusesBadUsernamesNamesEmailsAndRoles() {
        assertRule(() -> staff.create(input("A B", List.of(Roles.CASHIER), null, false)), "INVALID_USERNAME");
        assertRule(() -> staff.create(new StaffService.CreateInput("kofi", "", "Mensah", "kofi@pms.local", List.of(Roles.CASHIER), null, null, false)), "NAME_REQUIRED");
        assertRule(() -> staff.create(new StaffService.CreateInput("kofi", "Kofi", "Mensah", "not-an-email", List.of(Roles.CASHIER), null, null, false)), "EMAIL_INVALID");
        assertRule(() -> staff.create(input("kofi", List.of(), null, false)), "ROLE_REQUIRED");
        assertRule(() -> staff.create(input("kofi", List.of("root"), null, false)), "UNKNOWN_ROLE");
    }

    @Test
    void everyMemberOfStaffIsAnEmployeeButNoDistributorOrRetailerIs() {
        StaffService.Created clerk = asAdmin(() -> staff.create(input("kweku", List.of(Roles.WAREHOUSE_OFFICER), null, false)));
        assertThat(clerk.member().roles()).containsExactlyInAnyOrder(Roles.WAREHOUSE_OFFICER, Roles.EMPLOYEE);
        StaffService.Created dealer = asAdmin(() -> staff.create(input("dede", List.of(Roles.DISTRIBUTOR), customerId, false)));
        assertThat(dealer.member().roles()).containsExactly(Roles.DISTRIBUTOR);

        // Unticking it changes nothing for staff; an administrator who isn't an employee yet still edits their own name.
        String id = directory.byUsername("kweku").person.id();
        asAdmin(() -> staff.update(id, new StaffService.UpdateInput("Ama", "Owusu", "kweku@pms.local", List.of(Roles.WAREHOUSE_OFFICER), null)));
        assertThat(directory.entries.get(id).roles).containsExactlyInAnyOrder(Roles.WAREHOUSE_OFFICER, Roles.EMPLOYEE);
        StaffService.StaffMember me = asAdmin(() -> staff.update(adminId,
                new StaffService.UpdateInput("Ama", "Badu", "sysadmin@pms.local", List.of(Roles.SYSTEM_ADMIN), null)));
        assertThat(me.roles()).containsExactlyInAnyOrder(Roles.SYSTEM_ADMIN, Roles.EMPLOYEE);
    }

    @Test
    void editingOwnProfileWithoutRolesAlsoMakesLegacyStaffAnEmployee() {
        StaffService.StaffMember me = asAdmin(() -> staff.update(adminId,
                new StaffService.UpdateInput("Ama", "Badu", "sysadmin@pms.local", null, null)));
        assertThat(me.roles()).containsExactlyInAnyOrder(Roles.SYSTEM_ADMIN, Roles.EMPLOYEE);
    }

    @Test
    void distributorLoginsAreTiedToOneRealDistributorAndNothingElse() {
        assertRule(() -> staff.create(input("dede", List.of(Roles.DISTRIBUTOR), null, false)), "CUSTOMER_REQUIRED");
        assertRule(() -> staff.create(input("dede", List.of(Roles.DISTRIBUTOR, Roles.CASHIER), customerId, false)), "CUSTOMER_ONLY");
        assertRule(() -> staff.create(input("dede", List.of(Roles.CASHIER), customerId, false)), "STAFF_NOT_CUSTOMER");
        StaffService.Created created = asAdmin(() -> staff.create(input("dede", List.of(Roles.DISTRIBUTOR), customerId, false)));
        assertThat(created.member().type()).isEqualTo("DISTRIBUTOR");
        assertThat(created.member().customerName()).isEqualTo("Tema Depot Distributors");
        assertThat(directory.byUsername("dede").person.attribute(StaffService.CUSTOMER_ATTRIBUTE)).isEqualTo(customerId.toString());
    }

    @Test
    void nobodySuspendsDeletesOrReRolesThemselves() {
        directory.add("second.admin", Set.of(Roles.SYSTEM_ADMIN), true);
        assertRule(() -> staff.suspend(adminId, "leaving"), "OWN_ACCOUNT");
        assertRule(() -> staff.delete(adminId, "sysadmin"), "OWN_ACCOUNT");
        assertRule(() -> staff.update(adminId, new StaffService.UpdateInput("Ama", "Badu", "sysadmin@pms.local", List.of(Roles.AUDITOR), null)), "OWN_ROLES");
    }

    @Test
    void theLastActiveAdministratorStays() {
        String other = directory.add("other.admin", Set.of(Roles.SYSTEM_ADMIN), false);
        // The other administrator is suspended, so the signed-in one is the last active.
        String me = directory.add("me.admin", Set.of(Roles.FINANCE_MANAGER), true);
        assertRule(() -> staff.suspend(adminId, "test"), "LAST_ADMIN", me);
        assertRule(() -> staff.delete(adminId, "sysadmin"), "LAST_ADMIN", me);
        assertRule(() -> staff.update(adminId, new StaffService.UpdateInput("Ama", "Badu", "sysadmin@pms.local", List.of(Roles.AUDITOR), null)), "LAST_ADMIN", me);
        asUser(me, () -> staff.reactivate(other));
        assertThat(asUser(me, () -> staff.suspend(adminId, "moved to group IT")).status()).isEqualTo("SUSPENDED");
        assertThat(directory.signedOut).contains(adminId);
    }

    @Test
    void deletionNeedsTheUsernameTyped() {
        String id = directory.add("kwame", Set.of(Roles.CASHIER), true);
        assertRule(() -> staff.delete(id, "kwam"), "CONFIRMATION_MISMATCH");
        asAdmin(() -> {
            staff.delete(id, "KWAME");
            return null;
        });
        assertThat(directory.person(id)).isEmpty();
        verify(audit).record(eq("staff.deleted"), eq("user"), eq(id), any(), eq(null));
    }

    @Test
    void editingDetailsKeepsRolesAndTheCustomerLinkUnlessTheyAreGiven() {
        String id = directory.add("dede", Set.of(Roles.CUSTOMER), true);
        directory.entries.get(id).person.attributes().put(StaffService.CUSTOMER_ATTRIBUTE, List.of(customerId.toString()));
        StaffService.StaffMember m = asAdmin(() -> staff.update(id, new StaffService.UpdateInput("Dede", "Tetteh-Ansah", "dede@customer.gh", null, null)));
        assertThat(m.roles()).containsExactly(Roles.DISTRIBUTOR); // the old customer role reads as distributor
        assertThat(m.customerId()).isEqualTo(customerId);
        assertThat(m.lastName()).isEqualTo("Tetteh-Ansah");
        assertRule(() -> staff.update(id, new StaffService.UpdateInput("Dede", "Tetteh", "dede@customer.gh", List.of(Roles.CASHIER), null)), "KIND_CHANGE");
    }

    @Test
    void passwordsCannotBeRemovedOnlyReset() {
        String id = directory.add("kwame", Set.of(Roles.CASHIER), true);
        assertRule(() -> staff.removeCredential(id, "pw-" + id), "PASSWORD_CREDENTIAL");
        StaffService.PasswordReset reset = asAdmin(() -> staff.resetPassword(id));
        assertThat(directory.entries.get(id).temporary).isTrue();
        assertThat(directory.entries.get(id).password).isEqualTo(reset.temporaryPassword());
        assertThat(directory.signedOut).contains(id);
    }

    @Test
    void privilegedAccountsAreNeverTakenOverThroughTheAdminScreen() {
        String manager = directory.add("fm.target", Set.of(Roles.FINANCE_MANAGER), true);
        String other = directory.add("other.admin", Set.of(Roles.SYSTEM_ADMIN), true);
        for (String target : List.of(manager, other)) {
            assertRule(() -> staff.resetPassword(target), "SECOND_ADMIN_REQUIRED");
            assertRule(() -> staff.removeCredential(target, "pw-" + target), "SECOND_ADMIN_REQUIRED");
            assertThat(directory.entries.get(target).password).isNull();
        }
        assertRule(() -> staff.resetPassword(adminId), "OWN_ACCOUNT");
        assertRule(() -> staff.removeCredential(adminId, "pw-" + adminId), "OWN_ACCOUNT");
        asAdmin(() -> staff.require(manager, List.of("UPDATE_PASSWORD")));
        assertThat(directory.entries.get(manager).person.requiredActions()).contains("UPDATE_PASSWORD");
        assertThat(directory.entries.get(manager).password).isNull();
    }

    @Test
    void temporaryPasswordsMeetTheRealmPolicyAndAvoidLookalikes() {
        for (int i = 0; i < 2_000; i++) {
            String p = Passwords.temporary();
            assertThat(p).hasSize(16).matches(".*[A-Z].*").matches(".*[a-z].*").matches(".*[0-9].*").matches(".*[!@#$%*?+=].*")
                    .doesNotContain("0", "O", "o", "1", "l", "I");
        }
    }

    /* ------------------------------------------------------------------ helpers */

    private static FinanceProperties properties(boolean stepUp) {
        return new FinanceProperties("GHS", "Africa/Accra", "http://localhost:3000",
                new FinanceProperties.Security(stepUp, "2", "finance-api", false, new FinanceProperties.RateLimit(true, 600, 1200, 60, 2_097_152), false, 15),
                null, null, null, null, null);
    }

    private StaffService.CreateInput input(String username, List<String> roles, UUID customer, boolean twoFactor) {
        return new StaffService.CreateInput(username, "Ama", "Owusu", username.replace(' ', '_') + "@pms.local", roles, customer, null, twoFactor);
    }

    private void assertRule(Runnable call, String code) {
        assertRule(call, code, adminId);
    }

    private void assertRule(Runnable call, String code, String as) {
        assertThatThrownBy(() -> asUser(as, () -> {
            call.run();
            return null;
        })).isInstanceOf(BusinessRuleException.class).extracting("code").isEqualTo(code);
    }

    private <T> T asAdmin(Supplier<T> work) {
        return asUser(adminId, work);
    }

    private <T> T asUser(String id, Supplier<T> work) {
        Set<String> roles = Set.of(Roles.SYSTEM_ADMIN);
        return CurrentUserProvider.runAs(new CurrentUser(id, "user", "User", null, roles, RoleGrants.permissionsFor(roles), Set.of(), null, "test", "2", false), work);
    }

    private interface Runnable {
        void run();
    }

    /** Keycloak in memory: people, role members, passwords and sign-outs. */
    static final class FakeDirectory implements IdentityDirectory {

        static final class Entry {
            Person person;
            Set<String> roles = new HashSet<>();
            String password;
            boolean temporary;
        }

        final Map<String, Entry> entries = new LinkedHashMap<>();
        final List<String> signedOut = new ArrayList<>();
        final List<String> emailed = new ArrayList<>();
        boolean failEmails;

        String add(String username, Set<String> roles, boolean enabled) {
            String id = UUID.randomUUID().toString();
            Entry e = new Entry();
            e.person = new Person(id, username, "First", "Last", username + "@pms.local", enabled, Instant.now(), new ArrayList<>(), new HashMap<>(), false);
            e.roles.addAll(roles);
            entries.put(id, e);
            return id;
        }

        Entry byUsername(String username) {
            return entries.values().stream().filter(e -> e.person.username().equals(username)).findFirst().orElseThrow();
        }

        @Override public List<Person> people() { return entries.values().stream().map(e -> e.person).toList(); }
        @Override public Optional<Person> person(String id) { return Optional.ofNullable(entries.get(id)).map(e -> e.person); }
        @Override public Map<String, Set<String>> members(Collection<String> roles) {
            return roles.stream().collect(Collectors.toMap(r -> r, r -> entries.values().stream().filter(e -> e.roles.contains(r)).map(e -> e.person.id()).collect(Collectors.toSet())));
        }
        @Override public Set<String> rolesOf(String id) { return Set.copyOf(entries.get(id).roles); }
        @Override public String create(NewPerson p) {
            String id = add(p.username(), Set.of(), p.enabled());
            Entry e = entries.get(id);
            e.person = new Person(id, p.username(), p.firstName(), p.lastName(), p.email(), p.enabled(), Instant.now(), new ArrayList<>(p.requiredActions()), new HashMap<>(p.attributes()), false);
            e.password = p.password();
            e.temporary = p.temporary();
            return id;
        }
        @Override public void update(Person p) { entries.get(p.id()).person = p; }
        @Override public void grant(String id, Collection<String> roles) { entries.get(id).roles.addAll(roles); }
        @Override public void revoke(String id, Collection<String> roles) { entries.get(id).roles.removeAll(roles); }
        @Override public void delete(String id) { entries.remove(id); }
        @Override public void setPassword(String id, String password, boolean temporary) { entries.get(id).password = password; entries.get(id).temporary = temporary; }
        @Override public List<Credential> credentials(String id) { return List.of(new Credential("pw-" + id, "password", null, Instant.now())); }
        @Override public void deleteCredential(String id, String credentialId) { }
        @Override public List<Session> sessions(String id) { return List.of(); }
        @Override public void signOut(String id) { signedOut.add(id); }
        @Override public void sendActionsEmail(String id, List<String> actions, int lifespanSeconds) {
            if (failEmails) {
                throw new IllegalStateException("mail server unreachable");
            }
            emailed.add(id);
        }
        @Override public Lockout lockout(String id) { return new Lockout(false, 0, null, null); }
        @Override public void unlock(String id) { }
        @Override public List<SignInEvent> events(Collection<String> types, Instant since, int max) { return List.of(); }
        @Override public List<AdminChange> adminChanges(Instant since, int max) { return List.of(); }
        @Override public String selfId() { return "the-app"; }
    }
}
