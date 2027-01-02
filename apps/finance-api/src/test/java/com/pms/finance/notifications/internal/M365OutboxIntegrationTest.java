package com.pms.finance.notifications.internal;

import static org.assertj.core.api.Assertions.assertThat;

import com.pms.finance.notifications.NotificationsApi;
import com.pms.finance.platform.m365.FakeGraph;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.platform.settings.SettingsService;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * System e-mail with Microsoft 365 connected: it goes from the company mailbox that suits it, carries its outbox id,
 * and a bounce that comes back to that mailbox marks it Bounced and puts the address aside.
 */
@SpringBootTest
@ActiveProfiles("test")
class M365OutboxIntegrationTest {

    static final FakeGraph GRAPH = FakeGraph.shared();

    @DynamicPropertySource
    static void graph(DynamicPropertyRegistry registry) {
        GRAPH.register(registry);
    }

    @Autowired NotificationsApi notifications;
    @Autowired NotificationService service;
    @Autowired BounceDesk bounces;
    @Autowired MailHealth health;
    @Autowired SettingsService settings;
    @Autowired JdbcClient jdbc;

    @BeforeEach
    void on() {
        for (String box : new String[] {"accounts@goldencementghana.com", "sales@goldencementghana.com", "no-reply@goldencementghana.com",
                "hr@goldencementghana.com"}) {
            GRAPH.mailbox(box, true);
        }
        GRAPH.refuseSending = 0;
        CurrentUserProvider.runAs(CurrentUser.SYSTEM, () -> settings.update("notify.email.enabled", "true"));
    }

    @AfterEach
    void off() {
        GRAPH.refuseSending = 0;
        CurrentUserProvider.runAs(CurrentUser.SYSTEM, () -> settings.update("notify.email.enabled", "false"));
    }

    /** Queues one e-mail and puts it first in line, so other tests' waiting mail doesn't get in the way. */
    UUID queue(String to, String subject, String relatedType) {
        String key = "m365-test:" + UUID.randomUUID();
        notifications.queue(NotificationsApi.Message.email(to, subject, "Hello from Golden Cement.", relatedType, UUID.randomUUID(), key));
        UUID id = jdbc.sql("SELECT id FROM notifications.outbox WHERE dedupe_key = :k").param("k", key).query(UUID.class).single();
        jdbc.sql("UPDATE notifications.outbox SET created_at = now() - interval '20 years' WHERE id = :id").param("id", id).update();
        return id;
    }

    Map<String, Object> row(UUID id) {
        return jdbc.sql("SELECT status, sent_via, last_error, attempts, bounced_at FROM notifications.outbox WHERE id = :id")
                .param("id", id).query().singleRow();
    }

    FakeGraph.Sent sentWith(UUID id) {
        return GRAPH.sent.stream().filter(s -> id.toString().equals(s.header("X-PMS-Outbox"))).findFirst().orElseThrow();
    }

    @Test
    void eachEmailGoesFromTheMailboxThatSuitsIt() {
        String tag = UUID.randomUUID().toString().substring(0, 8);
        UUID invoice = queue("buyer-" + tag + "@shop.example.com", "Invoice " + tag, "invoice");
        UUID order = queue("buyer-" + tag + "@shop.example.com", "Order " + tag, "order");
        UUID staffNotice = queue("ama-" + tag + "@goldencementghana.com", "Inspection due " + tag, "hse");
        service.sendDue();

        assertThat(row(invoice)).containsEntry("status", "SENT").containsEntry("sent_via", "m365:accounts@goldencementghana.com");
        assertThat(sentWith(invoice).mailbox()).isEqualTo("accounts@goldencementghana.com");
        assertThat(sentWith(invoice).to()).containsExactly("buyer-" + tag + "@shop.example.com");
        assertThat(sentWith(invoice).message().path("body").path("content").asString()).contains("Hello from Golden Cement.");
        assertThat(sentWith(order).mailbox()).isEqualTo("sales@goldencementghana.com");
        assertThat(sentWith(staffNotice).mailbox()).as("staff notices come from no-reply").isEqualTo("no-reply@goldencementghana.com");
    }

    @Test
    void a365OutageIsRetriedLater() {
        GRAPH.refuseSending = 503;
        UUID id = queue("later-" + UUID.randomUUID().toString().substring(0, 8) + "@shop.example.com", "Receipt", "receipt");
        service.sendDue();
        Map<String, Object> r = row(id);
        assertThat(r).containsEntry("status", "PENDING").containsEntry("attempts", 1);
        assertThat((String) r.get("last_error")).contains("Microsoft 365");

        // Fifteen minutes of nothing going out: the alarm shows.
        jdbc.sql("UPDATE notifications.outbox SET created_at = now() - interval '20 minutes' WHERE id = :id").param("id", id).update();
        jdbc.sql("UPDATE notifications.outbox SET sent_at = now() - interval '1 hour' WHERE status IN ('SENT', 'BOUNCED') AND sent_at > now() - interval '15 minutes'").update();
        health.check();
        assertThat(health.health().failing()).isTrue();
        assertThat(health.health().waiting()).isPositive();

        GRAPH.refuseSending = 0;
        jdbc.sql("UPDATE notifications.outbox SET next_attempt_at = now(), created_at = now() - interval '20 years' WHERE id = :id").param("id", id).update();
        service.sendDue();
        assertThat(row(id)).containsEntry("status", "SENT");
        health.check();
        assertThat(health.health().failing()).isFalse();
    }

    @Test
    void aBounceMarksTheEmailAndStopsMoreGoingToThatAddress() {
        String to = "gone-" + UUID.randomUUID().toString().substring(0, 8) + "@shop.example.com";
        UUID first = queue(to, "Invoice INV-1", "invoice");
        service.sendDue();
        assertThat(row(first)).containsEntry("status", "SENT");

        GRAPH.receive("accounts@goldencementghana.com", "inbox", "MicrosoftExchange329e71ec88ae4615@goldencementghana.com",
                "Undeliverable: Invoice INV-1", "<p>Your message couldn't be delivered.</p>",
                BouncesTest.exchangeReport(to, "5.1.10", first).getBytes(StandardCharsets.UTF_8));
        // A customer's ordinary reply in the same mailbox is left alone.
        GRAPH.receive("accounts@goldencementghana.com", "inbox", "buyer@shop.example.com", "Re: Invoice INV-1", "<p>Thanks</p>", null);
        bounces.readMailboxes();
        bounces.readMailboxes();

        assertThat(row(first)).containsEntry("status", "BOUNCED");
        assertThat(row(first).get("bounced_at")).isNotNull();
        assertThat(bounces.bounced(to)).hasValueSatisfying(b -> assertThat(b.reason()).startsWith("5.1.10"));
        assertThat(jdbc.sql("SELECT count(*) FROM notifications.bounce_reports WHERE mailbox = 'accounts@goldencementghana.com' AND outcome = 'BOUNCED'")
                .query(Long.class).single()).isGreaterThanOrEqualTo(1);

        UUID second = queue(to, "Receipt RCT-1", "receipt");
        int sentBefore = GRAPH.sent.size();
        service.sendDue();
        assertThat(row(second)).containsEntry("status", "HELD");
        assertThat((String) row(second).get("last_error")).startsWith("This address bounced on");
        assertThat(GRAPH.sent).hasSize(sentBefore);

        // Someone checked the address: Try again sends it and allows the address again.
        service.retry(second, "Test");
        assertThat(bounces.bounced(to)).isEmpty();
        jdbc.sql("UPDATE notifications.outbox SET created_at = now() - interval '20 years' WHERE id = :id").param("id", second).update();
        service.sendDue();
        assertThat(row(second)).containsEntry("status", "SENT");
    }
}
