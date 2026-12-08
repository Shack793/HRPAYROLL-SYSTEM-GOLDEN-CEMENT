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

    @PostMapping("/outbox/{id}/retry")
    @PreAuthorize("hasAuthority('PERM_SETTINGS_EDIT')")
    public void retry(@PathVariable UUID id) {
        service.retry(id);
    }
}
