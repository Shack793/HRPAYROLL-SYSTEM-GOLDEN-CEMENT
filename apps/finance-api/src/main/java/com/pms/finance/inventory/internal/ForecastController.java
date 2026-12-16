// Stock planning endpoints: the plan, the count for the menu badge, and the planning values the operations supervisor keeps.
package com.pms.finance.inventory.internal;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Stock planning", description = "Cement forecast, materials needed, reorder points and suggested orders")
@RestController
@RequestMapping("/api/v1/operations/inventory/forecast")
@PreAuthorize("hasAnyAuthority('PERM_RAW_MATERIALS_MANAGE', 'PERM_FINISHED_GOODS_MANAGE', 'PERM_OPERATIONS_OVERSIGHT')")
class ForecastController {

    private final Forecasting forecasting;

    ForecastController(Forecasting forecasting) {
        this.forecasting = forecasting;
    }

    @Operation(summary = "Cement forecast for the next 7, 14 or 30 days, what production needs, and when to order each material")
    @GetMapping
    Forecasting.PlanView forecastPlan(@RequestParam(required = false) Integer days) {
        return forecasting.plan(days);
    }

    @Operation(summary = "Materials to order now or soon, and cement products running out, for the menu badge")
    @GetMapping("/summary")
    Map<String, Object> forecastSummary() {
        return forecasting.summary();
    }

    @GetMapping("/settings")
    Map<String, Object> forecastSettings() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("settings", forecasting.settings());
        out.put("items", forecasting.itemSettings());
        return out;
    }

    @PutMapping("/settings")
    @PreAuthorize("hasAuthority('PERM_OPERATIONS_APPROVE')")
    Forecasting.PlanningSettingsView forecastSaveSettings(@RequestBody Forecasting.PlanningSettingsInput in) {
        return forecasting.saveSettings(in);
    }

    @Operation(summary = "Lead time and order size of a material, or days of cover kept for a cement product")
    @PutMapping("/items/{id}")
    @PreAuthorize("hasAuthority('PERM_OPERATIONS_APPROVE')")
    Forecasting.PlanningItemView forecastSaveItem(@PathVariable UUID id, @RequestBody Forecasting.PlanningItemInput in) {
        return forecasting.saveItem(id, in);
    }

    @Operation(summary = "Set a material's reorder level, usually to the reorder point the plan suggests")
    @PutMapping("/items/{id}/reorder-level")
    @PreAuthorize("hasAuthority('PERM_OPERATIONS_APPROVE')")
    Map<String, Object> forecastSetReorderLevel(@PathVariable UUID id, @RequestBody Forecasting.ReorderLevelInput in) {
        return forecasting.setReorderLevel(id, in);
    }
}
