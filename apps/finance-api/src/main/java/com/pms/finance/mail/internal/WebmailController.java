package com.pms.finance.mail.internal;

import java.io.IOException;
import java.util.*;
import org.springframework.http.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/v1/mail")
@PreAuthorize("isAuthenticated()")
class WebmailController {
    private final WebmailService mail;
    WebmailController(WebmailService mail) { this.mail = mail; }
    @GetMapping("/summary") WebmailService.Summary summary() { return mail.summary(); }
    @GetMapping("/directory") List<WebmailService.Mailbox> directory() { return mail.directory(); }
    @GetMapping("/messages") List<WebmailService.Item> list(@RequestParam(defaultValue="INBOX") String folder,
        @RequestParam(defaultValue="") String q, @RequestParam(defaultValue="0") int page,
        @RequestParam(defaultValue="false") boolean starred) { return mail.list(folder, q, page, starred); }
    @GetMapping("/messages/{id}") WebmailService.Detail detail(@PathVariable UUID id) { return mail.detail(id); }
    @PostMapping("/drafts") Map<String, UUID> draft(@RequestBody WebmailService.Draft draft) { return Map.of("id", mail.draft(null, draft)); }
    @PutMapping("/drafts/{id}") Map<String, UUID> save(@PathVariable UUID id, @RequestBody WebmailService.Draft draft) { return Map.of("id", mail.draft(id, draft)); }
    @PostMapping("/messages/{id}/forward") Map<String, UUID> forward(@PathVariable UUID id, @RequestBody WebmailService.Draft draft) { return Map.of("id", mail.forward(id,draft)); }
    @PostMapping("/messages/{id}/send") void send(@PathVariable UUID id) { mail.queue(id); }
    @PostMapping("/messages/{id}/retry") void retry(@PathVariable UUID id) { mail.retry(id); }
    @PatchMapping("/messages/{id}") void change(@PathVariable UUID id, @RequestBody WebmailService.Change change) { mail.change(id, change); }
    @DeleteMapping("/messages/{id}") void delete(@PathVariable UUID id) { mail.delete(id); }
    @PostMapping("/drafts/{id}/attachments") WebmailService.FileInfo attach(@PathVariable UUID id, @RequestParam("file") MultipartFile file) throws IOException { return mail.attach(id,file); }
    @DeleteMapping("/drafts/{id}/attachments/{attachment}") void removeAttachment(@PathVariable UUID id, @PathVariable UUID attachment) { mail.removeAttachment(id,attachment); }
    @GetMapping("/messages/{id}/attachments/{attachment}") ResponseEntity<byte[]> download(@PathVariable UUID id, @PathVariable UUID attachment) {
        var file = mail.download(id,attachment);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .header("X-Content-Type-Options", "nosniff")
            .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(file.filename(),java.nio.charset.StandardCharsets.UTF_8).build().toString())
            .contentType(MediaType.APPLICATION_OCTET_STREAM).body(file.data());
    }
    @PutMapping("/preferences") void preferences(@RequestBody WebmailService.Preferences value) { mail.preferences(value); }
    @PostMapping("/mailboxes") @PreAuthorize("hasAuthority('PERM_SETTINGS_EDIT')")
    void provision(@RequestBody WebmailService.Provision value) { mail.provision(value); }
}
