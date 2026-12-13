package com.pms.finance.billing;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.modulith.events.Externalized;

/**
 * Billing facts. Those marked {@link Externalized} are also published to RabbitMQ (exchange
 * {@code finance.events}) for the other modules when the {@code rabbit} profile is on.
 */
public final class BillingEvents {

    private BillingEvents() {
    }

    @Externalized("finance.events::invoice.issued")
    public record InvoiceIssued(UUID eventId, UUID invoiceId, String invoiceNo, String kind, UUID customerId,
                                String accountType, LocalDate invoiceDate, LocalDate dueDate, BigDecimal subtotal,
                                BigDecimal taxTotal, BigDecimal total, BigDecimal tonnes, List<InvoicedLine> lines,
                                OffsetDateTime occurredAt) {

        public record InvoicedLine(String sku, BigDecimal quantity, String uom, BigDecimal tonnes, BigDecimal net,
                           String revenueAccount) {
        }
    }

    @Externalized("finance.events::invoice.settled")
    public record InvoiceSettled(UUID eventId, UUID invoiceId, String invoiceNo, UUID customerId, String status,
                                 OffsetDateTime occurredAt) {
    }

    @Externalized("finance.events::invoice.voided")
    public record InvoiceVoided(UUID eventId, UUID invoiceId, String invoiceNo, UUID customerId, String reason,
                                OffsetDateTime occurredAt) {
    }

    /** Deliveries arrived for a customer (credit control consumes matching reservations). */
    public record ItemsReceived(UUID customerId, String orderRef, String sourceRef, BigDecimal estimatedTotal,
                                List<UUID> itemIds) {
    }

    /** A pro-forma invoice was created (rendered for the customer to pay against). */
    public record ProformaCreated(UUID invoiceId, String invoiceNo, UUID customerId) {
    }
}
