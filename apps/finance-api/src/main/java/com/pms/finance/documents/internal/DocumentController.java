package com.pms.finance.documents.internal;

import com.pms.finance.documents.DocumentsApi.StoredDocument;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.platform.security.Permission;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Documents")
@RestController
public class DocumentController {

    private final DocumentService documents;
    private final DocumentReprints reprints;
    private final org.springframework.beans.factory.ObjectProvider<com.pms.finance.documents.DocumentsApi.AccessSource> accessSources;

    public DocumentController(DocumentService documents, DocumentReprints reprints,
                              org.springframework.beans.factory.ObjectProvider<com.pms.finance.documents.DocumentsApi.AccessSource> accessSources) {
        this.documents = documents;
        this.reprints = reprints;
        this.accessSources = accessSources;
    }

    @GetMapping("/api/v1/documents")
    @PreAuthorize("hasAuthority('PERM_FINANCE_VIEW')")
    public List<StoredDocument> forSubject(@RequestParam UUID subjectId) {
        List<StoredDocument> found = documents.forSubject(subjectId);
        found.forEach(doc -> accessSources.orderedStream().filter(s -> s.supports(doc.docType())).forEach(s -> s.requireRead(doc)));
        return found;
    }

    /** The PDF. Finance staff see any document; a portal customer only their own. */
    @GetMapping("/api/v1/documents/{id}/pdf")
    @PreAuthorize("hasAuthority('PERM_FINANCE_VIEW') or hasAuthority('PERM_PORTAL_SELF')")
    public ResponseEntity<byte[]> pdf(@PathVariable UUID id, @RequestParam(defaultValue = "false") boolean download) {
        StoredDocument doc = documents.get(id);
        accessSources.orderedStream().filter(s -> s.supports(doc.docType())).forEach(s -> s.requireRead(doc));
        CurrentUser user = CurrentUserProvider.current();
        if (!user.has(Permission.FINANCE_VIEW) && (user.customerId() == null || !user.customerId().equals(doc.customerId()))) {
            throw NotFoundException.of("Document", id);
        }
        if (!user.has(Permission.FINANCE_VIEW) && !user.has(Permission.PORTAL_ACCOUNT)
                && accessSources.orderedStream().noneMatch(s -> s.supports(doc.docType()))) {
            throw NotFoundException.of("Document", id);
        }
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION, (download ? ContentDisposition.attachment() : ContentDisposition.inline())
                        .filename(doc.docNo() + ".pdf").build().toString())
                .header("X-Content-SHA256", doc.sha256())
                .body(documents.content(id));
    }

    /**
     * Prints issued documents again in the current design, up to {@code limit} at a time (each a new version; the earlier
     * file stays for its fingerprint). Call again while {@code remaining} is above zero.
     */
    @org.springframework.web.bind.annotation.PostMapping("/api/v1/documents/reprint")
    @PreAuthorize("hasAuthority('PERM_SETTINGS_EDIT')")
    public DocumentReprints.Result reprint(@RequestParam(defaultValue = "200") int limit) {
        return reprints.run(Math.max(1, Math.min(limit, 1000)));
    }

    /** Public: the QR code on a printed document opens this (through the web app's /verify page). */
    @GetMapping("/api/v1/public/verify/{token}")
    public Map<String, Object> verify(@PathVariable String token) {
        if (!token.matches("[A-Za-z0-9_-]{24}|[a-f0-9]{32}")) {
            throw new NotFoundException("A document with this code");
        }
        return documents.verify(token);
    }
}
