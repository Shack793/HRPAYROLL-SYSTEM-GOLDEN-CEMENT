package com.pms.finance.sales.internal;

import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.platform.security.Permission;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Who is acting on sales data, and what they may touch:
 * <ul>
 *   <li>a distributor's people act only on their own account, with the access the owner gave them
 *       (owner, retailer (stored as BUYER), accounts or viewer; someone with no entry is treated as the owner);</li>
 *   <li>sales officers act on the distributors assigned to them;</li>
 *   <li>the sales manager, and their stand-in on the days named, act on every distributor and decide orders.</li>
 * </ul>
 */
@Component
class SalesAccess {

    static final Set<String> ORDERING = Set.of("OWNER", "BUYER");
    static final Set<String> PAYING = Set.of("OWNER", "ACCOUNTS");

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

    /** OWNER, BUYER, ACCOUNTS or VIEWER for the signed-in portal user. */
    String portalAccess() {
        UUID customer = portalCustomer();
        return jdbc.sql("SELECT access FROM sales.distributor_users WHERE user_id = :u AND customer_id = :c AND active")
                .param("u", user().id()).param("c", customer).query(String.class).optional()
                .orElseGet(() -> inactive(user().id()) ? "NONE" : "OWNER");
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
