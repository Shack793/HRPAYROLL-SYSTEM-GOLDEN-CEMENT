package com.pms.finance.reporting.internal;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.LocalDate;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The detail window behind a report row, and the files it shows. Anyone who may open reports may open their rows. */
@Tag(name = "Reporting")
@RestController
@PreAuthorize("hasAuthority('PERM_REPORTS_VIEW')")
class RecordDetailController {

    private final RecordDetails details;
    private final RecordFiles files;

    RecordDetailController(RecordDetails details, RecordFiles files) {
        this.details = details;
        this.files = files;
    }

    @Operation(summary = "What a report row opens: header, key figures, tabs, documents and history of one record")
    @GetMapping("/api/v1/reports/details")
    Detail detail(@RequestParam String ref,
                  @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                  @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                  @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asAt) {
        return details.open(ref, new WindowReads.Period(from, to, asAt));
    }

    @Operation(summary = "A file shown in a report window: an upload kept with a record, or a document drawn when opened")
    @GetMapping("/api/v1/reports/files/{source}/{id}")
    ResponseEntity<byte[]> file(@PathVariable String source, @PathVariable String id,
                                @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                @RequestParam(defaultValue = "false") boolean download) {
        RecordFiles.File f = files.open(source, id, from, to);
        String name = f.name().replaceAll("[\\r\\n\"]", "_");
        MediaType type;
        try {
            type = MediaType.parseMediaType(f.contentType());
        } catch (RuntimeException e) {
            type = MediaType.APPLICATION_OCTET_STREAM;
        }
        // Only PDFs and pictures are shown inside the window; anything else always downloads.
        // SVG can carry script, so it never opens inline.
        boolean inline = !download && (MediaType.APPLICATION_PDF.includes(type)
                || ("image".equals(type.getType()) && !type.getSubtype().toLowerCase().contains("svg")));
        return ResponseEntity.ok().contentType(type)
                .header(HttpHeaders.CONTENT_DISPOSITION, (inline ? ContentDisposition.inline() : ContentDisposition.attachment())
                        .filename(name, java.nio.charset.StandardCharsets.UTF_8).build().toString())
                .header("X-Content-Type-Options", "nosniff")
                .header(HttpHeaders.CACHE_CONTROL, "private, no-store").body(f.bytes());
    }
}
