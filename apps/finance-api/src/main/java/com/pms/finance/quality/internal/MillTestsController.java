// The cement mill tests from the lab, read by production, the control room, operations and the general manager.
package com.pms.finance.quality.internal;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Mill tests", description = "The lab's cement mill results")
@RestController
@RequestMapping("/api/v1/quality/mill-tests")
@PreAuthorize("hasAnyAuthority('PERM_QUALITY_VIEW', 'PERM_FINISHED_GOODS_MANAGE', 'PERM_RAW_MATERIALS_MANAGE', 'PERM_MILL_LOG_VIEW', 'PERM_MANAGEMENT_VIEW', 'PERM_OPERATIONS_OVERSIGHT')")
class MillTestsController {

    private final MillTests tests;

    MillTestsController(MillTests tests) {
        this.tests = tests;
    }

    @Operation(summary = "Cement mill samples of the last days (3 unless given, up to 90) with each result against its specification")
    @GetMapping
    List<MillTests.MillTest> millTests(@RequestParam(required = false) Integer days) {
        return tests.list(days);
    }
}
