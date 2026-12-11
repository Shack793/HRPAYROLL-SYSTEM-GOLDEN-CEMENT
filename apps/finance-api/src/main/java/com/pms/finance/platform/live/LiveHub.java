package com.pms.finance.platform.live;

import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.Permission;
import java.io.IOException;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.MediaType;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * Server-Sent Events hub: one connection per open screen. Finance-wide events ({@code metrics}, {@code activity},
 * {@code order}) go with {@link #publish} to finance staff only; personal ones (a chat message) go with {@link #sendTo}
 * to the connections carrying a tag, so a distributor or a gate officer gets only their own. A connection lasts 15
 * minutes: the browser opens a new one straight away, which checks the sign-in and the tags again.
 */
@Component
public class LiveHub {

    /** Every connection carries its own person's tag. */
    public static String userTag(String userId) {
        return "user:" + userId;
    }

    static final String FINANCE = "finance";
    private static final long LIFETIME_MS = 15 * 60_000L;
    private static final Logger log = LoggerFactory.getLogger(LiveHub.class);

    private record Listener(String userId, String firstName, Set<String> tags) {
    }

    private final ConcurrentHashMap<SseEmitter, Listener> emitters = new ConcurrentHashMap<>();
    private final ObjectProvider<LiveAudience> audiences;

    public LiveHub(ObjectProvider<LiveAudience> audiences) {
        this.audiences = audiences;
    }

    public SseEmitter subscribe(CurrentUser user) {
        SseEmitter emitter = new SseEmitter(LIFETIME_MS);
        Set<String> tags = new HashSet<>();
        tags.add(userTag(user.id()));
        if (user.has(Permission.FINANCE_VIEW)) {
            tags.add(FINANCE);
        }
        audiences.orderedStream().forEach(a -> {
            try {
                tags.addAll(a.tags(user));
            } catch (RuntimeException e) {
                log.warn("Live tags for {} left out: {}", user.username(), e.getMessage());
            }
        });
        emitters.put(emitter, new Listener(user.id(), user.label().strip().split("\\s+", 2)[0], Set.copyOf(tags)));
        emitter.onCompletion(() -> emitters.remove(emitter));
        emitter.onTimeout(() -> emitters.remove(emitter));
        emitter.onError(e -> emitters.remove(emitter));
        try {
            emitter.send(SseEmitter.event().name("ready").data("{}", MediaType.APPLICATION_JSON));
        } catch (IOException e) {
            emitters.remove(emitter);
        }
        return emitter;
    }

    /** To every finance screen (the command centre, the dashboards). */
    public void publish(String event, Object data) {
        sendTo(Set.of(FINANCE), event, data);
    }

    /** To the connections carrying any of these tags. */
    public void sendTo(Collection<String> tags, String event, Object data) {
        if (tags.isEmpty()) {
            return;
        }
        emitters.forEach((emitter, listener) -> {
            if (tags.stream().anyMatch(listener.tags()::contains)) {
                send(emitter, SseEmitter.event().name(event).data(data, MediaType.APPLICATION_JSON));
            }
        });
    }

    /** How many different people have a screen open with this tag. */
    public int online(String tag) {
        return (int) emitters.values().stream().filter(l -> l.tags().contains(tag)).map(Listener::userId).distinct().count();
    }

    /** First names of the people with this tag, once per person even when several tabs are open. */
    public List<String> onlineNames(String tag) {
        return emitters.values().stream().filter(l -> l.tags().contains(tag))
                .collect(Collectors.toMap(Listener::userId, Listener::firstName, (a, b) -> a))
                .entrySet().stream().sorted(Comparator.comparing(java.util.Map.Entry<String, String>::getValue)
                        .thenComparing(java.util.Map.Entry::getKey))
                .map(java.util.Map.Entry::getValue).toList();
    }

    /** The people with a screen open now. */
    public Set<String> onlineUsers() {
        return emitters.values().stream().map(Listener::userId).collect(Collectors.toUnmodifiableSet());
    }

    /** Finance screens open now: nothing to {@link #publish} to when none are. */
    public int subscribers() {
        return (int) emitters.values().stream().filter(l -> l.tags().contains(FINANCE)).count();
    }

    /** Keeps proxies from closing idle connections. */
    @Scheduled(fixedRate = 20_000)
    void heartbeat() {
        emitters.keySet().forEach(emitter -> send(emitter, SseEmitter.event().comment("keep-alive")));
    }

    private void send(SseEmitter emitter, SseEmitter.SseEventBuilder event) {
        try {
            emitter.send(event);
        } catch (IOException | IllegalStateException e) {
            emitters.remove(emitter);
        }
    }
}
