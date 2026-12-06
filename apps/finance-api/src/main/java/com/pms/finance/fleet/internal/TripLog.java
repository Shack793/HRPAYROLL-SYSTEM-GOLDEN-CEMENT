package com.pms.finance.fleet.internal;

import com.pms.finance.platform.Ids;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** A trip's timeline: the route chosen and approved, the truck out and in, loaded, delivered, off its road. Never changed. */
@Service
@Transactional
class TripLog {

    private final JdbcClient jdbc;

    TripLog(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    void add(UUID appointmentId, String kind, OffsetDateTime at, Double lat, Double lng, String detail) {
        CurrentUser u = CurrentUserProvider.current();
        jdbc.sql("""
                INSERT INTO fleet.trip_events (id, appointment_id, kind, at, lat, lng, detail, actor_id, actor_name)
                VALUES (:id, :a, :kind, :at, :lat, :lng, :detail, :by, :byName)
                """).param("id", Ids.newId()).param("a", appointmentId).param("kind", kind).param("at", at)
                .param("lat", lat == null ? null : Geo.round6(lat)).param("lng", lng == null ? null : Geo.round6(lng))
                .param("detail", detail != null && detail.length() > 1000 ? detail.substring(0, 1000) : detail)
                .param("by", u.isSystem() ? null : u.id()).param("byName", u.isSystem() ? null : u.label()).update();
    }

    @Transactional(readOnly = true)
    List<TripEvent> list(UUID appointmentId) {
        return jdbc.sql("""
                SELECT id, kind, at, lat, lng, detail, actor_name FROM fleet.trip_events WHERE appointment_id = :a ORDER BY at, created_at
                """).param("a", appointmentId).query(TripEvent.class).list();
    }

    @Transactional(readOnly = true)
    boolean has(UUID appointmentId, String kind) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM fleet.trip_events WHERE appointment_id = :a AND kind = :k)").param("a", appointmentId)
                .param("k", kind).query(Boolean.class).single();
    }

    public record TripEvent(UUID id, String kind, OffsetDateTime at, Double lat, Double lng, String detail, String actorName) {
    }
}
