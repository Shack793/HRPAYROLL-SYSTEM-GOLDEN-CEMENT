package com.pms.finance.sales;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.springframework.modulith.events.Externalized;

/** Order facts. Externalized ones also go to RabbitMQ (exchange {@code finance.events}) for the weighbridge and other modules. */
public final class SalesEvents {

    private SalesEvents() {
    }

    /** An order moved to a new status (submitted, confirmed, loading, dispatched, delivered, cancelled...). */
    @Externalized("finance.events::order.status-changed")
    public record OrderStatusChanged(UUID eventId, UUID orderId, String orderNo, UUID customerId, String customerName,
                                     String fromStatus, String toStatus, BigDecimal total, BigDecimal tonnes, int trucks,
                                     LocalDate scheduledDate, OffsetDateTime occurredAt) {
    }

    /** A loading slip was issued, changed or cancelled: the weighbridge and gate keep their list current from these. */
    @Externalized("finance.events::loading-slip.changed")
    public record LoadingSlipChanged(UUID eventId, UUID slipId, String slipNo, String orderNo, UUID customerId, String status,
                                     String sku, BigDecimal quantity, String uom, String vehicleReg, Integer loadingPoint,
                                     LocalDate scheduledDate, OffsetDateTime occurredAt) {
    }
}
