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

/** The loading bay screen: the day's cement trucks by loading point, and the bay marking each one loaded. */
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

    @Operation(summary = "Marks a weighed-in truck loaded (bags: up to the slip; left out, the slip's count) with its loaded weight if known;"
            + " a loaded truck may have its loaded weight noted until it is weighed out")
    @PostMapping("/slips/{id}/loaded")
    @PreAuthorize("hasAnyAuthority('PERM_FINISHED_GOODS_MANAGE', 'PERM_WEIGHBRIDGE_RECORD')")
    LoadingApi.Slip loaded(@PathVariable UUID id, @RequestBody(required = false) Loaded in) {
        return bay.confirm(id, in == null ? null : in.bags(), in == null ? null : in.grossKg());
    }

    record Loaded(BigDecimal bags, BigDecimal grossKg) {
    }
}
