package com.pms.finance.sales.internal;

import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.sales.internal.Sales.OrderView;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * What a distributor set for each retailer: whether their orders wait for the distributor's approval, and an
 * optional monthly limit in tonnes or cedis (a calendar month, Accra time). Orders count against the month
 * they were placed in once sent (waiting for approval included), unless cancelled or rejected.
 */
@Component
class RetailerRules {

    static final java.util.Set<String> UNITS = java.util.Set.of("TONNES", "GHS");

    private final JdbcClient jdbc;
    private final SalesAccess access;
    private final FinanceClock clock;

    RetailerRules(JdbcClient jdbc, SalesAccess access, FinanceClock clock) {
        this.jdbc = jdbc;
        this.access = access;
        this.clock = clock;
    }

    record Rules(boolean needsApproval, BigDecimal monthlyLimit, String limitUnit) {
        boolean limited() {
            return monthlyLimit != null && limitUnit != null;
        }
    }

    /** The signed-in retailer's rules. Someone without a row (a retailer made outside the team page) needs approval. */
    Rules rules() {
        return rulesOf(access.user().id(), access.portalCustomer());
    }

    Rules rulesOf(String userId, UUID customer) {
        return jdbc.sql("SELECT needs_approval, monthly_limit, limit_unit FROM sales.distributor_users WHERE user_id = :u AND customer_id = :c")
                .param("u", userId).param("c", customer)
                .query((rs, i) -> new Rules(rs.getBoolean(1), rs.getBigDecimal(2), rs.getString(3))).optional()
                .orElse(new Rules(true, null, null));
    }

    /** What a retailer has ordered this month (tonnes, value, orders), leaving one order out. */
    Map<String, Object> usage(String userId, UUID customer, UUID except) {
        OffsetDateTime from = clock.today().withDayOfMonth(1).atStartOfDay(clock.zone()).toOffsetDateTime();
        Map<String, Object> row = jdbc.sql("""
                SELECT coalesce(sum(tonnes), 0) AS tonnes, coalesce(sum(total), 0) AS value, count(*) AS orders
                FROM sales.orders
                WHERE customer_id = :c AND created_by = :u AND id <> :except AND created_at >= :from AND created_at < :to
                  AND status NOT IN ('CANCELLED', 'REJECTED')
                  AND (status <> 'DRAFT' OR review_status IN ('PENDING', 'APPROVED'))
                """).param("c", customer).param("u", userId).param("except", except == null ? UUID.randomUUID() : except)
                .param("from", from).param("to", from.plusMonths(1)).query().singleRow();
        return new LinkedHashMap<>(row);
    }

    /** Usage against the limit, as the retailer's home and the owner's retailer cards show it. */
    Map<String, Object> standing(String userId, UUID customer, boolean showValue) {
        Rules r = rulesOf(userId, customer);
        Map<String, Object> used = usage(userId, customer, null);
        BigDecimal tonnes = (BigDecimal) used.get("tonnes");
        BigDecimal value = (BigDecimal) used.get("value");
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("needsApproval", r.needsApproval());
        out.put("limitUnit", r.limitUnit());
        boolean hideLimit = "GHS".equals(r.limitUnit()) && !showValue;
        out.put("monthlyLimit", hideLimit ? null : r.monthlyLimit());
        out.put("tonnes", tonnes);
        out.put("value", showValue ? value : null);
        out.put("orders", used.get("orders"));
        if (r.limited()) {
            BigDecimal usedNow = "TONNES".equals(r.limitUnit()) ? tonnes : value;
            out.put("percent", usedNow.multiply(new BigDecimal("100")).divide(r.monthlyLimit(), 0, RoundingMode.HALF_UP).intValue());
            out.put("remaining", hideLimit ? null : r.monthlyLimit().subtract(usedNow).max(BigDecimal.ZERO));
        } else {
            out.put("percent", null);
            out.put("remaining", null);
        }
        return out;
    }

    /** Refuses an order that would take the retailer over their monthly limit. */
    void requireWithinLimit(OrderView o, Rules r) {
        if (!r.limited()) {
            return;
        }
        Map<String, Object> used = usage(access.user().id(), o.customerId(), o.id());
        boolean tonnes = "TONNES".equals(r.limitUnit());
        BigDecimal before = (BigDecimal) used.get(tonnes ? "tonnes" : "value");
        BigDecimal after = before.add(tonnes ? o.tonnes() : o.total());
        if (after.compareTo(r.monthlyLimit()) <= 0) {
            return;
        }
        String who = o.customerName();
        if (tonnes) {
            throw new BusinessRuleException("RETAILER_LIMIT", "This order would bring you to " + plain(after) + " t this month. "
                    + who + " allows you " + plain(r.monthlyLimit()) + " t a month (" + plain(r.monthlyLimit().subtract(before).max(BigDecimal.ZERO))
                    + " t left). Order less, or ask them to raise your limit.");
        }
        if (access.seesPrices()) {
            throw new BusinessRuleException("RETAILER_LIMIT", "This order would bring you to GHS " + SalesNotices.money(after) + " this month. "
                    + who + " allows you GHS " + SalesNotices.money(r.monthlyLimit()) + " a month. Order less, or ask them to raise your limit.");
        }
        throw new BusinessRuleException("RETAILER_LIMIT", "This order is over the monthly limit " + who
                + " set for you. Order less, or ask them to raise your limit.");
    }

    private static String plain(BigDecimal v) {
        return v.setScale(2, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString();
    }
}
