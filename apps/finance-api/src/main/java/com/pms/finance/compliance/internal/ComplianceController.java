// Corporate affairs and compliance endpoints: the dashboard, requests through approval and evidence, pillar approvers and the licence register.
package com.pms.finance.compliance.internal;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@Tag(name = "Corporate affairs", description = "Corporate affairs and compliance")
@RestController
@RequestMapping("/api/v1/compliance")
@PreAuthorize("hasAuthority('PERM_COMPLIANCE_VIEW')")
class ComplianceController {

    private final Requests requests;
    private final Licences licences;
    private final CorporateDashboard dashboard;

    ComplianceController(Requests requests, Licences licences, CorporateDashboard dashboard) {
        this.requests = requests;
        this.licences = licences;
        this.dashboard = dashboard;
    }

    record Note(String note) {
    }

    record Reason(String reason) {
    }

    record Approver(String approverId) {
    }

    record Active(boolean active) {
    }

    @Operation(summary = "The sidebar count: requests waiting for my signature, and my requests returned or waiting for evidence")
    @GetMapping("/summary")
    Map<String, Object> complianceSummary() {
        return dashboard.summary();
    }

    @Operation(summary = "Progress by pillar for a quarter (cycle like 2026-Q4; the current one by default), open work and licences due")
    @GetMapping("/overview")
    Map<String, Object> complianceOverview(@RequestParam(required = false) String cycle) {
        return dashboard.overview(cycle);
    }

    @Operation(summary = "The choices the forms offer, and who can own or sign requests")
    @GetMapping("/options")
    Map<String, Object> complianceOptions() {
        Map<String, Object> out = new LinkedHashMap<>();
        java.time.LocalDate[] cycle = dashboard.range(null);
        out.put("pillars", dashboard.pillars(cycle[0], cycle[1]));
        out.put("triggers", Requests.TRIGGERS);
        out.put("evidenceKinds", Requests.EVIDENCE_KINDS);
        out.put("stepPct", CorporateDashboard.STEP_PCT);
        out.put("owners", requests.owners());
        out.put("approvers", requests.approvers());
        return out;
    }

    @GetMapping("/requests")
    List<Requests.ComplianceRequestView> complianceList(@RequestParam(required = false) String filter, @RequestParam(required = false) String pillar) {
        return requests.list(filter, pillar);
    }

    @GetMapping("/requests/{id}")
    Map<String, Object> complianceDetail(@PathVariable UUID id) {
        return requests.detail(id);
    }

    @PostMapping("/requests")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('PERM_COMPLIANCE_MANAGE')")
    Requests.ComplianceRequestView complianceCreate(@RequestBody Requests.ComplianceRequestInput in) {
        return requests.create(in);
    }

    @PatchMapping("/requests/{id}")
    @PreAuthorize("hasAuthority('PERM_COMPLIANCE_MANAGE')")
    Requests.ComplianceRequestView complianceChange(@PathVariable UUID id, @RequestBody Requests.ComplianceRequestInput in) {
        return requests.change(id, in);
    }

    @PostMapping("/requests/{id}/resubmit")
    @PreAuthorize("hasAuthority('PERM_COMPLIANCE_MANAGE')")
    Requests.ComplianceRequestView complianceResubmit(@PathVariable UUID id) {
        return requests.resubmit(id);
    }

    @Operation(summary = "The pillar approver signs the request; never their own")
    @PostMapping("/requests/{id}/approve")
    @PreAuthorize("hasAuthority('PERM_COMPLIANCE_APPROVE')")
    Requests.ComplianceRequestView complianceApprove(@PathVariable UUID id, @RequestBody(required = false) Note in) {
        return requests.approve(id, in == null ? null : in.note());
    }

    @PostMapping("/requests/{id}/return")
    @PreAuthorize("hasAuthority('PERM_COMPLIANCE_APPROVE')")
    Requests.ComplianceRequestView complianceReturnToOwner(@PathVariable UUID id, @RequestBody Reason in) {
        return requests.returnToOwner(id, in == null ? null : in.reason());
    }

    @Operation(summary = "The owner carried out the task; it completes once evidence is filed")
    @PostMapping("/requests/{id}/action-done")
    @PreAuthorize("hasAuthority('PERM_COMPLIANCE_MANAGE')")
    Requests.ComplianceRequestView complianceActionDone(@PathVariable UUID id, @RequestBody Note in) {
        return requests.actionDone(id, in == null ? null : in.note());
    }

    @Operation(summary = "File evidence (minutes, photos, receipts, letters or reports): a PDF or photo of up to 5 MB")
    @PostMapping(path = "/requests/{id}/evidence", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('PERM_COMPLIANCE_MANAGE')")
    Requests.EvidenceView complianceEvidence(@PathVariable UUID id, @RequestParam(required = false) String kind, @RequestPart("file") MultipartFile file) {
        return requests.addEvidence(id, kind, file);
    }

    @GetMapping("/evidence/{id}")
    ResponseEntity<byte[]> complianceDownload(@PathVariable UUID id) {
        return requests.download(id);
    }

    @PostMapping("/requests/{id}/cancel")
    @PreAuthorize("hasAnyAuthority('PERM_COMPLIANCE_MANAGE', 'PERM_COMPLIANCE_APPROVE')")
    Requests.ComplianceRequestView complianceCancel(@PathVariable UUID id, @RequestBody Reason in) {
        return requests.cancel(id, in == null ? null : in.reason());
    }

    @Operation(summary = "Set who signs requests for a pillar by default (the head of corporate affairs)")
    @PutMapping("/pillars/{pillar}")
    @PreAuthorize("hasAuthority('PERM_COMPLIANCE_MANAGE') and hasAuthority('PERM_COMPLIANCE_APPROVE')")
    CorporateDashboard.PillarView complianceSetApprover(@PathVariable String pillar, @RequestBody Approver in) {
        return dashboard.setApprover(pillar, in == null ? null : in.approverId());
    }

    @GetMapping("/licences")
    List<Licences.LicenceView> complianceLicences(@RequestParam(required = false) Boolean all) {
        return licences.list(Boolean.TRUE.equals(all));
    }

    @PostMapping("/licences")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('PERM_COMPLIANCE_MANAGE')")
    Licences.LicenceView complianceAddLicence(@RequestBody Licences.LicenceInput in) {
        return licences.add(in);
    }

    @PatchMapping("/licences/{id}")
    @PreAuthorize("hasAuthority('PERM_COMPLIANCE_MANAGE')")
    Licences.LicenceView complianceChangeLicence(@PathVariable UUID id, @RequestBody Licences.LicenceInput in) {
        return licences.change(id, in);
    }

    @PostMapping("/licences/{id}/active")
    @PreAuthorize("hasAuthority('PERM_COMPLIANCE_MANAGE')")
    Licences.LicenceView complianceSetActive(@PathVariable UUID id, @RequestBody Active in) {
        return licences.setActive(id, in != null && in.active());
    }
}
