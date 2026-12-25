package com.pms.finance.inventory.internal;

import com.pms.finance.platform.error.NotFoundException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.LocalDate;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The warehouse's loading desk: cement trucks on their loading slips, and trucks loaded with raw material for the store. */
@Tag(name = "Warehouse loading", description = "The day's cement loading with each truck's slip and destination, and raw material loads for the store")
@RestController
@RequestMapping("/api/v1/operations/inventory/loading")
@PreAuthorize("hasAnyAuthority('PERM_FINISHED_GOODS_MANAGE', 'PERM_RAW_MATERIALS_MANAGE', 'PERM_OPERATIONS_OVERSIGHT')")
class WarehouseLoadingController {

    private final WarehouseLoading loading;
    private final LoadingPhotos photos;

    WarehouseLoadingController(WarehouseLoading loading, LoadingPhotos photos) {
        this.loading = loading;
        this.photos = photos;
    }

    @Operation(summary = "The day's loading: cement (finished goods officer) and raw material loads (raw materials officer); oversight sees both")
    @GetMapping
    WarehouseLoading.Board board(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return loading.board(date);
    }

    @Operation(summary = "A cement truck's loading slip as printed for the driver (the copy its QR code checks)")
    @GetMapping("/slips/{id}/pdf")
    @PreAuthorize("hasAnyAuthority('PERM_FINISHED_GOODS_MANAGE', 'PERM_OPERATIONS_OVERSIGHT')")
    ResponseEntity<byte[]> slip(@PathVariable UUID id) {
        WarehouseLoading.Slip s = loading.slip(id);
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"" + s.filename() + "\"")
                .header(HttpHeaders.CACHE_CONTROL, "no-store").body(s.pdf());
    }

    @Operation(summary = "The photo of the loaded truck, taken by the warehouse when it marked the truck loaded (the latest)")
    @GetMapping("/slips/{id}/photo")
    @PreAuthorize("hasAnyAuthority('PERM_FINISHED_GOODS_MANAGE', 'PERM_OPERATIONS_OVERSIGHT')")
    ResponseEntity<byte[]> photo(@PathVariable UUID id) {
        LoadingPhotos.Photo p = photos.latest(id).orElseThrow(() -> NotFoundException.of("Photo of the loaded truck", id));
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(p.contentType()))
                .header(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"" + p.filename() + "\"")
                .header(HttpHeaders.CACHE_CONTROL, "private, no-store").header("X-Content-Type-Options", "nosniff").body(p.bytes());
    }
}
