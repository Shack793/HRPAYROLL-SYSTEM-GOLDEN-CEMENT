package com.pms.finance.platform.m365;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPairGenerator;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** The Graph client against a stand-in Graph: certificate sign-in, the PMS's mailbox group, reading and sending. */
class M365MailTest {

    FakeGraph fake;
    M365Mail mail;

    static M365Graph graph(FakeGraph fake, String key) {
        return new M365Graph(FakeGraph.TENANT, FakeGraph.CLIENT, "src/test/resources/m365/test.pem", key, "",
                "goldencementghana.com", fake.graphUrl(), fake.url());
    }

    @BeforeEach
    void start() throws Exception {
        fake = new FakeGraph();
        mail = new M365Mail(graph(fake, "src/test/resources/m365/test.key"));
        fake.mailbox("accounts@goldencementghana.com", true);
        fake.mailbox("ama@goldencementghana.com", true);
        fake.mailbox("ceo@goldencementghana.com", false);
    }

    @AfterEach
    void stop() {
        fake.close();
    }

    @Test
    void signsInWithTheCertificateOnceAndOpensOnlyTheGroupsMailboxes() {
        assertThat(mail.enabled()).isTrue();
        assertThat(mail.opens("ama@goldencementghana.com")).isTrue();
        assertThat(mail.opens("ceo@goldencementghana.com")).as("outside the PMS group").isFalse();
        assertThat(mail.opens("nobody@goldencementghana.com")).as("no such mailbox").isFalse();
        assertThat(mail.opens("accounts@goldencementghana.com")).isTrue();
        assertThat(fake.tokens).as("the token is kept").isEqualTo(1);
        assertThatThrownBy(() -> mail.list("ceo@goldencementghana.com", "INBOX", "", 0, false))
                .isInstanceOfSatisfying(M365Graph.GraphException.class, e -> {
                    assertThat(e.status()).isEqualTo(403);
                    assertThat(e.retryable()).isFalse();
                });
    }

    @Test
    void aKeyThatDoesntMatchTheCertificateIsRefused() throws Exception {
        var pair = KeyPairGenerator.getInstance("RSA");
        pair.initialize(2048);
        Path other = Files.createTempFile("other", ".key");
        Files.writeString(other, "-----BEGIN PRIVATE KEY-----\n"
                + Base64.getMimeEncoder().encodeToString(pair.generateKeyPair().getPrivate().getEncoded()) + "\n-----END PRIVATE KEY-----\n");
        M365Mail wrong = new M365Mail(graph(fake, other.toString()));
        assertThatThrownBy(() -> wrong.unread("ama@goldencementghana.com"))
                .isInstanceOfSatisfying(M365Graph.GraphException.class, e -> assertThat(e.getMessage()).contains("sign-in failed"));
        assertThat(fake.tokens).isZero();
    }

    @Test
    void countsListsAndReadsMessages() {
        fake.receive("ama@goldencementghana.com", "inbox", "buyer@shop.example.com", "Order for Monday",
                "<p>Please load <b>600 bags</b>.</p>", null);
        fake.receive("ama@goldencementghana.com", "archive", "old@shop.example.com", "Old", "<p>old</p>", null);
        Map<String, M365Mail.Count> counts = mail.counts("ama@goldencementghana.com");
        assertThat(counts.get("INBOX")).isEqualTo(new M365Mail.Count(1, 1));
        assertThat(counts.get("ARCHIVE").total()).isEqualTo(1);
        assertThat(mail.unread("ama@goldencementghana.com")).isEqualTo(1);

        List<M365Mail.Summary> inbox = mail.list("ama@goldencementghana.com", "INBOX", "", 0, false);
        assertThat(inbox).singleElement().satisfies(s -> {
            assertThat(s.subject()).isEqualTo("Order for Monday");
            assertThat(s.from().email()).isEqualTo("buyer@shop.example.com");
            assertThat(s.read()).isFalse();
        });
        M365Mail.Message m = mail.message("ama@goldencementghana.com", inbox.getFirst().id());
        assertThat(m.summary().folder()).isEqualTo("INBOX");
        assertThat(m.html()).contains("<b>600 bags</b>");
        mail.markRead("ama@goldencementghana.com", inbox.getFirst().id(), true);
        assertThat(mail.unread("ama@goldencementghana.com")).isZero();
        mail.move("ama@goldencementghana.com", inbox.getFirst().id(), "ARCHIVE");
        assertThat(mail.list("ama@goldencementghana.com", "ARCHIVE", "", 0, false)).hasSize(2);
        assertThat(mail.since("ama@goldencementghana.com", "ARCHIVE", OffsetDateTime.now(ZoneOffset.UTC).minusMinutes(5))).hasSize(2);
        assertThat(mail.since("ama@goldencementghana.com", "ARCHIVE", OffsetDateTime.now(ZoneOffset.UTC).plusMinutes(5))).isEmpty();
    }

    @Test
    void smallMessagesGoInOneCallWithTheirHeaderAndACopyInSentItems() {
        mail.send(new M365Mail.Outgoing("accounts@goldencementghana.com", List.of("buyer@shop.example.com"), List.of(), null,
                "Invoice INV-1", "<p>Attached.</p>",
                List.of(new M365Mail.File("INV-1.pdf", "application/pdf", "%PDF-1.4 invoice".getBytes(StandardCharsets.UTF_8), null)),
                Map.of("X-PMS-Outbox", "00000000-0000-0000-0000-000000000001")));
        assertThat(fake.sent).singleElement().satisfies(s -> {
            assertThat(s.mailbox()).isEqualTo("accounts@goldencementghana.com");
            assertThat(s.to()).containsExactly("buyer@shop.example.com");
            assertThat(s.header("X-PMS-Outbox")).isEqualTo("00000000-0000-0000-0000-000000000001");
            JsonNode file = s.message().path("attachments").get(0);
            assertThat(file.path("name").asString()).isEqualTo("INV-1.pdf");
            assertThat(new String(Base64.getDecoder().decode(file.path("contentBytes").asString()), StandardCharsets.UTF_8)).isEqualTo("%PDF-1.4 invoice");
        });
        assertThat(fake.box("accounts@goldencementghana.com").in("sentitems")).hasSize(1);
    }

    @Test
    void largeFilesGoThroughAnUploadSessionAndArriveWhole() {
        byte[] big = new byte[7_500_000];
        for (int i = 0; i < big.length; i++) {
            big[i] = (byte) (i * 31);
        }
        mail.send(new M365Mail.Outgoing("accounts@goldencementghana.com", List.of("buyer@shop.example.com"), List.of(), null,
                "Statement", "<p>Your statement.</p>", List.of(new M365Mail.File("statement.pdf", "application/pdf", big, null)), Map.of()));
        assertThat(fake.sent).singleElement().satisfies(s -> {
            JsonNode file = s.message().path("attachments").get(0);
            assertThat(Base64.getDecoder().decode(file.path("contentBytes").asString())).isEqualTo(big);
        });
        assertThat(fake.box("accounts@goldencementghana.com").in("drafts")).as("the draft was sent, not left behind").isEmpty();
        assertThat(fake.requests).anyMatch(r -> r.contains("createUploadSession"));
    }

    @Test
    void aRefusedSendLeavesNoDraftBehind() {
        fake.refuseSending = 503;
        byte[] big = new byte[3_000_000];
        assertThatThrownBy(() -> mail.send(new M365Mail.Outgoing("accounts@goldencementghana.com", List.of("buyer@shop.example.com"),
                List.of(), null, "Statement", "<p>x</p>", List.of(new M365Mail.File("s.pdf", "application/pdf", big, null)), Map.of())))
                .isInstanceOfSatisfying(M365Graph.GraphException.class, e -> assertThat(e.retryable()).isTrue());
        assertThat(fake.box("accounts@goldencementghana.com").in("drafts")).isEmpty();
    }
}
