package com.pms.finance.chat.internal;

import com.pms.finance.chat.internal.ChatPeople.Who;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.ConflictException;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.live.LiveHub;
import com.pms.finance.sales.LoadingApi;
import com.pms.finance.sales.SalesDirectory;
import java.time.OffsetDateTime;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Conversations and their messages. Every call first works out who is asking ({@link ChatPeople}) and refuses anything
 * outside their two-party conversations, then tells both parties' open screens what changed.
 */
@Service
@Transactional
class ChatService {

    static final int MAX_BODY = 4000;
    static final int PER_MINUTE = 30;
    private static final int PAGE = 50;
    private static final int LIST = 100;

    /* ------------------------------------------------------------ what the API returns */

    record PartyView(String side, String type, String key, String label, String assigneeId, String assigneeName, Integer online, List<String> onlineNames) {
    }

    record LastMessage(long id, String body, String senderName, String kind, String side, boolean attachment, OffsetDateTime at) {
    }

    /**
     * One conversation as the asker sees it: {@code me} is their side, {@code other} the party they talk to.
     *
     * @param id           null for one not started yet (nothing has been sent)
     * @param waitingSince the oldest message from the other side still unanswered by the asker's side
     * @param otherReadId  how far the other side has read ("Seen")
     * @param watching     a supervisor reading a desk's conversation they don't belong to
     */
    record ConversationView(UUID id, String kind, String status, String topicType, UUID topicId, String topicRef,
                            String topicDetail, String mySide, PartyView me, PartyView other, LastMessage last, int unread,
                            OffsetDateTime waitingSince, Long otherReadId, boolean watching, OffsetDateTime createdAt,
                            String resolvedName, OffsetDateTime resolvedAt) {
    }

    record AttachmentView(UUID id, String fileName, String contentType, int size) {
    }

    record MessageView(long id, UUID conversationId, UUID clientId, String side, String senderId, String senderName,
                       String kind, String body, AttachmentView attachment, OffsetDateTime at) {
    }

    record Unread(int conversations, int messages) {
    }

    record DeskContact(String code, String label, int online, List<String> onlineNames, boolean needsSlip, boolean mine) {
    }

    record PersonContact(String id, String name, String detail, boolean online) {
    }

    record DistributorContact(UUID id, String code, String name, int online) {
    }

    record Contacts(boolean staff, boolean retailer, List<String> myDesks, List<DeskContact> desks, List<PersonContact> people,
                    List<DistributorContact> distributors) {
    }

    record OpenRequest(String toType, String toKey, String asDesk, String topicType, UUID topicId, String body, UUID clientId,
                       UUID attachmentId) {
    }

    record SendRequest(String body, UUID clientId, UUID attachmentId) {
    }

    record Attachment(String fileName, String contentType, byte[] data) {
    }

    /* ------------------------------------------------------------ internals */

    private record Party(String side, String type, String key, String label, String assigneeId, String assigneeName) {

        String ref() {
            return type + ":" + key;
        }
    }

    private record Conversation(UUID id, String kind, String status, String topicType, UUID topicId, String topicRef,
                                String topicDetail, Long lastMessageId) {
    }

    /** The asker's place in one conversation. */
    private record Access(Conversation c, Party mine, Party other, boolean watching) {
    }

    private record Topic(String type, UUID id, String ref, String detail, UUID customerId) {

        String key() {
            return type + ":" + id;
        }
    }

    private record Target(Party from, Party to, String kind) {
    }

    private final JdbcClient jdbc;
    private final ChatPeople people;
    private final StaffDirectory staff;
    private final LiveHub live;
    private final LoadingApi loading;
    private final SalesDirectory directory;
    private final FinanceClock clock;
    private final Map<String, Deque<Long>> sent = new ConcurrentHashMap<>();

    ChatService(JdbcClient jdbc, ChatPeople people, StaffDirectory staff, LiveHub live, LoadingApi loading,
                SalesDirectory directory, FinanceClock clock) {
        this.jdbc = jdbc;
        this.people = people;
        this.staff = staff;
        this.live = live;
        this.loading = loading;
        this.directory = directory;
        this.clock = clock;
    }

    /* ------------------------------------------------------------ starting */

    /**
     * The conversation between the asker and a desk, a distributor or a person, about a slip or an order or nothing in
     * particular. Found if it exists; with a first message it is started, otherwise it comes back without an id.
     */
    ConversationView open(OpenRequest r) {
        Who me = people.current();
        Topic topic = topic(r.topicType(), r.topicId());
        Target t = target(me, r, topic);
        String pairKey = pairKey(t.from(), t.to(), topic);
        Optional<UUID> existing = jdbc.sql("SELECT id FROM chat.conversations WHERE pair_key = :k").param("k", pairKey)
                .query(UUID.class).optional();
        boolean sending = (r.body() != null && !r.body().isBlank()) || r.attachmentId() != null;
        if (existing.isEmpty() && !sending) {
            return draft(t, topic);
        }
        UUID id = existing.orElseGet(() -> create(t, topic, pairKey, me));
        if (sending) {
            send(id, new SendRequest(r.body(), r.clientId(), r.attachmentId()));
        }
        return conversation(id);
    }

    private UUID create(Target t, Topic topic, String pairKey, Who me) {
        UUID id = Ids.newId();
        int made = jdbc.sql("""
                        INSERT INTO chat.conversations (id, kind, pair_key, topic_type, topic_id, topic_ref, topic_detail, created_by)
                        VALUES (:id, :kind, :k, :tt, :ti, :tr, :td, :by) ON CONFLICT (pair_key) DO NOTHING""")
                .param("id", id).param("kind", t.kind()).param("k", pairKey)
                .param("tt", topic == null ? null : topic.type()).param("ti", topic == null ? null : topic.id())
                .param("tr", topic == null ? null : topic.ref()).param("td", topic == null ? null : topic.detail())
                .param("by", me.id()).update();
        if (made == 0) {
            return jdbc.sql("SELECT id FROM chat.conversations WHERE pair_key = :k").param("k", pairKey).query(UUID.class).single();
        }
        for (Party p : List.of(t.from(), t.to())) {
            jdbc.sql("INSERT INTO chat.parties (conversation_id, side, party_type, party_key, label) VALUES (:c, :s, :t, :k, :l)")
                    .param("c", id).param("s", p.side()).param("t", p.type()).param("k", p.key()).param("l", p.label()).update();
        }
        return id;
    }

    private Target target(Who me, OpenRequest r, Topic topic) {
        String type = r.toType() == null ? "" : r.toType().strip().toUpperCase(Locale.ROOT);
        String key = r.toKey() == null ? "" : r.toKey().strip();
        if (me.retailer()) {
            if (!"CUSTOMER".equals(type) || !key.equals(me.customerId().toString())) {
                throw rule("Retailers write to their own distributor.");
            }
            if (topic != null) {
                throw rule("Write to your distributor from Messages.");
            }
            return new Target(new Party("A", "USER", me.id(), me.name(), null, null), customer("B", me.customerId()), "RETAILER");
        }
        if (me.portal()) {
            Party from = customer("A", me.customerId());
            if (topic != null && !me.customerId().equals(topic.customerId())) {
                throw rule("Write about one of your own orders or trucks.");
            }
            switch (type) {
                case "DESK" -> {
                    Desk d = desk(key);
                    if (!d.openToDistributors()) {
                        throw rule("Write to Sales, Accounts, the Weighbridge, the Gate or the Loading bay.");
                    }
                    if (d.plant && (topic == null || !"SLIP".equals(topic.type()))) {
                        throw rule("Write to the " + d.label + " about one of your trucks: open it from its loading slip.");
                    }
                    return new Target(from, desk("B", d), "DESK");
                }
                case "USER" -> {
                    SalesDirectory.Person p = directory.retailer(me.customerId(), key)
                            .orElseThrow(() -> rule("Write to one of your own retailers."));
                    if (topic != null) {
                        throw rule("Write to a retailer from Messages.");
                    }
                    return new Target(from, new Party("B", "USER", p.userId(), p.name(), null, null), "RETAILER");
                }
                default -> throw rule("Write to a desk or one of your retailers.");
            }
        }
        // Staff
        switch (type) {
            case "USER" -> {
                if (key.equals(me.id())) {
                    throw rule("Choose someone else.");
                }
                StaffDirectory.Person p = staff.find(key).orElseThrow(() -> rule("Write to a member of staff."));
                return new Target(new Party("A", "USER", me.id(), me.name(), null, null),
                        new Party("B", "USER", p.id(), p.name(), null, null), "DIRECT");
            }
            case "DESK" -> {
                Desk to = desk(key);
                Party from = speakingFor(me, r.asDesk()).map(d -> desk("A", d)).orElse(new Party("A", "USER", me.id(), me.name(), null, null));
                if (from.type().equals("DESK") && from.key().equals(to.name())) {
                    throw rule("That is your own desk.");
                }
                return new Target(from, desk("B", to), "DESK");
            }
            case "CUSTOMER" -> {
                Desk as = speakingFor(me, r.asDesk()).orElseThrow(() -> rule("Write to distributors from your desk."));
                // "TOPIC": the distributor whose slip or order this is.
                UUID customerId = "TOPIC".equalsIgnoreCase(key) && topic != null ? topic.customerId() : uuid(key);
                if (topic != null && !customerId.equals(topic.customerId())) {
                    throw rule("That slip or order is another distributor's.");
                }
                Party them = customer("B", customerId);
                if ((r.asDesk() == null || r.asDesk().isBlank()) && topic != null) {
                    // Someone at two desks (the weighbridge operator runs the gate too) carries on the talk one of them already has.
                    for (Desk d : me.speaksFor()) {
                        if (me.desks().contains(d) && jdbc.sql("SELECT count(*) FROM chat.conversations WHERE pair_key = :k")
                                .param("k", pairKey(desk("A", d), them, topic)).query(Long.class).single() > 0) {
                            as = d;
                            break;
                        }
                    }
                }
                if (as.plant && (topic == null || !"SLIP".equals(topic.type()))) {
                    throw rule("The " + as.label + " writes to a distributor about one of its trucks: open it from the loading slip.");
                }
                return new Target(desk("A", as), them, "DESK");
            }
            default -> throw rule("Write to a desk, a distributor or a member of staff.");
        }
    }

    /** The desk staff write for: the one they chose, else their first own desk; none for staff at no desk. */
    private Optional<Desk> speakingFor(Who me, String asDesk) {
        if (asDesk != null && !asDesk.isBlank()) {
            Desk d = desk(asDesk);
            if (!me.speaksFor().contains(d)) {
                throw rule("You don't answer for the " + d.label + ".");
            }
            return Optional.of(d);
        }
        return me.speaksFor().stream().filter(me.desks()::contains).findFirst();
    }

    private Party customer(String side, UUID customerId) {
        SalesDirectory.Distributor d = directory.distributor(customerId).orElseThrow(() -> NotFoundException.of("Distributor", customerId));
        return new Party(side, "CUSTOMER", d.id().toString(), d.name(), null, null);
    }

    private static Party desk(String side, Desk d) {
        return new Party(side, "DESK", d.name(), d.label, null, null);
    }

    private static Desk desk(String code) {
        return Desk.of(code).orElseThrow(() -> new BusinessRuleException("CHAT_DESK", "There is no desk called " + code + "."));
    }

    private Topic topic(String type, UUID id) {
        if (type == null || type.isBlank()) {
            return null;
        }
        if (id == null) {
            throw rule("Say which slip or order.");
        }
        return switch (type.strip().toUpperCase(Locale.ROOT)) {
            case "SLIP" -> loading.slip(id).map(s -> new Topic("SLIP", s.id(), s.slipNo(),
                            String.join(" · ", Stream.of(s.vehicleReg(), s.customerName()).filter(v -> v != null && !v.isBlank()).toList()),
                            s.customerId()))
                    .orElseThrow(() -> NotFoundException.of("Loading slip", id));
            case "ORDER" -> directory.order(id).map(o -> new Topic("ORDER", o.id(), o.orderNo(), o.customerName(), o.customerId()))
                    .orElseThrow(() -> NotFoundException.of("Order", id));
            default -> throw rule("A conversation is about a slip or an order.");
        };
    }

    private static String pairKey(Party a, Party b, Topic topic) {
        String x = a.ref();
        String y = b.ref();
        return (x.compareTo(y) <= 0 ? x + "|" + y : y + "|" + x) + "|" + (topic == null ? "-" : topic.key());
    }

    private ConversationView draft(Target t, Topic topic) {
        return new ConversationView(null, t.kind(), "OPEN", topic == null ? null : topic.type(), topic == null ? null : topic.id(),
                topic == null ? null : topic.ref(), topic == null ? null : topic.detail(), "A", view(t.from()), view(t.to()), null,
                0, null, null, false, null, null, null);
    }

    /* ------------------------------------------------------------ reading */

    List<ConversationView> list(String filter, String q, String desk) {
        Who me = people.current();
        Map<String, Object> params = params(me);
        StringBuilder where = new StringBuilder(" WHERE TRUE");
        switch (filter == null ? "all" : filter.toLowerCase(Locale.ROOT)) {
            case "unread" -> where.append(" AND t.unread > 0");
            case "mine" -> where.append(" AND t.me_assignee_id = :me");
            case "unassigned" -> where.append(" AND t.me_type = 'DESK' AND t.me_assignee_id IS NULL AND t.status = 'OPEN'");
            case "trucks" -> where.append(" AND t.topic_type = 'SLIP'");
            case "open" -> where.append(" AND t.status = 'OPEN'");
            case "resolved" -> where.append(" AND t.status = 'RESOLVED'");
            default -> {
            }
        }
        if (desk != null && !desk.isBlank()) {
            where.append(" AND t.me_type = 'DESK' AND t.me_key = :desk");
            params.put("desk", desk(desk).name());
        }
        if (q != null && !q.isBlank()) {
            where.append(" ").append("""
                     AND (t.topic_ref ILIKE :q OR t.topic_detail ILIKE :q OR t.me_label ILIKE :q OR t.other_label ILIKE :q
                          OR EXISTS (SELECT 1 FROM chat.messages x WHERE x.conversation_id = t.id AND x.body ILIKE :q))""");
            params.put("q", "%" + q.strip().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%");
        }
        String sql = "SELECT * FROM (" + LIST_SQL + ") t" + where + " ORDER BY t.last_at DESC LIMIT " + LIST;
        return jdbc.sql(sql).params(params).query((rs, n) -> row(rs)).list().stream().map(this::withOnline).toList();
    }

    ConversationView conversation(UUID id) {
        Who me = people.current();
        Map<String, Object> params = params(me);
        params.put("id", id);
        String sql = "SELECT * FROM (" + LIST_SQL.replace("WHERE c.last_message_id IS NOT NULL AND", "WHERE c.id = :id AND")
                + ") t";
        return jdbc.sql(sql).params(params).query((rs, n) -> row(rs)).optional().map(this::withOnline)
                .orElseThrow(() -> NotFoundException.of("Conversation", id));
    }

    /** Conversations with something unread: the badge on Messages. Supervisors count only those they have written in. */
    Unread unread() {
        Who me = people.current();
        Map<String, Object> params = params(me);
        return jdbc.sql("SELECT count(*) AS conversations, coalesce(sum(t.unread), 0) AS messages FROM (" + LIST_SQL + """
                        ) t WHERE t.unread > 0 AND (t.own OR EXISTS (SELECT 1 FROM chat.messages x WHERE x.conversation_id = t.id
                                                                   AND x.sender_id = :me))""")
                .params(params).query((rs, n) -> new Unread(rs.getInt("conversations"), rs.getInt("messages"))).single();
    }

    List<MessageView> messages(UUID id, Long after, Long before) {
        access(id);
        StringBuilder sql = new StringBuilder("""
                SELECT m.id, m.conversation_id, m.client_id, m.side, m.sender_id, m.sender_name, m.kind, m.body, m.created_at,
                       a.id AS att_id, a.file_name, a.content_type, a.size_bytes
                FROM chat.messages m LEFT JOIN chat.attachments a ON a.id = m.attachment_id
                WHERE m.conversation_id = :c""");
        Map<String, Object> params = new HashMap<>();
        params.put("c", id);
        if (after != null) {
            sql.append(" AND m.id > :after");
            params.put("after", after);
        }
        if (before != null) {
            sql.append(" AND m.id < :before");
            params.put("before", before);
        }
        // After a known message: everything since, oldest first. Otherwise the latest page.
        sql.append(after != null ? " ORDER BY m.id LIMIT 500" : " ORDER BY m.id DESC LIMIT " + PAGE);
        List<MessageView> list = new ArrayList<>(jdbc.sql(sql.toString()).params(params).query((rs, n) -> message(rs)).list());
        if (after == null) {
            java.util.Collections.reverse(list);
        }
        return list;
    }

    private MessageView message(UUID conversationId, long id) {
        return jdbc.sql("""
                        SELECT m.id, m.conversation_id, m.client_id, m.side, m.sender_id, m.sender_name, m.kind, m.body, m.created_at,
                               a.id AS att_id, a.file_name, a.content_type, a.size_bytes
                        FROM chat.messages m LEFT JOIN chat.attachments a ON a.id = m.attachment_id
                        WHERE m.conversation_id = :c AND m.id = :id""")
                .param("c", conversationId).param("id", id).query((rs, n) -> message(rs)).single();
    }

    /* ------------------------------------------------------------ writing */

    MessageView send(UUID id, SendRequest r) {
        Who me = people.current();
        Access a = access(id);
        String body = r.body() == null ? "" : r.body().strip();
        if (body.isEmpty() && r.attachmentId() == null) {
            throw rule("Type a message.");
        }
        if (body.length() > MAX_BODY) {
            throw rule("Keep a message under " + MAX_BODY + " characters.");
        }
        if (r.clientId() != null) {
            Optional<Long> twice = jdbc.sql("SELECT id FROM chat.messages WHERE conversation_id = :c AND sender_id = :s AND client_id = :k")
                    .param("c", id).param("s", me.id()).param("k", r.clientId()).query(Long.class).optional();
            if (twice.isPresent()) {
                return message(id, twice.get());
            }
        }
        throttle(me.id());
        if (r.attachmentId() != null) {
            int linked = jdbc.sql("""
                            UPDATE chat.attachments SET conversation_id = :c
                            WHERE id = :a AND uploaded_by = :me AND conversation_id IS NULL""")
                    .param("c", id).param("a", r.attachmentId()).param("me", me.id()).update();
            if (linked == 0) {
                throw rule("Attach the file again.");
            }
        }
        OffsetDateTime now = clock.now();
        Optional<Long> inserted = jdbc.sql("""
                        INSERT INTO chat.messages (conversation_id, client_id, side, sender_id, sender_name, kind, body, attachment_id, created_at)
                        VALUES (:c, :k, :side, :s, :name, 'TEXT', :body, :a, :at)
                        ON CONFLICT (conversation_id, sender_id, client_id) WHERE client_id IS NOT NULL DO NOTHING
                        RETURNING id""")
                .param("c", id).param("k", r.clientId()).param("side", a.mine().side()).param("s", me.id()).param("name", me.name())
                .param("body", body).param("a", r.attachmentId()).param("at", now).query(Long.class).optional();
        if (inserted.isEmpty()) {
            Long twice = jdbc.sql("SELECT id FROM chat.messages WHERE conversation_id = :c AND sender_id = :s AND client_id = :k")
                    .param("c", id).param("s", me.id()).param("k", r.clientId()).query(Long.class).single();
            return message(id, twice);
        }
        long messageId = inserted.get();
        boolean reopened = "RESOLVED".equals(a.c().status());
        jdbc.sql("""
                        UPDATE chat.conversations SET last_message_id = :m, last_message_at = :at, status = 'OPEN',
                               resolved_by = NULL, resolved_name = NULL, resolved_at = NULL
                        WHERE id = :c""")
                .param("m", messageId).param("at", now).param("c", id).update();
        // The first of a desk to answer takes the conversation.
        if ("DESK".equals(a.mine().type()) && a.mine().assigneeId() == null) {
            jdbc.sql("""
                            UPDATE chat.parties SET assignee_id = :me, assignee_name = :name, assigned_at = :at
                            WHERE conversation_id = :c AND side = :side AND assignee_id IS NULL""")
                    .param("me", me.id()).param("name", me.name()).param("at", now).param("c", id).param("side", a.mine().side()).update();
        }
        markRead(id, me, a.mine().side(), messageId);
        MessageView m = message(id, messageId);
        notify(a, "chat.message", Map.of("conversationId", id, "message", m, "reopened", reopened));
        return m;
    }

    /** They have read up to a message: their unread count drops, and the other side sees "Seen". */
    void read(UUID id, long upTo) {
        Who me = people.current();
        Access a = access(id);
        long last = a.c().lastMessageId() == null ? 0 : a.c().lastMessageId();
        long through = Math.min(upTo, last);
        if (through <= 0) {
            return;
        }
        if (markRead(id, me, a.mine().side(), through)) {
            notify(a, "chat.read", Map.of("conversationId", id, "side", a.mine().side(), "userId", me.id(), "lastReadId", through));
        }
    }

    private boolean markRead(UUID id, Who me, String side, long through) {
        return jdbc.sql("""
                        INSERT INTO chat.reads (conversation_id, user_id, side, last_read_id, read_at) VALUES (:c, :u, :s, :r, :at)
                        ON CONFLICT (conversation_id, user_id) DO UPDATE SET last_read_id = EXCLUDED.last_read_id, side = EXCLUDED.side,
                               read_at = EXCLUDED.read_at
                        WHERE chat.reads.last_read_id < EXCLUDED.last_read_id""")
                .param("c", id).param("u", me.id()).param("s", side).param("r", through).param("at", clock.now()).update() > 0;
    }

    /** One person at a desk answers: the others see who took it. Refused when someone else already has. */
    ConversationView claim(UUID id) {
        Who me = people.current();
        Access a = access(id);
        if (!"DESK".equals(a.mine().type())) {
            throw rule("Only a desk's conversations are taken.");
        }
        if (me.id().equals(a.mine().assigneeId())) {
            return conversation(id);
        }
        int taken = jdbc.sql("""
                        UPDATE chat.parties SET assignee_id = :me, assignee_name = :name, assigned_at = :at
                        WHERE conversation_id = :c AND side = :side AND assignee_id IS NULL""")
                .param("me", me.id()).param("name", me.name()).param("at", clock.now()).param("c", id).param("side", a.mine().side())
                .update();
        if (taken == 0) {
            String who = jdbc.sql("SELECT assignee_name FROM chat.parties WHERE conversation_id = :c AND side = :side")
                    .param("c", id).param("side", a.mine().side()).query(String.class).single();
            throw new ConflictException(who + " already took this conversation.");
        }
        system(a, me, me.name() + " took this conversation", null);
        return conversation(id);
    }

    ConversationView resolve(UUID id) {
        Who me = people.current();
        Access a = access(id);
        if ("RESOLVED".equals(a.c().status())) {
            return conversation(id);
        }
        jdbc.sql("UPDATE chat.conversations SET status = 'RESOLVED', resolved_by = :me, resolved_name = :name, resolved_at = :at WHERE id = :c")
                .param("me", me.id()).param("name", me.name()).param("at", clock.now()).param("c", id).update();
        system(a, me, "Marked resolved by " + me.name(), "RESOLVED");
        return conversation(id);
    }

    ConversationView reopen(UUID id) {
        Who me = people.current();
        Access a = access(id);
        if (!"RESOLVED".equals(a.c().status())) {
            return conversation(id);
        }
        jdbc.sql("UPDATE chat.conversations SET status = 'OPEN', resolved_by = NULL, resolved_name = NULL, resolved_at = NULL WHERE id = :c")
                .param("c", id).update();
        system(a, me, "Reopened by " + me.name(), null);
        return conversation(id);
    }

    void typing(UUID id) {
        Who me = people.current();
        Access a = access(id);
        notifyNow(a, "chat.typing", Map.of("conversationId", id, "side", a.mine().side(), "userId", me.id(), "name", me.name()));
    }

    private void system(Access a, Who me, String text, String status) {
        OffsetDateTime now = clock.now();
        long messageId = jdbc.sql("""
                        INSERT INTO chat.messages (conversation_id, side, sender_id, sender_name, kind, body, created_at)
                        VALUES (:c, NULL, :s, :name, 'SYSTEM', :body, :at) RETURNING id""")
                .param("c", a.c().id()).param("s", me.id()).param("name", me.name()).param("body", text).param("at", now)
                .query(Long.class).single();
        jdbc.sql("UPDATE chat.conversations SET last_message_id = :m, last_message_at = :at WHERE id = :c")
                .param("m", messageId).param("at", now).param("c", a.c().id()).update();
        Map<String, Object> event = new LinkedHashMap<>();
        event.put("conversationId", a.c().id());
        event.put("message", message(a.c().id(), messageId));
        event.put("status", status == null ? "OPEN" : status);
        notify(a, "chat.message", event);
    }

    /* ------------------------------------------------------------ people to write to */

    Contacts contacts(String q) {
        Who me = people.current();
        String text = q == null ? "" : q.strip().toLowerCase(Locale.ROOT);
        Set<String> online = live.onlineUsers();
        if (me.retailer()) {
            SalesDirectory.Distributor d = directory.distributor(me.customerId()).orElseThrow();
            return new Contacts(false, true, List.of(), List.of(), List.of(),
                    List.of(new DistributorContact(d.id(), d.code(), d.name(), live.online(ChatPeople.customerTag(d.id().toString())))));
        }
        if (me.portal()) {
            List<DeskContact> desks = Stream.of(Desk.values()).filter(Desk::openToDistributors)
                    .map(d -> new DeskContact(d.name(), d.label, live.online(ChatPeople.deskTag(d)), live.onlineNames(ChatPeople.deskTag(d)), d.plant, false)).toList();
            List<PersonContact> retailers = directory.retailers(me.customerId()).stream()
                    .filter(p -> text.isEmpty() || p.name().toLowerCase(Locale.ROOT).contains(text))
                    .map(p -> new PersonContact(p.userId(), p.name(), "Retailer", online.contains(p.userId()))).toList();
            return new Contacts(false, false, List.of(), desks, retailers, List.of());
        }
        List<DeskContact> desks = Stream.of(Desk.values())
                .map(d -> new DeskContact(d.name(), d.label, live.online(ChatPeople.deskTag(d)), live.onlineNames(ChatPeople.deskTag(d)), false, me.desks().contains(d))).toList();
        List<PersonContact> colleagues = staff.all().stream().filter(p -> !p.id().equals(me.id()))
                .filter(p -> text.isEmpty() || p.name().toLowerCase(Locale.ROOT).contains(text)
                        || p.detail().toLowerCase(Locale.ROOT).contains(text))
                .map(p -> new PersonContact(p.id(), p.name(), p.detail(), online.contains(p.id()))).toList();
        List<DistributorContact> distributors = me.speaksFor().isEmpty() || text.isEmpty() ? List.of()
                : directory.distributors(text, 8).stream()
                .map(d -> new DistributorContact(d.id(), d.code(), d.name(), live.online(ChatPeople.customerTag(d.id().toString())))).toList();
        return new Contacts(true, false, me.speaksFor().stream().map(Desk::name).toList(), desks, colleagues, distributors);
    }

    /* ------------------------------------------------------------ attachments */

    AttachmentView upload(String fileName, byte[] data) {
        Who me = people.current();
        if (data == null || data.length == 0) {
            throw rule("The file is empty.");
        }
        if (data.length > 5 * 1024 * 1024) {
            throw rule("Attach a file of 5 MB or less.");
        }
        String type = sniff(data);
        if (type == null) {
            throw rule("Attach a photo (JPG or PNG) or a PDF.");
        }
        com.pms.finance.platform.files.FileGuard.check(fileName, data, java.util.Set.of("image/jpeg", "image/png", "application/pdf"), 5L * 1024 * 1024);
        String name = fileName == null ? "" : fileName.replaceAll(".*[/\\\\]", "").replaceAll("[\\p{Cntrl}]", "").strip();
        if (name.isEmpty()) {
            name = "attachment" + (type.equals("application/pdf") ? ".pdf" : type.equals("image/png") ? ".png" : ".jpg");
        }
        if (name.length() > 120) {
            name = name.substring(name.length() - 120);
        }
        throttle(me.id());
        UUID id = Ids.newId();
        jdbc.sql("""
                        INSERT INTO chat.attachments (id, uploaded_by, file_name, content_type, size_bytes, data, created_at)
                        VALUES (:id, :me, :name, :type, :size, :data, :at)""")
                .param("id", id).param("me", me.id()).param("name", name).param("type", type).param("size", data.length)
                .param("data", data).param("at", clock.now()).update();
        return new AttachmentView(id, name, type, data.length);
    }

    @Transactional(readOnly = true)
    Attachment attachment(UUID id) {
        Who me = people.current();
        Map<String, Object> row = jdbc.sql("SELECT uploaded_by, conversation_id, file_name, content_type, data FROM chat.attachments WHERE id = :id")
                .param("id", id).query().listOfRows().stream().findFirst().orElseThrow(() -> NotFoundException.of("Attachment", id));
        UUID conversation = (UUID) row.get("conversation_id");
        if (conversation == null) {
            if (!me.id().equals(row.get("uploaded_by"))) {
                throw NotFoundException.of("Attachment", id);
            }
        } else {
            access(conversation);
        }
        return new Attachment((String) row.get("file_name"), (String) row.get("content_type"), (byte[]) row.get("data"));
    }

    private static String sniff(byte[] d) {
        if (d.length >= 3 && (d[0] & 0xFF) == 0xFF && (d[1] & 0xFF) == 0xD8 && (d[2] & 0xFF) == 0xFF) {
            return "image/jpeg";
        }
        if (d.length >= 8 && (d[0] & 0xFF) == 0x89 && d[1] == 'P' && d[2] == 'N' && d[3] == 'G') {
            return "image/png";
        }
        if (d.length >= 5 && d[0] == '%' && d[1] == 'P' && d[2] == 'D' && d[3] == 'F' && d[4] == '-') {
            return "application/pdf";
        }
        return null;
    }

    /* ------------------------------------------------------------ access and delivery */

    private Access access(UUID id) {
        Who me = people.current();
        Conversation c = jdbc.sql("""
                        SELECT id, kind, status, topic_type, topic_id, topic_ref, topic_detail, last_message_id
                        FROM chat.conversations WHERE id = :id""")
                .param("id", id).query(Conversation.class).optional().orElseThrow(() -> NotFoundException.of("Conversation", id));
        List<Party> parties = jdbc.sql("""
                        SELECT side, party_type AS type, party_key AS key, label, assignee_id, assignee_name
                        FROM chat.parties WHERE conversation_id = :id ORDER BY side""")
                .param("id", id).query(Party.class).list();
        Party a = parties.get(0);
        Party b = parties.get(1);
        if (me.owns(a.type(), a.key())) {
            return new Access(c, a, b, false);
        }
        if (me.owns(b.type(), b.key())) {
            return new Access(c, b, a, false);
        }
        if (me.watches(a.type(), a.key())) {
            return new Access(c, a, b, true);
        }
        if (me.watches(b.type(), b.key())) {
            return new Access(c, b, a, true);
        }
        throw NotFoundException.of("Conversation", id);
    }

    /**
     * Tells both parties' open screens, once the change is saved. The parties go with it, so a supervisor's screen can tell
     * a conversation of their own (a chime) from one of a desk they only watch (silent).
     */
    private void notify(Access a, String event, Map<String, Object> payload) {
        Set<String> tags = new HashSet<>(ChatPeople.tags(a.mine().type(), a.mine().key()));
        tags.addAll(ChatPeople.tags(a.other().type(), a.other().key()));
        Map<String, Object> data = new LinkedHashMap<>(payload);
        data.put("parties", List.of(Map.of("type", a.mine().type(), "key", a.mine().key()), Map.of("type", a.other().type(), "key", a.other().key())));
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    live.sendTo(tags, event, data);
                }
            });
        } else {
            live.sendTo(tags, event, data);
        }
    }

    private void notifyNow(Access a, String event, Map<String, Object> data) {
        Set<String> tags = new HashSet<>(ChatPeople.tags(a.mine().type(), a.mine().key()));
        tags.addAll(ChatPeople.tags(a.other().type(), a.other().key()));
        live.sendTo(tags, event, data);
    }

    private void throttle(String userId) {
        long now = System.currentTimeMillis();
        Deque<Long> times = sent.computeIfAbsent(userId, k -> new ArrayDeque<>());
        synchronized (times) {
            while (!times.isEmpty() && now - times.peekFirst() > 60_000) {
                times.pollFirst();
            }
            if (times.size() >= PER_MINUTE) {
                throw new BusinessRuleException("CHAT_TOO_FAST", "That is a lot of messages at once. Wait a moment and send again.");
            }
            times.addLast(now);
        }
    }

    private static BusinessRuleException rule(String message) {
        return new BusinessRuleException("CHAT_NOT_ALLOWED", message);
    }

    private static UUID uuid(String key) {
        try {
            return UUID.fromString(key);
        } catch (IllegalArgumentException e) {
            throw rule("Choose a distributor.");
        }
    }

    /* ------------------------------------------------------------ the list query */

    private static final String OWN_A = """
            ((pa.party_type = 'DESK' AND pa.party_key IN (:own)) OR (pa.party_type = 'CUSTOMER' AND pa.party_key = :team)
             OR (pa.party_type = 'USER' AND pa.party_key = :me))""";
    private static final String OWN_B = OWN_A.replace("pa.", "pb.");
    private static final String WATCH_A = "(pa.party_type = 'DESK' AND pa.party_key IN (:watch))";
    private static final String WATCH_B = WATCH_A.replace("pa.", "pb.");

    /** Every conversation reaching the asker, with their side, the other party, the last message and what's unread. */
    private static final String LIST_SQL = """
            WITH mine AS (
                SELECT c.id,
                       CASE WHEN %1$s THEN 'A' WHEN %2$s THEN 'B' WHEN %3$s THEN 'A' ELSE 'B' END AS my_side,
                       (%1$s OR %2$s) AS own
                FROM chat.conversations c
                JOIN chat.parties pa ON pa.conversation_id = c.id AND pa.side = 'A'
                JOIN chat.parties pb ON pb.conversation_id = c.id AND pb.side = 'B'
                WHERE c.last_message_id IS NOT NULL AND (%1$s OR %2$s OR %3$s OR %4$s)
            )
            SELECT c.id, c.kind, c.status, c.topic_type, c.topic_id, c.topic_ref, c.topic_detail, c.created_at, c.resolved_name,
                   c.resolved_at, m.my_side, m.own,
                   pm.party_type AS me_type, pm.party_key AS me_key, pm.label AS me_label, pm.assignee_id AS me_assignee_id,
                   pm.assignee_name AS me_assignee_name,
                   po.side AS other_side, po.party_type AS other_type, po.party_key AS other_key, po.label AS other_label,
                   po.assignee_id AS other_assignee_id, po.assignee_name AS other_assignee_name,
                   lm.id AS last_id, lm.body AS last_body, lm.sender_name AS last_sender, lm.kind AS last_kind, lm.side AS last_side,
                   lm.attachment_id IS NOT NULL AS last_attachment, coalesce(lm.created_at, c.created_at) AS last_at,
                   (SELECT count(*) FROM chat.messages x WHERE x.conversation_id = c.id AND x.kind = 'TEXT' AND x.side <> m.my_side
                       AND x.id > coalesce((SELECT r.last_read_id FROM chat.reads r WHERE r.conversation_id = c.id AND r.user_id = :me), 0)
                   ) AS unread,
                   CASE WHEN c.status = 'OPEN' THEN (
                       SELECT min(x.created_at) FROM chat.messages x WHERE x.conversation_id = c.id AND x.kind = 'TEXT'
                          AND x.side <> m.my_side
                          AND x.id > coalesce((SELECT max(y.id) FROM chat.messages y WHERE y.conversation_id = c.id AND y.kind = 'TEXT'
                                                AND y.side = m.my_side), 0)) END AS waiting_since,
                   (SELECT max(r.last_read_id) FROM chat.reads r WHERE r.conversation_id = c.id AND r.side <> m.my_side) AS other_read_id
            FROM mine m
            JOIN chat.conversations c ON c.id = m.id
            JOIN chat.parties pm ON pm.conversation_id = c.id AND pm.side = m.my_side
            JOIN chat.parties po ON po.conversation_id = c.id AND po.side <> m.my_side
            LEFT JOIN chat.messages lm ON lm.id = c.last_message_id
            """.formatted(OWN_A, OWN_B, WATCH_A, WATCH_B);

    private static Map<String, Object> params(Who me) {
        Map<String, Object> p = new HashMap<>();
        p.put("me", me.id());
        p.put("team", me.team() == null ? "-" : me.team());
        List<String> own = me.desks().stream().map(Desk::name).toList();
        List<String> watch = me.watching().stream().map(Desk::name).toList();
        p.put("own", own.isEmpty() ? List.of("-") : own);
        p.put("watch", watch.isEmpty() ? List.of("-") : watch);
        return p;
    }

    private static ConversationView row(java.sql.ResultSet rs) throws java.sql.SQLException {
        String mySide = rs.getString("my_side");
        Long lastId = (Long) rs.getObject("last_id");
        LastMessage last = lastId == null ? null : new LastMessage(lastId, preview(rs.getString("last_body")), rs.getString("last_sender"),
                rs.getString("last_kind"), rs.getString("last_side"), rs.getBoolean("last_attachment"),
                rs.getObject("last_at", OffsetDateTime.class));
        return new ConversationView((UUID) rs.getObject("id"), rs.getString("kind"), rs.getString("status"), rs.getString("topic_type"),
                (UUID) rs.getObject("topic_id"), rs.getString("topic_ref"), rs.getString("topic_detail"), mySide,
                new PartyView(mySide, rs.getString("me_type"), rs.getString("me_key"), rs.getString("me_label"),
                        rs.getString("me_assignee_id"), rs.getString("me_assignee_name"), null, List.of()),
                new PartyView(rs.getString("other_side"), rs.getString("other_type"), rs.getString("other_key"), rs.getString("other_label"),
                        rs.getString("other_assignee_id"), rs.getString("other_assignee_name"), null, List.of()),
                last, rs.getInt("unread"), rs.getObject("waiting_since", OffsetDateTime.class), (Long) rs.getObject("other_read_id"),
                !rs.getBoolean("own"), rs.getObject("created_at", OffsetDateTime.class), rs.getString("resolved_name"),
                rs.getObject("resolved_at", OffsetDateTime.class));
    }

    private static String preview(String body) {
        if (body == null) {
            return null;
        }
        String one = body.replaceAll("\\s+", " ").strip();
        return one.length() > 140 ? one.substring(0, 139) + "…" : one;
    }

    private static MessageView message(java.sql.ResultSet rs) throws java.sql.SQLException {
        UUID att = (UUID) rs.getObject("att_id");
        return new MessageView(rs.getLong("id"), (UUID) rs.getObject("conversation_id"), (UUID) rs.getObject("client_id"),
                rs.getString("side"), rs.getString("sender_id"), rs.getString("sender_name"), rs.getString("kind"), rs.getString("body"),
                att == null ? null : new AttachmentView(att, rs.getString("file_name"), rs.getString("content_type"), rs.getInt("size_bytes")),
                rs.getObject("created_at", OffsetDateTime.class));
    }

    private ConversationView withOnline(ConversationView v) {
        PartyView o = v.other();
        return new ConversationView(v.id(), v.kind(), v.status(), v.topicType(), v.topicId(), v.topicRef(), v.topicDetail(), v.mySide(),
                v.me(), new PartyView(o.side(), o.type(), o.key(), o.label(), o.assigneeId(), o.assigneeName(), online(o.type(), o.key()), onlineNames(o.type(), o.key())),
                v.last(), v.unread(), v.waitingSince(), v.otherReadId(), v.watching(), v.createdAt(), v.resolvedName(), v.resolvedAt());
    }

    private PartyView view(Party p) {
        return new PartyView(p.side(), p.type(), p.key(), p.label(), p.assigneeId(), p.assigneeName(), online(p.type(), p.key()), onlineNames(p.type(), p.key()));
    }

    private List<String> onlineNames(String type, String key) {
        return switch (type) {
            case "DESK" -> Desk.of(key).map(d -> live.onlineNames(ChatPeople.deskTag(d))).orElse(List.of());
            case "CUSTOMER" -> live.onlineNames(ChatPeople.customerTag(key));
            case "USER" -> live.onlineNames(LiveHub.userTag(key));
            default -> List.of();
        };
    }

    private int online(String type, String key) {
        return switch (type) {
            case "DESK" -> Desk.of(key).map(d -> live.online(ChatPeople.deskTag(d))).orElse(0);
            case "CUSTOMER" -> live.online(ChatPeople.customerTag(key));
            case "USER" -> live.onlineUsers().contains(key) ? 1 : 0;
            default -> 0;
        };
    }
}
