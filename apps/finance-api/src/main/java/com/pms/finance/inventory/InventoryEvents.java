package com.pms.finance.inventory;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;

/** What the store announces to the other plant modules. */
public final class InventoryEvents {

    private InventoryEvents() {
    }

    /** Raw material weighed in on a receipt ticket went into the store. Announced once per ticket. */
    public record RawMaterialReceived(UUID ticketId, String ticketNo, UUID itemId, BigDecimal tonnes, OffsetDateTime at) {
    }
}
