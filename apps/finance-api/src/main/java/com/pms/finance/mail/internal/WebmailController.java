package com.pms.finance.mail.internal;

import java.io.IOException;
import java.util.*;
import org.springframework.http.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

/**
 * My MailBox. Every call names a mailbox ({@code mailbox}: {@code me}, or a shared one such as {@code accounts}); staff
 * whose own mailbox is in Microsoft 365, and the shared mailboxes, are served live from 365, everyone else from the
 * built-in mailbox. The screens are the same either way.
 */
@RestController
@RequestMapping("/api/v1/mail")
@PreAuthorize("isAuthenticated()")
class WebmailController {
    private final WebmailService mail;
    private final M365Webmail m365;
    WebmailController(WebmailService mail, M365Webmail m365) { this.mail = mail; this.m365 = m365; }

    @GetMapping("/summary") Object summary(@RequestParam(defaultValue = "me") String mailbox) {
        if (m365.serves(mailbox)) return m365.summary(mailbox);
        own(mailbox);
        WebmailService.Summary s = mail.summary();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("mailbox", s.mailbox());
        out.put("folders", s.folders());
        out.put("unread", s.unread());
        out.put("deliveryEnabled", s.deliveryEnabled());
        out.put("domainConfigured", s.domainConfigured());
        out.put("provider", "STAFF");
        out.put("current", M365Webmail.ME);
        List<M365Webmail.Choice> choices = new ArrayList<>(m365.choices());
        choices.set(0, new M365Webmail.Choice(M365Webmail.ME, s.mailbox().email(), s.mailbox().displayName(), false));
        out.put("mailboxes", choices);
        return out;
    }
    /** The unread count of one's own inbox: for the menu's badge and the new-mail sound. */
    @GetMapping("/unread") Map<String, Long> unread() {
        if (m365.serves(M365Webmail.ME)) return Map.of("unread", m365.unread(M365Webmail.ME));
        return Map.of("unread", mail.summary().unread());
    }
    @GetMapping("/directory") List<WebmailService.Mailbox> directory(@RequestParam(defaultValue = "me") String mailbox) {
        return m365.serves(mailbox) || m365.serves(M365Webmail.ME) ? m365.directory() : mail.directory();
    }
    @GetMapping("/messages") Object list(@RequestParam(defaultValue = "me") String mailbox, @RequestParam(defaultValue="INBOX") String folder,
        @RequestParam(defaultValue="") String q, @RequestParam(defaultValue="0") int page,
        @RequestParam(defaultValue="false") boolean starred) {
        if (m365.serves(mailbox)) return m365.list(mailbox, folder, q, page, starred);
        own(mailbox);
        return mail.list(folder, q, page, starred);
    }
    @GetMapping("/messages/{id}") Object detail(@RequestParam(defaultValue = "me") String mailbox, @PathVariable String id) {
        if (m365.serves(mailbox)) return m365.detail(mailbox, id);
        own(mailbox);
        return mail.detail(uuid(id));
    }
    @PostMapping("/drafts") Map<String, Object> draft(@RequestParam(defaultValue = "me") String mailbox, @RequestBody WebmailService.Draft draft) {
        if (m365.serves(mailbox)) return Map.of("id", m365.draft(mailbox, null, draft));
        own(mailbox);
        return Map.of("id", mail.draft(null, draft));
    }
    @PutMapping("/drafts/{id}") Map<String, Object> save(@RequestParam(defaultValue = "me") String mailbox, @PathVariable String id, @RequestBody WebmailService.Draft draft) {
        if (m365.serves(mailbox)) return Map.of("id", m365.draft(mailbox, id, draft));
        own(mailbox);
        return Map.of("id", mail.draft(uuid(id), draft));
    }
    @PostMapping("/messages/{id}/forward") Map<String, Object> forward(@RequestParam(defaultValue = "me") String mailbox, @PathVariable String id, @RequestBody WebmailService.Draft draft) {
        if (m365.serves(mailbox)) return Map.of("id", m365.forward(mailbox, id, draft));
        own(mailbox);
        return Map.of("id", mail.forward(uuid(id), draft));
    }
    @PostMapping("/messages/{id}/send") void send(@RequestParam(defaultValue = "me") String mailbox, @PathVariable String id) {
        if (m365.serves(mailbox)) { m365.send(mailbox, id); return; }
        own(mailbox);
        mail.queue(uuid(id));
    }
    @PostMapping("/messages/{id}/retry") void retry(@RequestParam(defaultValue = "me") String mailbox, @PathVariable String id) {
        if (m365.serves(mailbox)) throw MailPolicy.bad("Microsoft 365 sends straight away: there's nothing to retry.");
        own(mailbox);
        mail.retry(uuid(id));
    }
    @PatchMapping("/messages/{id}") void change(@RequestParam(defaultValue = "me") String mailbox, @PathVariable String id, @RequestBody WebmailService.Change change) {
        if (m365.serves(mailbox)) { m365.change(mailbox, id, change); return; }
        own(mailbox);
        mail.change(uuid(id), change);
    }
    @DeleteMapping("/messages/{id}") void delete(@RequestParam(defaultValue = "me") String mailbox, @PathVariable String id) {
        if (m365.serves(mailbox)) { m365.delete(mailbox, id); return; }
        own(mailbox);
        mail.delete(uuid(id));
    }
    @PostMapping("/drafts/{id}/attachments") Object attach(@RequestParam(defaultValue = "me") String mailbox, @PathVariable String id, @RequestParam("file") MultipartFile file) throws IOException {
        if (m365.serves(mailbox)) return m365.attach(mailbox, id, file);
        own(mailbox);
        return mail.attach(uuid(id), file);
    }
    @DeleteMapping("/drafts/{id}/attachments/{attachment}") void removeAttachment(@RequestParam(defaultValue = "me") String mailbox, @PathVariable String id, @PathVariable String attachment) {
        if (m365.serves(mailbox)) { m365.removeAttachment(mailbox, id, attachment); return; }
        own(mailbox);
        mail.removeAttachment(uuid(id), uuid(attachment));
    }
    @GetMapping("/messages/{id}/attachments/{attachment}") ResponseEntity<byte[]> download(@RequestParam(defaultValue = "me") String mailbox, @PathVariable String id, @PathVariable String attachment) {
        WebmailService.FileData file;
        if (m365.serves(mailbox)) file = m365.download(mailbox, id, attachment);
        else { own(mailbox); file = mail.download(uuid(id), uuid(attachment)); }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .header("X-Content-Type-Options", "nosniff")
            .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(file.filename(),java.nio.charset.StandardCharsets.UTF_8).build().toString())
            .contentType(MediaType.APPLICATION_OCTET_STREAM).body(file.data());
    }
    @PutMapping("/preferences") void preferences(@RequestBody WebmailService.Preferences value) {
        if (m365.serves(M365Webmail.ME)) { m365.preferences(value); return; }
        mail.preferences(value);
    }
    @PostMapping("/mailboxes") @PreAuthorize("hasAuthority('PERM_SETTINGS_EDIT')")
    void provision(@RequestBody WebmailService.Provision value) { mail.provision(value); }

    /** The built-in mailbox has no shared mailboxes: only one's own. */
    private static void own(String mailbox) {
        if (!M365Webmail.ME.equals(M365Webmail.normal(mailbox)))
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Shared mailboxes need Microsoft 365.");
    }
    private static UUID uuid(String id) {
        try { return UUID.fromString(id); }
        catch (IllegalArgumentException e) { throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Message not found."); }
    }
}
