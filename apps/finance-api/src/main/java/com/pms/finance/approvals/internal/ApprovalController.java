package com.pms.finance.approvals.internal;

import com.pms.finance.approvals.internal.ApprovalService.PolicyView;
import com.pms.finance.approvals.internal.ApprovalService.RequestView;
import com.pms.finance.platform.FinanceProperties;
import com.pms.finance.platform.PageResult;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Approvals")
@RestController
@RequestMapping("/api/v1/approvals")
@PreAuthorize("hasAuthority('PERM_FINANCE_VIEW') or hasAuthority('PERM_CREDIT_APPROVE')")
public class ApprovalController {

    private final ApprovalService service;
    private final boolean stepUpEnforced;

    public ApprovalController(ApprovalService service, FinanceProperties properties) {
        this.service = service;
        this.stepUpEnforced = properties.security().requireStepUp();
    }

    /** Requests say they need a second factor only when this installation enforces step-up. */
    private RequestView view(RequestView r) {
        return r.effective(stepUpEnforced);
    }

    @GetMapping
    public PageResult<RequestView> list(@RequestParam(required = false) String status,
                                        @RequestParam(required = false) String actionType,
                                        @RequestParam(defaultValue = "false") boolean mine,
                                        @RequestParam(defaultValue = "false") boolean awaitingMe,
                                        @RequestParam(required = false) Integer page,
                                        @RequestParam(required = false) Integer size) {
        PageResult<RequestView> p = service.list(status, actionType, mine, awaitingMe, page, size);
        return new PageResult<>(p.items().stream().map(this::view).toList(), p.page(), p.size(), p.total());
    }

    @GetMapping("/counts")
    public Map<String, Long> counts() {
        return service.counts();
    }

    @GetMapping("/{id}")
    public RequestView get(@PathVariable UUID id) {
        return view(service.get(id));
    }

    @PostMapping("/{id}/approve")
    public RequestView approve(@PathVariable UUID id, @RequestBody(required = false) Map<String, String> body) {
        return view(service.decide(id, true, body == null ? null : body.get("note")));
    }

    @PostMapping("/{id}/reject")
    public RequestView reject(@PathVariable UUID id, @RequestBody Map<String, String> body) {
        return view(service.decide(id, false, body.get("note")));
    }

    @PostMapping("/{id}/withdraw")
    public RequestView withdraw(@PathVariable UUID id, @RequestBody(required = false) Map<String, String> body) {
        return view(service.cancel(id, body == null ? null : body.get("reason")));
    }

    @GetMapping("/policies")
    public List<PolicyView> policies() {
        return service.policies();
    }

    @PostMapping("/policies")
    @PreAuthorize("hasAuthority('PERM_APPROVAL_POLICIES_EDIT')")
    public PolicyView createPolicy(@RequestBody PolicyView policy) {
        return service.savePolicy(null, policy);
    }

    @PutMapping("/policies/{id}")
    @PreAuthorize("hasAuthority('PERM_APPROVAL_POLICIES_EDIT')")
    public PolicyView updatePolicy(@PathVariable UUID id, @RequestBody PolicyView policy) {
        return service.savePolicy(id, policy);
    }
}
