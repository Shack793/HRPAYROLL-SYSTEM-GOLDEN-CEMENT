package com.pms.finance.weighbridge.internal;

import com.pms.finance.sales.LoadingApi;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The loading bay screen, which only watches: the day's cement trucks by loading point. The warehouse marks each one loaded. */
@Tag(name = "Loading bay", description = "Cement trucks at the loading points and bulk spouts")
@RestController
@RequestMapping("/api/v1/operations/loading-bay")
@PreAuthorize("hasAnyAuthority('PERM_FINISHED_GOODS_MANAGE', 'PERM_WEIGHBRIDGE_RECORD', 'PERM_OPERATIONS_OVERSIGHT')")
class LoadingBayController {

    private final LoadingBay bay;

    LoadingBayController(LoadingBay bay) {
        this.bay = bay;
    }

    @Operation(summary = "The day's cement trucks by loading point and bulk spout, with their weighbridge tickets")
    @GetMapping
    Map<String, Object> board(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return bay.board(date);
    }

    @Operation(summary = "The warehouse marks a truck loaded (bags: up to the slip; left out, the slip's count) with a photo of the loaded truck"
            + " (photo: a JPEG, PNG or WebP data URL up to 3 MB). With the weighbridge dispatching, after its empty weigh-in; without it, once"
            + " the gate let it in. Again with another count, the count is corrected and the photo is optional")
    @PostMapping("/slips/{id}/loaded")
    @PreAuthorize("hasAuthority('PERM_FINISHED_GOODS_MANAGE')")
    LoadingApi.Slip loaded(@PathVariable UUID id, @RequestBody(required = false) Loaded in) {
        return bay.confirm(id, in == null ? null : in.bags(), in == null ? null : in.photo());
    }

    @Operation(summary = "Undoes a truck marked loaded by mistake, until it is weighed out or let out: it waits to be loaded again")
    @PostMapping("/slips/{id}/undo")
    @PreAuthorize("hasAuthority('PERM_FINISHED_GOODS_MANAGE')")
    LoadingApi.Slip undo(@PathVariable UUID id, @RequestBody(required = false) Undo in) {
        return bay.undo(id, in == null ? null : in.reason());
    }

    record Loaded(BigDecimal bags, String photo) {
    }

    record Undo(String reason) {
    }
}
