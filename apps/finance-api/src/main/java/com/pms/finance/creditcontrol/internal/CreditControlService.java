package com.pms.finance.creditcontrol.internal;

import com.pms.finance.approvals.ActionTypes;
import com.pms.finance.approvals.ApprovalHandler;
import com.pms.finance.approvals.ApprovalsApi;
import com.pms.finance.billing.BillingApi;
import com.pms.finance.billing.BillingEvents;
import com.pms.finance.creditcontrol.CreditControlApi;
import com.pms.finance.customers.CustomersApi;
import com.pms.finance.customers.CustomersApi.CustomerView;
import com.pms.finance.platform.Amounts;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.platform.settings.SettingKey;
import com.pms.finance.platform.settings.SettingsService;
import com.pms.finance.receivables.ReceivablesApi;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CreditControlService implements CreditControlApi, ApprovalHandler {

    /** What a reservation holds: the account's credit limit, or money the customer has paid in. */
    private static final String CREDIT = "CREDIT", DEPOSIT = "DEPOSIT";

    private final JdbcClient jdbc;
    private final CustomersApi customers;
    private final BillingApi billing;
    private final ReceivablesApi receivables;
    private final ApprovalsApi approvals;
    private final SettingsService settings;
    private final AuditService audit;
    private final FinanceClock clock;
    private final ApplicationEventPublisher events;

    public CreditControlService(JdbcClient jdbc, CustomersApi customers, BillingApi billing, ReceivablesApi receivables,
                                ApprovalsApi approvals, SettingsService settings, AuditService audit, FinanceClock clock,
                                ApplicationEventPublisher events) {
        this.jdbc = jdbc;
        this.customers = customers;
        this.billing = billing;
        this.receivables = receivables;
        this.approvals = approvals;
        this.settings = settings;
        this.audit = audit;
        this.clock = clock;
        this.events = events;
    }

    /* ================================================================ the decision */

    @Override
    @Transactional
    public CreditDecision check(CheckRequest r) {
        CustomerView c = customers.findByReference(r.customerRef()).orElseThrow(() -> new BusinessRuleException(
                "UNKNOWN_CUSTOMER", "Finance has no customer " + r.customerRef() + "."));
        // one decision at a time per customer, so two loads cannot reserve the same credit
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtext(:k))").param("k", "credit:" + c.id()).query().listOfRows();
        BigDecimal amount = Amounts.money(r.amount());
        List<String> reasons = new ArrayList<>();
        boolean fromDeposits = c.prepaid() || c.cash() || r.prepayment();
        BigDecimal reserved = reserved(c.id(), fromDeposits ? DEPOSIT : CREDIT);
        BigDecimal exposure;
        BigDecimal available;
        BigDecimal limit = c.creditLimit();
        String message;

        if (!c.active()) {
            reasons.add("ACCOUNT_BLOCKED");
        }
        // An automatic hold for overdue invoices stops credit, not cement paid for up front. A hold finance places stops both.
        long holds = jdbc.sql("SELECT count(*) FROM creditcontrol.holds WHERE customer_id = :c AND active AND (NOT :deposits OR reason <> 'OVERDUE')")
                .param("c", c.id()).param("deposits", fromDeposits).query(Long.class).single();
        if (holds > 0) {
            reasons.add("ON_HOLD");
        }
        if (fromDeposits) {
            BigDecimal deposits = receivables.depositBalance(c.id());
            exposure = reserved;
            available = deposits.subtract(reserved);
            limit = deposits;
            if (amount.compareTo(available) > 0) {
                reasons.add("PAYMENT_REQUIRED");
            }
        } else {
            BillingApi.Exposure e = billing.exposure(c.id(), clock.today());
            exposure = e.openBalance().add(e.unbilledEstimate()).add(reserved);
            available = limit.subtract(exposure);
            int maxOverdue = settings.integer(SettingKey.CREDIT_AUTO_HOLD_OVERDUE_DAYS);
            if (maxOverdue > 0 && e.oldestOverdueDays() > maxOverdue) {
                reasons.add("OVERDUE");
            }
            if (amount.compareTo(available) > 0) {
                reasons.add("OVER_CREDIT_LIMIT");
            }
        }

        String decision;
        UUID overrideId = null;
        if (reasons.contains("ACCOUNT_BLOCKED")) {
            decision = "REJECTED";
        } else if (reasons.isEmpty()) {
            decision = "APPROVED";
        } else {
            overrideId = r.prepayment() ? null : usableOverride(c.id(), r.orderRef(), amount);
            if (overrideId != null) {
                decision = "APPROVED";
                reasons.add("OVERRIDE_APPLIED");
            } else {
                decision = "HOLD";
            }
        }
        message = switch (decision) {
            case "APPROVED" -> reasons.contains("OVERRIDE_APPLIED") ? "Approved under an override." : "Approved.";
            case "REJECTED" -> c.name() + "'s account is " + c.status().toLowerCase() + ".";
            default -> holdMessage(c, reasons, amount, available);
        };

        UUID reservationId = null;
        OffsetDateTime expires = null;
        if ("APPROVED".equals(decision) && r.reserve()) {
            int hours = r.ttlHours() != null && r.ttlHours() > 0 ? r.ttlHours() : settings.integer(SettingKey.CREDIT_RESERVATION_TTL_HOURS);
            reservationId = Ids.newId();
            expires = clock.now().plusHours(hours);
            jdbc.sql("""
                    INSERT INTO creditcontrol.reservations (id, customer_id, order_ref, amount, remaining, status, expires_at, created_by, funding)
                    VALUES (:id, :c, :o, :a, :a, 'ACTIVE', :exp, :by, :funding)
                    """).param("id", reservationId).param("c", c.id()).param("o", r.orderRef()).param("a", amount)
                    .param("funding", fromDeposits ? DEPOSIT : CREDIT)
                    .param("exp", expires).param("by", CurrentUserProvider.current().clientId()).update();
            if (overrideId != null) {
                jdbc.sql("UPDATE creditcontrol.overrides SET used_at = now(), status = 'USED' WHERE id = :id").param("id", overrideId).update();
            }
        }
        UUID checkId = Ids.newId();
        jdbc.sql("""
                INSERT INTO creditcontrol.checks (id, customer_id, order_ref, amount, decision, reasons, credit_limit, exposure,
                    available, reservation_id, requested_by)
                VALUES (:id, :c, :o, :a, :d, :reasons, :limit, :exp, :avail, :res, :by)
                """).param("id", checkId).param("c", c.id()).param("o", r.orderRef()).param("a", amount).param("d", decision)
                .param("reasons", String.join(",", reasons)).param("limit", limit).param("exp", exposure)
                .param("avail", available).param("res", reservationId).param("by", CurrentUserProvider.current().label())
                .update();
        if ("HOLD".equals(decision)) {
            events.publishEvent(new LoadHeld(c.id(), c.name(), r.orderRef(), amount, reasons));
        }
        return new CreditDecision(checkId, decision, c.id(), c.name(), c.accountType(), amount, Amounts.money(limit),
                Amounts.money(exposure), Amounts.money(available), reasons, message, reservationId, expires);
    }

    private static String holdMessage(CustomerView c, List<String> reasons, BigDecimal amount, BigDecimal available) {
        if (reasons.contains("PAYMENT_REQUIRED")) {
            return c.name() + " must pay first: GHS " + Amounts.moneyText(amount) + " needed, GHS "
                    + Amounts.moneyText(available.max(BigDecimal.ZERO)) + " available.";
        }
        if (reasons.contains("ON_HOLD")) {
            return c.name() + " is on credit hold.";
        }
        if (reasons.contains("OVERDUE")) {
            return c.name() + " has invoices overdue beyond the allowed days.";
        }
        return "Over the credit limit by GHS " + Amounts.moneyText(amount.subtract(available)) + ".";
    }

    @Override
    public BigDecimal reserved(UUID customerId) {
        return reserved(customerId, null);
    }

    @Override
    public BigDecimal reservedDeposits(UUID customerId) {
        return reserved(customerId, DEPOSIT);
    }

    @Override
    public BigDecimal reservedDepositsForOtherOrders(UUID customerId, java.util.Collection<String> orderRefs) {
        // An empty list would make "NOT IN ()" invalid SQL; no order number matches the blank.
        List<String> own = orderRefs == null || orderRefs.isEmpty() ? List.of("") : List.copyOf(orderRefs);
        return Amounts.money(jdbc.sql("""
                SELECT coalesce(sum(remaining), 0) FROM creditcontrol.reservations
                WHERE customer_id = :c AND status = 'ACTIVE' AND expires_at > now() AND funding = :f
                  AND order_ref IS NOT NULL AND order_ref NOT IN (:own)
                """).param("c", customerId).param("f", DEPOSIT).param("own", own).query(BigDecimal.class).single());
    }

    /** Active reservations of one kind (CREDIT or DEPOSIT), or of both when {@code funding} is null. */
    private BigDecimal reserved(UUID customerId, String funding) {
        return Amounts.money(jdbc.sql("""
                SELECT coalesce(sum(remaining), 0) FROM creditcontrol.reservations
                WHERE customer_id = :c AND status = 'ACTIVE' AND expires_at > now() AND (CAST(:f AS text) IS NULL OR funding = :f)
                """).param("c", customerId).param("f", funding).query(BigDecimal.class).single());
    }

    @Override
    public Position position(UUID customerId) {
        CustomerView c = customers.get(customerId);
        BigDecimal reserved = reserved(customerId, c.prepaid() || c.cash() ? DEPOSIT : CREDIT);
        List<String> holds = jdbc.sql("SELECT DISTINCT reason FROM creditcontrol.holds WHERE customer_id = :c AND active ORDER BY reason")
                .param("c", customerId).query(String.class).list();
        boolean onHold = !holds.isEmpty();
        BillingApi.Exposure e = billing.exposure(customerId, clock.today());
        if (c.prepaid() || c.cash()) {
            BigDecimal deposits = receivables.depositBalance(customerId);
            return new Position(customerId, c.accountType(), Amounts.money(deposits), Amounts.money(reserved), Amounts.money(reserved),
                    Amounts.money(deposits.subtract(reserved)), e.overdueBalance(), e.oldestOverdueDays(), onHold, c.active(), holds);
        }
        BigDecimal exposure = e.openBalance().add(e.unbilledEstimate()).add(reserved);
        return new Position(customerId, c.accountType(), c.creditLimit(), Amounts.money(exposure), Amounts.money(reserved),
                Amounts.money(c.creditLimit().subtract(exposure)), e.overdueBalance(), e.oldestOverdueDays(), onHold, c.active(), holds);
    }

    @Override
    @Transactional
    public void release(UUID reservationId, String reason) {
        int n = jdbc.sql("""
                UPDATE creditcontrol.reservations SET status = 'RELEASED', released_at = now(), release_reason = :why
                WHERE id = :id AND status = 'ACTIVE'
                """).param("id", reservationId).param("why", reason).update();
        if (n > 0) {
            audit.record("credit.reservation_released", "reservation", reservationId, Map.of("status", "ACTIVE"),
                    Map.of("status", "RELEASED", "reason", String.valueOf(reason)));
        }
    }

    @Override
    public void reduce(UUID reservationId, BigDecimal amount, String reason) {
        if (amount == null || amount.signum() <= 0) return;
        var r = jdbc.sql("SELECT remaining FROM creditcontrol.reservations WHERE id = :id AND status = 'ACTIVE' FOR UPDATE")
                .param("id", reservationId).query(BigDecimal.class).optional();
        if (r.isEmpty()) return;
        BigDecimal after = r.get().subtract(amount).max(BigDecimal.ZERO);
        jdbc.sql("""
                UPDATE creditcontrol.reservations SET remaining = :r,
                    status = CASE WHEN :r = 0 THEN 'RELEASED' ELSE status END,
                    released_at = CASE WHEN :r = 0 THEN now() ELSE released_at END,
                    release_reason = CASE WHEN :r = 0 THEN :why ELSE release_reason END
                WHERE id = :id
                """).param("r", after).param("why", reason).param("id", reservationId).update();
        audit.record("credit.reservation_reduced", "reservation", reservationId, Map.of("remaining", r.get()),
                Map.of("remaining", after, "reason", String.valueOf(reason)));
    }

    private UUID usableOverride(UUID customerId, String orderRef, BigDecimal amount) {
        return jdbc.sql("""
                SELECT id FROM creditcontrol.overrides
                WHERE customer_id = :c AND status = 'APPROVED' AND valid_until > now() AND amount >= :a
                  AND (order_ref IS NULL OR order_ref = :o)
                ORDER BY order_ref NULLS LAST, valid_until LIMIT 1
                """).param("c", customerId).param("a", amount).param("o", orderRef).query(UUID.class).optional().orElse(null);
    }

    /* ================================================================ reservations follow deliveries */

    /**
     * Deliveries draw down what was held for them: their own order's hold, or, with no order named, the customer's credit
     * holds. Wallet money held for an order stays with that order: a delivery that names none never takes it, or the same
     * money could be promised again and the paid order's trucks turned away at the gate.
     */
    @ApplicationModuleListener
    void onDeliveries(BillingEvents.ItemsReceived e) {
        BigDecimal left = Amounts.nz(e.estimatedTotal());
        List<Map<String, Object>> active = jdbc.sql("""
                SELECT id, remaining FROM creditcontrol.reservations
                WHERE customer_id = :c AND status = 'ACTIVE' AND ((CAST(:o AS text) IS NULL AND funding <> 'DEPOSIT') OR order_ref = :o)
                ORDER BY created_at FOR UPDATE
                """).param("c", e.customerId()).param("o", e.orderRef()).query().listOfRows();
        for (Map<String, Object> r : active) {
            if (left.signum() <= 0) {
                break;
            }
            BigDecimal remaining = (BigDecimal) r.get("remaining");
            BigDecimal take = Amounts.min(remaining, left);
            BigDecimal after = remaining.subtract(take);
            jdbc.sql("UPDATE creditcontrol.reservations SET remaining = :r, status = :s, consumed_at = CASE WHEN :r = 0 THEN now() END WHERE id = :id")
                    .param("r", after).param("s", after.signum() == 0 ? "CONSUMED" : "ACTIVE").param("id", r.get("id")).update();
            left = left.subtract(take);
        }
    }

    @Scheduled(fixedDelay = 600_000, initialDelay = 90_000)
    @SchedulerLock(name = "credit.expire-reservations")
    @Transactional
    public void expireReservations() {
        jdbc.sql("""
                UPDATE creditcontrol.reservations SET status = 'EXPIRED', released_at = expires_at, release_reason = 'The hold ran out'
                WHERE status = 'ACTIVE' AND expires_at <= now()
                """).update();
    }

    @Transactional
    public void releaseReservation(UUID id) {
        int n = jdbc.sql("""
                UPDATE creditcontrol.reservations SET status = 'RELEASED', released_at = now(), release_reason = 'Released by finance'
                WHERE id = :id AND status = 'ACTIVE'
                """).param("id", id).update();
        if (n == 0) {
            throw new BusinessRuleException("NOT_ACTIVE", "This reservation is not active.");
        }
        audit.record("credit.reservation_released", "reservation", id, Map.of("status", "ACTIVE"), Map.of("status", "RELEASED"));
    }

    /* ================================================================ holds */

    @Transactional
    public UUID placeHold(UUID customerId, String reason, String note) {
        CustomerView c = customers.get(customerId);
        CurrentUser u = CurrentUserProvider.current();
        UUID id = Ids.newId();
        jdbc.sql("""
                INSERT INTO creditcontrol.holds (id, customer_id, reason, note, active, placed_by, placed_name)
                VALUES (:id, :c, :r, :n, true, :by, :name)
                """).param("id", id).param("c", customerId).param("r", reason == null ? "MANUAL" : reason).param("n", note)
                .param("by", u.id()).param("name", u.label()).update();
        audit.record("credit.hold_placed", "customer", customerId, null, Map.of("reason", String.valueOf(reason), "note", String.valueOf(note)));
        events.publishEvent(new CreditStatusChanged(Ids.newId(), customerId, c.name(), "ON_HOLD", reason, clock.now()));
        return id;
    }

    @Transactional
    public void releaseHold(UUID holdId, String note) {
        Map<String, Object> h = jdbc.sql("SELECT customer_id, active FROM creditcontrol.holds WHERE id = :id FOR UPDATE")
                .param("id", holdId).query().listOfRows().stream().findFirst().orElseThrow(() -> NotFoundException.of("Hold", holdId));
        if (!Boolean.TRUE.equals(h.get("active"))) {
            throw new BusinessRuleException("NOT_ACTIVE", "This hold has already been released.");
        }
        CurrentUser u = CurrentUserProvider.current();
        jdbc.sql("UPDATE creditcontrol.holds SET active = false, released_by = :by, released_name = :name, released_at = now(), release_note = :n WHERE id = :id")
                .param("by", u.id()).param("name", u.label()).param("n", note).param("id", holdId).update();
        UUID customerId = (UUID) h.get("customer_id");
        audit.record("credit.hold_released", "customer", customerId, Map.of("hold", holdId.toString()), Map.of("note", String.valueOf(note)));
        long still = jdbc.sql("SELECT count(*) FROM creditcontrol.holds WHERE customer_id = :c AND active").param("c", customerId)
                .query(Long.class).single();
        if (still == 0) {
            events.publishEvent(new CreditStatusChanged(Ids.newId(), customerId, customers.get(customerId).name(), "RELEASED",
                    note, clock.now()));
        }
    }

    /** Daily: hold accounts overdue beyond the limit; release automatic holds that are no longer overdue. */
    @Scheduled(cron = "0 15 6 * * *", zone = "Africa/Accra")
    @SchedulerLock(name = "credit.auto-holds")
    @Transactional
    public void autoHolds() {
        int days = settings.integer(SettingKey.CREDIT_AUTO_HOLD_OVERDUE_DAYS);
        if (days <= 0) {
            return;
        }
        CurrentUserProvider.runAs(CurrentUser.system("Automatic credit hold"), () -> {
            for (CustomerView c : customers.byAccountType("ACCOUNT")) {
                BillingApi.Exposure e = billing.exposure(c.id(), clock.today());
                boolean overdue = e.oldestOverdueDays() > days;
                List<UUID> autoHolds = jdbc.sql("SELECT id FROM creditcontrol.holds WHERE customer_id = :c AND active AND reason = 'OVERDUE'")
                        .param("c", c.id()).query(UUID.class).list();
                if (overdue && autoHolds.isEmpty()) {
                    placeHold(c.id(), "OVERDUE", "Oldest invoice " + e.oldestOverdueDays() + " days overdue");
                } else if (!overdue) {
                    autoHolds.forEach(h -> releaseHold(h, "No longer overdue"));
                }
            }
        });
    }

    /* ================================================================ overrides */

    @Transactional
    public ApprovalsApi.Ticket requestOverride(UUID customerId, String orderRef, BigDecimal amount, String reason, Integer validHours) {
        CustomerView c = customers.get(customerId);
        if (reason == null || reason.trim().length() < 5) {
            throw new BusinessRuleException("REASON_REQUIRED", "Give the reason for loading over the limit.");
        }
        BigDecimal amt = Amounts.money(amount);
        if (amt.signum() <= 0) {
            throw new BusinessRuleException("AMOUNT_REQUIRED", "Enter the value of the load.");
        }
        UUID id = Ids.newId();
        CurrentUser u = CurrentUserProvider.current();
        int hours = validHours == null || validHours <= 0 ? 24 : Math.min(validHours, 168);
        jdbc.sql("""
                INSERT INTO creditcontrol.overrides (id, customer_id, order_ref, amount, reason, valid_hours, status, requested_by, requested_name)
                VALUES (:id, :c, :o, :a, :r, :h, 'REQUESTED', :by, :name)
                """).param("id", id).param("c", customerId).param("o", orderRef).param("a", amt).param("r", reason)
                .param("h", hours).param("by", u.id()).param("name", u.label()).update();
        ApprovalsApi.Ticket t = approvals.submit(ApprovalsApi.Submission.of(ActionTypes.CREDIT_OVERRIDE, "credit_override", id,
                c.code() + (orderRef != null ? " " + orderRef : ""), amt,
                "Load GHS " + Amounts.moneyText(amt) + " for " + c.name() + " over its credit position: " + reason,
                Map.of("customerId", customerId.toString())));
        jdbc.sql("UPDATE creditcontrol.overrides SET approval_request_id = :r WHERE id = :id").param("r", t.id()).param("id", id).update();
        return t;
    }

    @Override
    @Transactional
    public String requestOverride(UUID customerId, String orderRef, BigDecimal amount, String reason) {
        return requestOverride(customerId, orderRef, amount, reason, 72).requestNo();
    }

    @Override
    public String actionType() {
        return ActionTypes.CREDIT_OVERRIDE;
    }

    @Override
    public void approved(Decision d) {
        jdbc.sql("""
                UPDATE creditcontrol.overrides SET status = 'APPROVED', decided_name = :name, decided_at = now(),
                  valid_until = now() + make_interval(hours => valid_hours) WHERE id = :id AND status = 'REQUESTED'
                """).param("name", d.decidedBy().label()).param("id", d.subjectId()).update();
        audit.record("credit.override_approved", "credit_override", d.subjectId(), null, Map.of("approval", d.requestNo()));
    }

    @Override
    public void rejected(Decision d) {
        jdbc.sql("UPDATE creditcontrol.overrides SET status = :s, decided_name = :name, decided_at = now() WHERE id = :id AND status = 'REQUESTED'")
                .param("s", "CANCELLED".equals(d.outcome()) ? "CANCELLED" : "REJECTED").param("name", d.decidedBy().label())
                .param("id", d.subjectId()).update();
    }
}
