package com.pms.finance.mail.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.pms.finance.mail.MailApi;
import com.pms.finance.platform.m365.FakeGraph;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.platform.security.Roles;
import com.pms.finance.staff.StaffApi;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.server.ResponseStatusException;

/** My MailBox on Microsoft 365: one's own mailbox, the team's shared ones, HR's deliveries and PMS notices. */
@SpringBootTest(properties = {"webmail.domain=staff.goldencementghana.com", "webmail.deliver-key=test-deliver-key-0123456789abcdefghij"})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class M365WebmailIntegrationTest {

    static final FakeGraph GRAPH = FakeGraph.shared();
    static final String KEY = "test-deliver-key-0123456789abcdefghij";

    @DynamicPropertySource
    static void graph(DynamicPropertyRegistry registry) {
        GRAPH.register(registry);
    }

    @Autowired WebmailController controller;
    @Autowired MailApi mailApi;
    @Autowired MockMvc http;
    @Autowired JdbcClient jdbc;
    @MockitoBean StaffApi staff;

    String tag;
    String ama;
    CurrentUser salesOfficer;

    @BeforeEach
    void signedIn() {
        org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(
                new org.springframework.security.authentication.UsernamePasswordAuthenticationToken("staff", "", List.of()));
    }

    @org.junit.jupiter.api.AfterEach
    void signedOut() {
        org.springframework.security.core.context.SecurityContextHolder.clearContext();
    }

    @BeforeEach
    void mailboxes() {
        tag = UUID.randomUUID().toString().substring(0, 8);
        ama = "ama." + tag + "@goldencementghana.com";
        GRAPH.mailbox(ama, true);
        for (String box : List.of("accounts@goldencementghana.com", "sales@goldencementghana.com", "hr@goldencementghana.com",
                "no-reply@goldencementghana.com")) {
            GRAPH.mailbox(box, true);
        }
        salesOfficer = new CurrentUser(UUID.randomUUID().toString(), "ama." + tag, "Ama Mensah", ama, Set.of(Roles.SALES_OFFICER),
                Set.of(), Set.of(), null, "finance-web", "2", false);
        when(staff.colleague(anyString())).thenReturn(Optional.empty());
        when(staff.member(anyString())).thenReturn(Optional.empty());
        when(staff.member(salesOfficer.id())).thenReturn(Optional.of(new StaffApi.Member(salesOfficer.id(), "ama." + tag, "Ama Mensah", ama, true)));
        when(staff.everyone()).thenReturn(List.of());
    }

    @SuppressWarnings("unchecked")
    @Test
    void ownMailboxAndTheTeamsSharedOne() {
        GRAPH.receive(ama, "inbox", "buyer@shop.example.com", "Load for Monday " + tag,
                "<p onclick=\"steal()\">Please load <a href=\"https://shop.example.com/po\">PO 17</a>.</p><script>steal()</script>", null);
        CurrentUserProvider.runAs(salesOfficer, () -> {
            Map<String, Object> summary = (Map<String, Object>) controller.summary("me");
            assertThat(summary).containsEntry("provider", "M365").containsEntry("unread", 1L);
            assertThat(((Map<String, Object>) summary.get("mailbox")).get("email")).isEqualTo(ama);
            List<M365Webmail.Choice> choices = (List<M365Webmail.Choice>) summary.get("mailboxes");
            assertThat(choices).extracting(M365Webmail.Choice::key).containsExactly("me", "sales");

            List<M365Webmail.Item> inbox = (List<M365Webmail.Item>) controller.list("me", "INBOX", "", 0, false);
            M365Webmail.Item item = inbox.stream().filter(i -> i.subject().equals("Load for Monday " + tag)).findFirst().orElseThrow();
            assertThat(item.isRead()).isFalse();
            M365Webmail.Detail detail = (M365Webmail.Detail) controller.detail("me", item.id());
            assertThat(detail.html()).contains("PO 17").contains("target=\"_blank\"").doesNotContain("<script").doesNotContain("onclick");
            assertThat(detail.message().body()).contains("Please load PO 17");
            assertThat(GRAPH.box(ama).messages.get(item.id()).json.path("isRead").asBoolean()).as("opening it marks it read").isTrue();

            // Write and send from one's own mailbox.
            Map<String, Object> draft = controller.draft("me", new WebmailService.Draft("buyer@shop.example.com", "", "", "Re: Load " + tag, "Loading at 9."));
            controller.send("me", (String) draft.get("id"));
            assertThat(GRAPH.sent).anySatisfy(s -> {
                assertThat(s.mailbox()).isEqualTo(ama);
                assertThat(s.to()).containsExactly("buyer@shop.example.com");
                assertThat(s.message().path("subject").asString()).isEqualTo("Re: Load " + tag);
            });

            // The Sales mailbox opens for a sales officer; Accounts doesn't.
            assertThat((Map<String, Object>) controller.summary("sales")).containsEntry("current", "sales");
            assertThatThrownBy(() -> controller.summary("accounts")).isInstanceOf(ResponseStatusException.class);
        });
    }

    @SuppressWarnings("unchecked")
    @Test
    void staffOutsideTheGroupKeepTheBuiltInMailbox() {
        String ceo = "ceo." + tag + "@goldencementghana.com";
        GRAPH.mailbox(ceo, false);
        CurrentUser outside = new CurrentUser(UUID.randomUUID().toString(), "ceo." + tag, "Kofi Boateng", ceo, Set.of(Roles.EXECUTIVE),
                Set.of(), Set.of(), null, "finance-web", "2", false);
        CurrentUserProvider.runAs(outside, () -> {
            Map<String, Object> summary = (Map<String, Object>) controller.summary("me");
            assertThat(summary).containsEntry("provider", "STAFF");
            assertThat((String) ((WebmailService.Mailbox) summary.get("mailbox")).email()).endsWith("@staff.goldencementghana.com");
        });
    }

    @Test
    void hrDeliveriesReach365MailboxesOnceAndTheRestGetTheBuiltInOne() throws Exception {
        String kofiId = UUID.randomUUID().toString();
        when(staff.colleague(ama)).thenReturn(Optional.of(new StaffApi.Member(salesOfficer.id(), "ama." + tag, "Ama Mensah", ama, true)));
        when(staff.colleague("kofi-" + tag)).thenReturn(Optional.of(new StaffApi.Member(kofiId, "kofi-" + tag, "Kofi Boateng", "kofi-" + tag + "@pms.local", true)));
        String json = """
                {"to": ["%s", "kofi-%s"], "fromName": "Golden Cement HR", "subject": "Payslip %s",
                 "html": "<p>Your payslip is ready.</p>", "key": "payslip-%s"}
                """.formatted(ama, tag, tag, tag);
        for (int i = 0; i < 2; i++) {
            http.perform(post("/api/v1/public/mail/deliver").header("X-Mail-Deliver-Key", KEY).contentType(MediaType.APPLICATION_JSON).content(json))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.delivered.length()").value(2));
        }
        List<FakeGraph.Sent> fromHr = GRAPH.sent.stream().filter(s -> s.message().path("subject").asString().equals("Payslip " + tag)).toList();
        assertThat(fromHr).as("sent once, though HR asked twice").singleElement().satisfies(s -> {
            assertThat(s.mailbox()).isEqualTo("hr@goldencementghana.com");
            assertThat(s.to()).containsExactly(ama);
        });
        assertThat(jdbc.sql("SELECT count(*) FROM mail.messages WHERE owner_id = :u AND subject = :s")
                .param("u", kofiId).param("s", "Payslip " + tag).query(Long.class).single()).isEqualTo(1);
    }

    @Test
    void pmsNoticesReach365MailboxesFromNoReply() {
        mailApi.notice(new MailApi.Recipient(salesOfficer.id(), "ama." + tag, "Ama Mensah"), "eMeet", "You're invited: sales review " + tag,
                "Join at 10:00.", "invite-" + tag);
        assertThat(GRAPH.sent).anySatisfy(s -> {
            assertThat(s.mailbox()).isEqualTo("no-reply@goldencementghana.com");
            assertThat(s.to()).containsExactly(ama);
            assertThat(s.message().path("subject").asString()).isEqualTo("You're invited: sales review " + tag);
        });
    }
}
