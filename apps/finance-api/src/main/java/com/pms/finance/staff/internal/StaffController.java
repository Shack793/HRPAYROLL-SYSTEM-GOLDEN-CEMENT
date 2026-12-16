package com.pms.finance.staff.internal;

import com.pms.finance.staff.internal.StaffService.CreateInput;
import com.pms.finance.staff.internal.StaffService.Created;
import com.pms.finance.staff.internal.StaffService.PasswordReset;
import com.pms.finance.staff.internal.StaffService.RoleInfo;
import com.pms.finance.staff.internal.StaffService.StaffDetail;
import com.pms.finance.staff.internal.StaffService.StaffMember;
import com.pms.finance.staff.internal.StaffService.UpdateInput;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Managing who can sign in. System and HR administrators. */
@RestController
@RequestMapping("/api/v1/staff")
@PreAuthorize("hasAuthority('PERM_STAFF_MANAGE')")
@Tag(name = "Staff", description = "Sign-ins for staff and customer portal users (Keycloak)")
class StaffController {

    private final StaffService staff;

    StaffController(StaffService staff) {
        this.staff = staff;
    }

    @Operation(summary = "Everyone who can sign in, with roles, status, second factor and sessions")
    @GetMapping
    List<StaffMember> list() {
        return staff.list();
    }

    @Operation(summary = "Access review: everyone with a sign-in, their roles and last sign-in (CSV)")
    @GetMapping(path = "/access-review", produces = "text/csv")
    org.springframework.http.ResponseEntity<String> accessReview() {
        String name = "access-review-" + java.time.LocalDate.now(java.time.ZoneId.of("Africa/Accra")) + ".csv";
        return org.springframework.http.ResponseEntity.ok()
                .header(org.springframework.http.HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + name + "\"")
                .contentType(org.springframework.http.MediaType.parseMediaType("text/csv; charset=utf-8"))
                .body("\uFEFF" + staff.accessReviewCsv());
    }

    @Operation(summary = "The roles that can be given, with what each allows")
    @GetMapping("/roles")
    List<RoleInfo> roles() {
        return staff.roles();
    }

    @GetMapping("/{id}")
    StaffDetail detail(@PathVariable String id) {
        return staff.detail(id);
    }

    @Operation(summary = "Create a sign-in. The temporary password is returned once and must be changed at first sign-in.")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    Created create(@RequestBody CreateInput in) {
        return staff.create(in);
    }

    @PatchMapping("/{id}")
    StaffMember update(@PathVariable String id, @RequestBody UpdateInput in) {
        return staff.update(id, in);
    }

    @Operation(summary = "Suspend: no sign-in until reactivated; current sessions end at once")
    @PostMapping("/{id}/suspend")
    StaffMember suspend(@PathVariable String id, @RequestBody Map<String, String> body) {
        return staff.suspend(id, body.get("reason"));
    }

    @PostMapping("/{id}/reactivate")
    StaffMember reactivate(@PathVariable String id) {
        return staff.reactivate(id);
    }

    @Operation(summary = "Delete the sign-in for good. The audit trail keeps what the person did.")
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@PathVariable String id, @RequestParam String confirm) {
        staff.delete(id, confirm);
    }

    @Operation(summary = "Set a new temporary password (returned once) and end their sessions")
    @PostMapping("/{id}/reset-password")
    PasswordReset resetPassword(@PathVariable String id) {
        return staff.resetPassword(id);
    }

    @Operation(summary = "Ask for something at next sign-in: UPDATE_PASSWORD, CONFIGURE_TOTP or UPDATE_PROFILE")
    @PostMapping("/{id}/require")
    StaffMember require(@PathVariable String id, @RequestBody Map<String, List<String>> body) {
        return staff.require(id, body.get("actions"));
    }

    @PostMapping("/{id}/unlock")
    StaffMember unlock(@PathVariable String id) {
        return staff.unlock(id);
    }

    @PostMapping("/{id}/sign-out")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void signOut(@PathVariable String id) {
        staff.signOut(id);
    }

    @Operation(summary = "Remove an authenticator app or security key, for example after a lost phone")
    @DeleteMapping("/{id}/credentials/{credentialId}")
    StaffMember removeCredential(@PathVariable String id, @PathVariable String credentialId) {
        return staff.removeCredential(id, credentialId);
    }
}
