package com.pms.finance.mail.internal;

import jakarta.mail.*;
import jakarta.mail.internet.*;
import jakarta.mail.search.FlagTerm;
import java.io.*;
import java.util.*;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Reads a private IMAPS catch-all on the Ghana VPS. UIDVALIDITY + UID makes restarts idempotent. */
@Component
class MailInbound {
    private static final Logger LOG=LoggerFactory.getLogger(MailInbound.class);
    private final MailInboundStore sink;
    private final String host,user,password,folder;
    private final int port;
    MailInbound(MailInboundStore sink,@Value("${webmail.imap-host:}") String host,@Value("${webmail.imap-port:993}") int port,
        @Value("${webmail.imap-user:}") String user,@Value("${webmail.imap-password:}") String password,
        @Value("${webmail.imap-folder:INBOX}") String folder) {
        this.sink=sink;this.host=host;this.port=port;this.user=user;this.password=password;this.folder=folder;
    }
    @Scheduled(fixedDelay=30000,initialDelay=30000)
    @SchedulerLock(name="webmail.inbound",lockAtMostFor="10m")
    public void poll() {
        if(host.isBlank() || user.isBlank() || password.isBlank()) return;
        Properties props=new Properties();
        props.setProperty("mail.imaps.ssl.checkserveridentity","true");
        props.setProperty("mail.imaps.peek","true");
        props.setProperty("mail.imaps.connectiontimeout","10000");props.setProperty("mail.imaps.timeout","15000");
        try(Store store=Session.getInstance(props).getStore("imaps")) {
            store.connect(host,port,user,password);
            Folder inbox=store.getFolder(folder);
            try {
                inbox.open(Folder.READ_WRITE);
                if(!(inbox instanceof UIDFolder uid)) throw new MessagingException("IMAP UIDs are required");
                Message[] unread=inbox.search(new FlagTerm(new Flags(Flags.Flag.SEEN),false));
                for(int i=0;i<Math.min(unread.length,25);i++) {
                    Message message=unread[i];
                    try {
                    if(message.getSize()>15*1024*1024) { LOG.warn("Oversized inbound message retained on IMAP server"); continue; }
                    Parsed parsed=new Parsed();
                    parse(message,parsed,0);
                    // Postfix must prepend the actual envelope recipient. Never use a user-supplied forwarding destination.
                    List<String> envelope=new ArrayList<>();
                    String[] delivered=message.getHeader("Delivered-To");
                    if(delivered!=null && delivered.length>0) envelope.addAll(MailPolicy.addresses(delivered[0]));
                    else { envelope.addAll(addresses(message.getRecipients(Message.RecipientType.TO))); envelope.addAll(addresses(message.getRecipients(Message.RecipientType.CC))); }
                    String key=host+":"+user+":"+folder+":"+uid.getUIDValidity()+":"+uid.getUID(message);
                    String[] spam=message.getHeader("X-Spam-Flag");
                    sink.receive(key,String.join(", ",addresses(message.getFrom())),String.join(", ",addresses(message.getRecipients(Message.RecipientType.TO))),
                        String.join(", ",addresses(message.getRecipients(Message.RecipientType.CC))),Objects.toString(message.getSubject(),""),
                        parsed.text.length()>0?parsed.text.toString():parsed.html.toString().replaceAll("(?s)<[^>]*>"," "),envelope,parsed.files,
                        spam!=null && Arrays.stream(spam).anyMatch(v->"YES".equalsIgnoreCase(v)));
                    message.setFlag(Flags.Flag.SEEN,true);
                    } catch(Exception e) { LOG.warn("An inbound message could not be imported and remains on the IMAP server."); }
                }
            } finally { if(inbox.isOpen()) inbox.close(false); }
        } catch(Exception e) { LOG.warn("Webmail incoming sync failed; verify IMAPS connectivity and credentials. Messages remain on the mail server."); }
    }
    static List<String> addresses(Address[] values) {
        if(values==null) return List.of();
        return Arrays.stream(values).filter(a->a instanceof InternetAddress).map(a->((InternetAddress)a).getAddress()).filter(Objects::nonNull).toList();
    }
    static final class Parsed {
        final StringBuilder text=new StringBuilder(),html=new StringBuilder();
        final List<MailInboundStore.File> files=new ArrayList<>();
        int bytes;
    }
    static void parse(Part part,Parsed out,int depth) throws Exception {
        if(depth>15) throw new IOException("MIME nesting limit");
        if(part.isMimeType("multipart/*")) {
            Multipart multi=(Multipart)part.getContent();
            if(multi.getCount()>100) throw new IOException("MIME part limit");
            for(int i=0;i<multi.getCount();i++) parse(multi.getBodyPart(i),out,depth+1);
            return;
        }
        boolean attachment=Part.ATTACHMENT.equalsIgnoreCase(part.getDisposition()) || part.getFileName()!=null;
        try(InputStream stream=part.getInputStream()) {
            byte[] data=stream.readNBytes(10*1024*1024+1);
            out.bytes+=data.length;
            if(out.bytes>10*1024*1024) throw new IOException("Message size limit");
            if(attachment || !part.isMimeType("text/*")) {
                if(out.files.size()>=10) throw new IOException("Attachment limit");
                String name=Objects.toString(part.getFileName(),"attachment").replaceAll("[\\\\/\\r\\n\\p{Cntrl}]","_");
                if(name.length()>200) name=name.substring(name.length()-200);
                out.files.add(new MailInboundStore.File(name,data));
            } else {
                String charset=new ContentType(part.getContentType()).getParameter("charset");
                String content=new String(data,charset==null?java.nio.charset.StandardCharsets.UTF_8:java.nio.charset.Charset.forName(charset));
                if(content.length()>200000) throw new IOException("Body size limit");
                if(part.isMimeType("text/html")) out.html.append(content); else out.text.append(content);
            }
        }
    }
}
