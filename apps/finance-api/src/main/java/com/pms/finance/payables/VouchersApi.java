package com.pms.finance.payables;

import java.time.OffsetDateTime;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Payment vouchers: the authority to pay a supplier, one per supplier in a payment run and one per advance. Numbered
 * when the payment is prepared, approved before any money moves, and brought up to date, same number, as the money
 * goes out and the bank statement confirms it. A document only: approving a voucher posts nothing; the payment does.
 */
public interface VouchersApi {

    /**
     * {@code status}: DRAFT, PENDING_APPROVAL, REJECTED, CANCELLED, APPROVED, PARTIALLY_PAID, PAID or RECONCILED (see
     * {@link #STATUS}). Only APPROVED and later are an authority to pay.
     */
    record Voucher(UUID id, String voucherNo, UUID runId, UUID supplierId, UUID advanceId, String stage, UUID documentId,
                   OffsetDateTime printedAt, String status) {
    }

    /** Each status as people read it, and its tone (good, warn, bad, info, neutral). */
    Map<String, String[]> STATUS = Map.of(
            "DRAFT", new String[] {"Draft", "neutral"},
            "PENDING_APPROVAL", new String[] {"Pending approval", "warn"},
            "REJECTED", new String[] {"Rejected", "bad"},
            "CANCELLED", new String[] {"Cancelled", "bad"},
            "APPROVED", new String[] {"Approved, not paid", "info"},
            "PARTIALLY_PAID", new String[] {"Partially paid", "warn"},
            "PAID", new String[] {"Paid", "good"},
            "RECONCILED", new String[] {"Reconciled", "good"});

    static String label(String status) {
        String[] s = STATUS.get(status);
        return s == null ? status : s[0];
    }

    static String tone(String status) {
        String[] s = STATUS.get(status);
        return s == null ? "neutral" : s[1];
    }

    /** The voucher for a supplier in a run, printed (or brought up to date) now, whatever stage the run is at. */
    Voucher forRun(UUID runId, UUID supplierId);

    /** The voucher for an advance, printed (or brought up to date) now. */
    Voucher forAdvance(UUID advanceId);

    /** The voucher as it stands, without printing. */
    Optional<Voucher> find(UUID runId, UUID supplierId, UUID advanceId);

    byte[] pdf(Voucher voucher);

    /** The voucher with its supporting papers behind it, one PDF for filing: each bill's uploaded files, then the purchase orders. */
    byte[] pack(Voucher voucher);
}
