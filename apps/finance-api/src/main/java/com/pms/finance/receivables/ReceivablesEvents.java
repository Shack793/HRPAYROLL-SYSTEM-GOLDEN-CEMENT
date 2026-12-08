package com.pms.finance.receivables;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.springframework.modulith.events.Externalized;

public final class ReceivablesEvents {

    private ReceivablesEvents() {
    }

    @Externalized("finance.events::receipt.posted")
    public record ReceiptPosted(UUID eventId, UUID receiptId, String receiptNo, UUID customerId, String method,
                                BigDecimal amount, BigDecimal settled, BigDecimal applied, BigDecimal unapplied,
                                String paymentId, OffsetDateTime occurredAt) {
    }

    @Externalized("finance.events::receipt.reversed")
    public record ReceiptReversed(UUID eventId, UUID receiptId, String receiptNo, UUID customerId, String reason,
                                  OffsetDateTime occurredAt) {
    }

    @Externalized("finance.events::credit-note.approved")
    public record CreditNoteApproved(UUID eventId, UUID creditNoteId, String creditNoteNo, UUID invoiceId,
                                     String invoiceNo, UUID customerId, String kind, BigDecimal total,
                                     OffsetDateTime occurredAt) {
    }

    /** An approved refund for the Payments module to pay out. */
    @Externalized("finance.events::refund.requested")
    public record RefundApproved(UUID eventId, UUID refundId, String refundNo, UUID customerId, BigDecimal amount,
                                 String method, String payeeName, String payeeAccount, OffsetDateTime occurredAt) {
    }

    /** Customer credit changed (receipt, application, refund): wallets re-check balances. */
    /** Credit on account was applied to invoices as one batch (the desk, or the nightly auto-apply). */
    public record CreditApplied(UUID eventId, UUID batchId, String batchNo, UUID customerId, BigDecimal amount, boolean auto) {
    }

    public record CreditApplicationUndone(UUID eventId, UUID batchId, String batchNo, UUID customerId, BigDecimal amount,
                                          String reason) {
    }

    public record DepositsChanged(UUID customerId) {
    }
}
