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
    private final BounceDesk bounces;
    private final MailHealth health;

    public NotificationController(NotificationService service, BounceDesk bounces, MailHealth health) {
        this.service = service;
        this.bounces = bounces;
        this.health = health;
    }

    @GetMapping("/outbox")
    public PageResult<OutboxItem> outbox(@RequestParam(required = false) String status,
                                         @RequestParam(required = false) String q,
                                         @RequestParam(required = false) String type,
                                         @RequestParam(required = false) String channel,
                                         @RequestParam(required = false) Integer page,
                                         @RequestParam(required = false) Integer size) {
        return service.outbox(blank(status), blank(q), blank(type), blank(channel), page, size);
    }

    @GetMapping("/outbox/counts")
    public java.util.Map<String, Long> outboxCounts() {
        return service.outboxCounts();
    }

    /** Is e-mail going out? Shown as a warning at the top of the page to the people who look after Settings. */
    @GetMapping("/health")
    @PreAuthorize("hasAnyAuthority('PERM_SETTINGS_EDIT', 'PERM_FINANCE_VIEW')")
    public MailHealth.Health health() {
        return health.health();
    }

    /** Addresses put aside because e-mail to them bounced. */
    @GetMapping("/bounced")
    public java.util.List<BounceDesk.Bounced> bounced() {
        return bounces.bounced();
    }

    /** Whether one address bounced: for the warning on a customer, supplier or staff record. */
    @GetMapping("/bounced/check")
    @PreAuthorize("hasAnyAuthority('PERM_FINANCE_VIEW', 'PERM_SALES_VIEW')")
    public org.springframework.http.ResponseEntity<BounceDesk.Bounced> bouncedCheck(@RequestParam String email) {
        return bounces.bounced(email).map(org.springframework.http.ResponseEntity::ok)
                .orElse(org.springframework.http.ResponseEntity.noContent().build());
    }

    public record Clear(String address) {
    }

    /** Allow e-mail to a bounced address again. */
    @PostMapping("/bounced/clear")
    @PreAuthorize("hasAnyAuthority('PERM_SETTINGS_EDIT', 'PERM_CUSTOMERS_EDIT')")
    public void clearBounced(@org.springframework.web.bind.annotation.RequestBody Clear clear) {
        if (clear == null || clear.address() == null || clear.address().isBlank()) {
            throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.BAD_REQUEST, "Give the address.");
        }
        bounces.clear(clear.address(), com.pms.finance.platform.security.CurrentUserProvider.current().label());
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.strip();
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
        service.retry(id, com.pms.finance.platform.security.CurrentUserProvider.current().label());
    }
}
