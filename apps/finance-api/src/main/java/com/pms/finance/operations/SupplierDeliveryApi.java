package com.pms.finance.operations;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;

/** The inbound supplier booking shared with gate and weighing, without coupling those modules to Procurement internals. */
public interface SupplierDeliveryApi {
    Optional<SupplierDeliveryArrival> find(String referenceOrPlate);
    Optional<SupplierDeliveryArrival> forVisit(UUID gatePassId);
    /** The truck comes in on its booking. Other goods (not weighed) need the gate's count: no more than booked. */
    SupplierDeliveryArrival admit(UUID appointmentId, UUID gatePassId, String vehicleReg, BigDecimal gateCount);
    void weighed(UUID appointmentId, UUID ticketId, BigDecimal quantity);
    void departed(UUID gatePassId);
    void voidReceipt(UUID ticketId);
    /** The warehouse refused the visit's load: the truck takes it back and the booking is closed as refused. */
    void refused(UUID gatePassId, String reason);
    /** The refusal was a mistake, while the truck is still here: the booking is back to arrived. */
    void refusalUndone(UUID gatePassId);

    record SupplierDeliveryArrival(UUID id, String appointmentNo, UUID orderId, String poNo, UUID orderLineId, UUID supplierId,
                   String supplierName, UUID itemId, String itemCode, String description, String receiveMethod, String unit,
                   BigDecimal expectedQuantity, String vehicleReg, String driverName, String driverPhone,
                   OffsetDateTime arrivalFrom, OffsetDateTime arrivalTo, String status, boolean exceptionApproved,
                   String currency, UUID gatePassId, UUID ticketId, BigDecimal receivedQuantity, String exceptionReason, String exceptionApprovedByName, OffsetDateTime exceptionApprovedAt, String cancellationReason,
                   String refusalReason, OffsetDateTime refusedAt, BigDecimal gateCountedQuantity, OffsetDateTime gateCountedAt,
                   String gateCountedName) {}

    /**
     * Whether every truck on a purchase order is in, so Finance may act on its payment: the order is fully delivered
     * or closed short, and no truck on it is still at the plant waiting to be offloaded and confirmed. Empty when the
     * order isn't a purchase order with goods to deliver.
     */
    Optional<OrderTrucks> trucks(String poNo);

    /** {@code trucks} is the trucks booked (not cancelled), {@code finished} those offloaded and confirmed, refused or voided. */
    record OrderTrucks(String poNo, boolean ready, boolean fullyDelivered, int trucks, int finished, int atPlant, String message) {}
}
