package com.pms.finance.mail.internal;

import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class MailInboundStore {
    private final JdbcClient jdbc;
    private final MailAlerts alerts;
    public MailInboundStore(JdbcClient jdbc, MailAlerts alerts) { this.jdbc=jdbc; this.alerts=alerts; }
    public boolean exists(String email) {
        return jdbc.sql("SELECT EXISTS(SELECT 1 FROM mail.mailboxes WHERE email=:e)").param("e", email.toLowerCase(Locale.ROOT)).query(Boolean.class).single();
    }
    record File(String filename, byte[] data) {}
    @Transactional
    public void receive(String key,String sender,String recipients,String cc,String subject,String body,List<String> envelope,List<File> files,boolean spam) {
        if(jdbc.sql("INSERT INTO mail.inbound_receipts(source_key) VALUES(:k) ON CONFLICT DO NOTHING").param("k",key).update()==0) return;
        for(String recipient:new LinkedHashSet<>(envelope)) {
            Optional<String> owner=jdbc.sql("SELECT user_id FROM mail.mailboxes WHERE email=:e").param("e",recipient.toLowerCase(Locale.ROOT)).query(String.class).optional();
            if(owner.isEmpty()) continue;
            UUID id=UUID.randomUUID();
            jdbc.sql("""
                INSERT INTO mail.messages(id,owner_id,folder,sender,recipients,cc,subject,body,source_key)
                VALUES(:id,:u,:f,:sender,:to,:cc,:s,:b,:key)
                """).param("id",id).param("u",owner.get()).param("f",spam?"SPAM":"INBOX").param("sender",sender)
                .param("to",recipients).param("cc",cc).param("s",subject).param("b",body).param("key",key).update();
            for(File file:files) jdbc.sql("INSERT INTO mail.attachments(id,message_id,filename,content_type,data) VALUES(:a,:id,:n,'application/octet-stream',:d)")
                .param("a",UUID.randomUUID()).param("id",id).param("n",file.filename()).param("d",file.data()).update();
            if(!spam) alerts.arrived(owner.get());
        }
    }
}
