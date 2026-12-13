package com.pms.finance.receivables;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

public interface ReceivablesApi {

    /** Records a receipt and applies it (to the invoices given, or oldest first). */
    ReceiptResult recordReceipt(RecordReceipt command);

    /** Applies the customer's credit (deposits) to open invoices: the given split, or oldest first when null. */
    BigDecimal applyDeposits(UUID customerId, List<Allocation> split);

    /** Money the customer has paid in and not yet used (customer deposits, on the customer's side). */
    BigDecimal depositBalance(UUID customerId);

    /**
     * Applies credit on account line by line as one batch (an RA- remittance advice) that can be undone. Never spends
     * more than {@code cap}: the desk passes the credit less what held orders keep. A line without a source receipt is
     * paid from the oldest receipt that still has money on account.
     */
    AppliedBatch applyCredit(UUID customerId, List<CreditLine> lines, BigDecimal cap, String strategy, boolean auto);

    /** Takes a batch back: its invoices are owed again and the money is credit on account again. */
    void undoCreditBatch(UUID batchId, String reason);

    /** The receipts whose money is the customer's credit on account now, oldest first; a null receipt is other credit. */
    List<CreditSource> creditSources(UUID customerId);

    /** Records that the Payments module paid out an approved refund. */
    void confirmRefundPayout(UUID refundId, String payoutRef, String method, OffsetDateTime paidAt);

    /**
     * @param method            CASH, BANK_TRANSFER, CHEQUE, MTN_MOMO, TELECEL_CASH, AT_MONEY, CARD, or WITHHOLDING for a
     *                          withholding certificate received on its own (amount 0, the withheld amount settles)
     * @param amount            money received
     * @param whtAmount         income tax the customer withheld (GRA WHT certificate), part of the settlement
     * @param vatWithheldAmount VAT withheld by a GRA-appointed VAT withholding agent, part of the settlement
     * @param paymentId         the Payments module's id; a payment is receipted once
     * @param ledgerAccount     optional account code (a specific bank account) instead of the method's default
     */
    record RecordReceipt(UUID customerId, String method, BigDecimal amount, BigDecimal whtAmount,
                         String whtCertificateNo, BigDecimal vatWithheldAmount, String vatWithholdingCertificateNo,
                         String reference, String payerName, OffsetDateTime receivedAt, String paymentId,
                         List<Allocation> allocations, String ledgerAccount, String note) {
    }

    record Allocation(UUID invoiceId, BigDecimal amount) {
    }

    /** @param sourceReceiptId the receipt whose money pays this line, or null for the oldest one with money left */
    record CreditLine(UUID invoiceId, BigDecimal amount, UUID sourceReceiptId) {
    }

    record AppliedBatch(UUID id, String batchNo, BigDecimal amount, int invoices, BigDecimal creditLeft) {
    }

    record CreditSource(UUID receiptId, String receiptNo, OffsetDateTime receivedAt, String method, String reference,
                        BigDecimal amount) {
    }

    record ReceiptResult(UUID receiptId, String receiptNo, BigDecimal settled, BigDecimal applied,
                         BigDecimal unapplied, List<Allocation> allocations, boolean duplicate) {
    }
}
