package com.pms.finance.mail.internal;

import com.pms.finance.platform.security.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import static org.assertj.core.api.Assertions.*;

/** Before the company's mail server is connected, outside delivery is off but colleagues still get their mail. */
@SpringBootTest(properties={"webmail.domain=cement.example","webmail.delivery-enabled=false","spring.mail.host=127.0.0.1","spring.mail.port=9"})
@ActiveProfiles("test")
class WebmailColleaguesOnlyIntegrationTest {
    @Autowired WebmailService mail;
    @Autowired MailDelivery delivery;
    @Autowired org.springframework.jdbc.core.simple.JdbcClient jdbc;
    CurrentUser staff() { return MailPolicyTest.user(UUID.randomUUID().toString(),"employee"); }

    @Test void colleaguesGetTheirMailWhileOutsideAddressesWaitInTheOutbox() {
        CurrentUser sender=staff(), colleague=staff();
        String address=CurrentUserProvider.runAs(colleague,()->mail.mine().email());
        // An older message to an outside address only: it waits, and must not hold up the colleagues' mail behind it.
        UUID outsideOnly=CurrentUserProvider.runAs(sender,()->mail.draft(null,new WebmailService.Draft("buyer@outside.example","","","Quote","hello")));
        CurrentUserProvider.runAs(sender,()->mail.queue(outsideOnly));
        UUID mixed=CurrentUserProvider.runAs(sender,()->mail.draft(null,new WebmailService.Draft(address+", buyer@outside.example","","","Dispatch plan","hello")));
        CurrentUserProvider.runAs(sender,()->mail.queue(mixed));
        UUID colleagueOnly=CurrentUserProvider.runAs(sender,()->mail.draft(null,new WebmailService.Draft(address,"","","Lunch","hello")));
        CurrentUserProvider.runAs(sender,()->mail.queue(colleagueOnly));

        delivery.deliver();

        CurrentUserProvider.runAs(colleague,()-> {
            assertThat(mail.list("INBOX","Dispatch plan",0,false)).hasSize(1);
            assertThat(mail.list("INBOX","Lunch",0,false)).hasSize(1);
        });
        CurrentUserProvider.runAs(sender,()-> {
            assertThat(mail.detail(colleagueOnly).message().status()).isEqualTo("SENT");
            assertThat(mail.detail(mixed).message().status()).isEqualTo("QUEUED");
            assertThat(mail.detail(mixed).message().folder()).isEqualTo("OUTBOX");
            assertThat(mail.detail(outsideOnly).message().status()).isEqualTo("QUEUED");
            assertThat(mail.detail(outsideOnly).message().attempts()).isZero();
        });
        assertThat(jdbc.sql("SELECT delivered FROM mail.delivery_recipients WHERE message_id=:id AND recipient='buyer@outside.example'")
            .param("id",mixed).query(Boolean.class).single()).isFalse();

        // Running again delivers nothing twice.
        delivery.deliver();
        CurrentUserProvider.runAs(colleague,()->assertThat(mail.list("INBOX","Dispatch plan",0,false)).hasSize(1));
        jdbc.sql("UPDATE mail.messages SET status='FAILED' WHERE id IN (:a,:b)").param("a",outsideOnly).param("b",mixed).update();
    }
}
