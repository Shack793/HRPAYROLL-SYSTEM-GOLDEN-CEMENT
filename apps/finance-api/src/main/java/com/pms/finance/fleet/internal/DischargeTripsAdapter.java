package com.pms.finance.fleet.internal;

import com.pms.finance.fleet.DischargeTrips;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.audit.AuditService;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The bookings for a bulk discharge as Supply ends it: once the discharge is completed (or called off) no truck goes for it
 * again. A truck between loads finishes its booking with the loads it brought; a booking that hasn't started is cancelled.
 * A truck out on a load is never closed here: Supply waits for it to weigh in, so its load counts.
 */
@Component
@Transactional
class DischargeTripsAdapter implements DischargeTrips {

    private final JdbcClient jdbc;
    private final TripLog log;
    private final AuditService audit;
    private final FinanceClock clock;

    DischargeTripsAdapter(JdbcClient jdbc, TripLog log, AuditService audit, FinanceClock clock) {
        this.jdbc = jdbc;
        this.log = log;
        this.audit = audit;
        this.clock = clock;
    }

    @Override
    @Transactional(readOnly = true)
    public List<String> onTheRoad(UUID dischargeId) {
        return jdbc.sql("""
                SELECT a.appt_no || ' (' || v.reg_no || ')' FROM fleet.appointments a JOIN fleet.vehicles v ON v.id = a.vehicle_id
                WHERE a.discharge_id = :d AND a.status = 'DEPARTED' ORDER BY a.appt_no
                """).param("d", dischargeId).query(String.class).list();
    }

    @Override
    public List<String> close(UUID dischargeId, String dischargeNo, boolean cancelled) {
        OffsetDateTime now = clock.now();
        List<Map<String, Object>> bookings = jdbc.sql("""
                SELECT a.id, a.appt_no, a.status, a.trips_done, v.reg_no FROM fleet.appointments a JOIN fleet.vehicles v ON v.id = a.vehicle_id
                WHERE a.discharge_id = :d AND a.status IN ('SCHEDULED','BETWEEN_TRIPS') ORDER BY a.appt_no FOR UPDATE OF a
                """).param("d", dischargeId).query().listOfRows();
        List<String> closed = new ArrayList<>();
        for (Map<String, Object> b : bookings) {
            UUID id = (UUID) b.get("id");
            String no = (String) b.get("appt_no");
            String reg = (String) b.get("reg_no");
            int done = ((Number) b.get("trips_done")).intValue();
            if ("BETWEEN_TRIPS".equals(b.get("status"))) {
                String why = dischargeNo + (cancelled ? " was cancelled" : " is completed") + " after " + done + (done == 1 ? " load" : " loads");
                jdbc.sql("""
                        UPDATE fleet.appointments SET status = 'COMPLETED', completed_at = :at, finished_note = :why, version = version + 1,
                            updated_at = now() WHERE id = :id
                        """).param("at", now).param("why", why).param("id", id).update();
                log.add(id, "FINISHED", now, null, null, "Finished: " + why);
                audit.record("fleet.booking_finished", "appointment", id, Map.of("status", "BETWEEN_TRIPS", "loads", done),
                        Map.of("status", "COMPLETED", "reason", why));
                closed.add(no + " (" + reg + "): completed after " + done + (done == 1 ? " load" : " loads"));
            } else {
                String why = dischargeNo + (cancelled ? " was cancelled" : " was completed") + " before the truck left";
                jdbc.sql("""
                        UPDATE fleet.appointments SET status = 'CANCELLED', cancelled_at = now(), cancel_reason = :r, version = version + 1,
                            updated_at = now() WHERE id = :id
                        """).param("r", why).param("id", id).update();
                jdbc.sql("UPDATE fleet.trip_routes SET status = 'WITHDRAWN' WHERE appointment_id = :a AND status IN ('PROPOSED','APPROVED')")
                        .param("a", id).update();
                audit.record("fleet.appointment_cancelled", "appointment", id, Map.of("status", "SCHEDULED"), Map.of("status", "CANCELLED", "reason", why));
                closed.add(no + " (" + reg + "): cancelled, not started");
            }
        }
        return closed;
    }
}
