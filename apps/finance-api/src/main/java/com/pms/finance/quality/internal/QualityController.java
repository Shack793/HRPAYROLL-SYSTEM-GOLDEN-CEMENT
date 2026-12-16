// Lab endpoints: dashboard, specifications, samples and results, strength tests due, deliveries to test, bag weights and silo release.
package com.pms.finance.quality.internal;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Quality", description = "Laboratory and quality control")
@RestController
@RequestMapping("/api/v1/quality")
@PreAuthorize("hasAuthority('PERM_QUALITY_VIEW')")
class QualityController {

    private final Specs specs;
    private final Samples samples;
    private final Dispatch dispatch;
    private final LabDashboard dashboard;

    QualityController(Specs specs, Samples samples, Dispatch dispatch, LabDashboard dashboard) {
        this.specs = specs;
        this.samples = samples;
        this.dispatch = dispatch;
        this.dashboard = dashboard;
    }

    record Note(String note) {
    }

    record Reason(String reason) {
    }

    @Operation(summary = "The sidebar count: strength tests due and deliveries waiting for a sample")
    @GetMapping("/summary")
    Map<String, Object> qualitySummary() {
        return dashboard.summary();
    }

    @GetMapping("/overview")
    Map<String, Object> qualityOverview() {
        return dashboard.overview();
    }

    @Operation(summary = "The choices the forms offer: stages, tests with their units, cement grades, raw materials and the lab settings")
    @GetMapping("/options")
    Map<String, Object> qualityOptions() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("stages", Specs.STAGES);
        out.put("parameters", Specs.PARAMETERS.values());
        out.put("grades", specs.subjects("PRODUCT"));
        out.put("materials", specs.subjects("MATERIAL"));
        out.put("settings", specs.settings());
        return out;
    }

    @GetMapping("/specs")
    List<Specs.SpecView> qualitySpecs(@RequestParam(required = false) Boolean all) {
        return specs.list(Boolean.TRUE.equals(all));
    }

    @PutMapping("/specs")
    @PreAuthorize("hasAuthority('PERM_QUALITY_APPROVE')")
    Specs.SpecView qualitySaveSpec(@RequestBody Specs.SpecInput in) {
        return specs.save(in);
    }

    @PostMapping("/specs/{id}/retire")
    @PreAuthorize("hasAuthority('PERM_QUALITY_APPROVE')")
    Specs.SpecView qualityRetireSpec(@PathVariable UUID id) {
        return specs.retire(id);
    }

    @GetMapping("/settings")
    Specs.SettingsView qualitySettings() {
        return specs.settings();
    }

    @PutMapping("/settings")
    @PreAuthorize("hasAuthority('PERM_QUALITY_APPROVE')")
    Specs.SettingsView qualitySaveSettings(@RequestBody Specs.SettingsView in) {
        return specs.saveSettings(in);
    }

    @GetMapping("/samples")
    List<Samples.SampleView> qualitySamples(@RequestParam(required = false) String stage, @RequestParam(required = false) String status,
                                     @RequestParam(required = false) Integer days) {
        return samples.list(stage, status, days);
    }

    @GetMapping("/samples/{id}")
    Map<String, Object> qualitySample(@PathVariable UUID id) {
        return samples.detail(id);
    }

    @PostMapping("/samples")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('PERM_QUALITY_RECORD')")
    Samples.SampleView qualityRegister(@RequestBody Samples.SampleInput in) {
        return samples.register(in);
    }

    @Operation(summary = "Record results; a result already recorded is corrected only with a reason. A mill result out of specification goes to the control room")
    @PostMapping("/samples/{id}/results")
    @PreAuthorize("hasAuthority('PERM_QUALITY_RECORD')")
    Map<String, Object> qualityResults(@PathVariable UUID id, @RequestBody Samples.ResultsInput in) {
        return samples.record(id, in);
    }

    @PostMapping("/samples/{id}/complete")
    @PreAuthorize("hasAuthority('PERM_QUALITY_RECORD')")
    Samples.SampleView qualityComplete(@PathVariable UUID id, @RequestBody(required = false) Note in) {
        return samples.complete(id, in == null ? null : in.note());
    }

    @PostMapping("/samples/{id}/cancel")
    @PreAuthorize("hasAuthority('PERM_QUALITY_RECORD')")
    Samples.SampleView qualityCancel(@PathVariable UUID id, @RequestBody Reason in) {
        return samples.cancel(id, in == null ? null : in.reason());
    }

    @Operation(summary = "Accept or reject a raw material delivery on its sample's results")
    @PostMapping("/samples/{id}/decision")
    @PreAuthorize("hasAuthority('PERM_QUALITY_APPROVE')")
    Samples.SampleView qualityDecide(@PathVariable UUID id, @RequestBody Samples.SampleDecisionInput in) {
        return samples.decide(id, in);
    }

    @Operation(summary = "Tests due today, tomorrow or overdue (strength tests fall due 2, 7 and 28 days after sampling)")
    @GetMapping("/due")
    List<Map<String, Object>> qualityDue() {
        return samples.due();
    }

    @Operation(summary = "Raw material deliveries of the last three days with no sample yet")
    @GetMapping("/receipts")
    List<Map<String, Object>> qualityReceipts() {
        return samples.receipts();
    }

    @GetMapping("/bags")
    List<Dispatch.BagView> qualityBags(@RequestParam(required = false) Integer days) {
        return dispatch.bags(days);
    }

    @GetMapping("/bags/{id}")
    Map<String, Object> qualityBag(@PathVariable UUID id) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("check", dispatch.bag(id));
        List<BigDecimal> weights = dispatch.weights(id);
        out.put("weights", weights);
        return out;
    }

    @PostMapping("/bags")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('PERM_QUALITY_RECORD')")
    Dispatch.BagView qualityCheckBags(@RequestBody Dispatch.BagInput in) {
        return dispatch.checkBags(in);
    }

    @GetMapping("/silos")
    List<Dispatch.SiloView> qualitySilos() {
        return dispatch.silos();
    }

    @GetMapping("/silos/history")
    List<Dispatch.SiloView> qualitySiloHistory(@RequestParam String silo) {
        return dispatch.siloHistory(silo);
    }

    @Operation(summary = "Release a silo for dispatch on an in-specification sample, or hold it with the reason")
    @PostMapping("/silos")
    @PreAuthorize("hasAuthority('PERM_QUALITY_APPROVE')")
    Dispatch.SiloView qualityDecideSilo(@RequestBody Dispatch.SiloInput in) {
        return dispatch.decideSilo(in);
    }
}
