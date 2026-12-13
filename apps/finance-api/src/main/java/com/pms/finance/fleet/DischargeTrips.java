package com.pms.finance.fleet;

import java.util.List;
import java.util.UUID;

/**
 * The company trucks booked for a bulk discharge, as Supply ends the discharge. Implemented by the fleet; Supply calls it
 * so a completed (or cancelled) discharge leaves no booking open.
 */
public interface DischargeTrips {

    /** Trucks out on a load for the discharge now, as "APT-2026-000012 (GT 4410-24)". */
    List<String> onTheRoad(UUID dischargeId);

    /**
     * The discharge is completed ({@code cancelled} false) or called off: a truck between loads finishes its booking, and a
     * booking that hasn't started is cancelled. Trucks on the road are the caller's to wait for. Returns what was closed.
     */
    List<String> close(UUID dischargeId, String dischargeNo, boolean cancelled);
}
