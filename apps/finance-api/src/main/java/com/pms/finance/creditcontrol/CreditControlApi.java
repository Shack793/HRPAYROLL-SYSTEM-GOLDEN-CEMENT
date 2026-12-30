package com.pms.finance.creditcontrol;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.modulith.events.Externalized;

public interface CreditControlApi {

    CreditDecision check(CheckRequest request);

    /** Total of active, unexpired reservations for a customer, credit and deposits together. */
    BigDecimal reserved(UUID customerId);

    /**
     * What active reservations hold of the money the customer has paid in. Subtract this, never {@link #reserved}, from the
     * deposit balance: a credit account's on-credit orders hold credit, not cash.
     */
    BigDecimal reservedDeposits(UUID customerId);

    /**
     * Wallet money held for orders other than the named ones (order numbers). Money held for a paid order stays with that
     * order: an invoice for anything else may take only what no other order holds. Holds that name no order are not counted.
     */
    BigDecimal reservedDepositsForOtherOrders(UUID customerId, java.util.Collection<String> orderRefs);

    /** Where an account stands now, without recording a check: for dashboards and order screens. */
    Position position(UUID customerId);

    /** Gives back what is left of a reservation (an order was cancelled or changed). Does nothing if it is not active. */
    void release(UUID reservationId, String reason);

    /** Gives back part of a reservation (one truck of an order was cancelled). Releases it if nothing is left; does nothing if it is not active. */
    void reduce(UUID reservationId, java.math.BigDecimal amount, String reason);

    /**
     * Asks finance to let one order load over the account's credit position. Finance decides it in
     * Approvals; once approved, the next check for that order passes. Returns the approval request number.
     */
    String requestOverride(UUID customerId, String orderRef, BigDecimal amount, String reason);

    /**
     * @param limit     the credit limit, or for prepaid and cash accounts the money paid in
     * @param available what a new order can use now
     */
    /** @param holds why the account is on hold: OVERDUE (automatic, for invoices overdue too long) or MANUAL (placed by finance) */
    record Position(UUID customerId, String accountType, BigDecimal limit, BigDecimal exposure, BigDecimal reserved,
                    BigDecimal available, BigDecimal overdue, int oldestOverdueDays, boolean onHold, boolean active, List<String> holds) {

        /**
         * A hold that stops orders paid in full as well as credit: any but the automatic one for overdue invoices, which
         * stops credit only.
         */
        public boolean stopsPaidOrders() {
            return holds != null && holds.stream().anyMatch(r -> !"OVERDUE".equals(r));
        }
    }

    /**
     * @param reserve    hold the amount until the delivery is billed or {@code ttlHours} pass (default from Settings)
     * @param prepayment the order is paid upfront: check and hold the customer's deposits, not their credit limit
     */
    record CheckRequest(@NotBlank String customerRef, @NotNull @Positive BigDecimal amount, String orderRef,
                        boolean reserve, Integer ttlHours, boolean prepayment) {
        public CheckRequest(String customerRef,BigDecimal amount,String orderRef,boolean reserve,Integer ttlHours){this(customerRef,amount,orderRef,reserve,ttlHours,false);}
    }

    /**
     * @param decision APPROVED, HOLD or REJECTED
     * @param reasons  ACCOUNT_BLOCKED, ON_HOLD, OVERDUE, OVER_CREDIT_LIMIT, PAYMENT_REQUIRED, OVERRIDE_APPLIED
     */
    record CreditDecision(UUID checkId, String decision, UUID customerId, String customerName, String accountType,
                    BigDecimal requested, BigDecimal creditLimit, BigDecimal exposure, BigDecimal available,
                    List<String> reasons, String message, UUID reservationId, OffsetDateTime reservationExpiresAt) {
    }

    @Externalized("finance.events::customer.credit-status.changed")
    record CreditStatusChanged(UUID eventId, UUID customerId, String customerName, String status, String reason,
                               OffsetDateTime occurredAt) {
    }

    /** A load was held at dispatch (for the live activity feed). */
    record LoadHeld(UUID customerId, String customerName, String orderRef, BigDecimal amount, List<String> reasons) {
    }
}
