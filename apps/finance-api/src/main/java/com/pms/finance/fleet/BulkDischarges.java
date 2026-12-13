package com.pms.finance.fleet;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Bulk discharges a raw-material pickup can be booked for. Supply keeps them; the fleet asks which are still taking loads
 * (in progress or on hold), so a booking for one collects its material from its supplier and its loads count against it,
 * and opens one for a vessel when a bulk booking brings its details.
 */
public interface BulkDischarges {

    /** The discharges still taking loads (in progress or on hold), newest first. */
    List<Discharge> open();

    /** The discharge, if it is still taking loads (in progress or on hold). */
    Optional<Discharge> openDischarge(UUID id);

    /** Where the discharge stands: OPEN (in progress), ON_HOLD, AWAITING_SIGN_OFF, FINISHED (completed) or CANCELLED. */
    Optional<String> status(UUID id);

    /** A discharge opened for a vessel (or a quarry) as the bulk booking for its trucks is made. */
    Discharge create(NewDischarge in);

    record Discharge(UUID id, String dischargeNo, UUID supplierId, String supplierName, String itemCode, String itemName, String source,
                     BigDecimal expectedTonnes, BigDecimal receivedTonnes, String status) {
    }

    /** What a bulk booking says about the discharge it opens: the supplier, the material and the vessel. */
    record NewDischarge(String itemCode, UUID supplierId, String vesselName, String voyageNo, String billOfLading, String portBerth,
                        LocalDate arrivedOn, BigDecimal expectedTonnes, String note) {
    }
}
