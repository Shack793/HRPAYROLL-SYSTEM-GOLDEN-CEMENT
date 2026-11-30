package com.pms.finance.fleet;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;

/** What the weighbridge needs from the fleet: the company's trucks and their raw-material pickups. */
public interface FleetApi {

    /** A company truck, by registration (spaces, dashes and case ignored). */
    Optional<Vehicle> vehicleByReg(String reg);

    Optional<Appointment> appointment(UUID id);

    /** The raw-material pickup booked for this truck that is due to leave around {@code at}, if any. */
    Optional<Appointment> duePickup(UUID vehicleId, OffsetDateTime at);

    /** The weighbridge weighed the truck empty and opened its trip ticket: the truck has left. */
    void tripDeparted(UUID appointmentId, String ticketNo, OffsetDateTime at);

    /** The truck is back, weighed loaded. */
    void tripReturned(UUID appointmentId, OffsetDateTime at);

    /** The warehouse confirmed the offload. */
    void tripCompleted(UUID appointmentId, OffsetDateTime at);

    /** The trip ticket was cancelled: the booking goes back to scheduled. */
    void tripAbandoned(UUID appointmentId, String reason);

    /** An empty weight measured on the scale, kept for the rare trip that comes back without one. */
    void recordTare(UUID vehicleId, BigDecimal kg, OffsetDateTime at);

    record Vehicle(UUID id, String fleetNo, String regNo, String kind, BigDecimal capacityT, String status, BigDecimal storedTareKg,
                   OffsetDateTime storedTareAt, LocalDate roadworthyUntil, LocalDate insuranceUntil) {
    }

    record Appointment(UUID id, String apptNo, String purpose, String status, UUID vehicleId, String vehicleReg, UUID driverId,
                       String driverName, String driverPhone, UUID supplierId, String supplierName, String itemCode,
                       BigDecimal expectedTonnes, OffsetDateTime departAt, OffsetDateTime returnBy, String tripRef) {
    }
}
