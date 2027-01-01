package com.pms.finance.mail.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.pms.finance.staff.StaffApi;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/** HR puts a notice straight into colleagues' My MailBox: with the key only, staff only, once per key. */
@SpringBootTest(properties = {"webmail.domain=cement.example", "webmail.deliver-key=test-deliver-key-0123456789abcdefghij"})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class MailDeliverIntegrationTest {

    static final String KEY = "test-deliver-key-0123456789abcdefghij";

    @Autowired MockMvc http;
    @Autowired JdbcClient jdbc;
    @MockitoBean StaffApi staff;

    @Test
    void hrNoticesLandInColleaguesInboxes() throws Exception {
        String ama = UUID.randomUUID().toString();
        String kofi = UUID.randomUUID().toString();
        String tag = ama.substring(0, 6);
        when(staff.colleague(anyString())).thenReturn(Optional.empty());
        when(staff.colleague(ama)).thenReturn(Optional.of(new StaffApi.Member(ama, "ama.mensah", "Ama Mensah", "ama@pms.local", true)));
        when(staff.colleague("kofi-" + tag + "@pms.local")).thenReturn(Optional.of(new StaffApi.Member(kofi, "kofi", "Kofi Boateng", "kofi-" + tag + "@pms.local", true)));
        String pdf = Base64.getEncoder().encodeToString("%PDF-1.4 payslip".getBytes(StandardCharsets.UTF_8));
        String json = """
                {"to": ["%s", "kofi-%s@pms.local", "distributor@shop.example"], "fromName": "Golden Cement HR",
                 "subject": "Leave approved %s", "html": "<html><head><style>p{}</style></head><body><p>Hello Ama,</p><p>Your leave is <b>approved</b>.<br>From 5 Jan &amp; back 9 Jan.</p><ul><li>Annual leave</li></ul><p><a href=\\"https://gc3.example/hr\\">Open HR</a></p></body></html>",
                 "attachments": [{"filename": "leave.pdf", "content": "%s"}], "key": "leave-%s-approved"}
                """.formatted(ama, tag, tag, pdf, tag);

        // Without the key, nothing happens.
        http.perform(post("/api/v1/public/mail/deliver").contentType(MediaType.APPLICATION_JSON).content(json))
                .andExpect(status().isUnauthorized());

        http.perform(post("/api/v1/public/mail/deliver").header("X-Mail-Deliver-Key", KEY).contentType(MediaType.APPLICATION_JSON).content(json))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.delivered.length()").value(2))
                .andExpect(jsonPath("$.unknown[0]").value("distributor@shop.example"));
        // The same key again (HR retrying) doesn't deliver twice.
        http.perform(post("/api/v1/public/mail/deliver").header("X-Mail-Deliver-Key", KEY).contentType(MediaType.APPLICATION_JSON).content(json))
                .andExpect(status().isOk());

        for (String owner : List.of(ama, kofi)) {
            List<Map<String, Object>> inbox = jdbc.sql("SELECT id, folder, sender, body FROM mail.messages WHERE owner_id = :u AND subject = :s")
                    .param("u", owner).param("s", "Leave approved " + tag).query().listOfRows();
            assertThat(inbox).hasSize(1);
            assertThat(inbox.getFirst().get("folder")).isEqualTo("INBOX");
            assertThat(inbox.getFirst().get("sender")).isEqualTo("Golden Cement HR <hr@cement.example>");
            assertThat((String) inbox.getFirst().get("body"))
                    .isEqualTo("Hello Ama,\n\nYour leave is approved.\nFrom 5 Jan & back 9 Jan.\n\n• Annual leave\n\nOpen HR (https://gc3.example/hr)");
            assertThat(jdbc.sql("SELECT filename FROM mail.attachments WHERE message_id = :m").param("m", inbox.getFirst().get("id"))
                    .query(String.class).list()).containsExactly("leave.pdf");
        }
        // Each of them now has a mailbox, opened the way their first visit would.
        assertThat(jdbc.sql("SELECT email FROM mail.mailboxes WHERE user_id = :u").param("u", ama).query(String.class).single())
                .startsWith("ama.mensah.").endsWith("@cement.example");
    }
}
