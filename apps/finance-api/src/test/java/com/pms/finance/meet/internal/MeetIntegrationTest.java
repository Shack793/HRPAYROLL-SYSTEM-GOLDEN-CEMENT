package com.pms.finance.meet.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nimbusds.jwt.SignedJWT;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.staff.StaffApi;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class MeetIntegrationTest {

    // The same three colleagues all through, so the directory's few-minute cache never goes stale between tests.
    static final String AMA = "meet-ama-" + UUID.randomUUID();
    static final String KOJO = "meet-kojo-" + UUID.randomUUID();
    static final String ESI = "meet-esi-" + UUID.randomUUID();

    @Autowired MeetService meet;
    @Autowired JdbcClient jdbc;
    @Autowired MockMvc mvc;
    @MockitoBean StaffApi staff;
    @MockitoSpyBean LiveKit livekit;

    static CurrentUser user(String id, String name, String role) {
        return new CurrentUser(id, name.toLowerCase(), name, name.toLowerCase() + "@personal.example", Set.of(role), Set.of(),
                Set.of(), null, "finance-web", "2", false);
    }

    CurrentUser ama = user(AMA, "Ama Owusu", "finance_manager");
    CurrentUser kojo = user(KOJO, "Kojo Mensah", "sales_officer");
    CurrentUser esi = user(ESI, "Esi Adjei", "employee");

    @BeforeEach
    void staffList() {
        doReturn(List.of(new StaffApi.Member(AMA, "ama", "Ama Owusu", null, true))).when(staff).withRole("finance_manager");
        doReturn(List.of(new StaffApi.Member(KOJO, "kojo", "Kojo Mensah", null, true))).when(staff).withRole("sales_officer");
        doReturn(List.of(new StaffApi.Member(ESI, "esi", "Esi Adjei", null, true))).when(staff).withRole("employee");
        doNothing().when(livekit).deleteRoom(anyString());
        doNothing().when(livekit).removeParticipant(anyString(), anyString());
        doReturn(true).when(livekit).answering();
    }

    @Test
    void aLiveMeetingWithAnEmptyRoomIsEndedAndABusyOneIsLeftAlone() {
        var empty = CurrentUserProvider.runAs(ama, () -> meet.create(new MeetService.NewMeeting("Nobody came", "", null, null, true, List.of())));
        var busy = CurrentUserProvider.runAs(ama, () -> meet.create(new MeetService.NewMeeting("Still talking", "", null, null, true, List.of())));
        CurrentUserProvider.runAs(ama, () -> meet.join(empty.meeting().code()));
        CurrentUserProvider.runAs(ama, () -> meet.join(busy.meeting().code()));
        doReturn(List.of()).when(livekit).participants(empty.meeting().code());
        doReturn(List.of(new LiveKit.Participant(AMA, "Ama Owusu", List.of()))).when(livekit).participants(busy.meeting().code());
        // Joined just now: nothing is touched, so someone still connecting isn't cut off.
        meet.closeEmpty();
        assertThat(meetingStatus(empty.meeting().code())).isEqualTo("LIVE");
        jdbc.sql("UPDATE meet.meetings SET updated_at=now() - interval '11 minutes' WHERE code IN (:a,:b)")
                .param("a", empty.meeting().code()).param("b", busy.meeting().code()).update();
        assertThat(meet.closeEmpty()).isGreaterThanOrEqualTo(1);
        assertThat(meetingStatus(empty.meeting().code())).isEqualTo("ENDED");
        assertThat(meetingStatus(busy.meeting().code())).isEqualTo("LIVE");
    }

    private String meetingStatus(String code) {
        return jdbc.sql("SELECT status FROM meet.meetings WHERE code=:c").param("c", code).query(String.class).single();
    }

    @Test
    void aStoppedVideoServerHandsOutNoPasses() {
        var made = CurrentUserProvider.runAs(ama, () -> meet.create(new MeetService.NewMeeting("Quick call", "",
                null, null, true, List.of(KOJO))));
        doReturn(false).when(livekit).answering();
        assertThat(CurrentUserProvider.runAs(ama, () -> meet.summary())).extracting(MeetService.Summary::ready, MeetService.Summary::answering)
                .containsExactly(true, false);
        assertThatThrownBy(() -> CurrentUserProvider.runAs(ama, () -> meet.join(made.meeting().code())))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("isn't answering");
        // Back up: the same link works.
        doReturn(true).when(livekit).answering();
        assertThat(CurrentUserProvider.runAs(ama, () -> meet.join(made.meeting().code())).token()).isNotBlank();
    }

    @Test
    void bookInviteJoinAndTheVideoServerReportsWhoCame() throws Exception {
        var made = CurrentUserProvider.runAs(ama, () -> meet.create(new MeetService.NewMeeting("Month-end close", "1. Receivables\n2. Cash",
                OffsetDateTime.now().plusHours(2), 45, false, List.of(KOJO, KOJO, AMA))));
        String code = made.meeting().code();
        assertThat(code).matches("[a-z]{3}-[a-z]{4}-[a-z]{3}");
        assertThat(made.canManage()).isTrue();
        assertThat(made.link()).endsWith("/emeet/" + code);
        assertThat(made.attendees()).extracting(MeetService.AttendeeView::userId).containsExactlyInAnyOrder(AMA, KOJO);

        // Kojo gets the invitation in his mailbox once, and sees it waiting for an answer.
        assertThat(jdbc.sql("SELECT count(*) FROM mail.messages WHERE owner_id=:u AND source_key=:k")
                .param("u", KOJO).param("k", "notice:meet:" + made.meeting().id() + ":" + KOJO).query(Long.class).single()).isOne();
        // Addressed to their real mailbox, never "…@null".
        assertThat(jdbc.sql("SELECT recipients FROM mail.messages WHERE owner_id=:u AND source_key=:k")
                .param("u", KOJO).param("k", "notice:meet:" + made.meeting().id() + ":" + KOJO).query(String.class).single())
                .contains("@").doesNotEndWith("@null")
                .isEqualTo(jdbc.sql("SELECT email FROM mail.mailboxes WHERE user_id=:u").param("u", KOJO).query(String.class).single());
        CurrentUserProvider.runAs(kojo, () -> {
            assertThat(meet.list("invitations")).extracting(MeetService.MeetingView::code).contains(code);
            assertThat(meet.summary().invitations()).isPositive();
            meet.respond(code, "ACCEPTED");
            assertThat(meet.list("invitations")).extracting(MeetService.MeetingView::code).doesNotContain(code);
        });

        // Only the host changes the meeting.
        assertThatThrownBy(() -> CurrentUserProvider.runAs(kojo, () -> meet.update(code, new MeetService.Change("Mine now", null, null, null, null))))
                .isInstanceOf(AccessDeniedException.class);

        // A pass into the room: signed for that room and person; only the host gets room admin.
        var pass = CurrentUserProvider.runAs(ama, () -> meet.join(code));
        var claims = SignedJWT.parse(pass.token()).getJWTClaimsSet();
        assertThat(claims.getSubject()).isEqualTo(AMA);
        @SuppressWarnings("unchecked") Map<String, Object> video = (Map<String, Object>) claims.getClaim("video");
        assertThat(video).containsEntry("room", code).containsEntry("roomAdmin", true);
        assertThat(claims.getExpirationTime().toInstant()).isBefore(java.time.Instant.now().plus(Duration.ofHours(7)));
        var guestPass = CurrentUserProvider.runAs(kojo, () -> meet.join(code));
        @SuppressWarnings("unchecked") Map<String, Object> guestVideo = (Map<String, Object>) SignedJWT.parse(guestPass.token()).getJWTClaimsSet().getClaim("video");
        assertThat(guestVideo).doesNotContainKey("roomAdmin");
        assertThat(guestPass.host()).isFalse();

        // The video server says they came, then one left; a forged report is turned away.
        webhook("participant_joined", code, AMA);
        webhook("participant_joined", code, KOJO);
        var live = CurrentUserProvider.runAs(ama, () -> meet.detail(code));
        assertThat(live.meeting().status()).isEqualTo("LIVE");
        assertThat(live.meeting().inRoom()).isEqualTo(2);
        assertThat(live.meeting().peak()).isEqualTo(2);
        webhook("participant_left", code, KOJO);
        assertThat(CurrentUserProvider.runAs(ama, () -> meet.detail(code)).meeting().inRoom()).isOne();
        String body = event("participant_joined", code, ESI);
        mvc.perform(post("/api/v1/public/meet/livekit").contentType("application/webhook+json").content(body)
                .header("Authorization", "not-a-real-signature")).andExpect(status().isUnauthorized());

        // Chat: the same message sent twice (a retry) is kept once, and people outside the meeting can't read it.
        UUID client = UUID.randomUUID();
        CurrentUserProvider.runAs(kojo, () -> {
            meet.post(code, new MeetService.NewMessage("Receivables deck is on the shared drive.", client));
            meet.post(code, new MeetService.NewMessage("Receivables deck is on the shared drive.", client));
        });
        assertThat(CurrentUserProvider.runAs(ama, () -> meet.messages(code))).hasSize(1);
        assertThatThrownBy(() -> CurrentUserProvider.runAs(esi, () -> meet.messages(code))).isInstanceOf(AccessDeniedException.class);

        // The host ends it for everyone; the room closes and nobody is left in it.
        CurrentUserProvider.runAs(ama, () -> meet.end(code));
        verify(livekit).deleteRoom(code);
        var over = CurrentUserProvider.runAs(ama, () -> meet.detail(code));
        assertThat(over.meeting().status()).isEqualTo("ENDED");
        assertThat(over.meeting().inRoom()).isZero();
        assertThatThrownBy(() -> CurrentUserProvider.runAs(kojo, () -> meet.join(code))).isInstanceOf(BusinessRuleException.class);
        CurrentUserProvider.runAs(kojo, () -> assertThat(meet.list("past")).extracting(MeetService.MeetingView::code).contains(code));
    }

    @Test
    void theLinkLetsColleaguesInUntilTheHostLocksIt() {
        var made = CurrentUserProvider.runAs(ama, () -> meet.create(new MeetService.NewMeeting("", "", null, null, true, List.of())));
        String code = made.meeting().code();
        assertThat(made.meeting().title()).isEqualTo("Ama's meeting");
        assertThat(made.meeting().durationMinutes()).isEqualTo(60);

        // Esi wasn't invited but has the link: she gets in and is added as a guest.
        var pass = CurrentUserProvider.runAs(esi, () -> meet.join(code));
        assertThat(pass.host()).isFalse();
        var withEsi = CurrentUserProvider.runAs(ama, () -> meet.detail(code));
        assertThat(withEsi.attendees()).filteredOn(a -> a.userId().equals(ESI)).singleElement()
                .satisfies(a -> assertThat(a.cameWithLink()).isTrue());

        // Locked: Kojo, who wasn't invited, can't see it or join; inviting him lets him in.
        CurrentUserProvider.runAs(ama, () -> meet.update(code, new MeetService.Change(null, null, null, null, true)));
        assertThatThrownBy(() -> CurrentUserProvider.runAs(kojo, () -> meet.join(code))).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> CurrentUserProvider.runAs(kojo, () -> meet.detail(code))).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> CurrentUserProvider.runAs(esi, () -> meet.invite(code, List.of(KOJO)))).isInstanceOf(AccessDeniedException.class);
        CurrentUserProvider.runAs(ama, () -> meet.invite(code, List.of(KOJO)));
        assertThat(CurrentUserProvider.runAs(kojo, () -> meet.join(code)).room()).isEqualTo(code);

        // The host can remove someone; the host can't remove themself.
        CurrentUserProvider.runAs(ama, () -> meet.remove(code, ESI));
        verify(livekit).removeParticipant(code, ESI);
        assertThatThrownBy(() -> CurrentUserProvider.runAs(ama, () -> meet.remove(code, AMA))).isInstanceOf(BusinessRuleException.class);
    }

    @Test
    void distributorsAndServiceAccountsNeverGetIn() {
        CurrentUser distributor = new CurrentUser("meet-dist-" + UUID.randomUUID(), "dist", "Tema Depot", null, Set.of("distributor"),
                Set.of(), Set.of(), UUID.randomUUID(), "finance-web", "2", false);
        assertThatThrownBy(() -> CurrentUserProvider.runAs(distributor, () -> meet.summary())).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> CurrentUserProvider.runAs(CurrentUser.SYSTEM, () -> meet.summary())).isInstanceOf(AccessDeniedException.class);
        // A booking in the past or without a time is refused, and cancelling tells the guests.
        assertThatThrownBy(() -> CurrentUserProvider.runAs(ama, () -> meet.create(new MeetService.NewMeeting("Late", "",
                OffsetDateTime.now().minusHours(1), 30, false, List.of())))).isInstanceOf(BusinessRuleException.class);
        var made = CurrentUserProvider.runAs(ama, () -> meet.create(new MeetService.NewMeeting("Sales review", "",
                OffsetDateTime.now().plusDays(1), 30, false, List.of(ESI))));
        CurrentUserProvider.runAs(ama, () -> meet.cancel(made.meeting().code()));
        assertThat(jdbc.sql("SELECT count(*) FROM mail.messages WHERE owner_id=:u AND source_key=:k")
                .param("u", ESI).param("k", "notice:cancelled:" + made.meeting().id()).query(Long.class).single()).isOne();
        assertThatThrownBy(() -> CurrentUserProvider.runAs(esi, () -> meet.join(made.meeting().code()))).isInstanceOf(BusinessRuleException.class);
    }

    private String event(String event, String room, String identity) {
        return "{\"event\":\"" + event + "\",\"room\":{\"name\":\"" + room + "\"},\"participant\":{\"identity\":\"" + identity
                + "\",\"name\":\"x\"},\"id\":\"EV_" + UUID.randomUUID() + "\"}";
    }

    private void webhook(String event, String room, String identity) throws Exception {
        String body = event(event, room, identity);
        mvc.perform(post("/api/v1/public/meet/livekit").contentType("application/webhook+json").content(body)
                .header("Authorization", livekit.signWebhook(body))).andExpect(status().isOk());
    }
}
