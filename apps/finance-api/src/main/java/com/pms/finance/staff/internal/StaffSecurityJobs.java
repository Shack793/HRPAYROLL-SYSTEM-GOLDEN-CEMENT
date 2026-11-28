package com.pms.finance.staff.internal;

import com.pms.finance.notifications.NotificationsApi;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.platform.security.Roles;
import com.pms.finance.platform.settings.SettingKey;
import com.pms.finance.platform.settings.SettingsService;
import com.pms.finance.staff.internal.IdentityDirectory.AdminChange;
import com.pms.finance.staff.internal.IdentityDirectory.Person;
import com.pms.finance.staff.internal.IdentityDirectory.SignInEvent;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The security jobs, each run on one instance at a time:
 * <ul>
 *   <li>every night, re-check the audit trail's hash chain and raise an alert if anything was altered;</li>
 *   <li>every five minutes, read Keycloak's sign-in and admin events and raise an alert for a locked
 *       manager or administrator, a burst of failed sign-ins from one address, or a change made in
 *       Keycloak's own console instead of Manage Staff;</li>
 *   <li>every night, suspend staff accounts nobody has signed in to for the configured number of days.</li>
 * </ul>
 * Alerts go to the audit trail, the log (WARN) and by e-mail to the security contacts.
 */
@Component
class StaffSecurityJobs {

    private static final Logger log = LoggerFactory.getLogger(StaffSecurityJobs.class);
    private static final CurrentUser ACTOR = CurrentUser.system("Security watch");
    /** Failed sign-ins from one address within one check that look like guessing rather than typos. */
    static final int BURST = 10;
    /** Changes in Keycloak that should only ever come through Manage Staff. */
    private static final Set<String> WATCHED = Set.of("USER", "REALM_ROLE_MAPPING", "CLIENT_ROLE_MAPPING", "REALM_ROLE",
            "CLIENT", "CLIENT_SCOPE_MAPPING", "REALM", "AUTH_FLOW", "AUTH_EXECUTION", "AUTH_EXECUTION_FLOW", "AUTHENTICATOR_CONFIG",
            "REQUIRED_ACTION", "USER_SESSION", "COMPONENT");

    private final IdentityDirectory directory;
    private final AuditService audit;
    private final NotificationsApi notifications;
    private final SettingsService settings;
    private final JdbcClient jdbc;
    private final AtomicInteger chainIntact = new AtomicInteger(1);

    StaffSecurityJobs(IdentityDirectory directory, AuditService audit, NotificationsApi notifications, SettingsService settings,
                      JdbcClient jdbc, ObjectProvider<MeterRegistry> meters) {
        this.directory = directory;
        this.audit = audit;
        this.notifications = notifications;
        this.settings = settings;
        this.jdbc = jdbc;
        meters.ifAvailable(m -> Gauge.builder("finance.audit.chain.intact", chainIntact, AtomicInteger::get)
                .description("1 when the last audit-chain check found every row intact").register(m));
    }

    /* ------------------------------------------------------------------ audit chain */

    @Scheduled(cron = "0 15 1 * * *", zone = "Africa/Accra")
    @SchedulerLock(name = "security.audit-chain")
    @Transactional
    public void checkAuditChain() {
        CurrentUserProvider.runAs(ACTOR, () -> {
            Map<String, Object> result = audit.verify();
            boolean intact = Boolean.TRUE.equals(result.get("intact"));
            chainIntact.set(intact ? 1 : 0);
            save("auditChain.lastCheck", Instant.now() + " " + (intact ? "intact" : "BROKEN at " + result.get("firstBrokenId")));
            if (!intact) {
                log.error("Audit chain broken at row {}", result.get("firstBrokenId"));
                alert("audit-chain", "The audit trail has been altered",
                        "The nightly check found that audit row " + result.get("firstBrokenId") + " no longer matches its hash: a row was "
                                + "changed or removed directly in the database. Follow the incident runbook (docs/security/runbook.md) "
                                + "and compare against last night's backup.", "audit-chain:" + Instant.now().truncatedTo(ChronoUnit.DAYS));
            }
        });
    }

    /* ------------------------------------------------------------------ sign-in watch */

    @Scheduled(fixedDelay = 300_000, initialDelay = 120_000)
    @SchedulerLock(name = "security.sign-in-watch", lockAtMostFor = "PT4M")
    @Transactional
    public void watchSignIns() {
        CurrentUserProvider.runAs(ACTOR, () -> {
            Instant since = state("watch.since").map(Instant::parse).orElse(Instant.now().minus(Duration.ofMinutes(15)));
            Instant until = Instant.now();
            List<SignInEvent> events = directory.events(List.of("LOGIN_ERROR", "USER_DISABLED_BY_TEMPORARY_LOCKOUT",
                    "USER_DISABLED_BY_PERMANENT_LOCKOUT"), since, 5000);
            List<AdminChange> changes = directory.adminChanges(since, 1000);
            for (String alert : assess(events, changes, privilegedIds(), directory.selfId())) {
                String[] parts = alert.split("\u0000", 3);
                alert(parts[0], parts[1], parts[2], parts[0] + ":" + parts[1] + ":" + until.truncatedTo(ChronoUnit.HOURS));
            }
            save("watch.since", until.toString());
        });
    }

    /** The alerts a batch of events calls for, as kind, subject and body joined by NUL. Pure, for testing. */
    static List<String> assess(List<SignInEvent> events, List<AdminChange> changes, Set<String> privileged, String self) {
        List<String> out = new ArrayList<>();
        for (SignInEvent e : events) {
            if (e.type().startsWith("USER_DISABLED_BY") && e.userId() != null && privileged.contains(e.userId())) {
                String who = e.username() == null ? e.userId() : e.username();
                out.add(String.join("\u0000", "privileged-lockout", "A manager or administrator account was locked: " + who,
                        who + " was locked after repeated failed sign-ins" + (e.ip() == null ? "" : " from " + e.ip()) + " at " + e.time()
                                + ". If it wasn't them, someone is guessing their password: reset it from Manage Staff and check the sign-in history."));
            }
        }
        Map<String, Long> byAddress = events.stream().filter(e -> "LOGIN_ERROR".equals(e.type()) && e.ip() != null)
                .collect(Collectors.groupingBy(SignInEvent::ip, LinkedHashMap::new, Collectors.counting()));
        byAddress.forEach((ip, n) -> {
            if (n >= BURST) {
                Set<String> names = events.stream().filter(e -> ip.equals(e.ip()) && e.username() != null).map(SignInEvent::username)
                        .collect(Collectors.toCollection(LinkedHashSet::new));
                out.add(String.join("\u0000", "sign-in-burst", n + " failed sign-ins from " + ip,
                        n + " failed sign-ins from " + ip + " in five minutes, for: " + String.join(", ", names)
                                + ". This looks like password guessing. Consider blocking the address at the firewall."));
            }
        });
        for (AdminChange c : changes) {
            if (WATCHED.contains(c.resourceType()) && (self == null || !self.equals(c.byUserId()))) {
                out.add(String.join("\u0000", "console-change", "Changed in Keycloak's admin console: " + c.resourceType().toLowerCase().replace('_', ' '),
                        c.operation() + " " + c.resourceType() + " " + c.resourcePath() + " at " + c.time()
                                + (c.ip() == null ? "" : " from " + c.ip()) + ". Staff and sign-in settings should only change through "
                                + "Manage Staff or a reviewed configuration change. Check that this was expected."));
            }
        }
        return out;
    }

    /* ------------------------------------------------------------------ dormant accounts */

    @Scheduled(cron = "0 30 2 * * *", zone = "Africa/Accra")
    @SchedulerLock(name = "security.dormant-accounts")
    @Transactional
    public void suspendDormant() {
        CurrentUserProvider.runAs(ACTOR, () -> {
            int days = Math.min(settings.integer(SettingKey.SECURITY_DORMANT_DAYS), 89); // Keycloak keeps sign-in events 90 days
            Instant watchingSince = state("dormant.since").map(Instant::parse).orElseGet(() -> {
                save("dormant.since", Instant.now().toString());
                return Instant.now();
            });
            if (days <= 0) {
                return;
            }
            Instant cutoff = Instant.now().minus(Duration.ofDays(days));
            if (watchingSince.isAfter(cutoff)) {
                return; // not enough sign-in history yet to call anyone dormant
            }
            Set<String> signedIn = directory.events(List.of("LOGIN"), cutoff, 20_000).stream().map(SignInEvent::userId)
                    .collect(Collectors.toSet());
            Map<String, Set<String>> members = directory.members(Roles.ALL);
            Set<String> admins = new HashSet<>(members.getOrDefault(Roles.SYSTEM_ADMIN, Set.of()));
            List<String> suspended = new ArrayList<>();
            for (Person p : directory.people()) {
                Set<String> roles = members.entrySet().stream().filter(m -> m.getValue().contains(p.id())).map(Map.Entry::getKey)
                        .collect(Collectors.toSet());
                boolean staff = !roles.isEmpty() && roles.stream().noneMatch(Roles::isDistributor);
                if (!p.enabled() || !staff || signedIn.contains(p.id()) || p.createdAt() == null || p.createdAt().isAfter(cutoff)) {
                    continue;
                }
                if (roles.contains(Roles.SYSTEM_ADMIN) && admins.stream().filter(a -> !a.equals(p.id())).map(directory::person)
                        .flatMap(Optional::stream).noneMatch(Person::enabled)) {
                    continue; // never lock out the last administrator
                }
                directory.update(p.with(p.firstName(), p.lastName(), p.email(), false, p.requiredActions(), p.attributes()));
                directory.signOut(p.id());
                audit.record("staff.suspended", "user", p.id(), Map.of("enabled", true),
                        Map.of("enabled", false, "reason", "No sign-in for " + days + " days (automatic)"));
                suspended.add(p.username());
            }
            if (!suspended.isEmpty()) {
                alert("dormant", suspended.size() + " dormant account" + (suspended.size() == 1 ? "" : "s") + " suspended",
                        "Nobody has signed in to these accounts for " + days + " days, so they were suspended: " + String.join(", ", suspended)
                                + ". Reactivate any that are still needed from Manage Staff.", "dormant:" + Instant.now().truncatedTo(ChronoUnit.DAYS));
            }
        });
    }

    /* ------------------------------------------------------------------ plumbing */

    private Set<String> privilegedIds() {
        return directory.members(StaffService.PRIVILEGED).values().stream().flatMap(Set::stream).collect(Collectors.toSet());
    }

    private void alert(String kind, String subject, String body, String dedupe) {
        log.warn("Security alert [{}]: {}", kind, subject);
        audit.record("security.alert", "security", kind, null, Map.of("subject", subject, "detail", body));
        for (String to : recipients()) {
            notifications.queue(NotificationsApi.Message.email(to, "Security alert: " + subject,
                    body + "\n\nGolden Cement Ghana Ltd. · Finance security watch", "security", null, dedupe + ":" + to));
        }
    }

    private List<String> recipients() {
        String configured = settings.text(SettingKey.SECURITY_ALERT_EMAIL);
        if (configured != null && !configured.isBlank()) {
            return List.of(configured.split("[,;\\s]+"));
        }
        return directory.members(List.of(Roles.SYSTEM_ADMIN)).getOrDefault(Roles.SYSTEM_ADMIN, Set.of()).stream()
                .map(directory::person).flatMap(Optional::stream).filter(Person::enabled)
                .map(Person::email).filter(e -> e != null && !e.isBlank()).toList();
    }

    private Optional<String> state(String key) {
        return jdbc.sql("SELECT value FROM staff.watch_state WHERE key = :k").param("k", key).query(String.class).optional();
    }

    private void save(String key, String value) {
        jdbc.sql("""
                INSERT INTO staff.watch_state (key, value, updated_at) VALUES (:k, :v, now())
                ON CONFLICT (key) DO UPDATE SET value = EXCLUDED.value, updated_at = now()
                """).param("k", key).param("v", value).update();
    }
}
