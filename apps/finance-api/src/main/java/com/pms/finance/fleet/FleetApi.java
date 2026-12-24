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

    /** Current available company delivery trucks; dispatch confirms bookings separately. */
    java.util.List<DeliveryVehicle> availableDeliveryVehicles();

    record DeliveryVehicle(String regNo, String kind, BigDecimal capacityT) {}


    Optional<Appointment> appointment(UUID id);

    /** The raw-material pickup booked for this truck that is due to leave around {@code at}, if any. */
    Optional<Appointment> duePickup(UUID vehicleId, OffsetDateTime at);

    /** The raw-material pickup this company truck is out on (it left through the gate), if any. */
    Optional<Appointment> pickupOut(UUID vehicleId);

    /** The pickup's material is in, on this receipt ticket: the trip is done, whether or not the gate recorded it leaving. */
    void pickupReceived(UUID appointmentId, String ticketNo, OffsetDateTime at);

    /** The truck left on its pickup without the gate recording it: the weighbridge ticket that brings it back says it went. */
    void tripDeparted(UUID appointmentId, String ticketNo, OffsetDateTime at);

    /** The truck is back, weighed in loaded on its receipt ticket. */
    void tripReturned(UUID appointmentId, OffsetDateTime at);

    /** Its material is received into the store. */
    void tripCompleted(UUID appointmentId, OffsetDateTime at);

    /** The trip ticket was cancelled: the booking goes back to scheduled. */
    void tripAbandoned(UUID appointmentId, String reason);

    /**
     * A company truck delivering cement left through the gate after its weigh-out: its delivery booking for
     * that loading slip is now out.
     */
    void deliveryLeft(String slipNo, String vehicleReg, OffsetDateTime at);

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
