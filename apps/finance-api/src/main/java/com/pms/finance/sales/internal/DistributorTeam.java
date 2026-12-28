package com.pms.finance.sales.internal;

import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.staff.StaffApi;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * A distributor's retailers, run by its owner from the portal: add a retailer, set whether their orders wait for
 * approval and their monthly limit, give them a password, suspend and resume, sign them out, correct their name,
 * or delete them. Owners add retailers only; another owner is Golden Cement's sales team's decision.
 * <p>
 * Rules: nobody acts on themselves here (their profile covers that); the main owner, the person the account was
 * opened for, can't be suspended, deleted, demoted, reset or signed out by a co-owner. Deleting keeps the row,
 * inactive, so their name stays on their orders and a deleted sign-in never reads as "no row, so the owner".
 */
@Service
@Transactional
public class DistributorTeam {

    static final int SEATS = 20;
    private static final Set<String> LEVELS = Set.of("OWNER", "BUYER", "ACCOUNTS", "VIEWER");
    /** Seen within this long reads as "online now". */
    private static final long ONLINE_MINUTES = 5;

    private final JdbcClient jdbc;
    private final SalesAccess access;
    private final StaffApi staff;
    private final AuditService audit;
    private final RetailerSignIns signIns;

    DistributorTeam(JdbcClient jdbc, SalesAccess access, StaffApi staff, AuditService audit, RetailerSignIns signIns) {
        this.jdbc = jdbc;
        this.access = access;
        this.staff = staff;
        this.audit = audit;
        this.signIns = signIns;
    }

    /* ================================================================ reads */

    /** The team page: everyone on the account with what they may do, their sign-in state and their last 30 days. */
    public Map<String, Object> overview() {
        UUID c = access.portalCustomer();
        access.requireOwner("see your retailers"); // retailers, and anyone suspended or deleted: nothing
        String mine = access.portalAccess();
        claim(c, access.user());
        List<Map<String, Object>> people = rows(c, null);
        Map<String, StaffApi.LoginState> states =
                staff.distributorLoginStates(people.stream().map(p -> (String) p.get("user_id")).toList());
        people.forEach(p -> decorate(p, states.get((String) p.get("user_id"))));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("access", mine);
        out.put("me", access.user().id());
        out.put("mainOwner", isMain(c, access.user().id()));
        out.put("seats", Map.of("used", people.size(), "limit", SEATS));
        out.put("people", people);
        out.put("showPrices", access.showsPrices(c));
        out.put("pending", jdbc.sql("""
                SELECT count(*) FROM sales.retailer_orders WHERE customer_id = :c AND status = 'WAITING'
                """).param("c", c).query(Long.class).single());
        return out;
    }

    /** One person: their orders, the payments they told us about and what has been changed about them. */
    @Transactional(readOnly = true)
    public Map<String, Object> member(String userId) {
        UUID c = access.portalCustomer();
        access.requireOwner("see your retailers");
        Map<String, Object> p = rows(c, userId).stream().findFirst().orElseThrow(() -> NotFoundException.of("Person", userId));
        Map<String, StaffApi.LoginState> states = staff.distributorLoginStates(List.of(userId));
        decorate(p, states.get(userId));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("person", p);
        out.put("orders", jdbc.sql("""
                SELECT id, order_no, status, handover, total, tonnes, created_at FROM sales.retailer_orders
                WHERE customer_id = :c AND retailer_id = :u ORDER BY created_at DESC LIMIT 8
                """).param("c", c).param("u", userId).query().listOfRows());
        out.put("notices", jdbc.sql("""
                SELECT n.id, o.id AS order_id, o.order_no, n.amount, n.status, n.method, n.created_at
                FROM sales.payment_notices n LEFT JOIN sales.orders o ON o.id = n.order_id
                WHERE n.customer_id = :c AND n.raised_by = :u ORDER BY n.created_at DESC LIMIT 6
                """).param("c", c).param("u", userId).query().listOfRows());
        out.put("history", jdbc.sql("""
                SELECT at, actor_name, action, before_state ->> 'access' AS before_access, after_state ->> 'access' AS after_access,
                       after_state ->> 'reason' AS reason, after_state ->> 'name' AS name,
                       after_state ->> 'monthlyLimit' AS monthly_limit,
                       after_state ->> 'limitUnit' AS limit_unit
                FROM platform.audit_log
                WHERE entity_type = 'user' AND entity_id = :u AND action LIKE 'sales.team\\_%'
                ORDER BY at DESC, id DESC LIMIT 30
                """).param("u", userId).query().listOfRows());
        return out;
    }

    /** Marks the signed-in portal user as seen (at most once a minute); the portal shell asks every two minutes. */
    public void seen() {
        if (!access.isPortal()) {
            return;
        }
        jdbc.sql("""
                UPDATE sales.distributor_users SET last_seen_at = now()
                WHERE user_id = :u AND (last_seen_at IS NULL OR last_seen_at < now() - interval '1 minute')
                """).param("u", access.user().id()).update();
    }

    /* ================================================================ changes */

    /** The account owner adds a retailer, with an optional monthly limit. Every order of theirs waits for the owner's approval. */
    public Map<String, Object> invite(TeamInput in) {
        access.requireOwner("add retailers");
        UUID c = access.portalCustomer();
        claim(c, access.user());
        String level = level(in.access());
        Limit limit = limit(in.monthlyLimit(), in.limitUnit());
        String email = Objects.toString(in.email(), "").trim().toLowerCase(Locale.ROOT);
        if (!DistributorService.EMAIL.matcher(email).matches()) {
            throw new BusinessRuleException("EMAIL_INVALID", "Enter their email address: it is how they sign in.");
        }
        long count = jdbc.sql("SELECT count(*) FROM sales.distributor_users WHERE customer_id = :c AND deleted_at IS NULL")
                .param("c", c).query(Long.class).single();
        if (count >= SEATS) {
            throw new BusinessRuleException("TEAM_FULL", "An account can have up to " + SEATS + " people. Delete someone first.");
        }
        jdbc.sql("SELECT name FROM sales.distributor_users WHERE customer_id = :c AND lower(email) = :e AND deleted_at IS NULL")
                .param("c", c).param("e", email).query(String.class).optional().ifPresent(n -> {
                    throw new BusinessRuleException("ALREADY_ON_TEAM", n + " already signs in with " + email + ".");
                });
        String password = in.password() == null || in.password().isEmpty() ? null : in.password();
        StaffApi.PortalLogin login = staff.createRetailerLogin(c, in.firstName(), in.lastName(), email, password);
        String name = (Objects.toString(in.firstName(), "").trim() + " " + Objects.toString(in.lastName(), "").trim()).trim();
        jdbc.sql("""
                INSERT INTO sales.distributor_users (user_id, customer_id, name, email, access, invited_by, needs_approval,
                    monthly_limit, limit_unit, retailer_role_at)
                VALUES (:u, :c, :n, :e, :a, :by, true, :limit, :unit, now())
                """).param("u", login.id()).param("c", c).param("n", name).param("e", email).param("a", level)
                .param("by", access.user().id()).param("limit", limit.amount()).param("unit", limit.unit())
                .update();
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("email", email);
        after.put("access", level);
        after.put("name", name);
        after.put("passwordSet", password != null);
        if (limit.amount() != null) {
            after.put("monthlyLimit", limit.amount());
            after.put("limitUnit", limit.unit());
        }
        audit.record("sales.team_invited", "user", login.id(), null, after);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("userId", login.id());
        out.put("email", email);
        out.put("access", level);
        out.put("passwordSet", password != null);
        out.put("invitationSent", login.invitationSent());
        out.put("temporaryPassword", login.temporaryPassword());
        return out;
    }

    /**
     * Everyone an owner adds is a retailer, so the only change left is making a former accounts or viewer
     * member (from before retailers) a retailer. Owners are made by Golden Cement's sales team.
     */
    public Map<String, Object> changeAccess(String userId, String newAccess) {
        Map<String, Object> t = target(userId, "change what people may do");
        String level = level(newAccess);
        String before = (String) t.get("access");
        if (before.equals(level)) {
            return Map.of("userId", userId, "access", level);
        }
        jdbc.sql("UPDATE sales.distributor_users SET access = :a, needs_approval = true, retailer_role_at = NULL, updated_at = now() WHERE user_id = :u")
                .param("a", level).param("u", userId).update();
        audit.record("sales.team_access", "user", userId, Map.of("access", before), Map.of("access", level));
        signIns.soon(userId); // their sign-in becomes a retailer's (and they're signed out) once this commits
        return Map.of("userId", userId, "access", level);
    }

    /** They stay on the team but can't sign in, and are signed out now. */
    public void suspend(String userId, String reason) {
        Map<String, Object> t = target(userId, "suspend people");
        if (!Boolean.TRUE.equals(t.get("active"))) {
            return;
        }
        String why = clip(reason, 300);
        jdbc.sql("""
                UPDATE sales.distributor_users SET active = false, suspended_at = now(), suspended_by = :by, suspend_reason = :r, updated_at = now()
                WHERE user_id = :u
                """).param("by", access.user().id()).param("r", why).param("u", userId).update();
        staff.setDistributorLoginEnabled(userId, false);
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("active", false);
        if (why != null) {
            after.put("reason", why);
        }
        audit.record("sales.team_suspended", "user", userId, Map.of("active", true), after);
    }

    public void resume(String userId) {
        Map<String, Object> t = target(userId, "resume people");
        if (Boolean.TRUE.equals(t.get("active"))) {
            return;
        }
        jdbc.sql("""
                UPDATE sales.distributor_users SET active = true, suspended_at = NULL, suspended_by = NULL, suspend_reason = NULL, updated_at = now()
                WHERE user_id = :u
                """).param("u", userId).update();
        staff.setDistributorLoginEnabled(userId, true);
        audit.record("sales.team_resumed", "user", userId, Map.of("active", false), Map.of("active", true));
    }

    /** Removes their sign-in for good. The owner confirms by typing the person's email address. */
    public void delete(String userId, String confirmEmail) {
        Map<String, Object> t = target(userId, "delete people");
        String email = (String) t.get("email");
        if (!email.equalsIgnoreCase(Objects.toString(confirmEmail, "").trim())) {
            throw new BusinessRuleException("CONFIRM", "Type " + email + " to confirm.");
        }
        jdbc.sql("""
                UPDATE sales.distributor_users SET active = false, deleted_at = now(), deleted_by = :by, updated_at = now() WHERE user_id = :u
                """).param("by", access.user().id()).param("u", userId).update();
        try {
            staff.deleteDistributorLogin(userId);
        } catch (NotFoundException gone) {
            // the sign-in was already removed in the sign-in service; the team row is what's left to close
        }
        audit.record("sales.team_deleted", "user", userId, Map.of("name", t.get("name"), "email", email, "access", t.get("access")), null);
    }

    /** Corrects the name they're shown under; an owner may also correct their own. */
    public void rename(String userId, String firstName, String lastName) {
        access.requirePortal(Set.of("OWNER"), "change names");
        boolean self = userId.equals(access.user().id());
        Map<String, Object> t = self ? row(userId) : target(userId, "change names");
        String first = Objects.toString(firstName, "").trim();
        String last = Objects.toString(lastName, "").trim();
        if (first.isEmpty() || last.isEmpty()) {
            throw new BusinessRuleException("NAME_REQUIRED", "Enter both a first and a last name.");
        }
        if (first.length() > 60 || last.length() > 60) {
            throw new BusinessRuleException("NAME_TOO_LONG", "Names can be up to 60 characters.");
        }
        String name = first + " " + last;
        staff.renameDistributorLogin(userId, first, last);
        jdbc.sql("UPDATE sales.distributor_users SET name = :n, updated_at = now() WHERE user_id = :u").param("n", name).param("u", userId).update();
        audit.record("sales.team_renamed", "user", userId, Map.of("name", t.get("name")), Map.of("name", name));
    }

    /** Ends every session they have (a lost phone, a shared computer). */
    public void signOut(String userId) {
        target(userId, "sign people out");
        staff.signOutDistributor(userId);
        audit.record("sales.team_signed_out", "user", userId, null, Map.of("by", access.user().id()));
    }

    /**
     * The owner gives someone on their team a new password (while e-mail isn't available to reset it).
     * They choose their own at next sign-in and are signed out everywhere now.
     */
    public void setPassword(String userId, String password) {
        Map<String, Object> t = target(userId, "set passwords for your team");
        if (!Boolean.TRUE.equals(t.get("active"))) {
            throw new BusinessRuleException("SUSPENDED", "Resume " + t.get("name") + " first; suspended people can't sign in.");
        }
        staff.setDistributorPassword(userId, password);
        audit.record("sales.team_password_set", "user", userId, null, Map.of("by", access.user().id()));
    }

    /** A retailer's monthly limit: none, or tonnes or cedis. (Their orders always wait for the owner's approval.) */
    public Map<String, Object> rules(String userId, RulesInput in) {
        Map<String, Object> t = target(userId, "set your retailers' rules");
        Limit limit = in == null ? limit(null, null) : limit(in.monthlyLimit(), in.limitUnit());
        Map<String, Object> before = jdbc.sql("SELECT monthly_limit, limit_unit FROM sales.distributor_users WHERE user_id = :u")
                .param("u", userId).query().singleRow();
        jdbc.sql("""
                UPDATE sales.distributor_users SET needs_approval = true, monthly_limit = :l, limit_unit = :unit, updated_at = now() WHERE user_id = :u
                """).param("l", limit.amount()).param("unit", limit.unit()).param("u", userId).update();
        Map<String, Object> was = new LinkedHashMap<>();
        was.put("monthlyLimit", before.get("monthly_limit"));
        was.put("limitUnit", before.get("limit_unit"));
        Map<String, Object> now = new LinkedHashMap<>();
        now.put("monthlyLimit", limit.amount());
        now.put("limitUnit", limit.unit());
        if (!sameAmount(was.get("monthlyLimit"), limit.amount()) || !Objects.equals(was.get("limitUnit"), limit.unit())) {
            audit.record("sales.team_rules", "user", userId, was, now);
        }
        Map<String, Object> out = new LinkedHashMap<>(now);
        out.put("userId", userId);
        out.put("name", t.get("name"));
        return out;
    }

    private static boolean sameAmount(Object a, java.math.BigDecimal b) {
        if (a == null || b == null) {
            return a == null && b == null;
        }
        return new java.math.BigDecimal(a.toString()).compareTo(b) == 0;
    }

    record Limit(java.math.BigDecimal amount, String unit) {
    }

    /** No limit, or a positive amount in tonnes or cedis (a calendar month). */
    static Limit limit(java.math.BigDecimal amount, String unit) {
        String u = unit == null || unit.isBlank() ? null : unit.trim().toUpperCase(Locale.ROOT);
        if (amount == null && (u == null || "NONE".equals(u))) {
            return new Limit(null, null);
        }
        if (u == null || !RetailerRules.UNITS.contains(u)) {
            throw new BusinessRuleException("LIMIT_UNIT", "Set the monthly limit in tonnes or cedis.");
        }
        if (amount == null || amount.signum() <= 0) {
            throw new BusinessRuleException("LIMIT_AMOUNT", "Enter a monthly limit above zero, or choose no limit.");
        }
        if (amount.scale() > 2 || amount.precision() - amount.scale() > 15) {
            throw new BusinessRuleException("LIMIT_AMOUNT", "Enter the limit with at most two decimal places.");
        }
        return new Limit(amount, u);
    }

    /* ================================================================ helpers */

    /**
     * Someone else on the owner's account that the owner may change. Not themselves, and not the main owner
     * (unless the owner is the main owner, who can't be the target anyway as that is themselves).
     */
    /* ================================================================ Golden Cement's sales team */

    /**
     * The sales manager gives a distributor a portal sign-in: an owner's, with the whole account (orders, invoices,
     * statement, wallet). With a password they start with it and choose their own at first sign-in; without one,
     * they're e-mailed a link to choose it. The first sign-in an account gets is its main owner.
     */
    public Map<String, Object> addOwner(UUID customerId, TeamInput in) {
        String email = Objects.toString(in.email(), "").trim().toLowerCase(Locale.ROOT);
        if (!DistributorService.EMAIL.matcher(email).matches()) {
            throw new BusinessRuleException("EMAIL_INVALID", "Enter their email address: it is how they sign in.");
        }
        long count = jdbc.sql("SELECT count(*) FROM sales.distributor_users WHERE customer_id = :c AND deleted_at IS NULL")
                .param("c", customerId).query(Long.class).single();
        if (count >= SEATS) {
            throw new BusinessRuleException("TEAM_FULL", "This distributor already has " + SEATS + " sign-ins, the most an account can have.");
        }
        jdbc.sql("SELECT name FROM sales.distributor_users WHERE customer_id = :c AND lower(email) = :e AND deleted_at IS NULL")
                .param("c", customerId).param("e", email).query(String.class).optional().ifPresent(n -> {
                    throw new BusinessRuleException("ALREADY_ON_TEAM", n + " already signs in with " + email + ".");
                });
        String password = in.password() == null || in.password().isEmpty() ? null : in.password();
        StaffApi.PortalLogin login = staff.createDistributorLogin(customerId, in.firstName(), in.lastName(), email, password);
        String name = (Objects.toString(in.firstName(), "").trim() + " " + Objects.toString(in.lastName(), "").trim()).trim();
        boolean main = jdbc.sql("""
                INSERT INTO sales.distributor_users (user_id, customer_id, name, email, access, invited_by, primary_owner)
                VALUES (:u, :c, :n, :e, 'OWNER', :by,
                        NOT EXISTS (SELECT 1 FROM sales.distributor_users WHERE customer_id = :c AND primary_owner AND deleted_at IS NULL))
                RETURNING primary_owner
                """).param("u", login.id()).param("c", customerId).param("n", name).param("e", email)
                .param("by", access.user().id()).query(Boolean.class).single();
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("signIn", email);
        after.put("name", name);
        after.put("access", "OWNER");
        after.put("mainOwner", main);
        after.put("passwordSet", password != null);
        after.put("invitationSent", login.invitationSent());
        audit.record("sales.portal_sign_in_created", "customer", customerId, null, after);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("userId", login.id());
        out.put("email", email);
        out.put("name", name);
        out.put("mainOwner", main);
        out.put("passwordSet", password != null);
        out.put("invitationSent", login.invitationSent());
        out.put("temporaryPassword", login.temporaryPassword());
        return out;
    }

    /**
     * The sales manager gives anyone who signs in for a distributor (the main owner too) a new password, after a call
     * from them: they sign in with it once and choose their own, and are signed out everywhere now.
     */
    public void resetPassword(UUID customerId, String userId, String password) {
        StaffApi.PortalSignIn person = staff.distributorSignIns(customerId).stream().filter(s -> s.id().equals(userId)).findFirst()
                .orElseThrow(() -> NotFoundException.of("Portal sign-in", userId));
        boolean suspended = jdbc.sql("""
                SELECT count(*) FROM sales.distributor_users WHERE user_id = :u AND customer_id = :c AND deleted_at IS NULL AND NOT active
                """).param("u", userId).param("c", customerId).query(Long.class).single() > 0;
        if (suspended || !person.enabled()) {
            throw new BusinessRuleException("SUSPENDED", person.name() + " is suspended and can't sign in; their owner resumes them first.");
        }
        staff.setDistributorPassword(userId, password);
        audit.record("sales.portal_password_set", "customer", customerId, null, Map.of("signIn", person.username(), "name", person.name()));
    }

    private Map<String, Object> target(String userId, String what) {
        access.requirePortal(Set.of("OWNER"), what);
        if (userId.equals(access.user().id())) {
            throw new BusinessRuleException("SELF", "You can't do that to yourself here. Your profile has your own sign-in.");
        }
        Map<String, Object> t = row(userId);
        if (Boolean.TRUE.equals(t.get("primary_owner"))) {
            throw new BusinessRuleException("MAIN_OWNER", t.get("name")
                    + " is the account's main owner. Only Golden Cement's sales team can change their sign-in.");
        }
        return t;
    }

    private Map<String, Object> row(String userId) {
        return jdbc.sql("""
                SELECT user_id, name, email, access, active, primary_owner FROM sales.distributor_users
                WHERE user_id = :u AND customer_id = :c AND deleted_at IS NULL
                """).param("u", userId).param("c", access.portalCustomer()).query().listOfRows().stream().findFirst()
                .orElseThrow(() -> NotFoundException.of("Person", userId));
    }

    private boolean isMain(UUID c, String userId) {
        return jdbc.sql("SELECT count(*) FROM sales.distributor_users WHERE user_id = :u AND customer_id = :c AND primary_owner AND deleted_at IS NULL")
                .param("u", userId).param("c", c).query(Long.class).single() > 0;
    }

    /**
     * An owner signed in before teams had rows (someone with no row is the owner): give them a row, as the main
     * owner when the account has none yet, so co-owners see them and can't act on them.
     */
    private void claim(UUID c, CurrentUser u) {
        jdbc.sql("""
                INSERT INTO sales.distributor_users (user_id, customer_id, name, email, access, primary_owner)
                SELECT :u, :c, :n, :e, 'OWNER',
                       NOT EXISTS (SELECT 1 FROM sales.distributor_users WHERE customer_id = :c AND primary_owner AND deleted_at IS NULL)
                WHERE NOT EXISTS (SELECT 1 FROM sales.distributor_users WHERE user_id = :u)
                ON CONFLICT DO NOTHING
                """).param("u", u.id()).param("c", c).param("n", u.label()).param("e", Objects.toString(u.email(), u.username()))
                .update();
    }

    private List<Map<String, Object>> rows(UUID c, String onlyUser) {
        return new ArrayList<>(jdbc.sql("""
                SELECT u.user_id, u.name, u.email, u.access, u.active, u.primary_owner, u.created_at, u.last_seen_at,
                       u.monthly_limit, u.limit_unit,
                       coalesce(m.orders_month, 0) AS orders_month, coalesce(m.tonnes_month, 0) AS tonnes_month,
                       coalesce(m.value_month, 0) AS value_month, coalesce(m.pending, 0) AS pending,
                       u.suspended_at, u.suspend_reason, s.name AS suspended_by_name, i.name AS invited_by_name,
                       (u.invited_by IS NOT NULL AND i.user_id IS NULL) AS added_by_golden_cement,
                       coalesce(a.orders_total, 0) AS orders_total, coalesce(a.orders_30d, 0) AS orders_30d,
                       coalesce(a.value_30d, 0) AS value_30d, a.last_order_at,
                       coalesce(n.notices_30d, 0) AS notices_30d, n.last_notice_at
                FROM sales.distributor_users u
                LEFT JOIN sales.distributor_users i ON i.user_id = u.invited_by
                LEFT JOIN sales.distributor_users s ON s.user_id = u.suspended_by
                LEFT JOIN LATERAL (
                    SELECT count(*) AS orders_total,
                           count(*) FILTER (WHERE o.status IN ('WAITING', 'APPROVED', 'DELIVERED') AND o.created_at >= now() - interval '30 days') AS orders_30d,
                           sum(o.total) FILTER (WHERE o.status IN ('WAITING', 'APPROVED', 'DELIVERED') AND o.created_at >= now() - interval '30 days') AS value_30d,
                           max(o.created_at) AS last_order_at
                    FROM sales.retailer_orders o WHERE o.retailer_id = u.user_id AND o.customer_id = u.customer_id) a ON true
                LEFT JOIN LATERAL (
                    SELECT count(*) AS orders_month, sum(o.tonnes) AS tonnes_month, sum(o.total) AS value_month,
                           count(*) FILTER (WHERE o.status = 'WAITING') AS pending
                    FROM sales.retailer_orders o WHERE o.retailer_id = u.user_id AND o.customer_id = u.customer_id
                      AND o.status IN ('WAITING', 'APPROVED', 'DELIVERED')
                      AND o.created_at >= date_trunc('month', now() AT TIME ZONE 'Africa/Accra') AT TIME ZONE 'Africa/Accra') m ON true
                LEFT JOIN LATERAL (
                    SELECT count(*) FILTER (WHERE p.created_at >= now() - interval '30 days') AS notices_30d, max(p.created_at) AS last_notice_at
                    FROM sales.payment_notices p WHERE p.raised_by = u.user_id) n ON true
                WHERE u.customer_id = :c AND u.deleted_at IS NULL AND (CAST(:only AS text) IS NULL OR u.user_id = :only)
                ORDER BY u.primary_owner DESC, u.active DESC, u.name
                """).param("c", c).param("only", onlyUser).query().listOfRows());
    }

    /** Adds status (ACTIVE, INVITED: hasn't chosen a password yet, SUSPENDED), online and last seen. */
    private static void decorate(Map<String, Object> p, StaffApi.LoginState state) {
        boolean active = Boolean.TRUE.equals(p.get("active"));
        String status = !active ? "SUSPENDED" : state != null && state.waitingForFirstSignIn() ? "INVITED" : "ACTIVE";
        Instant seen = latest(instant(p.get("last_seen_at")), state == null ? null : state.lastAccess());
        p.put("status", status);
        p.put("last_seen", seen);
        p.put("online", active && seen != null && seen.isAfter(Instant.now().minus(ONLINE_MINUTES, ChronoUnit.MINUTES)));
        p.put("sessions", state == null ? null : state.sessions());
        p.put("sign_in_known", state != null);
    }

    private static Instant instant(Object v) {
        if (v instanceof Instant i) {
            return i;
        }
        if (v instanceof OffsetDateTime o) {
            return o.toInstant();
        }
        if (v instanceof java.sql.Timestamp t) {
            return t.toInstant();
        }
        return null;
    }

    private static Instant latest(Instant a, Instant b) {
        return a == null ? b : b == null ? a : a.isAfter(b) ? a : b;
    }

    private static String clip(String s, int max) {
        String v = Objects.toString(s, "").trim();
        return v.isEmpty() ? null : v.length() > max ? v.substring(0, max) : v;
    }

    /** Owners add retailers only. "Retailer" is what people see; the stored code stays BUYER. */
    static String level(String a) {
        String level = Objects.toString(a, "BUYER").trim().toUpperCase(Locale.ROOT);
        if (level.isEmpty() || level.equals("RETAILER")) {
            level = "BUYER";
        }
        if (!level.equals("BUYER")) {
            throw new BusinessRuleException("RETAILERS_ONLY", LEVELS.contains(level)
                    ? "You can add retailers only. To add another owner, ask Golden Cement's sales team."
                    : "Choose retailer.");
        }
        return level;
    }

    /**
     * {@code password} is optional: without it they're e-mailed a link to choose one. The monthly limit is optional
     * (TONNES or GHS).
     */
    public record TeamInput(String firstName, String lastName, String email, String access, String password,
                            java.math.BigDecimal monthlyLimit, String limitUnit) {
        public TeamInput(String firstName, String lastName, String email, String access, String password) {
            this(firstName, lastName, email, access, password, null, null);
        }

        @Override
        public String toString() {
            return "TeamInput[" + email + ", " + access + ", password=" + (password == null ? "none" : "***") + "]";
        }
    }

    public record RulesInput(java.math.BigDecimal monthlyLimit, String limitUnit) {
    }
}
