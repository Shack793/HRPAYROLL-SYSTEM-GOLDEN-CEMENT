package com.pms.finance.pricing.internal;

import io.swagger.v3.oas.annotations.tags.Tag;
import java.io.IOException;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@Tag(name = "Pricing & tax")
@RestController
@RequestMapping("/api/v1/tax/wht-exemptions")
@PreAuthorize("hasAuthority('PERM_FINANCE_VIEW')")
public class WhtExemptionController {

    private final WhtExemptions exemptions;

    public WhtExemptionController(WhtExemptions exemptions) {
        this.exemptions = exemptions;
    }

    @GetMapping
    public List<Map<String, Object>> list() {
        return exemptions.list();
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasAuthority('PERM_TAX_EXEMPTION_MANAGE')")
    public Map<String, Object> record(@RequestParam String certificateNo,
                                      @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate validFrom,
                                      @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate validTo,
                                      @RequestParam(required = false) String notes,
                                      @RequestPart("file") MultipartFile file) throws IOException {
        return exemptions.record(certificateNo, validFrom, validTo, notes, file.getOriginalFilename(), file.getBytes());
    }

    @PostMapping("/{id}/revoke")
    @PreAuthorize("hasAuthority('PERM_TAX_EXEMPTION_MANAGE')")
    public void revoke(@PathVariable UUID id, @RequestBody RevokeInput in) {
        exemptions.revoke(id, in.reason());
    }

    @GetMapping("/{id}/file")
    public ResponseEntity<byte[]> file(@PathVariable UUID id) {
        Map<String, Object> f = exemptions.file(id);
        return ResponseEntity.ok().contentType(MediaType.parseMediaType((String) f.get("content_type")))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.inline().filename((String) f.get("file_name")).build().toString())
                .header(HttpHeaders.CACHE_CONTROL, "private, no-store").header("X-Content-Type-Options", "nosniff")
                .body((byte[]) f.get("content"));
    }

    public record RevokeInput(String reason) {
    }
}
