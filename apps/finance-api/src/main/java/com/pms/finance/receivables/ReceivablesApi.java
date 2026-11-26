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

    /** Records that the Payments module paid out an approved refund. */
    void confirmRefundPayout(UUID refundId, String payoutRef, String method, OffsetDateTime paidAt);

    /**
     * @param method            CASH, BANK_TRANSFER, CHEQUE, MTN_MOMO, TELECEL_CASH, AT_MONEY or CARD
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

    record ReceiptResult(UUID receiptId, String receiptNo, BigDecimal settled, BigDecimal applied,
                         BigDecimal unapplied, List<Allocation> allocations, boolean duplicate) {
    }
}
