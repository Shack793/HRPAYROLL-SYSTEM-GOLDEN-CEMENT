package com.pms.finance.mail.internal;

import jakarta.mail.*;
import jakarta.mail.internet.MimeMessage;
import jakarta.servlet.http.HttpServletRequest;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

/** Postfix's trusted pipe supplies the envelope recipient separately from attacker-controlled MIME headers. */
@RestController
class MailIngress {
    private final MailInboundStore store;
    private final String token;
    private final com.pms.finance.notifications.NotificationsApi notifications;
    MailIngress(MailInboundStore store,@Value("${webmail.ingress-token:}") String token,com.pms.finance.notifications.NotificationsApi notifications) {
        this.store=store;this.token=token;this.notifications=notifications;
    }
    @PostMapping(value="/api/v1/public/mail/receive",consumes="message/rfc822")
    ResponseEntity<Void> receive(HttpServletRequest request) throws Exception {
        String supplied=Objects.toString(request.getHeader("X-Mail-Ingress-Key"),"");
        if(token.length()<32 || supplied.length()>1024 || !MessageDigest.isEqual(token.getBytes(StandardCharsets.UTF_8),supplied.getBytes(StandardCharsets.UTF_8)))
            throw new ResponseStatusException(UNAUTHORIZED,"Mail ingress authentication failed.");
        List<String> envelope=MailPolicy.addresses(request.getHeader("X-Mail-Recipient"));
        if(envelope.size()!=1) throw MailPolicy.bad("Exactly one envelope recipient is required.");
        if(!store.exists(envelope.getFirst())) throw new ResponseStatusException(NOT_FOUND,"Mailbox is not provisioned.");
        int limit=15*1024*1024;
        if(request.getContentLengthLong()>limit) throw new ResponseStatusException(PAYLOAD_TOO_LARGE,"Message exceeds 15 MB.");
        byte[] raw=request.getInputStream().readNBytes(limit+1);
        if(raw.length>limit) throw new ResponseStatusException(PAYLOAD_TOO_LARGE,"Message exceeds 15 MB.");
        MimeMessage message=new MimeMessage(Session.getInstance(new Properties()),new ByteArrayInputStream(raw));
        MailInbound.Parsed parsed=new MailInbound.Parsed();
        MailInbound.parse(message,parsed,0);
        MessageDigest digest=MessageDigest.getInstance("SHA-256");
        digest.update(envelope.getFirst().getBytes(StandardCharsets.UTF_8));digest.update((byte)0);digest.update(raw);
        String key="postfix:"+HexFormat.of().formatHex(digest.digest());
        // A bounce of a system e-mail (sent from no-reply through the mail server): mark it in the outbox too.
        String from=String.join(",",MailInbound.addresses(message.getFrom())).toLowerCase(Locale.ROOT);
        String type=Objects.toString(message.getContentType(),"").toLowerCase(Locale.ROOT);
        if(type.startsWith("multipart/report") || from.startsWith("mailer-daemon@") || from.startsWith("postmaster@")) {
            try { notifications.bounceReport("staff:"+envelope.getFirst(),key,raw); }
            catch(RuntimeException e) { /* The message is still stored below; the outbox just isn't updated. */ }
        }
        String[] spam=message.getHeader("X-Spam-Flag");
        if(spam==null) spam=message.getHeader("X-Spam");
        store.receive(key,String.join(", ",MailInbound.addresses(message.getFrom())),
            String.join(", ",MailInbound.addresses(message.getRecipients(Message.RecipientType.TO))),
            String.join(", ",MailInbound.addresses(message.getRecipients(Message.RecipientType.CC))),
            Objects.toString(message.getSubject(),""),parsed.text.length()>0?parsed.text.toString():parsed.html.toString().replaceAll("(?s)<[^>]*>"," "),
            envelope,parsed.files,spam!=null && Arrays.stream(spam).anyMatch(v->"YES".equalsIgnoreCase(v)));
        return ResponseEntity.noContent().build();
    }
}
