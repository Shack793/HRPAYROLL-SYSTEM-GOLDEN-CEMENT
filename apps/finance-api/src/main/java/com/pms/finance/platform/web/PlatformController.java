package com.pms.finance.platform.web;

import com.pms.finance.platform.FinanceProperties;
import com.pms.finance.platform.PageResult;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.audit.AuditService.AuditEntry;
import com.pms.finance.platform.audit.AuditService.RequestEntry;
import com.pms.finance.platform.live.LiveHub;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.platform.security.Permission;
import com.pms.finance.platform.security.RoleGrants;
import com.pms.finance.platform.settings.SettingsService;
import com.pms.finance.platform.settings.SettingsService.SettingView;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@Tag(name = "Platform")
@RestController
@RequestMapping("/api/v1")
public class PlatformController {

    private final SettingsService settings;
    private final AuditService audit;
    private final LiveHub live;
    private final FinanceProperties properties;

    public PlatformController(SettingsService settings, AuditService audit, LiveHub live, FinanceProperties properties) {
        this.settings = settings;
        this.audit = audit;
        this.live = live;
        this.properties = properties;
    }

    /** Who the caller is and what they may do; the web app shapes its navigation from this. */
    @GetMapping("/me")
    public Me me() {
        CurrentUser u = CurrentUserProvider.current();
        return new Me(u.id(), u.username(), u.label(), u.email(), u.roles(),
                u.permissions().stream().map(Enum::name).sorted().toList(), u.customerId(), u.acr(),
                properties.baseCurrency(), properties.timeZone(), properties.security().requireMfa(),
                properties.security().requireStepUp());
    }

    @GetMapping("/settings")
    @PreAuthorize("hasAuthority('PERM_FINANCE_VIEW')")
    public List<SettingView> settings() {
        return settings.all();
    }

    @PutMapping("/settings/{key}")
    @PreAuthorize("hasAuthority('PERM_SETTINGS_EDIT')")
    public SettingView updateSetting(@PathVariable String key, @RequestBody Map<String, String> body) {
        return settings.update(key, body.get("value"));
    }

    @GetMapping("/security/roles")
    @PreAuthorize("hasAuthority('PERM_FINANCE_VIEW')")
    public Map<String, List<String>> roleMatrix() {
        Map<String, List<String>> out = new TreeMap<>();
        RoleGrants.matrix().forEach((role, perms) -> out.put(role, perms.stream().map(Permission::name).sorted().toList()));
        return out;
    }

    @GetMapping("/audit")
    @PreAuthorize("hasAuthority('PERM_AUDIT_VIEW')")
    public PageResult<AuditEntry> audit(@RequestParam(required = false) String entityType,
                                        @RequestParam(required = false) String entityId,
                                        @RequestParam(required = false) String actor,
                                        @RequestParam(required = false) String action,
                                        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                        @RequestParam(required = false) Integer page,
                                        @RequestParam(required = false) Integer size) {
        return audit.search(entityType, entityId, actor, action, from, to, page, size);
    }

    @GetMapping("/audit/verify")
    @PreAuthorize("hasAuthority('PERM_AUDIT_VIEW')")
    public Map<String, Object> verifyAudit() {
        return audit.verify();
    }

    @GetMapping("/audit/requests")
    @PreAuthorize("hasAuthority('PERM_AUDIT_VIEW')")
    public PageResult<RequestEntry> auditRequests(@RequestParam(required = false) String actor,
                                             @RequestParam(required = false) String method,
                                             @RequestParam(required = false) Integer status,
                                             @RequestParam(required = false) String path,
                                             @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                             @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                             @RequestParam(required = false) Integer page,
                                             @RequestParam(required = false) Integer size) {
        return audit.searchRequests(actor, method, status, path, from, to, page, size);
    }

    @GetMapping("/audit/{entityType}/{entityId}")
    @PreAuthorize("hasAuthority('PERM_AUDIT_VIEW')")
    public List<AuditEntry> history(@PathVariable String entityType, @PathVariable String entityId) {
        return audit.forEntity(entityType, entityId);
    }

    /**
     * Live updates (Server-Sent Events) for everyone signed in: finance screens get the command centre's events, and each
     * person their own messages. Not for other systems' service accounts.
     */
    @GetMapping(path = "/live/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @PreAuthorize("isAuthenticated()")
    public SseEmitter stream() {
        CurrentUser user = CurrentUserProvider.current();
        if (user.service() || user.isSystem()) {
            throw new AccessDeniedException("Live updates are for people signed in.");
        }
        return live.subscribe(user);
    }

    public record Me(String id, String username, String name, String email, Set<String> roles,
                     List<String> permissions, UUID customerId, String acr, String currency, String timeZone,
                     boolean mfaRequired, boolean stepUpEnforced) {
    }
}
