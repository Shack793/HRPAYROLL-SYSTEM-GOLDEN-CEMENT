package com.pms.finance.notifications.internal;

import com.pms.finance.notifications.internal.NotificationService.OutboxItem;
import com.pms.finance.platform.PageResult;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Notifications")
@RestController
@RequestMapping("/api/v1/notifications")
@PreAuthorize("hasAuthority('PERM_FINANCE_VIEW')")
public class NotificationController {

    private final NotificationService service;

    public NotificationController(NotificationService service) {
        this.service = service;
    }

    @GetMapping("/outbox")
    public PageResult<OutboxItem> outbox(@RequestParam(required = false) String status,
                                         @RequestParam(required = false) Integer page,
                                         @RequestParam(required = false) Integer size) {
        return service.outbox(status == null || status.isBlank() ? null : status, page, size);
    }

    /** The designed e-mail as the recipient sees it (no scripts, no outside resources). */
    @GetMapping(value = "/outbox/{id}/html", produces = "text/html;charset=UTF-8")
    public org.springframework.http.ResponseEntity<String> html(@PathVariable UUID id) {
        return service.html(id).map(h -> org.springframework.http.ResponseEntity.ok()
                        .header("Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'; img-src data:")
                        .header("X-Content-Type-Options", "nosniff").body(h))
                .orElse(org.springframework.http.ResponseEntity.notFound().build());
    }

    @PostMapping("/outbox/{id}/retry")
    @PreAuthorize("hasAuthority('PERM_SETTINGS_EDIT')")
    public void retry(@PathVariable UUID id) {
        service.retry(id);
    }
}
