// HSE endpoints: the dashboard and KPI tracker, incidents, actions, hazards, permits to work, inspections, environment, training, legal and document registers, and files.
package com.pms.finance.hse.internal;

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
import org.springframework.web.bind.annotation.DeleteMapping;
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

@Tag(name = "HSE", description = "Health, safety and environment")
@RestController
@RequestMapping("/api/v1/hse")
@PreAuthorize("hasAuthority('PERM_HSE_VIEW')")
class HseController {

    private final Incidents incidents;
    private final Permits permits;
    private final Registers registers;
    private final Monitoring monitoring;
    private final HseFiles files;
    private final HseDashboard dashboard;

    private final DocumentRegister documents;
    private final HseKpis kpis;
    private final EmergencyContacts contacts;

    HseController(Incidents incidents, Permits permits, Registers registers, Monitoring monitoring, HseFiles files, HseDashboard dashboard,
                  DocumentRegister documents, HseKpis kpis, EmergencyContacts contacts) {
        this.documents = documents;
        this.kpis = kpis;
        this.contacts = contacts;
        this.incidents = incidents;
        this.permits = permits;
        this.registers = registers;
        this.monitoring = monitoring;
        this.files = files;
        this.dashboard = dashboard;
    }

    record Note(String note) {
    }

    record Reason(String reason) {
    }

    @Operation(summary = "The sidebar count: staff reports to review and permits waiting for a decision")
    @GetMapping("/summary")
    Map<String, Object> hseSummary() {
        return dashboard.summary();
    }

    @Operation(summary = "Safety rates, open work and what needs attention")
    @GetMapping("/overview")
    Map<String, Object> hseOverview() {
        return dashboard.overview();
    }

    @Operation(summary = "The choices the forms offer")
    @GetMapping("/options")
    Map<String, Object> hseOptions() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("incidentKinds", Incidents.KINDS);
        out.put("staffKinds", Incidents.STAFF_KINDS);
        out.put("seriousKinds", Incidents.SERIOUS);
        out.put("injuryKinds", Incidents.INJURIES);
        out.put("reportableKinds", Incidents.REPORTABLE);
        out.put("departments", HseEscalation.DEPARTMENTS);
        out.put("potentials", Incidents.POTENTIALS);
        out.put("priorities", Incidents.PRIORITIES);
        out.put("personTypes", Incidents.PEOPLE);
        out.put("permitKinds", Permits.KINDS);
        out.put("controlLevels", Registers.CONTROL_LEVELS);
        out.put("riskAspects", Registers.ASPECTS);
        out.put("riskOccasions", Registers.OCCASIONS);
        out.put("checklists", Registers.CHECKLISTS);
        out.put("trainingKinds", Monitoring.TRAINING_KINDS);
        out.put("standardStatuses", Monitoring.STANDARD_STATUSES);
        return out;
    }

    @GetMapping("/incidents")
    List<Incidents.IncidentView> hseIncidents(@RequestParam(required = false) String status, @RequestParam(required = false) String kind,
                                           @RequestParam(required = false) Integer days) {
        return incidents.list(status, kind, days);
    }

    @GetMapping("/incidents/{id}")
    Map<String, Object> hseIncident(@PathVariable UUID id) {
        Map<String, Object> out = incidents.detail(id);
        out.put("files", files.files(id));
        return out;
    }

    @PostMapping("/incidents")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('PERM_HSE_MANAGE')")
    Incidents.IncidentView hseRecord(@RequestBody Incidents.IncidentInput in) {
        return incidents.record(in);
    }

    @PatchMapping("/incidents/{id}")
    @PreAuthorize("hasAuthority('PERM_HSE_MANAGE')")
    Incidents.IncidentView hseChange(@PathVariable UUID id, @RequestBody Incidents.IncidentInput in) {
        return incidents.change(id, in);
    }

    @PostMapping("/incidents/{id}/investigate")
    @PreAuthorize("hasAuthority('PERM_HSE_MANAGE')")
    Incidents.IncidentView hseInvestigate(@PathVariable UUID id) {
        return incidents.investigate(id);
    }

    @Operation(summary = "Stop the work at the scene until the controls are in place; HSE staff or the operations supervisor")
    @PostMapping("/incidents/{id}/stop-work")
    @PreAuthorize("hasAnyAuthority('PERM_HSE_MANAGE', 'PERM_OPERATIONS_APPROVE')")
    Incidents.IncidentView hseStopWork(@PathVariable UUID id, @RequestBody Note in) {
        return incidents.stopWork(id, in == null ? null : in.note());
    }

    @Operation(summary = "Let stopped work restart, naming the controls now in place; the HSE manager only")
    @PostMapping("/incidents/{id}/resume-work")
    @PreAuthorize("hasAuthority('PERM_HSE_APPROVE')")
    Incidents.IncidentView hseResumeWork(@PathVariable UUID id, @RequestBody Note in) {
        return incidents.resumeWork(id, in == null ? null : in.note());
    }

    @Operation(summary = "Record the statutory notice: which authority was told, when, and its reference")
    @PostMapping("/incidents/{id}/authority")
    @PreAuthorize("hasAuthority('PERM_HSE_MANAGE')")
    Incidents.IncidentView hseNotifyAuthority(@PathVariable UUID id, @RequestBody Incidents.AuthorityInput in) {
        return incidents.notifyAuthority(id, in);
    }

    @Operation(summary = "Lessons from incidents closed in the last year")
    @GetMapping("/lessons")
    List<Incidents.Lesson> hseLessons() {
        return incidents.lessons();
    }

    @Operation(summary = "Close an incident; one with consequences or high potential needs the HSE manager, a root cause and lessons, and every action checked")
    @PostMapping("/incidents/{id}/close")
    @PreAuthorize("hasAuthority('PERM_HSE_MANAGE')")
    Incidents.IncidentView hseClose(@PathVariable UUID id, @RequestBody Incidents.CloseInput in) {
        return incidents.close(id, in);
    }

    @GetMapping("/actions")
    List<Incidents.ActionView> hseActions(@RequestParam(required = false) String status) {
        return incidents.actions(status);
    }

    @PostMapping("/actions")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('PERM_HSE_MANAGE')")
    Incidents.ActionView hseAddAction(@RequestBody Incidents.ActionInput in) {
        return incidents.addAction(in);
    }

    @PostMapping("/actions/{id}/done")
    @PreAuthorize("hasAuthority('PERM_HSE_MANAGE')")
    Incidents.ActionView hseActionDone(@PathVariable UUID id, @RequestBody Note in) {
        return incidents.completeAction(id, in == null ? null : in.note());
    }

    @Operation(summary = "Check that a done action worked: effective closes it, not effective sends it back with a new due date")
    @PostMapping("/actions/{id}/verify")
    @PreAuthorize("hasAuthority('PERM_HSE_MANAGE')")
    Incidents.ActionView hseVerifyAction(@PathVariable UUID id, @RequestBody Incidents.VerifyInput in) {
        return incidents.verifyAction(id, in);
    }

    @PostMapping("/actions/{id}/cancel")
    @PreAuthorize("hasAuthority('PERM_HSE_MANAGE')")
    Incidents.ActionView hseActionCancel(@PathVariable UUID id, @RequestBody Reason in) {
        return incidents.cancelAction(id, in == null ? null : in.reason());
    }

    @GetMapping("/risks")
    List<Registers.RiskView> hseRisks(@RequestParam(required = false) String status) {
        return registers.risks(status);
    }

    @GetMapping("/risks/{id}")
    Map<String, Object> hseRisk(@PathVariable UUID id) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("risk", registers.getRisk(id));
        out.put("actions", incidents.actionsFor(id));
        return out;
    }

    @PostMapping("/risks")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('PERM_HSE_MANAGE')")
    Registers.RiskView hseAddRisk(@RequestBody Registers.RiskInput in) {
        return registers.addRisk(in);
    }

    @PatchMapping("/risks/{id}")
    @PreAuthorize("hasAuthority('PERM_HSE_MANAGE')")
    Registers.RiskView hseChangeRisk(@PathVariable UUID id, @RequestBody Registers.RiskInput in) {
        return registers.changeRisk(id, in);
    }

    @PostMapping("/risks/{id}/retire")
    @PreAuthorize("hasAuthority('PERM_HSE_MANAGE')")
    Registers.RiskView hseRetireRisk(@PathVariable UUID id, @RequestBody Reason in) {
        return registers.retireRisk(id, in == null ? null : in.reason());
    }

    @GetMapping("/permits")
    List<Permits.PermitView> hsePermits(@RequestParam(required = false) String status) {
        return permits.list(status);
    }

    @GetMapping("/permits/{id}")
    Map<String, Object> hsePermit(@PathVariable UUID id) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("permit", permits.get(id));
        out.put("files", files.files(id));
        return out;
    }

    @PostMapping("/permits")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('PERM_HSE_MANAGE')")
    Permits.PermitView hseRequestPermit(@RequestBody Permits.PermitInput in) {
        return permits.request(in);
    }

    @PostMapping("/permits/{id}/approve")
    @PreAuthorize("hasAuthority('PERM_HSE_APPROVE')")
    Permits.PermitView hseApprovePermit(@PathVariable UUID id, @RequestBody(required = false) Permits.PermitDecisionInput in) {
        return permits.approve(id, in);
    }

    @PostMapping("/permits/{id}/reject")
    @PreAuthorize("hasAuthority('PERM_HSE_APPROVE')")
    Permits.PermitView hseRejectPermit(@PathVariable UUID id, @RequestBody Permits.PermitDecisionInput in) {
        return permits.reject(id, in);
    }

    @PostMapping("/permits/{id}/close")
    @PreAuthorize("hasAuthority('PERM_HSE_MANAGE')")
    Permits.PermitView hseClosePermit(@PathVariable UUID id, @RequestBody Note in) {
        return permits.close(id, in == null ? null : in.note());
    }

    @PostMapping("/permits/{id}/cancel")
    @PreAuthorize("hasAuthority('PERM_HSE_MANAGE')")
    Permits.PermitView hseCancelPermit(@PathVariable UUID id, @RequestBody Reason in) {
        return permits.cancel(id, in == null ? null : in.reason());
    }

    @GetMapping("/inspections")
    List<Registers.InspectionView> hseInspections(@RequestParam(required = false) Integer days) {
        return registers.inspections(days);
    }

    @GetMapping("/inspections/{id}")
    Map<String, Object> hseInspection(@PathVariable UUID id) {
        Map<String, Object> out = registers.inspectionDetail(id);
        out.put("actions", incidents.actionsFor(id));
        out.put("files", files.files(id));
        return out;
    }

    @PostMapping("/inspections")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('PERM_HSE_MANAGE')")
    Registers.InspectionView hseInspect(@RequestBody Registers.InspectionInput in) {
        return registers.inspect(in);
    }

    @GetMapping("/limits")
    List<Monitoring.LimitView> hseLimits() {
        return monitoring.limits();
    }

    @PutMapping("/limits/{parameter}")
    @PreAuthorize("hasAuthority('PERM_HSE_APPROVE')")
    Monitoring.LimitView hseSetLimit(@PathVariable String parameter, @RequestBody Monitoring.EnvLimitInput in) {
        return monitoring.setLimit(parameter, in);
    }

    @GetMapping("/readings")
    List<Monitoring.ReadingView> hseReadings(@RequestParam(required = false) String parameter, @RequestParam(required = false) Integer days) {
        return monitoring.readings(parameter, days);
    }

    @PostMapping("/readings")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('PERM_HSE_MANAGE')")
    Monitoring.ReadingView hseAddReading(@RequestBody Monitoring.ReadingInput in) {
        return monitoring.addReading(in);
    }

    @GetMapping("/trainings")
    List<Monitoring.TrainingView> hseTrainings(@RequestParam(required = false) Integer days) {
        return monitoring.trainings(days);
    }

    @PostMapping("/trainings")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('PERM_HSE_MANAGE')")
    Monitoring.TrainingView hseAddTraining(@RequestBody Monitoring.TrainingInput in) {
        return monitoring.addTraining(in);
    }

    @GetMapping("/standards")
    List<Monitoring.StandardView> hseStandards() {
        return monitoring.standards();
    }

    @PostMapping("/standards")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('PERM_HSE_MANAGE')")
    Monitoring.StandardView hseAddStandard(@RequestBody Monitoring.StandardInput in) {
        return monitoring.addStandard(in);
    }

    @PatchMapping("/standards/{id}")
    @PreAuthorize("hasAuthority('PERM_HSE_MANAGE')")
    Monitoring.StandardView hseAssessStandard(@PathVariable UUID id, @RequestBody Monitoring.StandardInput in) {
        return monitoring.assess(id, in);
    }

    @PostMapping("/standards/{id}/remove")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAuthority('PERM_HSE_MANAGE')")
    void hseRemoveStandard(@PathVariable UUID id, @RequestBody Reason in) {
        monitoring.removeStandard(id, in == null ? null : in.reason());
    }

    @GetMapping("/hours")
    List<Monitoring.HoursView> hseHours() {
        return monitoring.hours();
    }

    @PutMapping("/hours")
    @PreAuthorize("hasAuthority('PERM_HSE_MANAGE')")
    Monitoring.HoursView hseSetHours(@RequestBody Monitoring.HoursInput in) {
        return monitoring.setHours(in);
    }

    @Operation(summary = "The document register: policies, procedures and plans with their review cycle and next review (status DUE: overdue, soon or never)")
    @GetMapping("/documents")
    List<DocumentRegister.DocumentView> hseDocuments(@RequestParam(required = false) String category, @RequestParam(required = false) String status,
                                                     @RequestParam(defaultValue = "false") boolean all) {
        return documents.list(category, status, all);
    }

    @Operation(summary = "The document register as an Excel sheet laid out like the paper register")
    @GetMapping("/documents/export")
    ResponseEntity<byte[]> hseDocumentsExcel() {
        return documents.excel().response();
    }

    @GetMapping("/documents/{id}")
    Map<String, Object> hseDocument(@PathVariable UUID id) {
        Map<String, Object> out = new LinkedHashMap<>();
        DocumentRegister.DocumentDetail d = documents.detail(id);
        out.put("document", d.document());
        out.put("reviews", d.reviews());
        out.put("files", files.files(id));
        return out;
    }

    @PostMapping("/documents")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('PERM_HSE_MANAGE')")
    DocumentRegister.DocumentView hseAddDocument(@RequestBody DocumentRegister.DocumentInput in) {
        return documents.save(null, in);
    }

    @PutMapping("/documents/{id}")
    @PreAuthorize("hasAuthority('PERM_HSE_MANAGE')")
    DocumentRegister.DocumentView hseSaveDocument(@PathVariable UUID id, @RequestBody DocumentRegister.DocumentInput in) {
        return documents.save(id, in);
    }

    @Operation(summary = "Record a review of a document: the date, the version it is now and what changed")
    @PostMapping("/documents/{id}/reviews")
    @PreAuthorize("hasAuthority('PERM_HSE_MANAGE')")
    DocumentRegister.DocumentDetail hseReviewDocument(@PathVariable UUID id, @RequestBody DocumentRegister.ReviewInput in) {
        return documents.review(id, in);
    }

    @Operation(summary = "The objectives and KPI tracker for a year: each month counted from incidents, inspections, actions, training and hours")
    @GetMapping("/kpis")
    HseKpis.KpiYear hseKpis(@RequestParam(required = false) Integer year) {
        return kpis.year(year);
    }

    @GetMapping("/kpis/export")
    ResponseEntity<byte[]> hseKpisExcel(@RequestParam(required = false) Integer year) {
        return kpis.excel(year).response();
    }

    @Operation(summary = "Emergency contacts: the services and the plant's people to call")
    @GetMapping("/contacts")
    List<EmergencyContacts.ContactView> hseContacts() {
        return contacts.list();
    }

    @PostMapping("/contacts")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('PERM_HSE_MANAGE')")
    EmergencyContacts.ContactView hseAddContact(@RequestBody EmergencyContacts.ContactInput in) {
        return contacts.save(null, in);
    }

    @PutMapping("/contacts/{id}")
    @PreAuthorize("hasAuthority('PERM_HSE_MANAGE')")
    EmergencyContacts.ContactView hseSaveContact(@PathVariable UUID id, @RequestBody EmergencyContacts.ContactInput in) {
        return contacts.save(id, in);
    }

    @DeleteMapping("/contacts/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAuthority('PERM_HSE_MANAGE')")
    void hseRemoveContact(@PathVariable UUID id) {
        contacts.remove(id);
    }

    @GetMapping("/files")
    List<HseFiles.FileView> hseFiles(@RequestParam UUID subjectId) {
        return files.files(subjectId);
    }

    @Operation(summary = "Attach a PDF or a photo (JPG, PNG or WebP) of up to 5 MB to an incident, permit, inspection, register entry or action")
    @PostMapping(path = "/files", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('PERM_HSE_MANAGE')")
    HseFiles.FileView hseUpload(@RequestParam String subjectType, @RequestParam UUID subjectId, @RequestPart("file") MultipartFile file) {
        return files.upload(subjectType, subjectId, file);
    }

    @GetMapping("/files/{id}")
    ResponseEntity<byte[]> hseDownload(@PathVariable UUID id) {
        return files.download(id);
    }
}
