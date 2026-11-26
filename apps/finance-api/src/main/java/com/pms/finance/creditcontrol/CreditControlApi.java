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

    /** Total of active, unexpired reservations for a customer. */
    BigDecimal reserved(UUID customerId);

    /**
     * @param reserve hold the amount against the customer's credit until the delivery is billed or
     *                {@code ttlHours} pass (default from Settings)
     */
    record CheckRequest(@NotBlank String customerRef, @NotNull @Positive BigDecimal amount, String orderRef,
                        boolean reserve, Integer ttlHours) {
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
