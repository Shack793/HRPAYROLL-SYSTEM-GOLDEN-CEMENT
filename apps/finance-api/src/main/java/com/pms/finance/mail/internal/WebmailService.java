package com.pms.finance.mail.internal;

import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import java.time.OffsetDateTime;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@Service
public class WebmailService {
    private final JdbcClient jdbc;
    final String domain;
    final boolean enabled;
    public WebmailService(JdbcClient jdbc, @Value("${webmail.domain:golden-cement.invalid}") String domain,
            @Value("${webmail.delivery-enabled:false}") boolean enabled) {
        this.jdbc = jdbc;
        this.domain = domain.trim().toLowerCase(Locale.ROOT);
        if (!this.domain.matches("[a-z0-9](?:[a-z0-9.-]*[a-z0-9])?\\.[a-z]{2,}"))
            throw new IllegalArgumentException("WEBMAIL_DOMAIN must be a domain name");
        this.enabled = enabled;
    }
    public String configuredDomain() { return domain; }
    public boolean deliveryEnabled() { return enabled; }
    public record Mailbox(String userId, String email, String displayName, String signature) {}
    public record Summary(Mailbox mailbox, Map<String, Long> folders, long unread, boolean deliveryEnabled, boolean domainConfigured) {}
    public record Item(UUID id, String folder, String sender, String recipients, String cc, String bcc,
        String subject, String body, boolean isRead, boolean starred, String status, int attempts,
        String lastError, OffsetDateTime createdAt, OffsetDateTime sentAt) {}
    public record FileInfo(UUID id, String filename, String contentType, int size) {}
    public record FileData(String filename, String contentType, byte[] data) {}
    public record Detail(Item message, List<FileInfo> attachments) {}
    public record Draft(String recipients, String cc, String bcc, String subject, String body) {}
    public record Change(String folder, Boolean isRead, Boolean starred) {}
    public record Preferences(String signature) {}
    public record Provision(String userId, String email, String displayName) {}
    private static final String COLUMNS = "id, folder, sender, recipients, cc, bcc, subject, body, is_read, starred, status, attempts, last_error, created_at, sent_at";

    @Transactional
    public Mailbox mine() {
        CurrentUser user = CurrentUserProvider.current();
        MailPolicy.staff(user);
        jdbc.sql("""
            INSERT INTO mail.mailboxes(user_id,email,display_name) VALUES(:u,:e,:n)
            ON CONFLICT(user_id) DO UPDATE SET email=CASE WHEN mail.mailboxes.automatic THEN excluded.email ELSE mail.mailboxes.email END
            """).param("u", user.id()).param("e", MailPolicy.automaticAddress(user, domain)).param("n", user.label()).update();
        return jdbc.sql("SELECT user_id,email,display_name,signature FROM mail.mailboxes WHERE user_id=:u")
            .param("u", user.id()).query(Mailbox.class).single();
    }
    public Summary summary() {
        Mailbox box = mine();
        Map<String, Long> counts = new LinkedHashMap<>();
        for (String folder : List.of("INBOX", "DRAFTS", "OUTBOX", "SENT", "ARCHIVE", "SPAM", "TRASH")) {
            counts.put(folder, jdbc.sql("SELECT count(*) FROM mail.messages WHERE owner_id=:u AND folder=:f")
                .param("u", box.userId()).param("f", folder).query(Long.class).single());
        }
        long unread = jdbc.sql("SELECT count(*) FROM mail.messages WHERE owner_id=:u AND folder='INBOX' AND NOT is_read")
            .param("u", box.userId()).query(Long.class).single();
        return new Summary(box, counts, unread, enabled, !domain.endsWith(".invalid"));
    }
    public List<Item> list(String folder, String search, int page, boolean starred) {
        Mailbox box = mine();
        if (!MailPolicy.FOLDERS.contains(folder)) throw MailPolicy.bad("Unknown mail folder.");
        String q = Objects.toString(search, "");
        if (q.length() > 200 || page < 0 || page > 100000) throw MailPolicy.bad("Invalid search or page.");
        return jdbc.sql("SELECT " + COLUMNS + " FROM mail.messages WHERE owner_id=:u AND folder=:f " +
            "AND (:star=false OR starred) AND (strpos(lower(subject || ' ' || body || ' ' || sender || ' ' || recipients),lower(:q))>0) " +
            "ORDER BY created_at DESC,id DESC LIMIT 50 OFFSET :offset")
            .param("u", box.userId()).param("f", folder).param("star", starred).param("q", q)
            .param("offset", page * 50).query(Item.class).list();
    }
    Item owned(UUID id, boolean lock) {
        Mailbox box = mine();
        return jdbc.sql("SELECT " + COLUMNS + " FROM mail.messages WHERE id=:id AND owner_id=:u" + (lock ? " FOR UPDATE" : ""))
            .param("id", id).param("u", box.userId()).query(Item.class).optional()
            .orElseThrow(() -> new ResponseStatusException(NOT_FOUND, "Message not found."));
    }
    @Transactional
    public Detail detail(UUID id) {
        Item item = owned(id, true);
        jdbc.sql("UPDATE mail.messages SET is_read=true WHERE id=:id").param("id", id).update();
        return new Detail(item, files(id));
    }
    List<FileInfo> files(UUID id) {
        return jdbc.sql("SELECT id,filename,content_type,octet_length(data) AS size FROM mail.attachments WHERE message_id=:id ORDER BY filename,id")
            .param("id", id).query(FileInfo.class).list();
    }
    public FileData download(UUID id, UUID attachment) {
        owned(id, false);
        return jdbc.sql("SELECT filename,content_type,data FROM mail.attachments WHERE id=:a AND message_id=:id")
            .param("a", attachment).param("id", id).query(FileData.class).optional()
            .orElseThrow(() -> new ResponseStatusException(NOT_FOUND, "Attachment not found."));
    }
    @Transactional
    public UUID draft(UUID id, Draft draft) {
        Mailbox box = mine();
        String to = String.join(", ", MailPolicy.addresses(draft.recipients()));
        String cc = String.join(", ", MailPolicy.addresses(draft.cc()));
        String bcc = String.join(", ", MailPolicy.addresses(draft.bcc()));
        String subject = Objects.toString(draft.subject(), "");
        String body = Objects.toString(draft.body(), "");
        if (subject.length() > 998 || subject.contains("\n") || subject.contains("\r") || body.length() > 200000)
            throw MailPolicy.bad("Subject or message is too long, or contains invalid headers.");
        if (id == null) {
            id = UUID.randomUUID();
            jdbc.sql("INSERT INTO mail.messages(id,owner_id,folder,sender,status,is_read) VALUES(:id,:u,'DRAFTS',:sender,'DRAFT',true)")
                .param("id", id).param("u", box.userId()).param("sender", box.email()).update();
        } else requireDraft(owned(id, true));
        jdbc.sql("UPDATE mail.messages SET recipients=:to,cc=:cc,bcc=:bcc,subject=:s,body=:b WHERE id=:id")
            .param("id", id).param("to", to).param("cc", cc).param("bcc", bcc).param("s", subject).param("b", body).update();
        return id;
    }
    @Transactional
    public void queue(UUID id) {
        if (domain.endsWith(".invalid")) throw MailPolicy.bad("Configure the company email domain before sending. You can save a draft now.");
        Item item = owned(id, true);
        if (Set.of("QUEUED", "SENT").contains(item.status())) return;
        requireDraft(item);
        LinkedHashSet<String> addresses = new LinkedHashSet<>(MailPolicy.addresses(item.recipients()));
        addresses.addAll(MailPolicy.addresses(item.cc()));
        addresses.addAll(MailPolicy.addresses(item.bcc()));
        if (addresses.isEmpty() || addresses.size() > 50) throw MailPolicy.bad("Choose between 1 and 50 recipients.");
        for (String address : addresses) {
            if (address.endsWith("@" + domain) && jdbc.sql("SELECT count(*) FROM mail.mailboxes WHERE email=:e").param("e", address).query(Long.class).single() == 0)
                throw MailPolicy.bad("No staff mailbox exists for " + address + ". Ask an administrator to provision it first.");
        }
        long recent = jdbc.sql("SELECT count(*) FROM mail.messages WHERE owner_id=:u AND status IN ('QUEUED','SENT','FAILED') AND created_at>now()-interval '1 hour'")
            .param("u", mine().userId()).query(Long.class).single();
        if (recent >= 100) throw new ResponseStatusException(TOO_MANY_REQUESTS, "Hourly sending limit reached.");
        for (String address : addresses) jdbc.sql("INSERT INTO mail.delivery_recipients(message_id,recipient) VALUES(:id,:e)")
            .param("id", id).param("e", address).update();
        jdbc.sql("UPDATE mail.messages SET folder='OUTBOX',status='QUEUED',sender=:sender,next_attempt_at=now() WHERE id=:id").param("sender", mine().email()).param("id", id).update();
    }
    @Transactional
    public UUID forward(UUID source, Draft draft) {
        owned(source, true);
        UUID id = draft(null, draft);
        jdbc.sql("INSERT INTO mail.attachments(id,message_id,filename,content_type,data) SELECT gen_random_uuid(),:new,filename,content_type,data FROM mail.attachments WHERE message_id=:old")
            .param("new", id).param("old", source).update();
        return id;
    }
    @Transactional
    public void change(UUID id, Change change) {
        Item item = owned(id, true);
        if ("QUEUED".equals(item.status())) throw MailPolicy.bad("Queued messages cannot be moved until delivery finishes.");
        String folder = change.folder() == null ? item.folder() : change.folder();
        if (!MailPolicy.FOLDERS.contains(folder) || Set.of("OUTBOX", "DRAFTS", "SENT").contains(folder) && !folder.equals(item.folder()) && !("DRAFT".equals(item.status()) && "DRAFTS".equals(folder)))
            throw MailPolicy.bad("Choose Inbox, Archive, Spam or Trash.");
        if ("DRAFT".equals(item.status()) && !Set.of("DRAFTS", "TRASH").contains(folder)) throw MailPolicy.bad("A draft can only be moved to Trash.");
        jdbc.sql("UPDATE mail.messages SET folder=:f,is_read=:r,starred=:s WHERE id=:id")
            .param("id", id).param("f", folder).param("r", change.isRead() == null ? item.isRead() : change.isRead())
            .param("s", change.starred() == null ? item.starred() : change.starred()).update();
    }
    @Transactional
    public void delete(UUID id) {
        Item item = owned(id, true);
        if (!"TRASH".equals(item.folder())) throw MailPolicy.bad("Move the message to Trash first.");
        jdbc.sql("DELETE FROM mail.messages WHERE id=:id").param("id", id).update();
    }
    @Transactional
    public FileInfo attach(UUID id, MultipartFile file) throws java.io.IOException {
        requireDraft(owned(id, true));
        long size = jdbc.sql("SELECT coalesce(sum(octet_length(data)),0) FROM mail.attachments WHERE message_id=:id")
            .param("id", id).query(Long.class).single();
        if (file.isEmpty() || size + file.getSize() > 10 * 1024 * 1024 || files(id).size() >= 10)
            throw MailPolicy.bad("Use at most 10 attachments totalling 10 MB.");
        UUID aid = UUID.randomUUID();
        String filename = Objects.toString(file.getOriginalFilename(), "attachment").replaceAll("[\\\\/\\r\\n\\p{Cntrl}]", "_");
        if (filename.length() > 200) filename = filename.substring(filename.length() - 200);
        jdbc.sql("INSERT INTO mail.attachments(id,message_id,filename,content_type,data) VALUES(:a,:id,:f,'application/octet-stream',:d)")
            .param("a", aid).param("id", id).param("f", filename).param("d", file.getBytes()).update();
        return new FileInfo(aid, filename, "application/octet-stream", (int) file.getSize());
    }
    @Transactional
    public void removeAttachment(UUID id, UUID attachment) {
        requireDraft(owned(id, true));
        jdbc.sql("DELETE FROM mail.attachments WHERE message_id=:id AND id=:a").param("id", id).param("a", attachment).update();
    }
    @Transactional
    public void retry(UUID id) {
        Item item = owned(id, true);
        if (!"FAILED".equals(item.status())) throw MailPolicy.bad("Only failed deliveries can be retried.");
        jdbc.sql("UPDATE mail.messages SET folder='OUTBOX',status='QUEUED',attempts=0,last_error=null,next_attempt_at=now() WHERE id=:id")
            .param("id", id).update();
    }
    public void preferences(Preferences value) {
        if (value.signature() == null || value.signature().length() > 4000) throw MailPolicy.bad("Signature must be at most 4,000 characters.");
        jdbc.sql("UPDATE mail.mailboxes SET signature=:s WHERE user_id=:u").param("s", value.signature()).param("u", mine().userId()).update();
    }
    /** The built-in mailboxes, without opening one for the person asking (staff in Microsoft 365 have none). */
    List<Mailbox> directoryRows() {
        return jdbc.sql("SELECT user_id,email,display_name,'' AS signature FROM mail.mailboxes ORDER BY display_name LIMIT 2000").query(Mailbox.class).list();
    }
    public List<Mailbox> directory() {
        mine();
        return jdbc.sql("SELECT user_id,email,display_name,'' AS signature FROM mail.mailboxes ORDER BY display_name LIMIT 2000").query(Mailbox.class).list();
    }
    @Transactional
    public void provision(Provision value) {
        // Called only by the settings administrator; ownership uses the immutable Keycloak subject, never an address supplied at login.
        if (value.userId() == null || value.userId().isBlank() || value.userId().length() > 200 || value.displayName() == null || value.displayName().isBlank() || value.displayName().length() > 200)
            throw MailPolicy.bad("Enter the staff Keycloak user ID and display name.");
        List<String> addresses = MailPolicy.addresses(value.email());
        if (addresses.size() != 1 || !addresses.getFirst().endsWith("@" + domain)) throw MailPolicy.bad("Use an address on " + domain + ".");
        String email = addresses.getFirst();
        if (jdbc.sql("SELECT count(*) FROM mail.messages WHERE owner_id=:u AND status='QUEUED'").param("u", value.userId()).query(Long.class).single() > 0)
            throw MailPolicy.bad("Wait for queued messages to finish before changing this mailbox address.");
        jdbc.sql("""
            INSERT INTO mail.mailboxes(user_id,email,display_name,automatic) VALUES(:u,:e,:n,false)
            ON CONFLICT(user_id) DO UPDATE SET email=excluded.email,display_name=excluded.display_name,automatic=false
            """).param("u", value.userId()).param("e", email).param("n", value.displayName()).update();
    }
    private void requireDraft(Item item) {
        if (!"DRAFTS".equals(item.folder()) || !"DRAFT".equals(item.status())) throw MailPolicy.bad("Only a draft can be edited or sent.");
    }
}
