package com.pms.finance.billing;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

/**
 * Something another module did that finance must bill: a delivery note, a weighbridge ticket, a
 * service. Identified by its source (module, type, reference); the same source is never billed twice.
 *
 * @param customerRef the customer's finance id, code (CUS-00012), TIN or the Sales module's id
 * @param orderRef    groups deliveries of one sales order onto one invoice under PER_ORDER policies
 */
public record BillableEvent(
        @NotNull @Valid Source source,
        OffsetDateTime occurredAt,
        @NotBlank String customerRef,
        String orderRef,
        @NotEmpty List<@Valid DeliveryLine> lines,
        @Valid Weighbridge weighbridge,
        Map<String, Object> attributes) {

    public record Source(@NotBlank String module, @NotBlank String type, @NotBlank String ref) {
    }

    /** {@code unitPrice} is optional: set it only when the order carries an agreed price. */
    public record DeliveryLine(@NotBlank String sku, @NotNull @Positive BigDecimal quantity, @NotBlank String uom,
                       BigDecimal unitPrice, String description) {
    }

    public record Weighbridge(String ticket, BigDecimal netKg, String vehicle) {
    }
}
