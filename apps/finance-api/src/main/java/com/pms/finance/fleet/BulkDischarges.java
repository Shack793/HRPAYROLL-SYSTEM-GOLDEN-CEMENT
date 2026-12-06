package com.pms.finance.fleet;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Bulk discharges a raw-material pickup can be booked for. Supply keeps them; the fleet only asks which are open, so a
 * booking for one collects its material from its supplier and its loads count against it.
 */
public interface BulkDischarges {

    /** The open discharges, newest first. */
    List<Discharge> open();

    /** The discharge, if it is still open. */
    Optional<Discharge> openDischarge(UUID id);

    record Discharge(UUID id, String dischargeNo, UUID supplierId, String supplierName, String itemCode, String itemName, String source,
                     BigDecimal expectedTonnes, BigDecimal receivedTonnes) {
    }
}
