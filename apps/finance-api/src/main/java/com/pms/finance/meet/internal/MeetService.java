package com.pms.finance.meet.internal;

import com.pms.finance.mail.MailApi;
import com.pms.finance.platform.FinanceProperties;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.live.LiveHub;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.platform.security.Permission;
import com.pms.finance.platform.security.Roles;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * eMeet's rules. Any member of staff can start or book a meeting and invite colleagues. Invited people and the host
 * always get in; anyone else on the staff with the link gets in too, unless the host has locked the meeting.
 * Distributors, retailers and service accounts never do.
 */
@Service
public class MeetService {

    public record Face(String userId, String name, boolean inRoom) {
    }

    public record MeetingView(UUID id, String code, String title, String agenda, String hostId, String hostName,
                              OffsetDateTime startsAt, int durationMinutes, boolean instant, boolean locked, String status,
                              OffsetDateTime startedAt, OffsetDateTime endedAt, int peak, int invited, int accepted,
                              int inRoom, String myRole, String myResponse, List<Face> faces) {
    }

    public record AttendeeView(String userId, String name, String detail, String role, String response, boolean inRoom,
                               OffsetDateTime firstJoinedAt, OffsetDateTime lastLeftAt, boolean cameWithLink) {
    }

    public record Detail(MeetingView meeting, List<AttendeeView> attendees, boolean canManage, String link) {
    }

    /** ready: a video server is configured; answering: it is up right now. */
    public record Summary(boolean ready, boolean answering, long liveNow, long today, long upcoming, long invitations) {
    }

    public record NewMeeting(String title, String agenda, OffsetDateTime startsAt, Integer durationMinutes,
                             boolean instant, List<String> invitees) {
    }

    public record Change(String title, String agenda, OffsetDateTime startsAt, Integer durationMinutes, Boolean locked) {
    }

    public record Join(String url, String token, String room, String identity, String name, boolean host,
                       MeetingView meeting) {
    }

    public record Message(long id, String userId, String name, String body, OffsetDateTime sentAt, UUID clientId) {
    }

    public record NewMessage(String body, UUID clientId) {
    }

    public record Person(String id, String name, String detail, boolean online) {
    }

    private record Row(UUID id, String code, String title, String agenda, String hostId, String hostName,
                       OffsetDateTime startsAt, int durationMinutes, boolean instant, boolean locked, String status,
                       OffsetDateTime startedAt, OffsetDateTime endedAt, int peak) {
    }

    private record Attendee(UUID meetingId, String userId, String name, String detail, String role, String response,
                            String invitedBy, boolean inRoom, OffsetDateTime firstJoinedAt, OffsetDateTime lastLeftAt) {
    }

    private static final Logger log = LoggerFactory.getLogger(MeetService.class);
    private static final String COLUMNS = "id, code, title, agenda, host_id, host_name, starts_at, duration_minutes, instant, "
            + "locked, status, started_at, ended_at, peak";
    private static final String ATTENDEE_COLUMNS = "meeting_id, user_id, name, detail, role, response, invited_by, in_room, "
            + "first_joined_at, last_left_at";
    private static final int MAX_INVITEES = 100;
    private static final Duration PASS = Duration.ofHours(6);
    private static final SecureRandom RANDOM = new SecureRandom();

    private final JdbcClient jdbc;
    private final LiveKit livekit;
    private final MeetDirectory directory;
    private final LiveHub live;
    private final MailApi mail;
    private final FinanceProperties properties;
    private final ZoneId zone;

    MeetService(JdbcClient jdbc, LiveKit livekit, MeetDirectory directory, LiveHub live, MailApi mail,
                FinanceProperties properties, @Value("${finance.time-zone:Africa/Accra}") String zone) {
        this.jdbc = jdbc;
        this.livekit = livekit;
        this.directory = directory;
        this.live = live;
        this.mail = mail;
        this.properties = properties;
        this.zone = ZoneId.of(zone);
    }

    /* ------------------------------------------------------------ reading */

    public Summary summary() {
        CurrentUser me = staff();
        OffsetDateTime dayStart = OffsetDateTime.now(zone).toLocalDate().atStartOfDay(zone).toOffsetDateTime();
        Map<String, Object> p = Map.of("u", me.id(), "from", dayStart, "to", dayStart.plusDays(1));
        long liveNow = count("""
                SELECT count(*) FROM meet.meetings m JOIN meet.attendees a ON a.meeting_id=m.id AND a.user_id=:u
                WHERE m.status='LIVE' AND a.response<>'DECLINED'""", p);
        // Today's meetings still to come or going on now; ones already over don't count.
        long today = count("SELECT count(*) FROM meet.meetings m JOIN meet.attendees a ON a.meeting_id=m.id AND a.user_id=:u WHERE "
                + UPCOMING + " AND a.response<>'DECLINED' AND m.starts_at>=:from AND m.starts_at<:to", p);
        long upcoming = count("SELECT count(*) FROM meet.meetings m JOIN meet.attendees a ON a.meeting_id=m.id AND a.user_id=:u WHERE "
                + UPCOMING + " AND a.response<>'DECLINED'", p);
        long invitations = count("SELECT count(*) FROM meet.meetings m JOIN meet.attendees a ON a.meeting_id=m.id AND a.user_id=:u WHERE "
                + UPCOMING + " AND a.role='GUEST' AND a.response='PENDING'", p);
        return new Summary(livekit.ready(), livekit.answering(), liveNow, today, upcoming, invitations);
    }

    /** Still to come or going on now: not cancelled, not ended, and not long past its booked end. */
    private static final String UPCOMING = "(m.status='LIVE' OR (m.status='SCHEDULED' AND m.starts_at + make_interval(mins => m.duration_minutes + 30) > now()))";

    public List<MeetingView> list(String scope) {
        CurrentUser me = staff();
        String where = switch (Objects.toString(scope, "upcoming")) {
            case "upcoming" -> UPCOMING + " AND a.response<>'DECLINED' ORDER BY (m.status='LIVE') DESC, m.starts_at";
            case "invitations" -> UPCOMING + " AND a.role='GUEST' AND a.response='PENDING' ORDER BY m.starts_at";
            case "past" -> "NOT " + UPCOMING + " ORDER BY coalesce(m.ended_at, m.starts_at) DESC LIMIT 100";
            default -> throw new BusinessRuleException("MEET_SCOPE", "Choose upcoming, invitations or past.");
        };
        List<Row> rows = jdbc.sql("SELECT " + prefixed() + " FROM meet.meetings m JOIN meet.attendees a ON a.meeting_id=m.id AND a.user_id=:u WHERE " + where)
                .param("u", me.id()).query(Row.class).list();
        return views(rows, me);
    }

    public Detail detail(String code) {
        CurrentUser me = staff();
        Row row = row(code);
        List<Attendee> people = attendees(row.id());
        Optional<Attendee> mine = people.stream().filter(a -> a.userId().equals(me.id())).findFirst();
        if (mine.isEmpty() && row.locked()) {
            throw new AccessDeniedException("The host has locked this meeting to the people they invited.");
        }
        return detail(row, people, me);
    }

    public List<Person> people(String search) {
        CurrentUser me = staff();
        Set<String> online = live.onlineUsers();
        String q = Objects.toString(search, "").trim().toLowerCase(Locale.ROOT);
        return directory.all().stream().filter(p -> !p.id().equals(me.id()))
                .filter(p -> q.isEmpty() || p.name().toLowerCase(Locale.ROOT).contains(q) || p.detail().toLowerCase(Locale.ROOT).contains(q))
                .map(p -> new Person(p.id(), p.name(), p.detail(), online.contains(p.id()))).toList();
    }

    public List<Message> messages(String code) {
        CurrentUser me = staff();
        Row row = row(code);
        member(row, me);
        return jdbc.sql("SELECT id, user_id, name, body, sent_at, client_id FROM meet.messages WHERE meeting_id=:m ORDER BY id LIMIT 1000")
                .param("m", row.id()).query(Message.class).list();
    }

    /* ------------------------------------------------------------ changing */

    @Transactional
    public Detail create(NewMeeting in) {
        CurrentUser me = staff();
        boolean instant = in.instant();
        String title = clean(in.title(), 120);
        if (title.isEmpty()) {
            title = instant ? me.label().split(" ")[0] + "'s meeting" : null;
        }
        if (title == null) {
            throw new BusinessRuleException("MEET_TITLE", "Give the meeting a title.");
        }
        String agenda = clean(in.agenda(), 4000);
        int minutes = in.durationMinutes() == null ? (instant ? 60 : 30) : in.durationMinutes();
        if (minutes < 5 || minutes > 480) {
            throw new BusinessRuleException("MEET_DURATION", "A meeting lasts between 5 minutes and 8 hours.");
        }
        OffsetDateTime now = OffsetDateTime.now(zone);
        OffsetDateTime starts = instant ? now : in.startsAt();
        if (starts == null) {
            throw new BusinessRuleException("MEET_WHEN", "Choose when the meeting starts.");
        }
        if (!instant && starts.isBefore(now.minusMinutes(5))) {
            throw new BusinessRuleException("MEET_WHEN", "That time has passed. Choose a time from now on.");
        }
        if (starts.isAfter(now.plusYears(1))) {
            throw new BusinessRuleException("MEET_WHEN", "Book meetings up to a year ahead.");
        }
        List<MeetDirectory.Person> guests = resolve(in.invitees(), me.id(), Set.of());
        UUID id = UUID.randomUUID();
        String code = newCode();
        jdbc.sql("""
                INSERT INTO meet.meetings(id, code, title, agenda, host_id, host_name, starts_at, duration_minutes, instant)
                VALUES (:id, :code, :title, :agenda, :host, :hostName, :starts, :minutes, :instant)
                """).param("id", id).param("code", code).param("title", title).param("agenda", agenda)
                .param("host", me.id()).param("hostName", me.label()).param("starts", starts).param("minutes", minutes)
                .param("instant", instant).update();
        jdbc.sql("""
                INSERT INTO meet.attendees(meeting_id, user_id, name, detail, role, response, invited_by)
                VALUES (:m, :u, :name, :detail, 'HOST', 'ACCEPTED', :u)
                """).param("m", id).param("u", me.id()).param("name", me.label())
                .param("detail", directory.find(me.id()).map(MeetDirectory.Person::detail).orElse("")).update();
        addGuests(id, guests, me);
        Row row = row(code);
        invite(row, guests, me);
        return detail(row, attendees(id), me);
    }

    @Transactional
    public Detail invite(String code, List<String> userIds) {
        CurrentUser me = staff();
        Row row = lockedRow(code);
        open(row);
        Attendee mine = member(row, me);
        if (!"HOST".equals(mine.role()) && row.locked()) {
            throw new AccessDeniedException("Only the host can invite people while the meeting is locked.");
        }
        Set<String> already = attendees(row.id()).stream().map(Attendee::userId).collect(Collectors.toSet());
        List<MeetDirectory.Person> guests = resolve(userIds, me.id(), already);
        if (guests.isEmpty()) {
            throw new BusinessRuleException("MEET_INVITEES", "Everyone you chose is already invited.");
        }
        addGuests(row.id(), guests, me);
        invite(row, guests, me);
        changed(row.id(), "invited");
        return detail(row, attendees(row.id()), me);
    }

    @Transactional
    public Detail respond(String code, String response) {
        CurrentUser me = staff();
        Row row = lockedRow(code);
        open(row);
        Attendee mine = member(row, me);
        if (!Set.of("ACCEPTED", "DECLINED").contains(response)) {
            throw new BusinessRuleException("MEET_RESPONSE", "Answer yes or no.");
        }
        if ("HOST".equals(mine.role())) {
            throw new BusinessRuleException("MEET_RESPONSE", "You're hosting this meeting.");
        }
        jdbc.sql("UPDATE meet.attendees SET response=:r WHERE meeting_id=:m AND user_id=:u")
                .param("r", response).param("m", row.id()).param("u", me.id()).update();
        changed(row.id(), "responded");
        return detail(row, attendees(row.id()), me);
    }

    @Transactional
    public Detail update(String code, Change change) {
        CurrentUser me = staff();
        Row row = lockedRow(code);
        open(row);
        host(row, me);
        String title = change.title() == null ? row.title() : clean(change.title(), 120);
        if (title.isEmpty()) {
            throw new BusinessRuleException("MEET_TITLE", "Give the meeting a title.");
        }
        String agenda = change.agenda() == null ? row.agenda() : clean(change.agenda(), 4000);
        int minutes = change.durationMinutes() == null ? row.durationMinutes() : change.durationMinutes();
        if (minutes < 5 || minutes > 480) {
            throw new BusinessRuleException("MEET_DURATION", "A meeting lasts between 5 minutes and 8 hours.");
        }
        OffsetDateTime starts = row.startsAt();
        boolean moved = change.startsAt() != null && !change.startsAt().isEqual(row.startsAt());
        if (moved) {
            if ("LIVE".equals(row.status())) {
                throw new BusinessRuleException("MEET_WHEN", "The meeting has already started.");
            }
            if (change.startsAt().isBefore(OffsetDateTime.now(zone).minusMinutes(5))) {
                throw new BusinessRuleException("MEET_WHEN", "That time has passed. Choose a time from now on.");
            }
            starts = change.startsAt();
        }
        boolean locked = change.locked() == null ? row.locked() : change.locked();
        jdbc.sql("""
                UPDATE meet.meetings SET title=:t, agenda=:a, duration_minutes=:d, starts_at=:s, locked=:l, updated_at=now()
                WHERE id=:id""").param("t", title).param("a", agenda).param("d", minutes).param("s", starts)
                .param("l", locked).param("id", row.id()).update();
        Row now = row(code);
        if (moved) {
            for (Attendee a : attendees(row.id())) {
                if (!a.userId().equals(me.id()) && !"DECLINED".equals(a.response())) {
                    notice(a, now, me, "Moved: " + now.title() + " · " + when(now),
                            me.label() + " moved this meeting.\n\n" + describe(now), "moved:" + now.id() + ":" + starts.toEpochSecond());
                }
            }
        }
        changed(row.id(), "updated");
        return detail(now, attendees(row.id()), me);
    }

    @Transactional
    public void cancel(String code) {
        CurrentUser me = staff();
        Row row = lockedRow(code);
        host(row, me);
        if (!"SCHEDULED".equals(row.status())) {
            throw new BusinessRuleException("MEET_STATUS", "LIVE".equals(row.status())
                    ? "The meeting is going on now. End it instead." : "This meeting is already over.");
        }
        jdbc.sql("UPDATE meet.meetings SET status='CANCELLED', updated_at=now() WHERE id=:id").param("id", row.id()).update();
        for (Attendee a : attendees(row.id())) {
            if (!a.userId().equals(me.id()) && !"DECLINED".equals(a.response())) {
                notice(a, row, me, "Cancelled: " + row.title() + " · " + when(row),
                        me.label() + " cancelled this meeting.\n\n" + row.title() + "\nWas booked for " + when(row) + ".",
                        "cancelled:" + row.id());
            }
        }
        changed(row.id(), "cancelled");
    }

    /** A pass into the call. Joining with the link adds you to the meeting, unless the host has locked it. */
    @Transactional
    public Join join(String code) {
        CurrentUser me = staff();
        if (!livekit.ready()) {
            throw new BusinessRuleException("MEET_OFF", "eMeet isn't switched on on this server yet. Ask IT to connect the video server.");
        }
        if (!livekit.answering()) {
            throw new BusinessRuleException("MEET_DOWN",
                    "The video server isn't answering right now. Try again in a minute; if it keeps happening, tell IT.");
        }
        Row row = lockedRow(code);
        if ("CANCELLED".equals(row.status())) {
            throw new BusinessRuleException("MEET_STATUS", "This meeting was cancelled.");
        }
        Optional<Attendee> mine = attendee(row.id(), me.id());
        boolean host = mine.map(a -> "HOST".equals(a.role())).orElse(false);
        if ("ENDED".equals(row.status()) && !host) {
            throw new BusinessRuleException("MEET_STATUS", "This meeting has ended.");
        }
        if (mine.isEmpty()) {
            if (row.locked()) {
                throw new AccessDeniedException("The host has locked this meeting to the people they invited.");
            }
            jdbc.sql("""
                    INSERT INTO meet.attendees(meeting_id, user_id, name, detail, role, response, invited_by)
                    VALUES (:m, :u, :name, :detail, 'GUEST', 'ACCEPTED', null) ON CONFLICT DO NOTHING
                    """).param("m", row.id()).param("u", me.id()).param("name", me.label())
                    .param("detail", directory.find(me.id()).map(MeetDirectory.Person::detail).orElse("")).update();
        } else if ("PENDING".equals(mine.get().response()) || "DECLINED".equals(mine.get().response())) {
            jdbc.sql("UPDATE meet.attendees SET response='ACCEPTED' WHERE meeting_id=:m AND user_id=:u")
                    .param("m", row.id()).param("u", me.id()).update();
        }
        if (!"LIVE".equals(row.status())) {
            // Opened (or, for the host, reopened) now; the webhook confirms once someone is really in the room.
            jdbc.sql("UPDATE meet.meetings SET status='LIVE', started_at=coalesce(started_at, now()), ended_at=null, updated_at=now() WHERE id=:id")
                    .param("id", row.id()).update();
        }
        String detail = directory.find(me.id()).map(MeetDirectory.Person::detail).orElse("");
        String metadata = "{\"host\":" + host + ",\"detail\":\"" + detail.replace("\"", "") + "\"}";
        String token = livekit.joinToken(row.code(), me.id(), me.label(), metadata, host, PASS);
        changed(row.id(), "joining");
        Row now = row(code);
        return new Join(livekit.url(), token, row.code(), me.id(), me.label(), host, views(List.of(now), me).getFirst());
    }

    /** Best effort from the browser as someone leaves; the webhook from the video server is the record. */
    @Transactional
    public void left(String code) {
        CurrentUser me = staff();
        Row row = row(code);
        jdbc.sql("UPDATE meet.attendees SET in_room=false, last_left_at=now() WHERE meeting_id=:m AND user_id=:u AND in_room")
                .param("m", row.id()).param("u", me.id()).update();
        changed(row.id(), "left");
    }

    /** The host ends the meeting for everyone: the room closes and each person's call ends. */
    @Transactional
    public void end(String code) {
        CurrentUser me = staff();
        Row row = lockedRow(code);
        host(row, me);
        try {
            livekit.deleteRoom(row.code());
        } catch (BusinessRuleException e) {
            // The meeting is over on our side either way; the video server closes an empty room by itself.
            log.warn("eMeet {} ended but the video room wasn't closed: {}", row.code(), e.getMessage());
        }
        finish(row.id());
        changed(row.id(), "ended");
    }

    @Transactional
    public void remove(String code, String userId) {
        CurrentUser me = staff();
        Row row = lockedRow(code);
        host(row, me);
        if (me.id().equals(userId)) {
            throw new BusinessRuleException("MEET_REMOVE", "You can't remove yourself. Leave the meeting instead.");
        }
        livekit.removeParticipant(row.code(), userId);
        jdbc.sql("UPDATE meet.attendees SET in_room=false, last_left_at=now() WHERE meeting_id=:m AND user_id=:u")
                .param("m", row.id()).param("u", userId).update();
        changed(row.id(), "removed");
    }

    /** Mutes one person's microphone, or everyone's but the host's when {@code userId} is null. They can unmute. */
    public int mute(String code, String userId) {
        CurrentUser me = staff();
        Row row = row(code);
        host(row, me);
        int muted = 0;
        for (LiveKit.Participant p : livekit.participants(row.code())) {
            if (p.identity().equals(me.id()) || (userId != null && !p.identity().equals(userId))) {
                continue;
            }
            for (String track : p.microphones()) {
                livekit.mute(row.code(), p.identity(), track);
                muted++;
            }
        }
        return muted;
    }

    @Transactional
    public Message post(String code, NewMessage in) {
        CurrentUser me = staff();
        Row row = row(code);
        member(row, me);
        String body = Objects.toString(in.body(), "").strip();
        if (body.isEmpty() || body.length() > 2000) {
            throw new BusinessRuleException("MEET_MESSAGE", "Write a message of up to 2,000 characters.");
        }
        UUID client = in.clientId() == null ? UUID.randomUUID() : in.clientId();
        jdbc.sql("""
                INSERT INTO meet.messages(meeting_id, user_id, name, body, client_id) VALUES (:m, :u, :n, :b, :c)
                ON CONFLICT (meeting_id, client_id) DO NOTHING""").param("m", row.id()).param("u", me.id())
                .param("n", me.label()).param("b", body).param("c", client).update();
        return jdbc.sql("SELECT id, user_id, name, body, sent_at, client_id FROM meet.messages WHERE meeting_id=:m AND client_id=:c")
                .param("m", row.id()).param("c", client).query(Message.class).single();
    }

    /* ------------------------------------------------------------ the video server tells us */

    @Transactional
    public void webhook(String authorization, String body) {
        LiveKit.Event event = livekit.verify(authorization, body);
        Optional<Row> found = jdbc.sql("SELECT " + COLUMNS + " FROM meet.meetings WHERE code=:c FOR UPDATE")
                .param("c", event.room()).query(Row.class).optional();
        if (found.isEmpty()) {
            return;
        }
        Row row = found.get();
        switch (event.event()) {
            case "participant_joined" -> {
                jdbc.sql("""
                        UPDATE meet.attendees SET in_room=true, first_joined_at=coalesce(first_joined_at, now())
                        WHERE meeting_id=:m AND user_id=:u""").param("m", row.id()).param("u", event.identity()).update();
                jdbc.sql("""
                        UPDATE meet.meetings SET status='LIVE', started_at=coalesce(started_at, now()), ended_at=null,
                            peak=greatest(peak, (SELECT count(*) FROM meet.attendees WHERE meeting_id=:id AND in_room)), updated_at=now()
                        WHERE id=:id AND status<>'CANCELLED'""").param("id", row.id()).update();
            }
            case "participant_left" -> jdbc.sql("""
                    UPDATE meet.attendees SET in_room=false, last_left_at=now() WHERE meeting_id=:m AND user_id=:u""")
                    .param("m", row.id()).param("u", event.identity()).update();
            case "room_finished" -> {
                if ("LIVE".equals(row.status())) {
                    finish(row.id());
                }
            }
            default -> {
                return;
            }
        }
        changed(row.id(), event.event());
    }

    /**
     * Ends "live" meetings whose room is empty on the video server: nobody ever connected, or the end was never
     * reported. Asks the video server itself, so it works even where its join and leave reports can't reach us.
     * A meeting touched in the last 10 minutes is left alone, so someone still connecting isn't cut off.
     */
    @Transactional
    public int closeEmpty() {
        if (!livekit.answering()) {
            return 0;
        }
        List<Map<String, Object>> live = jdbc.sql("""
                SELECT id, code FROM meet.meetings WHERE status='LIVE' AND updated_at < now() - interval '10 minutes'
                """).query().listOfRows();
        int closed = 0;
        for (Map<String, Object> m : live) {
            UUID id = (UUID) m.get("id");
            try {
                if (livekit.participants((String) m.get("code")).isEmpty()) {
                    finish(id);
                    changed(id, "ended");
                    closed++;
                }
            } catch (BusinessRuleException e) {
                log.warn("eMeet couldn't check room {}: {}", m.get("code"), e.getMessage());
            }
        }
        return closed;
    }

    /* ------------------------------------------------------------ internals */

    /** Staff only: the same people as My MailBox. */
    static CurrentUser staff() {
        CurrentUser user = CurrentUserProvider.current();
        boolean known = user.roles().stream().anyMatch(r -> Roles.ALL.contains(r) && !Roles.isPortal(r));
        if (user.service() || user.customerId() != null || user.has(Permission.PORTAL_SELF) || !known) {
            throw new AccessDeniedException("eMeet is available to employees and managers.");
        }
        return user;
    }

    private void finish(UUID id) {
        jdbc.sql("UPDATE meet.meetings SET status='ENDED', ended_at=now(), updated_at=now() WHERE id=:id").param("id", id).update();
        jdbc.sql("UPDATE meet.attendees SET in_room=false, last_left_at=coalesce(last_left_at, now()) WHERE meeting_id=:id AND in_room")
                .param("id", id).update();
    }

    private Row row(String code) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM meet.meetings WHERE code=:c").param("c", normal(code))
                .query(Row.class).optional().orElseThrow(() -> new NotFoundException("Meeting " + code));
    }

    private Row lockedRow(String code) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM meet.meetings WHERE code=:c FOR UPDATE").param("c", normal(code))
                .query(Row.class).optional().orElseThrow(() -> new NotFoundException("Meeting " + code));
    }

    private static String normal(String code) {
        return Objects.toString(code, "").trim().toLowerCase(Locale.ROOT);
    }

    private List<Attendee> attendees(UUID meeting) {
        return jdbc.sql("SELECT " + ATTENDEE_COLUMNS + " FROM meet.attendees WHERE meeting_id=:m ORDER BY role DESC, name")
                .param("m", meeting).query(Attendee.class).list();
    }

    private Optional<Attendee> attendee(UUID meeting, String userId) {
        return jdbc.sql("SELECT " + ATTENDEE_COLUMNS + " FROM meet.attendees WHERE meeting_id=:m AND user_id=:u")
                .param("m", meeting).param("u", userId).query(Attendee.class).optional();
    }

    private Attendee member(Row row, CurrentUser me) {
        return attendee(row.id(), me.id()).orElseThrow(() -> new AccessDeniedException("You're not in this meeting."));
    }

    private void host(Row row, CurrentUser me) {
        if (!row.hostId().equals(me.id())) {
            throw new AccessDeniedException("Only the host can do that.");
        }
    }

    private static void open(Row row) {
        if (Set.of("ENDED", "CANCELLED").contains(row.status())) {
            throw new BusinessRuleException("MEET_STATUS", "This meeting is over.");
        }
    }

    /** The people chosen, checked against the staff list: duplicates, yourself and people already invited dropped. */
    private List<MeetDirectory.Person> resolve(List<String> ids, String self, Set<String> already) {
        if (ids == null || ids.isEmpty()) {
            return List.of();
        }
        LinkedHashSet<String> wanted = new LinkedHashSet<>();
        for (String id : ids) {
            if (id != null && !id.isBlank() && !id.equals(self) && !already.contains(id)) {
                wanted.add(id.trim());
            }
        }
        if (wanted.size() + already.size() > MAX_INVITEES) {
            throw new BusinessRuleException("MEET_INVITEES", "Invite up to " + MAX_INVITEES + " people.");
        }
        List<MeetDirectory.Person> found = new ArrayList<>();
        for (String id : wanted) {
            found.add(directory.find(id).orElseThrow(() ->
                    new BusinessRuleException("MEET_INVITEES", "Someone you chose isn't on the staff list any more.")));
        }
        return found;
    }

    private void addGuests(UUID meeting, List<MeetDirectory.Person> guests, CurrentUser me) {
        for (MeetDirectory.Person g : guests) {
            jdbc.sql("""
                    INSERT INTO meet.attendees(meeting_id, user_id, name, detail, role, response, invited_by)
                    VALUES (:m, :u, :name, :detail, 'GUEST', 'PENDING', :by) ON CONFLICT DO NOTHING
                    """).param("m", meeting).param("u", g.id()).param("name", g.name()).param("detail", g.detail())
                    .param("by", me.id()).update();
        }
    }

    /** An invitation each: in their My MailBox, and straight onto their screen if they have one open. */
    private void invite(Row row, List<MeetDirectory.Person> guests, CurrentUser me) {
        if (guests.isEmpty()) {
            return;
        }
        String subject = row.instant() ? me.label() + " is inviting you to join now: " + row.title()
                : "Invitation: " + row.title() + " · " + when(row);
        String body = me.label() + " has invited you to an eMeet video meeting.\n\n" + describe(row);
        for (MeetDirectory.Person g : guests) {
            try {
                mail.notice(new MailApi.Recipient(g.id(), g.username(), g.name()), me.label() + " via eMeet", subject, body,
                        "meet:" + row.id() + ":" + g.id());
            } catch (RuntimeException e) {
                log.warn("eMeet invitation for {} not put in their mailbox: {}", g.id(), e.getMessage());
            }
        }
        Map<String, Object> ring = new LinkedHashMap<>();
        ring.put("kind", "invite");
        ring.put("code", row.code());
        ring.put("title", row.title());
        ring.put("host", me.label());
        ring.put("instant", row.instant());
        ring.put("startsAt", row.startsAt().toString());
        afterCommit(() -> live.sendTo(guests.stream().map(g -> LiveHub.userTag(g.id())).toList(), "meet", ring));
    }

    private void notice(Attendee a, Row row, CurrentUser me, String subject, String body, String key) {
        try {
            directory.find(a.userId()).ifPresent(p -> mail.notice(new MailApi.Recipient(p.id(), p.username(), p.name()),
                    me.label() + " via eMeet", subject, body, key));
        } catch (RuntimeException e) {
            log.warn("eMeet notice for {} not put in their mailbox: {}", a.userId(), e.getMessage());
        }
    }

    /** Everyone in the meeting refreshes what they see. */
    private void changed(UUID meeting, String what) {
        List<String> tags = jdbc.sql("SELECT user_id FROM meet.attendees WHERE meeting_id=:m").param("m", meeting)
                .query(String.class).list().stream().map(LiveHub::userTag).toList();
        Optional<String> code = jdbc.sql("SELECT code FROM meet.meetings WHERE id=:id").param("id", meeting).query(String.class).optional();
        Map<String, Object> data = Map.of("kind", "changed", "code", code.orElse(""), "what", what);
        afterCommit(() -> live.sendTo(tags, "meet", data));
    }

    private static void afterCommit(Runnable work) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    work.run();
                }
            });
        } else {
            work.run();
        }
    }

    private String describe(Row row) {
        StringBuilder b = new StringBuilder(row.title()).append('\n');
        b.append("When: ").append(row.instant() ? "Now" : when(row)).append(" (").append(length(row.durationMinutes())).append(")\n");
        b.append("Host: ").append(row.hostName()).append('\n');
        if (!row.agenda().isBlank()) {
            b.append("\nAgenda:\n").append(row.agenda()).append('\n');
        }
        b.append("\nJoin: ").append(link(row)).append('\n');
        b.append("Meeting code: ").append(row.code()).append('\n');
        return b.toString();
    }

    private String when(Row row) {
        return row.startsAt().atZoneSameInstant(zone).format(DateTimeFormatter.ofPattern("EEEE d MMMM yyyy, HH:mm", Locale.UK));
    }

    private static String length(int minutes) {
        if (minutes < 60) {
            return minutes + " minutes";
        }
        int h = minutes / 60;
        int m = minutes % 60;
        return h + (h == 1 ? " hour" : " hours") + (m == 0 ? "" : " " + m + " minutes");
    }

    private String link(Row row) {
        return properties.publicBaseUrl().replaceAll("/+$", "") + "/emeet/" + row.code();
    }

    private Detail detail(Row row, List<Attendee> people, CurrentUser me) {
        List<AttendeeView> list = people.stream().map(a -> new AttendeeView(a.userId(), a.name(), a.detail(), a.role(),
                a.response(), a.inRoom(), a.firstJoinedAt(), a.lastLeftAt(), a.invitedBy() == null)).toList();
        return new Detail(view(row, people, me), list, row.hostId().equals(me.id()), link(row));
    }

    private List<MeetingView> views(List<Row> rows, CurrentUser me) {
        if (rows.isEmpty()) {
            return List.of();
        }
        Map<UUID, List<Attendee>> people = jdbc.sql("SELECT " + ATTENDEE_COLUMNS + " FROM meet.attendees WHERE meeting_id IN (:ids) ORDER BY role DESC, name")
                .param("ids", rows.stream().map(Row::id).toList()).query(Attendee.class).list().stream()
                .collect(Collectors.groupingBy(Attendee::meetingId, LinkedHashMap::new, Collectors.toList()));
        return rows.stream().map(r -> view(r, people.getOrDefault(r.id(), List.of()), me)).toList();
    }

    private MeetingView view(Row r, Collection<Attendee> people, CurrentUser me) {
        Optional<Attendee> mine = people.stream().filter(a -> a.userId().equals(me.id())).findFirst();
        List<Face> faces = people.stream().filter(a -> !"DECLINED".equals(a.response())).limit(6)
                .map(a -> new Face(a.userId(), a.name(), a.inRoom())).toList();
        int accepted = (int) people.stream().filter(a -> "ACCEPTED".equals(a.response())).count();
        int inRoom = (int) people.stream().filter(Attendee::inRoom).count();
        return new MeetingView(r.id(), r.code(), r.title(), r.agenda(), r.hostId(), r.hostName(), r.startsAt(),
                r.durationMinutes(), r.instant(), r.locked(), r.status(), r.startedAt(), r.endedAt(), r.peak(),
                people.size(), accepted, inRoom, mine.map(Attendee::role).orElse(null),
                mine.map(Attendee::response).orElse(null), faces);
    }

    private static String prefixed() {
        return java.util.Arrays.stream(COLUMNS.split(",")).map(c -> "m." + c.trim()).collect(Collectors.joining(", "));
    }

    private long count(String sql, Map<String, Object> params) {
        return jdbc.sql(sql).params(params).query(Long.class).single();
    }

    private static String clean(String value, int max) {
        String v = Objects.toString(value, "").strip();
        if (v.length() > max) {
            throw new BusinessRuleException("MEET_TOO_LONG", "Keep it to " + max + " characters.");
        }
        return v;
    }

    private String newCode() {
        for (int i = 0; i < 20; i++) {
            String code = letters(3) + "-" + letters(4) + "-" + letters(3);
            if (jdbc.sql("SELECT count(*) FROM meet.meetings WHERE code=:c").param("c", code).query(Long.class).single() == 0) {
                return code;
            }
        }
        throw new IllegalStateException("No free meeting code.");
    }

    private static String letters(int n) {
        // No vowels, so a code never spells a word.
        String pool = "bcdfghjkmnpqrstvwxz";
        StringBuilder b = new StringBuilder(n);
        for (int i = 0; i < n; i++) {
            b.append(pool.charAt(RANDOM.nextInt(pool.length())));
        }
        return b.toString();
    }
}
