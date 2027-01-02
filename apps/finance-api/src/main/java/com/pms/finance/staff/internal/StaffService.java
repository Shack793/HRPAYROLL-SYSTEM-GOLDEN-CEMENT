package com.pms.finance.staff.internal;

import com.pms.finance.approvals.ActionTypes;
import com.pms.finance.approvals.ApprovalsApi;
import com.pms.finance.customers.CustomersApi;
import com.pms.finance.customers.CustomersApi.CustomerView;
import com.pms.finance.notifications.NotificationsApi;
import com.pms.finance.platform.FinanceProperties;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.platform.security.RoleGrants;
import com.pms.finance.platform.security.Roles;
import com.pms.finance.staff.internal.IdentityDirectory.Credential;
import com.pms.finance.staff.internal.IdentityDirectory.Lockout;
import com.pms.finance.staff.internal.IdentityDirectory.NewPerson;
import com.pms.finance.staff.internal.IdentityDirectory.Person;
import com.pms.finance.staff.internal.IdentityDirectory.Session;
import com.pms.finance.staff.internal.IdentityDirectory.SignInEvent;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The rules for managing people's sign-ins. Keycloak stores them; this decides what is allowed:
 * only the plant's roles can be given, a distributor login is tied to one real distributor and nothing
 * else, nobody can suspend, delete or re-role themselves, and the last active administrator stays.
 * Only system and HR administrators manage staff, so every role they give takes effect at once, the finance
 * manager and system administrator roles included: there is no second approval. When the installation
 * enforces step-up, every change needs a fresh second factor. Every change is audited (never a password)
 * and the person is told by e-mail.
 */
@Service
@Transactional // the audit row commits with the change it records; a refused change leaves no audit row
public class StaffService {

    static final String CUSTOMER_ATTRIBUTE = "customer_id";
    static final List<String> ALLOWED_ACTIONS = List.of("UPDATE_PASSWORD", "CONFIGURE_TOTP", "UPDATE_PROFILE");
    private static final Pattern USERNAME = Pattern.compile("^[a-z0-9][a-z0-9._-]{2,39}$");
    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");

    private static final Map<String, String[]> ROLE_TEXT = Map.ofEntries(
            Map.entry(Roles.FINANCE_OFFICER, new String[] {"Finance officer", "Bills deliveries, records receipts and supplier bills, prepares journals."}),
            Map.entry(Roles.CASHIER, new String[] {"Cashier", "Records distributor payments and allocates them to invoices."}),
            Map.entry(Roles.CREDIT_CONTROLLER, new String[] {"Credit controller", "Runs the credit desk and collections; decides smaller credit requests."}),
            Map.entry(Roles.FINANCE_SUPERVISOR, new String[] {"Finance supervisor", "Approves credit notes, refunds and journals; closes the month."}),
            Map.entry(Roles.FINANCE_MANAGER, new String[] {"Finance manager", "Approves the largest changes, budgets and approval rules."}),
            Map.entry(Roles.AUDITOR, new String[] {"Auditor", "Reads reports and the audit trail; changes nothing."}),
            Map.entry(Roles.EXECUTIVE, new String[] {"Executive", "Follows the command centre and reports."}),
            Map.entry(Roles.SYSTEM_ADMIN, new String[] {"System administrator", "Manages staff, settings and approval rules; cannot post money."}),
            Map.entry(Roles.SALES_MANAGER, new String[] {"Sales manager", "Approves distributor orders, assigns distributors to officers, sets targets."}),
            Map.entry(Roles.SALES_OFFICER, new String[] {"Sales officer", "Looks after assigned distributors, takes orders for them, prepares new distributors."}),
            Map.entry(Roles.APPOINTMENT_OFFICER, new String[] {"Appointment officer", "Runs the company fleet: keeps the trucks, drivers and routes, books trucks out, approves drivers' routes and fuel (never their own request), records fuel issued and follows trucks live."}),
            Map.entry(Roles.DRIVER, new String[] {"Driver", "Drives a company truck: sees their own trips on their phone, chooses the route, shares the truck's location on the road, confirms deliveries and asks for fuel."}),
            Map.entry(Roles.WEIGHBRIDGE_OPERATOR, new String[] {"Weighbridge operator", "Runs the gate and weighs trucks in and out; typed weights wait for the operations supervisor."}),
            Map.entry(Roles.RAW_MATERIAL_OFFICER, new String[] {"Raw material officer", "Confirms offloads into the raw-material warehouse, issues material to production and takes back what is unused."}),
            Map.entry(Roles.FINISHED_GOODS_OFFICER, new String[] {"Finished goods officer", "Plans production from confirmed orders, records the bags and tonnes made and keeps the finished goods."}),
            Map.entry(Roles.OPERATIONS_SUPERVISOR, new String[] {"Operations supervisor", "Approves typed weights, stored tares, stock adjustments, counts and bills of quantities; never their own."}),
            Map.entry(Roles.OPERATIONS_VIEWER, new String[] {"Operations viewer", "Sees plant operations; changes nothing."}),
            Map.entry(Roles.WEIGHBRIDGE_SUPERVISOR, new String[] {"Weighbridge supervisor", "Reviews weighing exceptions at the weighbridge and approves receipt adjustments; never their own."}),
            Map.entry(Roles.WAREHOUSE_OFFICER, new String[] {"Warehouse officer", "Confirms raw-material offloads into the warehouse."}),
            Map.entry(Roles.HSE_OFFICER, new String[] {"HSE officer", "Records incidents, hazards, inspections, permits to work, environmental readings and training; follows corrective actions."}),
            Map.entry(Roles.HSE_MANAGER, new String[] {"HSE manager", "Runs health, safety and environment: approves permits to work (never their own), closes incidents and sets the limits."}),
            Map.entry(Roles.LAB_ANALYST, new String[] {"Lab analyst", "Registers samples from raw materials to dispatch, records test results and bag weight checks."}),
            Map.entry(Roles.QUALITY_MANAGER, new String[] {"Quality manager", "Sets the specifications, accepts or rejects raw materials and releases or holds cement for dispatch."}),
            Map.entry(Roles.PROCUREMENT_OFFICER, new String[] {"Procurement officer", "Buys for the plant: quotes, purchase orders, suppliers and deliveries."}),
            Map.entry(Roles.GENERAL_MANAGER, new String[] {"General manager", "Sees the whole plant and approves requisitions and purchase orders."}),
            Map.entry(Roles.CONTROL_ROOM, new String[] {"Control room operator", "Enters the cement mill's readings from the DCS every hour."}),
            Map.entry(Roles.CORPORATE_AFFAIRS_OFFICER, new String[] {"Corporate affairs officer", "Logs corporate affairs requests, carries out the actions, files the evidence and keeps the licences."}),
            Map.entry(Roles.CORPORATE_AFFAIRS_HEAD, new String[] {"Head of corporate affairs", "Approves or returns corporate affairs requests (never their own) and follows progress by pillar."}),
            Map.entry(Roles.HR_ADMIN, new String[] {"HR administrator", "Runs HR & Payroll: employees, payroll, leave and HR settings."}),
            Map.entry(Roles.HR_OFFICER, new String[] {"HR officer", "Keeps employee records, attendance and leave, and prepares payroll."}),
            Map.entry(Roles.HR_MANAGER, new String[] {"HR manager", "Manages a team in HR & Payroll: their leave, attendance and performance."}),
            Map.entry(Roles.RECEPTIONIST, new String[] {"Receptionist", "Logs visitors and their hosts at the front desk, and can raise their own tickets."}),
            Map.entry(Roles.SECRETARY, new String[] {"Secretary", "Keeps the incoming and outgoing letter registers, takes the general manager's minutes, forwards letters and follows replies to closure."}),
            Map.entry(Roles.EMPLOYEE, new String[] {"Employee", "Sees their own payslips, leave and attendance in HR & Payroll."}),
            Map.entry(Roles.DISTRIBUTOR, new String[] {"Distributor", "Orders, pays and follows deliveries for their own account in the distributor portal."}),
            Map.entry(Roles.RETAILER, new String[] {"Retailer", "Orders cement through a distributor's account, added by that distributor; sees only their own orders, never the account's money."}));

    /** Manager and administrator roles: their sign-ins are watched, and giving one is audited on its own. */
    static final List<String> PRIVILEGED = List.of(Roles.FINANCE_MANAGER, Roles.SYSTEM_ADMIN);
    /** Sign-in events are kept 90 days in Keycloak; "last signed in" looks back that far. */
    static final Duration SIGN_IN_HISTORY = Duration.ofDays(90);

    private final IdentityDirectory directory;
    private final CustomersApi customers;
    private final AuditService audit;
    private final ApprovalsApi approvals;
    private final NotificationsApi notifications;
    private final FinanceProperties.Security security;

    public StaffService(IdentityDirectory directory, CustomersApi customers, AuditService audit, ApprovalsApi approvals,
                        NotificationsApi notifications, FinanceProperties properties) {
        this.directory = directory;
        this.customers = customers;
        this.audit = audit;
        this.approvals = approvals;
        this.notifications = notifications;
        this.security = properties.security();
    }

    /* ------------------------------------------------------------------ reading */

    public List<RoleInfo> roles() {
        return Roles.ALL.stream().map(r -> {
            // A role added without its text still shows (by its name), rather than emptying the whole list.
            String[] text = ROLE_TEXT.getOrDefault(r, new String[] {humanize(r), ""});
            return new RoleInfo(r, text[0], text[1], Roles.isPortal(r) ? "DISTRIBUTOR" : "STAFF",
                    RoleGrants.permissionsFor(Set.of(r)).stream().map(Enum::name).sorted().toList());
        }).toList();
    }

    private static String humanize(String role) {
        String words = role.replace('_', ' ');
        return words.isEmpty() ? words : Character.toUpperCase(words.charAt(0)) + words.substring(1);
    }

    public List<StaffMember> list() {
        List<Person> people = directory.people();
        Map<String, Set<String>> rolesById = rolesById();
        Map<String, Lockout> lockouts = new LinkedHashMap<>();
        Map<String, List<Session>> sessions = new LinkedHashMap<>();
        // Lockout and session state are per person in Keycloak: fetch them side by side.
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            Map<String, Future<Lockout>> l = new LinkedHashMap<>();
            Map<String, Future<List<Session>>> s = new LinkedHashMap<>();
            for (Person p : people) {
                l.put(p.id(), pool.submit(() -> directory.lockout(p.id())));
                s.put(p.id(), pool.submit(() -> directory.sessions(p.id())));
            }
            for (Person p : people) {
                lockouts.put(p.id(), getQuietly(l.get(p.id()), new Lockout(false, 0, null, null)));
                sessions.put(p.id(), getQuietly(s.get(p.id()), List.of()));
            }
        }
        String me = CurrentUserProvider.current().id();
        Map<String, Instant> lastSignIn = lastSignIns();
        Map<String, Pending> pending = pendingGrants();
        return people.stream()
                .map(p -> member(p, rolesById.getOrDefault(p.id(), Set.of()), lockouts.get(p.id()), sessions.get(p.id()), me,
                        lastSignIn.get(p.id()), pending.get(p.id())))
                .sorted(Comparator.comparing((StaffMember m) -> m.type()).reversed()
                        .thenComparing(m -> m.name().toLowerCase(Locale.ROOT)))
                .toList();
    }

    public StaffDetail detail(String id) {
        Person p = require(id);
        Set<String> roles = normalised(directory.rolesOf(id));
        Lockout lockout = directory.lockout(id);
        List<Session> sessions = directory.sessions(id);
        List<Credential> credentials = directory.credentials(id);
        Instant lastSignIn = quietly(() -> directory.events(List.of("LOGIN"), Instant.now().minus(SIGN_IN_HISTORY), 500)).stream()
                .filter(e -> id.equals(e.userId())).map(SignInEvent::time).max(Comparator.naturalOrder()).orElse(null);
        return new StaffDetail(member(p, roles, lockout, sessions, CurrentUserProvider.current().id(), lastSignIn, pendingGrants().get(id)),
                credentials, sessions, lockout);
    }

    /* ------------------------------------------------------------------ changing */

    public Created create(CreateInput in) {
        freshSecondFactor();
        String username = in.username() == null ? "" : in.username().trim().toLowerCase(Locale.ROOT);
        if (!USERNAME.matcher(username).matches()) {
            throw new BusinessRuleException("INVALID_USERNAME",
                    "Usernames are 3 to 40 lower-case letters, digits, dots, dashes or underscores, starting with a letter or digit.");
        }
        Names names = names(in.firstName(), in.lastName(), in.email());
        List<String> roles = validRoles(in.roles(), in.customerId());
        boolean given = in.password() != null && !in.password().isBlank();
        List<String> actions = new ArrayList<>(List.of("UPDATE_PASSWORD"));
        if (in.requireTwoFactor()) {
            actions.add("CONFIGURE_TOTP");
        }
        Map<String, List<String>> attributes = new LinkedHashMap<>();
        if (in.customerId() != null) {
            attributes.put(CUSTOMER_ATTRIBUTE, List.of(in.customerId().toString()));
        }
        String id = directory.create(new NewPerson(username, names.first(), names.last(), names.email(), true, actions, attributes,
                given ? in.password() : null, given));
        directory.grant(id, roles);
        // No password typed: they get an e-mail link to choose their own, valid for three days. If the e-mail can't be
        // sent, a temporary password is made instead, for the administrator to hand over.
        String password = given ? in.password() : null;
        boolean invited = false;
        if (!given) {
            try {
                directory.sendActionsEmail(id, actions, StaffApiAdapter.INVITE_SECONDS);
                invited = true;
            } catch (RuntimeException e) {
                org.slf4j.LoggerFactory.getLogger(StaffService.class)
                        .warn("Set-password e-mail to {} could not be sent ({}); giving a temporary password instead", username, e.getMessage());
                password = Passwords.temporary();
                directory.setPassword(id, password, true);
            }
        }
        Map<String, Object> after = new LinkedHashMap<>(snapshot(username, names, roles, in.customerId(), true, actions));
        after.put("invitationEmailed", invited);
        audit.record("staff.created", "user", id, null, after);
        auditPrivileged(id, username, List.of(), roles);
        return new Created(detail(id).member(), password, invited);
    }

    public StaffMember update(String id, UpdateInput in) {
        freshSecondFactor();
        Person p = require(id);
        Set<String> pmsCurrent = normalised(directory.rolesOf(id)).stream().filter(Roles.ALL::contains).collect(Collectors.toSet());
        Names names = names(in.firstName(), in.lastName(), in.email());
        // Roles left out means "keep them as they are", including the distributor link.
        UUID customerId = in.roles() == null ? customerOf(p) : in.customerId();
        List<String> roles = in.roles() == null ? Roles.ALL.stream().filter(pmsCurrent::contains).toList() : validRoles(in.roles(), customerId);
        if (in.roles() == null && roles.stream().noneMatch(Roles::isPortal) && !roles.contains(Roles.EMPLOYEE)) {
            roles = Stream.concat(roles.stream(), Stream.of(Roles.EMPLOYEE)).toList();
        }
        Set<String> wanted = new HashSet<>(roles);
        // Being made an employee is no change of access worth guarding: an administrator who isn't one yet still edits their own name.
        if (!beyondEmployee(wanted).equals(beyondEmployee(pmsCurrent))) {
            if (isMe(id)) {
                throw new BusinessRuleException("OWN_ROLES", "You can't change your own roles. Ask another administrator.");
            }
            if (pmsCurrent.contains(Roles.SYSTEM_ADMIN) && !wanted.contains(Roles.SYSTEM_ADMIN) && p.enabled()) {
                requireAnotherAdmin(id);
            }
        }
        boolean wasCustomer = pmsCurrent.stream().anyMatch(Roles::isPortal);
        boolean isCustomer = wanted.stream().anyMatch(Roles::isPortal);
        if (wasCustomer != isCustomer && !pmsCurrent.isEmpty()) {
            throw new BusinessRuleException("KIND_CHANGE",
                    "A distributor login can't become a staff account, or the other way round. Create a separate sign-in instead.");
        }
        Map<String, List<String>> attributes = new LinkedHashMap<>(p.attributes() == null ? Map.of() : p.attributes());
        if (isCustomer) {
            attributes.put(CUSTOMER_ATTRIBUTE, List.of(customerId.toString()));
        } else {
            attributes.remove(CUSTOMER_ATTRIBUTE);
        }
        Map<String, Object> before = snapshot(p.username(), new Names(p.firstName(), p.lastName(), p.email()),
                List.copyOf(pmsCurrent), customerOf(p), p.enabled(), p.requiredActions());
        directory.update(p.with(names.first(), names.last(), names.email(), p.enabled(), p.requiredActions(), attributes));
        Set<String> add = new HashSet<>(wanted);
        add.removeAll(pmsCurrent);
        Set<String> remove = new HashSet<>(pmsCurrent);
        remove.removeAll(wanted);
        directory.grant(id, add);
        directory.revoke(id, remove);
        List<String> applied = Roles.ALL.stream().filter(r -> (pmsCurrent.contains(r) && !remove.contains(r)) || add.contains(r)).toList();
        audit.record("staff.updated", "user", id, before,
                snapshot(p.username(), names, applied, isCustomer ? customerId : null, p.enabled(), p.requiredActions()));
        if (!add.isEmpty() || !remove.isEmpty()) {
            tell(p, names.email(), "Golden Cement Ghana Ltd.: your roles changed",
                    "Your access to the Golden Cement Ghana Ltd. finance system changed. You now have: " + labels(applied) + ".\n\n"
                            + "If you didn't expect this, tell your system administrator.", "roles");
        }
        auditPrivileged(id, p.username(), List.copyOf(pmsCurrent), List.copyOf(add));
        return detail(id).member();
    }

    public StaffMember suspend(String id, String reason) {
        freshSecondFactor();
        if (reason == null || reason.trim().length() < 3) {
            throw new BusinessRuleException("REASON_REQUIRED", "Say why the account is being suspended.");
        }
        Person p = require(id);
        if (isMe(id)) {
            throw new BusinessRuleException("OWN_ACCOUNT", "You can't suspend your own account.");
        }
        if (directory.rolesOf(id).contains(Roles.SYSTEM_ADMIN) && p.enabled()) {
            requireAnotherAdmin(id);
        }
        directory.update(p.with(p.firstName(), p.lastName(), p.email(), false, p.requiredActions(), p.attributes()));
        directory.signOut(id);
        audit.record("staff.suspended", "user", id, Map.of("enabled", p.enabled()), Map.of("enabled", false, "reason", reason.trim()));
        tell(p, p.email(), "Golden Cement Ghana Ltd.: your account is suspended",
                "Your account on the Golden Cement Ghana Ltd. finance system has been suspended, so you can't sign in. Ask your system administrator if you need it back.", "suspended");
        return detail(id).member();
    }

    public StaffMember reactivate(String id) {
        freshSecondFactor();
        Person p = require(id);
        directory.update(p.with(p.firstName(), p.lastName(), p.email(), true, p.requiredActions(), p.attributes()));
        directory.unlock(id);
        audit.record("staff.reactivated", "user", id, Map.of("enabled", p.enabled()), Map.of("enabled", true));
        tell(p, p.email(), "Golden Cement Ghana Ltd.: your account is active again",
                "Your account on the Golden Cement Ghana Ltd. finance system has been reactivated. You can sign in again.", "reactivated");
        return detail(id).member();
    }

    public void delete(String id, String confirm) {
        freshSecondFactor();
        Person p = require(id);
        if (confirm == null || !confirm.trim().equalsIgnoreCase(p.username())) {
            throw new BusinessRuleException("CONFIRMATION_MISMATCH", "Type the username " + p.username() + " to confirm the deletion.");
        }
        if (isMe(id)) {
            throw new BusinessRuleException("OWN_ACCOUNT", "You can't delete your own account.");
        }
        Set<String> roles = directory.rolesOf(id);
        if (roles.contains(Roles.SYSTEM_ADMIN) && p.enabled()) {
            requireAnotherAdmin(id);
        }
        Map<String, Object> before = snapshot(p.username(), new Names(p.firstName(), p.lastName(), p.email()),
                roles.stream().filter(Roles.ALL::contains).sorted().toList(), customerOf(p), p.enabled(), p.requiredActions());
        directory.delete(id);
        audit.record("staff.deleted", "user", id, before, null);
    }

    public PasswordReset resetPassword(String id) {
        freshSecondFactor();
        Person p = require(id);
        refuseTakeover(id, "reset the password of", "You can't set a temporary password for a finance manager or system administrator. "
                + "Require the action \"change password\" for them instead, so they choose it themselves when they next sign in.");
        String password = Passwords.temporary();
        directory.setPassword(id, password, true);
        directory.signOut(id);
        audit.record("staff.password_reset", "user", id, null, Map.of("username", p.username(), "temporary", true, "sessionsEnded", true));
        tell(p, p.email(), "Golden Cement Ghana Ltd.: your password was reset",
                "An administrator reset your password for the Golden Cement Ghana Ltd. finance system and signed you out everywhere. They will give you a "
                        + "temporary password; you'll choose your own when you next sign in.\n\nIf you didn't ask for this, tell your system administrator.",
                "password");
        return new PasswordReset(password);
    }

    public StaffMember require(String id, List<String> actions) {
        freshSecondFactor();
        Person p = require(id);
        if (actions == null || actions.isEmpty() || !ALLOWED_ACTIONS.containsAll(actions)) {
            throw new BusinessRuleException("INVALID_ACTION", "Choose from: change password, set up an authenticator app, check their details.");
        }
        List<String> next = new ArrayList<>(p.requiredActions());
        actions.stream().filter(a -> !next.contains(a)).forEach(next::add);
        directory.update(p.with(p.firstName(), p.lastName(), p.email(), p.enabled(), next, p.attributes()));
        audit.record("staff.actions_required", "user", id, Map.of("requiredActions", p.requiredActions()), Map.of("requiredActions", next));
        return detail(id).member();
    }

    public StaffMember unlock(String id) {
        freshSecondFactor();
        require(id);
        Lockout before = directory.lockout(id);
        directory.unlock(id);
        audit.record("staff.unlocked", "user", id, Map.of("locked", before.locked(), "failures", before.failures()), Map.of("locked", false));
        return detail(id).member();
    }

    public void signOut(String id) {
        freshSecondFactor();
        Person p = require(id);
        int sessions = directory.sessions(id).size();
        directory.signOut(id);
        audit.record("staff.signed_out", "user", id, Map.of("sessions", sessions), Map.of("username", p.username(), "sessions", 0));
    }

    public StaffMember removeCredential(String id, String credentialId) {
        freshSecondFactor();
        Person p = require(id);
        refuseTakeover(id, "remove a sign-in method from", "You can't remove a sign-in method from a finance manager or system administrator here. "
                + "The server administrator does it in the identity server's admin console.");
        Credential c = directory.credentials(id).stream().filter(x -> x.id().equals(credentialId)).findFirst()
                .orElseThrow(() -> new NotFoundException("That sign-in method"));
        if ("password".equals(c.type())) {
            throw new BusinessRuleException("PASSWORD_CREDENTIAL", "A password can't be removed. Reset it instead.");
        }
        directory.deleteCredential(id, credentialId);
        audit.record("staff.credential_removed", "user", id, Map.of("type", c.type(), "label", Objects.toString(c.label(), "")), null);
        tell(p, p.email(), "A sign-in method was removed from your account",
                "An administrator removed a sign-in method (" + Objects.toString(c.label(), c.type()) + ") from your account on the Golden Cement Ghana Ltd. finance system."
                        + "\n\nIf you didn't ask for this, tell your system administrator.", "credential");
        return detail(id).member();
    }

    /* ------------------------------------------------------------------ access review */

    /** Everyone with a sign-in, their roles and when they last signed in: for the quarterly access review. */
    public String accessReviewCsv() {
        List<StaffMember> all = list();
        StringBuilder csv = new StringBuilder("Username,Name,Email,Type,Roles,Awaiting approval,Status,Second factor,Last signed in,Created\n");
        for (StaffMember m : all) {
            csv.append(String.join(",", cell(m.username()), cell(m.name()), cell(m.email()), cell(m.type()), cell(labels(m.roles())),
                    cell(labels(m.pendingRoles())), cell(m.status()), m.twoFactor() ? "Yes" : "No",
                    cell(m.lastSignIn() == null ? "" : m.lastSignIn().toString()), cell(m.createdAt() == null ? "" : m.createdAt().toString())))
                    .append("\n");
        }
        audit.record("staff.access_review_exported", "user", "all", null, Map.of("people", all.size()));
        return csv.toString();
    }

    private static String cell(String v) {
        String s = v == null ? "" : v;
        // Spreadsheet formulas from data are never run: prefix anything that could start one.
        if (!s.isEmpty() && "=+-@\t\r".indexOf(s.charAt(0)) >= 0) {
            s = "'" + s;
        }
        return "\"" + s.replace("\"", "\"\"") + "\"";
    }

    /* ------------------------------------------------------------------ privileged roles */

    /**
     * Records, on its own audit line, that a system administrator gave someone the finance manager or system
     * administrator role. The role is already given: an administrator's word is enough.
     */
    private void auditPrivileged(String id, String username, List<String> before, List<String> given) {
        List<String> privileged = Roles.ALL.stream().filter(given::contains).filter(PRIVILEGED::contains).toList();
        if (!privileged.isEmpty()) {
            audit.record("staff.privileged_granted", "user", id, Map.of("roles", before.stream().sorted().toList()),
                    Map.of("username", username, "added", privileged, "by", CurrentUserProvider.current().label()));
        }
    }

    /**
     * Requests made before administrators' roles applied at once, still waiting for a finance manager: the
     * roles are given now (as the administrator asked) and the request is closed. A request for someone who
     * has since been deleted, suspended or turned into a distributor login is closed without giving anything.
     * Returns how many requests were closed.
     */
    public int settleWaitingRoleRequests() {
        int closed = 0;
        for (ApprovalsApi.Pending r : approvals.pending(ActionTypes.STAFF_ROLE_GRANT)) {
            String id = String.valueOf(r.payload().get("userId"));
            List<String> roles = r.payload().get("roles") instanceof List<?> list
                    ? list.stream().map(String::valueOf).filter(Roles.ALL::contains).distinct().toList() : List.of();
            Optional<Person> person = directory.person(id);
            Set<String> current = person.map(p -> normalised(directory.rolesOf(id))).orElse(Set.of());
            String reason;
            if (person.isEmpty() || !person.get().enabled() || current.stream().anyMatch(Roles::isPortal) || roles.isEmpty()) {
                reason = person.isEmpty() ? "The account no longer exists."
                        : !person.get().enabled() ? person.get().username() + " is suspended; give the role again from Manage Staff if they come back."
                        : roles.isEmpty() ? "The request names no role." : "A distributor login can't hold staff roles.";
            } else {
                List<String> missing = roles.stream().filter(role -> !current.contains(role)).toList();
                directory.grant(id, missing);
                audit.record("staff.role_granted", "user", id, Map.of("roles", current.stream().filter(Roles.ALL::contains).sorted().toList()),
                        Map.of("added", roles, "request", r.requestNo(), "reason", "Given by a system administrator; no approval needed."));
                Person p = person.get();
                tell(p, p.email(), "Golden Cement Ghana Ltd.: you have a new role",
                        "You now have the " + labels(roles) + " role in the Golden Cement Ghana Ltd. finance system.\n\n"
                                + "If you didn't expect this, tell your system administrator.", "roles");
                reason = "Given directly: roles a system administrator gives no longer need approval.";
            }
            approvals.withdraw(r.id(), reason);
            closed++;
        }
        return closed;
    }

    /** Pending privileged grants, by person. */
    private Map<String, Pending> pendingGrants() {
        Map<String, Pending> out = new LinkedHashMap<>();
        for (ApprovalsApi.Pending p : quietly(() -> approvals.pending(ActionTypes.STAFF_ROLE_GRANT))) {
            Object userId = p.payload().get("userId");
            Object roles = p.payload().get("roles");
            if (userId != null && roles instanceof List<?> list) {
                Pending prev = out.get(String.valueOf(userId));
                List<String> all = new ArrayList<>(prev == null ? List.of() : prev.roles());
                list.forEach(r -> { if (!all.contains(String.valueOf(r))) all.add(String.valueOf(r)); });
                out.put(String.valueOf(userId), new Pending(all, p.requestNo()));
            }
        }
        return out;
    }

    record Pending(List<String> roles, String requestNo) {
    }

    /* ------------------------------------------------------------------ rules */

    private void refuseTakeover(String id, String what, String privilegedMessage) {
        if (isMe(id)) {
            throw new BusinessRuleException("OWN_ACCOUNT", "You can't " + what + " your own account here. Ask another system administrator.");
        }
        Set<String> held = directory.rolesOf(id);
        if (PRIVILEGED.stream().anyMatch(held::contains)) {
            throw new BusinessRuleException("SECOND_ADMIN_REQUIRED", privilegedMessage);
        }
    }

    /** When step-up is enforced, staff changes need a sign-in with a second factor (acr 2). */
    private void freshSecondFactor() {
        CurrentUser user = CurrentUserProvider.current();
        if (security.requireStepUp() && !user.isSystem() && user.acr().compareTo(security.stepUpAcr()) < 0) {
            throw new BusinessRuleException("STEP_UP_REQUIRED", "Confirm it's you with your authenticator code before changing staff accounts.");
        }
    }

    /** Tells the person by e-mail (queued in the outbox; sent when e-mail is switched on in Settings). */
    private void tell(Person p, String email, String subject, String body, String kind) {
        if (email == null || email.isBlank()) {
            return;
        }
        String hello = p.firstName() == null || p.firstName().isBlank() ? "Hello," : "Hello " + p.firstName() + ",";
        notifications.queue(NotificationsApi.Message.email(email, subject, hello + "\n\n" + body + "\n\nGolden Cement Ghana Ltd. · Finance & Billing", "user",
                uuidOrNull(p.id()), null));
    }

    private Map<String, Instant> lastSignIns() {
        Map<String, Instant> out = new LinkedHashMap<>();
        for (SignInEvent e : quietly(() -> directory.events(List.of("LOGIN"), Instant.now().minus(SIGN_IN_HISTORY), 10_000))) {
            if (e.userId() != null) {
                out.merge(e.userId(), e.time(), (a, b) -> a.isAfter(b) ? a : b);
            }
        }
        return out;
    }

    static String labels(List<String> roles) {
        return roles == null || roles.isEmpty() ? "no roles"
                : roles.stream().map(r -> ROLE_TEXT.containsKey(r) ? ROLE_TEXT.get(r)[0] : r).collect(Collectors.joining(", "));
    }

    private static UUID uuidOrNull(String id) {
        try {
            return UUID.fromString(id);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** Extras (sign-in history, pending approvals) never stop the staff list from loading. */
    private static <T> List<T> quietly(java.util.function.Supplier<List<T>> work) {
        try {
            return work.get();
        } catch (RuntimeException e) {
            return List.of();
        }
    }

    private Person require(String id) {
        return directory.person(id).orElseThrow(() -> NotFoundException.of("Person", id));
    }

    private boolean isMe(String id) {
        return id.equals(CurrentUserProvider.current().id());
    }

    private void requireAnotherAdmin(String id) {
        Set<String> admins = directory.members(List.of(Roles.SYSTEM_ADMIN)).getOrDefault(Roles.SYSTEM_ADMIN, Set.of());
        long others = admins.stream().filter(a -> !a.equals(id))
                .map(directory::person).flatMap(Optional::stream).filter(Person::enabled).count();
        if (others == 0) {
            throw new BusinessRuleException("LAST_ADMIN", "This is the last active system administrator. Give another person the role first.");
        }
    }

    private List<String> validRoles(List<String> roles, UUID customerId) {
        List<String> clean = roles == null ? List.of() : roles.stream().filter(Objects::nonNull).map(String::trim).distinct().toList();
        if (clean.isEmpty()) {
            throw new BusinessRuleException("ROLE_REQUIRED", "Choose at least one role.");
        }
        List<String> unknown = clean.stream().filter(r -> !Roles.ALL.contains(r)).toList();
        if (!unknown.isEmpty()) {
            throw new BusinessRuleException("UNKNOWN_ROLE", "These are not roles of this system: " + String.join(", ", unknown) + ".");
        }
        if (clean.stream().anyMatch(Roles::isPortal)) {
            if (clean.size() > 1) {
                throw new BusinessRuleException("CUSTOMER_ONLY", "A distributor login can't also hold staff roles.");
            }
            if (customerId == null) {
                throw new BusinessRuleException("CUSTOMER_REQUIRED", "Choose the distributor this login belongs to.");
            }
            CustomerView c = customers.find(customerId).orElseThrow(() -> new BusinessRuleException("UNKNOWN_CUSTOMER", "That distributor does not exist."));
            if (!"ACTIVE".equals(c.status())) {
                throw new BusinessRuleException("CUSTOMER_NOT_ACTIVE", c.name() + " is " + c.status().toLowerCase(Locale.ROOT) + "; activate the account first.");
            }
        } else if (customerId != null) {
            throw new BusinessRuleException("STAFF_NOT_CUSTOMER", "Staff accounts are not linked to a distributor.");
        } else if (!clean.contains(Roles.EMPLOYEE)) {
            // Every member of staff is also an employee in HR & Payroll; distributor and retailer logins never are.
            clean = Stream.concat(clean.stream(), Stream.of(Roles.EMPLOYEE)).toList();
        }
        return clean;
    }

    /** A person's roles apart from the employee role every member of staff holds. */
    private static Set<String> beyondEmployee(Set<String> roles) {
        Set<String> out = new HashSet<>(roles);
        out.remove(Roles.EMPLOYEE);
        return out;
    }

    private static Names names(String first, String last, String email) {
        String f = first == null ? "" : first.trim();
        String l = last == null ? "" : last.trim();
        String e = email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
        if (f.isEmpty() || l.isEmpty()) {
            throw new BusinessRuleException("NAME_REQUIRED", "Enter both a first and a last name.");
        }
        if (!EMAIL.matcher(e).matches()) {
            throw new BusinessRuleException("EMAIL_INVALID", "Enter a valid email address; it is also used to sign in.");
        }
        return new Names(f, l, e);
    }

    private Map<String, Set<String>> rolesById() {
        Map<String, Set<String>> out = new LinkedHashMap<>();
        List<String> all = new ArrayList<>(Roles.ALL);
        all.add(Roles.CUSTOMER); // sign-ins made before distributors had their own role
        directory.members(all).forEach((role, ids) -> ids.forEach(id -> out.computeIfAbsent(id, k -> new HashSet<>())
                .add(Roles.isDistributor(role) ? Roles.DISTRIBUTOR : role)));
        return out;
    }

    /** The former "customer" role counts as the distributor role. */
    private static Set<String> normalised(Set<String> roles) {
        return roles.stream().map(r -> Roles.isDistributor(r) ? Roles.DISTRIBUTOR : r).collect(Collectors.toSet());
    }

    private StaffMember member(Person p, Set<String> roles, Lockout lockout, List<Session> sessions, String me, Instant lastSignIn,
                               Pending pending) {
        List<String> pmsRoles = Roles.ALL.stream().filter(roles::contains).toList();
        UUID customerId = customerOf(p);
        CustomerView customer = customerId == null ? null : customers.find(customerId).orElse(null);
        boolean locked = lockout != null && lockout.locked();
        String status = !p.enabled() ? "SUSPENDED" : locked ? "LOCKED" : p.requiredActions().isEmpty() ? "ACTIVE" : "SETUP_PENDING";
        Instant lastActive = sessions.stream().map(Session::lastAccess).filter(Objects::nonNull).max(Comparator.naturalOrder()).orElse(null);
        String name = (Objects.toString(p.firstName(), "") + " " + Objects.toString(p.lastName(), "")).trim();
        return new StaffMember(p.id(), p.username(), p.firstName(), p.lastName(), name.isEmpty() ? p.username() : name, p.email(),
                pmsRoles.stream().anyMatch(Roles::isPortal) ? "DISTRIBUTOR" : "STAFF", pmsRoles, status, p.enabled(), locked, p.totp(),
                p.requiredActions(), customerId, customer == null ? null : customer.name(), customer == null ? null : customer.code(),
                p.createdAt(), sessions.size(), lastActive, p.id().equals(me), lastSignIn,
                pending == null ? List.of() : pending.roles(), pending == null ? null : pending.requestNo());
    }

    private static UUID customerOf(Person p) {
        String v = p.attribute(CUSTOMER_ATTRIBUTE);
        try {
            return v == null ? null : UUID.fromString(v);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static Map<String, Object> snapshot(String username, Names names, List<String> roles, UUID customerId, boolean enabled,
                                                List<String> actions) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("username", username);
        m.put("name", names.first() + " " + names.last());
        m.put("email", names.email());
        m.put("roles", roles.stream().sorted().toList());
        if (customerId != null) {
            m.put("customerId", customerId.toString());
        }
        m.put("enabled", enabled);
        m.put("requiredActions", actions);
        return m;
    }

    private static <T> T getQuietly(Future<T> f, T fallback) {
        try {
            return f.get();
        } catch (Exception e) {
            return fallback;
        }
    }

    private record Names(String first, String last, String email) {
    }

    /* ------------------------------------------------------------------ shapes */

    public record RoleInfo(String name, String label, String description, String kind, List<String> permissions) {
    }

    public record StaffMember(String id, String username, String firstName, String lastName, String name, String email, String type,
                              List<String> roles, String status, boolean enabled, boolean locked, boolean twoFactor,
                              List<String> requiredActions, UUID customerId, String customerName, String customerCode,
                              Instant createdAt, int activeSessions, Instant lastActive, boolean you, Instant lastSignIn,
                              List<String> pendingRoles, String pendingRequestNo) {
    }

    public record StaffDetail(StaffMember member, List<Credential> credentials, List<Session> sessions, Lockout lockout) {
    }

    public record CreateInput(String username, String firstName, String lastName, String email, List<String> roles, UUID customerId,
                              String password, boolean requireTwoFactor) {
    }

    public record UpdateInput(String firstName, String lastName, String email, List<String> roles, UUID customerId) {
    }

    /** {@code temporaryPassword} is set only when no set-password e-mail went ({@code invitationSent} false). */
    public record Created(StaffMember member, String temporaryPassword, boolean invitationSent) {
    }

    public record PasswordReset(String temporaryPassword) {
    }
}
