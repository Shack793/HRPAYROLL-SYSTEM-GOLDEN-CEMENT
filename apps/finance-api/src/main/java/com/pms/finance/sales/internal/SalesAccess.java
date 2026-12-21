package com.pms.finance.sales.internal;

import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.platform.security.Permission;
import com.pms.finance.platform.security.Roles;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;

/**
 * Who is acting on sales data, and what they may touch:
 * <ul>
 *   <li>a distributor's people act only on their own account: the owner on everything, the retailers they added
 *       (stored as BUYER) only on their own orders, without the account's money (someone with no entry is the owner,
 *       unless their sign-in is a retailer's);</li>
 *   <li>sales officers act on the distributors assigned to them;</li>
 *   <li>the sales manager, and their stand-in on the days named, act on every distributor and decide orders.</li>
 * </ul>
 */
@Component
class SalesAccess {

    static final Set<String> ORDERING = Set.of("OWNER", "BUYER");
    static final Set<String> PAYING = Set.of("OWNER", "ACCOUNTS");
    private static final String ACCESS_KEY = SalesAccess.class.getName() + ".access.";

    private final JdbcClient jdbc;
    private final FinanceClock clock;

    SalesAccess(JdbcClient jdbc, FinanceClock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    CurrentUser user() {
        return CurrentUserProvider.current();
    }

    /* ------------------------------------------------------------ distributor portal */

    /** The distributor the signed-in portal user belongs to. */
    UUID portalCustomer() {
        CurrentUser u = user();
        if (!u.has(Permission.PORTAL_SELF) || u.customerId() == null) {
            throw new BusinessRuleException("NOT_A_DISTRIBUTOR", "This sign-in is not linked to a distributor.");
        }
        return u.customerId();
    }

    /**
     * OWNER or BUYER (a retailer) for the signed-in portal user; NONE once suspended or deleted. Someone with no row
     * is the owner, unless their sign-in is a retailer's. Asked many times per request, so remembered for the request.
     */
    String portalAccess() {
        UUID customer = portalCustomer();
        String key = ACCESS_KEY + user().id();
        RequestAttributes request = RequestContextHolder.getRequestAttributes();
        if (request != null && request.getAttribute(key, RequestAttributes.SCOPE_REQUEST) instanceof String cached) {
            return cached;
        }
        String access = jdbc.sql("SELECT access FROM sales.distributor_users WHERE user_id = :u AND customer_id = :c AND active")
                .param("u", user().id()).param("c", customer).query(String.class).optional()
                .orElseGet(() -> inactive(user().id()) ? "NONE" : user().hasRole(Roles.RETAILER) ? "BUYER" : "OWNER");
        if (request != null) {
            request.setAttribute(key, access, RequestAttributes.SCOPE_REQUEST);
        }
        return access;
    }

    /** A portal user who isn't the account's owner: they order for themselves and see only their own orders. */
    boolean isRetailer() {
        return isPortal() && !"OWNER".equals(portalAccess());
    }

    /** May the signed-in person see prices and order values? Everyone but a retailer whose distributor hides them. */
    boolean seesPrices() {
        if (!isRetailer()) {
            return true;
        }
        return showsPrices(portalCustomer());
    }

    /** Has the distributor chosen to show prices to its retailers? (Hidden unless they do.) */
    boolean showsPrices(UUID customer) {
        return jdbc.sql("SELECT show_prices_to_retailers FROM sales.distributor_settings WHERE customer_id = :c").param("c", customer)
                .query(Boolean.class).optional().orElse(false);
    }

    /**
     * May the signed-in portal user see this order? Only their own account's: a draft only its maker or the owner, and a
     * retailer only the orders they placed. Anyone else's is "not found" to them, as if it weren't there.
     */
    void requirePortalOrder(UUID orderId, UUID customerId, String status, String createdBy) {
        if (!customerId.equals(portalCustomer()) || ("DRAFT".equals(status)
                && !user().id().equals(createdBy) && !"OWNER".equals(portalAccess()))) {
            throw NotFoundException.of("Order", orderId);
        }
        requirePortal(Set.of("OWNER", "BUYER", "ACCOUNTS", "VIEWER"), "view orders");
        requireOwnOrder(orderId, createdBy);
    }

    /** A retailer acts only on orders they placed; anyone else's is "not found" to them. */
    void requireOwnOrder(UUID orderId, String createdBy) {
        if (isRetailer() && !user().id().equals(createdBy)) {
            throw NotFoundException.of("Order", orderId);
        }
    }

    /** Things only the account's owner does (the team, the account's money, approving retailers' orders). */
    void requireOwner(String what) {
        requirePortal(Set.of("OWNER"), what);
    }

    private boolean inactive(String userId) {
        return jdbc.sql("SELECT count(*) FROM sales.distributor_users WHERE user_id = :u AND NOT active").param("u", userId)
                .query(Long.class).single() > 0;
    }

    void requirePortal(Set<String> allowed, String what) {
        String access = portalAccess();
        if (!allowed.contains(access)) {
            throw new BusinessRuleException("PORTAL_ACCESS", "Your account owner hasn't given you permission to " + what + ".");
        }
    }

    boolean isPortal() {
        return user().has(Permission.PORTAL_SELF) && user().customerId() != null;
    }

    /** Sales staff: an order the distributor hasn't sent to Golden Cement yet doesn't exist for them. */
    void requireSent(Sales.OrderView o) {
        if (!isPortal() && !user().isSystem() && !Sales.sent(o)) {
            throw NotFoundException.of("Order", o.id());
        }
    }

    /* ------------------------------------------------------------ sales staff */

    boolean isManager() {
        return user().has(Permission.SALES_APPROVE);
    }

    /** The sales manager, or the stand-in they named for today. */
    boolean canDecide() {
        if (isManager()) {
            return true;
        }
        return user().has(Permission.SALES_ORDERS) && jdbc.sql("""
                SELECT count(*) FROM sales.stand_ins WHERE deputy_id = :u AND :d BETWEEN from_date AND until_date
                """).param("u", user().id()).param("d", clock.today()).query(Long.class).single() > 0;
    }

    boolean isOfficer() {
        return user().has(Permission.SALES_ORDERS);
    }

    /** Distributor ids an officer looks after (empty for the manager, who sees all). */
    List<UUID> assigned() {
        return jdbc.sql("SELECT customer_id FROM sales.assignments WHERE officer_id = :u").param("u", user().id())
                .query(UUID.class).list();
    }

    /** May the current person act on this distributor's orders? Throws if not. */
    void requireCustomer(UUID customerId) {
        if (isPortal()) {
            if (!customerId.equals(portalCustomer())) {
                throw NotFoundException.of("Order", customerId);
            }
            return;
        }
        if (isManager() || canDecide()) {
            return;
        }
        if (isOfficer()) {
            boolean mine = jdbc.sql("SELECT count(*) FROM sales.assignments WHERE customer_id = :c AND officer_id = :u")
                    .param("c", customerId).param("u", user().id()).query(Long.class).single() > 0;
            if (!mine) {
                throw new BusinessRuleException("NOT_YOUR_DISTRIBUTOR", "This distributor is looked after by another sales officer.");
            }
            return;
        }
        if (!user().has(Permission.SALES_VIEW) && !user().has(Permission.FINANCE_VIEW)) {
            throw new BusinessRuleException("FORBIDDEN", "Your role does not allow this.");
        }
    }
}
