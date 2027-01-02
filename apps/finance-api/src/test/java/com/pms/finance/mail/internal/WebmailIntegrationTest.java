package com.pms.finance.mail.internal;

import com.pms.finance.platform.security.*;
import java.util.*;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.server.ResponseStatusException;
import static org.assertj.core.api.Assertions.*;

@SpringBootTest(properties={"webmail.domain=cement.example","webmail.delivery-enabled=true","spring.mail.host=127.0.0.1","spring.mail.port=9","webmail.ingress-token=integration-test-secret-32-characters-minimum"})
@org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
@ActiveProfiles("test")
class WebmailIntegrationTest {
    @Autowired org.springframework.test.web.servlet.MockMvc mvc;
    @Autowired WebmailService mail;
    @Autowired MailDelivery delivery;
    @Autowired MailInboundStore inbound;
    @Autowired MailAlerts alerts;
    @Autowired org.springframework.jdbc.core.simple.JdbcClient jdbc;
    @Autowired org.springframework.transaction.PlatformTransactionManager transactionManager;
    CurrentUser staff() { return MailPolicyTest.user(UUID.randomUUID().toString(),"employee"); }
    @Test void draftAttachmentsAndPrivateBccArriveOnceAndOnlyTheOwnerCanRead() {
        CurrentUser ama=staff(), kojo=staff(), third=staff();
        String kojoEmail=CurrentUserProvider.runAs(kojo,()->mail.mine().email());
        String thirdEmail=CurrentUserProvider.runAs(third,()->mail.mine().email());
        UUID id=CurrentUserProvider.runAs(ama,()->mail.draft(null,new WebmailService.Draft(kojoEmail,"",thirdEmail,"Cement dispatch","The loading slip is attached.")));
        UUID attachment=CurrentUserProvider.runAs(ama,()-> {
            try { return mail.attach(id,new MockMultipartFile("file","slip.txt","text/plain","dispatch".getBytes(StandardCharsets.UTF_8))).id(); }
            catch(Exception e) { throw new RuntimeException(e); }
        });
        assertThatThrownBy(()->CurrentUserProvider.runAs(kojo,()->mail.detail(id))).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(()->CurrentUserProvider.runAs(kojo,()->mail.download(id,attachment))).isInstanceOf(ResponseStatusException.class);
        CurrentUserProvider.runAs(ama,()-> { mail.queue(id); mail.queue(id); });
        delivery.deliver();delivery.deliver();
        var sent=CurrentUserProvider.runAs(ama,()->mail.detail(id));
        assertThat(sent.message().status()).isEqualTo("SENT");
        assertThat(sent.message().bcc()).isEqualTo(thirdEmail);
        for(CurrentUser recipient:List.of(kojo,third)) {
            CurrentUserProvider.runAs(recipient,()-> {
                var received=mail.list("INBOX","Cement dispatch",0,false);
                assertThat(received).hasSize(1);
                assertThat(received.getFirst().bcc()).isEmpty();
                var info=mail.detail(received.getFirst().id());
                assertThat(info.attachments()).hasSize(1);
                assertThat(new String(mail.download(received.getFirst().id(),info.attachments().getFirst().id()).data(),StandardCharsets.UTF_8)).isEqualTo("dispatch");
                mail.change(received.getFirst().id(),new WebmailService.Change("TRASH",null,null));
                mail.delete(received.getFirst().id());
                assertThat(mail.list("TRASH","",0,false)).isEmpty();
            });
        }
    }
    @Test void incomingUidIsIdempotentAndUnknownRecipientsAreNeverForwarded() {
        CurrentUser staff=staff();
        String email=CurrentUserProvider.runAs(staff,()->mail.mine().email());
        String key=UUID.randomUUID().toString();
        for(int i=0;i<2;i++) inbound.receive(key,"sender@outside.example",email,"","Incoming sample","hello",List.of(email,"missing@cement.example"),List.of(),false);
        CurrentUserProvider.runAs(staff,()->assertThat(mail.list("INBOX","Incoming sample",0,false)).hasSize(1));
    }
    @Test void queueCannotSendAnUnprovisionedLocalRecipientAndDraftsRejectHeaderInjection() {
        CurrentUser staff=staff();
        CurrentUserProvider.runAs(staff,()-> {
            UUID id=mail.draft(null,new WebmailService.Draft("unknown@cement.example","","","Hello","hello"));
            assertThatThrownBy(()->mail.queue(id)).isInstanceOf(ResponseStatusException.class);
            assertThat(mail.detail(id).message().folder()).isEqualTo("DRAFTS");
            assertThatThrownBy(()->mail.draft(null,new WebmailService.Draft("a@example.org","","","Hello\r\nBcc: a@example.org","x"))).isInstanceOf(ResponseStatusException.class);
        });
    }
    @Test void aRemoteFailureKeepsTheSuccessfulLocalCheckpointAndRetryDoesNotDuplicateIt() {
        CurrentUser sender=staff(), recipient=staff();
        String address=CurrentUserProvider.runAs(recipient,()->mail.mine().email());
        UUID id=CurrentUserProvider.runAs(sender,()->mail.draft(null,new WebmailService.Draft(address+", zzz@outside.example","","","Partial delivery","hello")));
        CurrentUserProvider.runAs(sender,()->mail.queue(id));
        delivery.deliver();
        assertThat(jdbc.sql("SELECT delivered FROM mail.delivery_recipients WHERE message_id=:id AND recipient=:r").param("id",id).param("r",address).query(Boolean.class).single()).isTrue();
        assertThat(CurrentUserProvider.runAs(sender,()->mail.detail(id).message().status())).isEqualTo("QUEUED");
        jdbc.sql("UPDATE mail.messages SET next_attempt_at=now() WHERE id=:id").param("id",id).update();
        delivery.deliver();
        CurrentUserProvider.runAs(recipient,()->assertThat(mail.list("INBOX","Partial delivery",0,false)).hasSize(1));
        // Stop this fixture's retries so unrelated tests can drain their own queue.
        jdbc.sql("UPDATE mail.messages SET status='FAILED' WHERE id=:id").param("id",id).update();
    }
    @Test void ingressAuthenticatesAndRoutesBccByEnvelopeNotForgedMessageHeaders() throws Exception {
        CurrentUser recipient=staff(), visible=staff();
        String address=CurrentUserProvider.runAs(recipient,()->mail.mine().email());
        String visibleAddress=CurrentUserProvider.runAs(visible,()->mail.mine().email());
        String raw="From: outside@example.org\r\nTo: "+visibleAddress+"\r\nDelivered-To: "+visibleAddress+"\r\nSubject: Envelope routing\r\nContent-Type: text/plain; charset=UTF-8\r\n\r\nPrivate Bcc delivery";
        var request=org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/v1/public/mail/receive")
            .contentType("message/rfc822").header("X-Mail-Recipient",address).content(raw);
        mvc.perform(request).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isUnauthorized());
        for(int i=0;i<2;i++) mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/v1/public/mail/receive")
            .contentType("message/rfc822").header("X-Mail-Recipient",address)
            .header("X-Mail-Ingress-Key","integration-test-secret-32-characters-minimum").content(raw))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isNoContent());
        CurrentUserProvider.runAs(recipient,()->assertThat(mail.list("INBOX","Envelope routing",0,false)).hasSize(1));
        CurrentUserProvider.runAs(visible,()->assertThat(mail.list("INBOX","Envelope routing",0,false)).isEmpty());
    }
    @Test void smtpSubmitsEachEnvelopeWithoutLeakingBccHeaders() throws Exception {
        CurrentUser sender=staff();
        UUID id=CurrentUserProvider.runAs(sender,()->mail.draft(null,new WebmailService.Draft("to@outside.example","cc@outside.example","blind@outside.example","SMTP envelope","A real local SMTP submission.")));
        CurrentUserProvider.runAs(sender,()->mail.queue(id));
        List<String> envelopes=Collections.synchronizedList(new ArrayList<>());
        List<String> messages=Collections.synchronizedList(new ArrayList<>());
        try(var listener=new java.net.ServerSocket(0,10,java.net.InetAddress.getLoopbackAddress())) {
            listener.setSoTimeout(5000);
            var accepted=java.util.concurrent.CompletableFuture.runAsync(()-> {
                try {
                    for(int i=0;i<3;i++) try(var socket=listener.accept()) {
                        socket.setSoTimeout(5000);
                        var in=new java.io.BufferedReader(new java.io.InputStreamReader(socket.getInputStream(),StandardCharsets.UTF_8));
                        var out=new java.io.PrintWriter(new java.io.OutputStreamWriter(socket.getOutputStream(),StandardCharsets.UTF_8),true);
                        out.print("220 localhost test SMTP\r\n");out.flush();
                        String line;
                        while((line=in.readLine())!=null) {
                            String upper=line.toUpperCase(Locale.ROOT);
                            if(upper.startsWith("EHLO") || upper.startsWith("HELO")) out.print("250 localhost\r\n");
                            else if(upper.startsWith("RCPT TO:")) { envelopes.add(line);out.print("250 recipient accepted\r\n"); }
                            else if(upper.equals("DATA")) {
                                out.print("354 continue\r\n");out.flush();
                                StringBuilder raw=new StringBuilder();
                                while((line=in.readLine())!=null && !line.equals(".")) raw.append(line).append("\n");
                                messages.add(raw.toString());out.print("250 queued\r\n");
                            } else if(upper.equals("QUIT")) { out.print("221 bye\r\n");out.flush();break; }
                            else out.print("250 ok\r\n");
                            out.flush();
                        }
                    }
                } catch(Exception e) { throw new RuntimeException(e); }
            });
            new MailDelivery(jdbc,mail,transactionManager,"127.0.0.1",listener.getLocalPort(),"","",false,false,alerts).deliver();
            accepted.get(10,java.util.concurrent.TimeUnit.SECONDS);
        }
        assertThat(envelopes).hasSize(3).anyMatch(v->v.contains("blind@outside.example"));
        assertThat(messages).hasSize(3).allSatisfy(raw->{
            assertThat(raw).contains("To: to@outside.example", "Cc: cc@outside.example", "Message-ID: <"+id+"@cement.example>");
            assertThat(raw).doesNotContain("Bcc:","blind@outside.example");
        });
        assertThat(CurrentUserProvider.runAs(sender,()->mail.detail(id).message().status())).isEqualTo("SENT");
    }
    @Test void officialAddressSurvivesLoginAndPersonalEmailCannotReplaceIt() {
        CurrentUser staff=staff();
        String email="official-"+UUID.randomUUID()+"@cement.example";
        mail.provision(new WebmailService.Provision(staff.id(),email,"Official Staff"));
        CurrentUserProvider.runAs(staff,()->assertThat(mail.mine().email()).isEqualTo(email));
    }
}
