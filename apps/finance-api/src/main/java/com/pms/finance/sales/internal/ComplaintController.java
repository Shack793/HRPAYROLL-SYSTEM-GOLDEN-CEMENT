package com.pms.finance.sales.internal;

import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Anonymous complaints: sent from the portal, read by the sales manager and the executive. */
@Tag(name = "Complaints")
@RestController
public class ComplaintController {

    private final Complaints complaints;

    public ComplaintController(Complaints complaints) {
        this.complaints = complaints;
    }

    @PostMapping(Complaints.SEND_PATH)
    @PreAuthorize("hasAuthority('PERM_PORTAL_SELF')")
    public Complaints.Followup send(@RequestBody Complaints.ComplaintInput in) {
        return complaints.send(in);
    }

    @GetMapping("/api/v1/portal/complaints/{reference}")
    @PreAuthorize("hasAuthority('PERM_PORTAL_SELF')")
    public Complaints.Followup followup(@PathVariable String reference) {
        return complaints.followup(reference);
    }

    @GetMapping("/api/v1/sales/complaints")
    @PreAuthorize("hasAnyAuthority('PERM_SALES_APPROVE','PERM_EXECUTIVE_VIEW')")
    public List<Complaints.ComplaintView> list(@RequestParam(required = false) String status) {
        return complaints.list(status);
    }

    @GetMapping("/api/v1/sales/complaints/unread")
    @PreAuthorize("hasAnyAuthority('PERM_SALES_APPROVE','PERM_EXECUTIVE_VIEW')")
    public Map<String, Long> unread() {
        return Map.of("unread", complaints.unread());
    }

    @PostMapping("/api/v1/sales/complaints/{id}")
    @PreAuthorize("hasAnyAuthority('PERM_SALES_APPROVE','PERM_EXECUTIVE_VIEW')")
    public Complaints.ComplaintView handle(@PathVariable UUID id, @RequestBody Complaints.ReplyInput in) {
        return complaints.handle(id, in);
    }
}
