package com.pms.finance.notifications.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Bounce reports as Microsoft 365 and Postfix send them: who failed, how badly, and which of our e-mails it was. */
class BouncesTest {

    static String exchangeReport(String to, String status, UUID outbox) {
        return """
                From: Microsoft Outlook <MicrosoftExchange329e71ec88ae4615bbc36ab6ce41109e@goldencementghana.com>
                To: <accounts@goldencementghana.com>
                Subject: Undeliverable: Invoice INV-2027-000012
                MIME-Version: 1.0
                Content-Type: multipart/report; report-type=delivery-status; boundary="b1"

                --b1
                Content-Type: text/plain; charset=us-ascii

                Your message to %1$s couldn't be delivered.

                --b1
                Content-Type: message/delivery-status

                Reporting-MTA: dns;AM0PR02MB1234.eurprd02.prod.outlook.com
                Received-From-MTA: dns;AM0PR02MB1234.eurprd02.prod.outlook.com
                Arrival-Date: Sat, 2 Jan 2027 10:00:00 +0000

                Final-Recipient: rfc822;%1$s
                Action: failed
                Status: %2$s
                Diagnostic-Code: smtp;550 %2$s Requested action not taken: mailbox unavailable
                 [AM0PR02MB1234.eurprd02.prod.outlook.com]

                --b1
                Content-Type: message/rfc822

                From: Golden Cement Accounts <accounts@goldencementghana.com>
                To: %1$s
                Subject: Invoice INV-2027-000012
                X-PMS-Outbox: %3$s
                Content-Type: text/plain

                Your invoice is attached.
                --b1--
                """.formatted(to, status, outbox).replace("\n", "\r\n");
    }

    @Test
    void readsAnExchangeNonDeliveryReport() {
        UUID outbox = UUID.randomUUID();
        Bounces.Report r = Bounces.parse(exchangeReport("Nobody@Shop.Example.com", "5.1.10", outbox).getBytes(StandardCharsets.UTF_8));
        assertThat(r.outboxId()).isEqualTo(outbox);
        assertThat(r.failures()).singleElement().satisfies(f -> {
            assertThat(f.address()).isEqualTo("nobody@shop.example.com");
            assertThat(f.status()).isEqualTo("5.1.10");
            assertThat(f.permanent()).isTrue();
            assertThat(f.diagnostic()).startsWith("550 5.1.10 Requested action not taken").contains("[AM0PR02MB1234");
        });
    }

    @Test
    void aDelayIsNotABounce() {
        String report = exchangeReport("slow@shop.example.com", "4.4.7", UUID.randomUUID()).replace("Action: failed", "Action: delayed");
        Bounces.Report r = Bounces.parse(report.getBytes(StandardCharsets.UTF_8));
        assertThat(r.failures()).singleElement().satisfies(f -> assertThat(f.permanent()).isFalse());
    }

    @Test
    void readsAPostfixBounceWithOnlyTheOriginalHeaders() {
        UUID outbox = UUID.randomUUID();
        String report = """
                From: MAILER-DAEMON@mail.goldencementghana.com (Mail Delivery System)
                To: no-reply@staff.goldencementghana.com
                Subject: Undelivered Mail Returned to Sender
                MIME-Version: 1.0
                Content-Type: multipart/report; report-type=delivery-status; boundary="X1"

                --X1
                Content-Description: Notification
                Content-Type: text/plain; charset=us-ascii

                I'm sorry to have to inform you that your message could not be delivered.

                --X1
                Content-Description: Delivery report
                Content-Type: message/delivery-status

                Reporting-MTA: dns; mail.goldencementghana.com

                Final-Recipient: rfc822; gone@gmail.com
                Original-Recipient: rfc822;gone@gmail.com
                Action: failed
                Status: 5.1.1
                Remote-MTA: dns; gmail-smtp-in.l.google.com
                Diagnostic-Code: smtp; 550-5.1.1 The email account that you tried to reach does not exist.

                --X1
                Content-Description: Undelivered Message Headers
                Content-Type: text/rfc822-headers

                From: no-reply@staff.goldencementghana.com
                To: gone@gmail.com
                X-PMS-Outbox: %s

                --X1--
                """.formatted(outbox);
        Bounces.Report r = Bounces.parse(report.getBytes(StandardCharsets.UTF_8));
        assertThat(r.outboxId()).isEqualTo(outbox);
        assertThat(r.failures()).singleElement().satisfies(f -> {
            assertThat(f.address()).isEqualTo("gone@gmail.com");
            assertThat(f.status()).isEqualTo("5.1.1");
            assertThat(f.permanent()).isTrue();
        });
    }

    @Test
    void anOrdinaryReplyIsNotAReport() {
        String reply = "From: buyer@shop.example.com\r\nSubject: Re: Invoice\r\nContent-Type: text/plain\r\n\r\nThanks, paid today.\r\n";
        assertThat(Bounces.parse(reply.getBytes(StandardCharsets.UTF_8)).empty()).isTrue();
        assertThat(Bounces.looksLikeBounce("buyer@shop.example.com", "Re: Invoice")).isFalse();
        assertThat(Bounces.looksLikeBounce("postmaster@outlook.com", "Delivery has failed")).isTrue();
        assertThat(Bounces.looksLikeBounce("MicrosoftExchange329e@goldencementghana.com", "Undeliverable: Invoice")).isTrue();
    }
}
