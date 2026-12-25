// Safety concerns any plant worker can report, with a photo, and follow until the HSE office closes them.
package com.pms.finance.hse.internal;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@Tag(name = "HSE reports", description = "Safety concerns reported by plant staff")
@RestController
@RequestMapping("/api/v1/hse/reports")
@PreAuthorize("hasAuthority('PERM_SAFETY_REPORT')")
class HseReportController {

    private final Incidents incidents;
    private final HseFiles files;

    private final EmergencyContacts contacts;
    private final HrDirectory directory;

    HseReportController(Incidents incidents, HseFiles files, EmergencyContacts contacts, HrDirectory directory) {
        this.contacts = contacts;
        this.directory = directory;
        this.incidents = incidents;
        this.files = files;
    }

    @Operation(summary = "The reports I sent in the last six months")
    @GetMapping
    List<Incidents.IncidentView> hseMyReports() {
        return incidents.mine();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    Incidents.IncidentView hseSendReport(@RequestBody Incidents.IncidentInput in) {
        return incidents.report(in);
    }

    @Operation(summary = "Reports from the departments I head, for my review (the lab: the quality manager; plant departments: the operations"
            + " supervisor; offices: the HSE manager)")
    @GetMapping("/reviews")
    List<Incidents.IncidentView> reviews() {
        return incidents.forMyReview();
    }

    @GetMapping("/reviews/{id}")
    Map<String, Object> review(@PathVariable UUID id) {
        return incidents.forReview(id);
    }

    @Operation(summary = "The department head comments on a report from their department")
    @PostMapping("/reviews/{id}/comments")
    @ResponseStatus(HttpStatus.CREATED)
    Incidents.Comment reviewComment(@PathVariable UUID id, @RequestBody Comment in) {
        return incidents.comment(id, in == null ? null : in.body());
    }

    @Operation(summary = "The department head submits their review of the report; HSE does not wait for it")
    @PostMapping("/reviews/{id}/submit")
    Incidents.IncidentView submitReview(@PathVariable UUID id, @RequestBody Comment in) {
        return incidents.submitReview(id, in == null ? null : in.body());
    }

    record Comment(String body) {
    }

    @Operation(summary = "Find who it happened to: staff (HR), clients (customers) or visitors (HR's visitor log); names only, contacts stay with HSE")
    @GetMapping("/people")
    List<HrDirectory.Hit> people(@RequestParam String type, @RequestParam(required = false) String q) {
        return directory.search(type, q);
    }

    @Operation(summary = "Who to call in an emergency: the services and the plant's people")
    @GetMapping("/contacts")
    List<EmergencyContacts.ContactView> emergencyContacts() {
        return contacts.list();
    }

    @Operation(summary = "Lessons from incidents closed in the last year, shared with every plant worker")
    @GetMapping("/lessons")
    List<Incidents.Lesson> hseReportLessons() {
        return incidents.lessons();
    }

    @Operation(summary = "HSE actions owned by my department: the laboratory for lab staff, the plant departments for the operations supervisor")
    @PreAuthorize("hasAuthority('PERM_OPERATIONS_VIEW')")
    @GetMapping("/department-actions")
    List<Incidents.ActionView> hseDepartmentActions() {
        return incidents.departmentActions();
    }

    @PreAuthorize("hasAuthority('PERM_OPERATIONS_VIEW')")
    @PostMapping("/department-actions/{id}/done")
    Incidents.ActionView hseDepartmentActionDone(@PathVariable UUID id, @RequestBody HseController.Note in) {
        return incidents.completeAction(id, in == null ? null : in.note());
    }

    @Operation(summary = "Add evidence (a PDF or a photo of up to 5 MB) to an action my department owns")
    @PreAuthorize("hasAuthority('PERM_OPERATIONS_VIEW')")
    @PostMapping(path = "/department-actions/{id}/files", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    HseFiles.FileView hseDepartmentActionEvidence(@PathVariable UUID id, @RequestPart("file") MultipartFile file) {
        return files.uploadActionEvidence(id, file);
    }

    @Operation(summary = "Add a photo (JPG, PNG or WebP) or a PDF of up to 5 MB to one of my open reports")
    @PostMapping(path = "/{id}/files", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    HseFiles.FileView hseReportPhoto(@PathVariable UUID id, @RequestPart("file") MultipartFile file) {
        return files.uploadToOwnReport(id, file);
    }
}
