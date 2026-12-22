package com.pms.finance.operations;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;

/** The inbound supplier booking shared with gate and weighing, without coupling those modules to Procurement internals. */
public interface SupplierDeliveryApi {
    Optional<SupplierDeliveryArrival> find(String referenceOrPlate);
    Optional<SupplierDeliveryArrival> forVisit(UUID gatePassId);
    SupplierDeliveryArrival admit(UUID appointmentId, UUID gatePassId, String vehicleReg);
    void weighed(UUID appointmentId, UUID ticketId, BigDecimal quantity);
    void departed(UUID gatePassId);
    void voidReceipt(UUID ticketId);

    record SupplierDeliveryArrival(UUID id, String appointmentNo, UUID orderId, String poNo, UUID orderLineId, UUID supplierId,
                   String supplierName, UUID itemId, String itemCode, String description, String receiveMethod, String unit,
                   BigDecimal expectedQuantity, String vehicleReg, String driverName, String driverPhone,
                   OffsetDateTime arrivalFrom, OffsetDateTime arrivalTo, String status, boolean exceptionApproved,
                   String currency, UUID gatePassId, UUID ticketId, BigDecimal receivedQuantity, String exceptionReason, String exceptionApprovedByName, OffsetDateTime exceptionApprovedAt, String cancellationReason) {}
}
