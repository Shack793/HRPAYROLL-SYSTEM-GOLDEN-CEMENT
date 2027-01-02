package com.pms.finance.staff.internal;

import com.pms.finance.customers.CustomersApi;
import com.pms.finance.customers.CustomersApi.CustomerView;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.security.Roles;
import com.pms.finance.staff.StaffApi;
import com.pms.finance.staff.internal.IdentityDirectory.NewPerson;
import com.pms.finance.staff.internal.IdentityDirectory.Person;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** {@link StaffApi} over the identity directory. Every change is audited; passwords never are. */
@Service
@Transactional
class StaffApiAdapter implements StaffApi {

    private static final Logger log = LoggerFactory.getLogger(StaffApiAdapter.class);
    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");
    /** How long the "choose your password" link stays valid. */
    static final int INVITE_SECONDS = 72 * 3600;

    private final IdentityDirectory directory;
    private final CustomersApi customers;
    private final AuditService audit;

    StaffApiAdapter(IdentityDirectory directory, CustomersApi customers, AuditService audit) {
        this.directory = directory;
        this.customers = customers;
        this.audit = audit;
    }

    // These two lookups ask only the sign-in directory, never the database, so they stay out of the caller's
    // transaction: when the directory is away, a caller that can do without the answer (a notice's recipients)
    // carries on, instead of finding its own work, such as the order being sent, rolled back.
    @Override
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public List<Member> withRole(String role) {
        Set<String> ids = directory.members(List.of(role)).getOrDefault(role, Set.of());
        return ids.stream().map(directory::person).flatMap(Optional::stream).filter(Person::enabled).map(StaffApiAdapter::member)
                .sorted(Comparator.comparing(Member::name)).toList();
    }

    @Override
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public List<Member> staff() {
        List<String> roles = Roles.ALL.stream().filter(r -> !Roles.isPortal(r)).toList();
        Map<String, Set<String>> byRole = directory.members(roles);
        Set<String> ids = new LinkedHashSet<>();
        roles.forEach(r -> ids.addAll(byRole.getOrDefault(r, Set.of())));
        Map<String, Set<String>> portal = directory.members(Roles.ALL.stream().filter(Roles::isPortal).toList());
        portal.values().forEach(ids::removeAll);
        return ids.stream().map(directory::person).flatMap(Optional::stream).filter(Person::enabled).map(StaffApiAdapter::member)
                .sorted(Comparator.comparing(Member::name)).toList();
    }

    @Override
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public Optional<Member> member(String id) {
        return directory.person(id).map(StaffApiAdapter::member);
    }

    @Override
    public Optional<Member> colleague(String idOrEmail) {
        String key = idOrEmail == null ? "" : idOrEmail.trim();
        Optional<Person> person;
        if (key.contains("@")) {
            person = key.length() > 254 ? Optional.empty() : directory.byEmail(key.toLowerCase(java.util.Locale.ROOT));
        } else {
            // A sign-in id goes into the directory's URL: only its own characters are accepted.
            person = key.matches("[A-Za-z0-9-]{1,64}") ? directory.person(key) : Optional.empty();
        }
        return person.filter(Person::enabled)
                .filter(p -> directory.rolesOf(p.id()).stream().noneMatch(Roles::isPortal))
                .map(StaffApiAdapter::member);
    }

    @Override
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public List<Member> everyone() {
        return directory.people().stream().filter(Person::enabled).map(StaffApiAdapter::member)
                .sorted(Comparator.comparing(Member::name)).toList();
    }

    @Override
    public PortalLogin createDistributorLogin(UUID customerId, String firstName, String lastName, String email, String password) {
        return createPortalLogin(customerId, firstName, lastName, email, password, Roles.DISTRIBUTOR);
    }

    @Override
    public PortalLogin createRetailerLogin(UUID customerId, String firstName, String lastName, String email, String password) {
        return createPortalLogin(customerId, firstName, lastName, email, password, Roles.RETAILER);
    }

    @Override
    public boolean makeRetailer(String id) {
        Set<String> roles;
        try {
            roles = directory.rolesOf(id);
        } catch (NotFoundException e) {
            return false;
        }
        if (roles.stream().noneMatch(Roles::isPortal)) {
            throw new BusinessRuleException("NOT_DISTRIBUTOR_LOGIN", "Only distributor sign-ins can be made retailers.");
        }
        List<String> distributor = roles.stream().filter(Roles::isDistributor).toList();
        if (roles.contains(Roles.RETAILER) && distributor.isEmpty()) {
            return false;
        }
        if (!roles.contains(Roles.RETAILER)) {
            directory.grant(id, List.of(Roles.RETAILER));
        }
        if (!distributor.isEmpty()) {
            directory.revoke(id, distributor);
        }
        directory.signOut(id);
        audit.record("staff.role_changed", "user", id, Map.of("roles", roles.stream().filter(Roles::isPortal).sorted().toList()),
                Map.of("roles", List.of(Roles.RETAILER), "why", "team members of a distributor are retailers"));
        return true;
    }

    private PortalLogin createPortalLogin(UUID customerId, String firstName, String lastName, String email, String password, String role) {
        CustomerView c = customers.find(customerId).orElseThrow(() -> NotFoundException.of("Distributor", customerId));
        if (!c.active()) {
            throw new BusinessRuleException("CUSTOMER_NOT_ACTIVE", c.name() + " is " + c.status().toLowerCase(Locale.ROOT) + ".");
        }
        String first = Objects.toString(firstName, "").trim();
        String last = Objects.toString(lastName, "").trim();
        String mail = Objects.toString(email, "").trim().toLowerCase(Locale.ROOT);
        if (first.isEmpty() || last.isEmpty()) {
            throw new BusinessRuleException("NAME_REQUIRED", "Enter both a first and a last name.");
        }
        if (!EMAIL.matcher(mail).matches()) {
            throw new BusinessRuleException("EMAIL_INVALID", "Enter a valid email address; it is how they sign in.");
        }
        boolean given = password != null && !password.isEmpty();
        if (given) {
            Passwords.requireStrong(password, mail);
        }
        Map<String, List<String>> attributes = new LinkedHashMap<>();
        attributes.put(StaffService.CUSTOMER_ATTRIBUTE, List.of(customerId.toString()));
        String id = directory.create(new NewPerson(mail, first, last, mail, true, List.of("UPDATE_PASSWORD"), attributes,
                given ? password : null, given));
        directory.grant(id, List.of(role));
        if (given) {
            audit.record("staff.distributor_login_created", "user", id, null,
                    Map.of("username", mail, "distributor", c.code(), "role", role, "invitationEmailed", false));
            return new PortalLogin(id, mail, null, false);
        }
        String temporary = null;
        boolean sent;
        try {
            directory.sendActionsEmail(id, List.of("UPDATE_PASSWORD"), INVITE_SECONDS);
            sent = true;
        } catch (RuntimeException e) {
            log.warn("Invitation e-mail to {} could not be sent ({}); giving a temporary password instead", mail, e.getMessage());
            temporary = Passwords.temporary();
            directory.setPassword(id, temporary, true);
            sent = false;
        }
        audit.record("staff.distributor_login_created", "user", id, null,
                Map.of("username", mail, "distributor", c.code(), "role", role, "invitationEmailed", sent));
        return new PortalLogin(id, mail, temporary, sent);
    }

    @Override
    public void setDistributorPassword(String id, String password) {
        Person p = distributorLogin(id);
        Passwords.requireStrong(password, p.username());
        if (p.email() != null) {
            Passwords.requireStrong(password, p.email());
        }
        directory.setPassword(id, password, true);
        directory.signOut(id);
        audit.record("staff.password_reset", "user", id, null,
                Map.of("username", p.username(), "temporary", true, "sessionsEnded", true, "portal", true));
    }

    @Override
    public void setDistributorLoginEnabled(String id, boolean enabled) {
        Person p = distributorLogin(id);
        directory.update(p.with(p.firstName(), p.lastName(), p.email(), enabled, p.requiredActions(), p.attributes()));
        if (!enabled) {
            directory.signOut(id);
        }
        audit.record(enabled ? "staff.reactivated" : "staff.suspended", "user", id, Map.of("enabled", p.enabled()),
                Map.of("enabled", enabled, "by", "distributor owner"));
    }

    @Override
    public void deleteDistributorLogin(String id) {
        Person p = distributorLogin(id);
        directory.delete(id);
        audit.record("staff.deleted", "user", id, Map.of("username", p.username(), "by", "distributor owner"), null);
    }

    @Override
    public void renameDistributorLogin(String id, String firstName, String lastName) {
        Person p = distributorLogin(id);
        String first = Objects.toString(firstName, "").trim();
        String last = Objects.toString(lastName, "").trim();
        if (first.isEmpty() || last.isEmpty()) {
            throw new BusinessRuleException("NAME_REQUIRED", "Enter both a first and a last name.");
        }
        directory.update(p.with(first, last, p.email(), p.enabled(), p.requiredActions(), p.attributes()));
        audit.record("staff.updated", "user", id, Map.of("firstName", Objects.toString(p.firstName(), ""), "lastName", Objects.toString(p.lastName(), "")),
                Map.of("firstName", first, "lastName", last, "by", "distributor owner"));
    }

    @Override
    public void signOutDistributor(String id) {
        distributorLogin(id);
        directory.signOut(id);
        audit.record("staff.signed_out", "user", id, null, Map.of("by", "distributor owner"));
    }

    @Override
    @Transactional(readOnly = true)
    public Map<String, LoginState> distributorLoginStates(Collection<String> ids) {
        Map<String, LoginState> out = new HashMap<>();
        for (String id : ids) {
            try {
                directory.person(id).ifPresent(p -> {
                    List<IdentityDirectory.Session> sessions = p.enabled() ? directory.sessions(id) : List.of();
                    Instant last = sessions.stream().map(IdentityDirectory.Session::lastAccess).filter(Objects::nonNull)
                            .max(Comparator.naturalOrder()).orElse(null);
                    out.put(id, new LoginState(p.enabled(), p.requiredActions().contains("UPDATE_PASSWORD"), sessions.size(), last));
                });
            } catch (RuntimeException e) {
                log.debug("Sign-in state for {} unavailable: {}", id, e.getMessage());
            }
        }
        return out;
    }

    @Override
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public SecondFactors distributorSecondFactors(String id) {
        distributorLogin(id);
        return secondFactors(directory.credentials(id));
    }

    @Override
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public List<PortalSignIn> distributorSignIns(UUID customerId) {
        List<PortalSignIn> out = new ArrayList<>();
        for (Person p : directory.withAttribute("customer_id", customerId.toString())) {
            Set<String> roles = directory.rolesOf(p.id());
            if (roles.stream().noneMatch(Roles::isPortal)) {
                continue; // a staff sign-in that happens to carry the attribute is never listed or reset here
            }
            boolean retailer = roles.contains(Roles.RETAILER) && roles.stream().noneMatch(Roles::isDistributor);
            out.add(new PortalSignIn(p.id(), p.username(), member(p).name(), p.email(), p.enabled(), retailer,
                    secondFactors(directory.credentials(p.id()))));
        }
        // The owner first, then by name.
        out.sort(Comparator.comparing(PortalSignIn::retailer).thenComparing(s -> s.name().toLowerCase(Locale.ROOT)));
        return out;
    }

    @Override
    public List<String> resetDistributorSecondFactor(String id) {
        Person p = distributorLogin(id);
        List<IdentityDirectory.Credential> factors = directory.credentials(id).stream()
                .filter(c -> SECOND_FACTORS.contains(c.type())).toList();
        for (IdentityDirectory.Credential c : factors) {
            directory.deleteCredential(id, c.id());
        }
        List<String> kinds = factors.stream().map(c -> "otp".equals(c.type()) ? "authenticator" : "passkey").distinct().toList();
        audit.record("staff.second_factor_reset", "user", id, Map.of("removed", kinds), Map.of("username", p.username()));
        return kinds;
    }

    /** Keycloak's credential types for an authenticator app and for passkeys or security keys. */
    private static final Set<String> SECOND_FACTORS = Set.of("otp", "webauthn", "webauthn-passwordless");

    private static SecondFactors secondFactors(List<IdentityDirectory.Credential> credentials) {
        return new SecondFactors(credentials.stream().anyMatch(c -> "otp".equals(c.type())),
                (int) credentials.stream().filter(c -> c.type().startsWith("webauthn")).count());
    }

    private Person distributorLogin(String id) {
        Person p = directory.person(id).orElseThrow(() -> NotFoundException.of("Person", id));
        if (directory.rolesOf(id).stream().noneMatch(Roles::isPortal)) {
            throw new BusinessRuleException("NOT_DISTRIBUTOR_LOGIN", "Only distributor sign-ins can be changed here.");
        }
        return p;
    }

    private static Member member(Person p) {
        String name = (Objects.toString(p.firstName(), "") + " " + Objects.toString(p.lastName(), "")).trim();
        return new Member(p.id(), p.username(), name.isEmpty() ? p.username() : name, p.email(), p.enabled());
    }
}
