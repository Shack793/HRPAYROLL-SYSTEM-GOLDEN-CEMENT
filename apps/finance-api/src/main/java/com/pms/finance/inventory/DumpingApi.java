// Raw material dumping for the fleet: the approved dumpings a truck can be booked for, and what booking, cancelling and leaving with one does.
package com.pms.finance.inventory;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface DumpingApi {

    List<DumpingJob> toBook();

    Optional<DumpingJob> job(UUID id);

    void booked(UUID id, UUID appointmentId, String appointmentNo);

    void unbooked(UUID appointmentId);

    void takenOut(UUID appointmentId, OffsetDateTime at);

    record DumpingJob(UUID id, String disposalNo, String itemCode, String itemName, BigDecimal quantity, String dumpSite, String status,
                      UUID appointmentId) {
    }
}
