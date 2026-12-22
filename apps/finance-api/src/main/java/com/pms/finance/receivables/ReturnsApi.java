package com.pms.finance.receivables;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/**
 * Undamaged cement a customer brought back against an approved credit note, waiting for the warehouse to take it into
 * the store (sales module review, item 12).
 */
public interface ReturnsApi {

    /** Approved returns the warehouse hasn't taken in yet, oldest first. */
    List<AwaitingReturn> returnsAwaitingStore();

    /** Marks a return taken into the store: all of it, or fewer bags if fewer came back. */
    ReturnReceived receiveReturn(UUID creditNoteId, BigDecimal quantity);

    /** Records what came off cost of sales for the return, and the ledger entry. */
    void recordReturnCost(UUID creditNoteId, BigDecimal cost, UUID entryId);

    record AwaitingReturn(UUID creditNoteId, String cnNo, String invoiceNo, UUID customerId, String customerName, String sku,
                          String description, BigDecimal quantity, String uom, BigDecimal tonnes, String reason,
                          OffsetDateTime approvedAt) {
    }

    record ReturnReceived(UUID creditNoteId, String cnNo, UUID invoiceId, String invoiceNo, UUID customerId, String sku,
                          String uom, BigDecimal quantity, BigDecimal tonnes) {
    }
}
