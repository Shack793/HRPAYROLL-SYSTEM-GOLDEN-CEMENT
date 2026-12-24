// The cement mill log over HTTP: the day's hourly DCS readings, logging and correcting an hour, and the Excel download.
package com.pms.finance.production.internal;

import com.pms.finance.production.internal.MillLog.MillLogInput;
import com.pms.finance.production.internal.MillLog.MillLogPage;
import com.pms.finance.production.internal.MillLog.MillLogProduct;
import com.pms.finance.production.internal.MillLog.MillLogView;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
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

@Tag(name = "Mill log", description = "The control room's hourly cement mill readings from the DCS")
@RestController
@RequestMapping("/api/v1/operations/mill-log")
@PreAuthorize("hasAuthority('PERM_MILL_LOG_VIEW')")
class MillLogController {

    private final MillLog log;

    MillLogController(MillLog log) {
        this.log = log;
    }

    @GetMapping
    @Operation(summary = "The mill log between two days (today when no days are given), with the hours still to log today")
    MillLogPage entries(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return log.entries(from, to);
    }

    @GetMapping("/products")
    @Operation(summary = "The cements the mill can be grinding")
    List<MillLogProduct> products() {
        return log.products();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('PERM_MILL_LOG_RECORD')")
    @Operation(summary = "Log one hour of mill readings")
    MillLogView record(@RequestBody MillLogInput in) {
        return log.record(in);
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('PERM_MILL_LOG_RECORD')")
    @Operation(summary = "Correct an hour within 24 hours of logging it, saying what was wrong")
    MillLogView correct(@PathVariable UUID id, @RequestBody MillLogInput in) {
        return log.correct(id, in);
    }

    @GetMapping("/export")
    @Operation(summary = "The mill log between two days as an Excel sheet laid out like the paper log")
    ResponseEntity<byte[]> export(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                  @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return log.excel(from, to).response();
    }
}
