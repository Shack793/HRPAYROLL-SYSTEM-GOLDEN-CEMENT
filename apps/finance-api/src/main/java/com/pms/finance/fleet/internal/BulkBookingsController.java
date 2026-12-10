package com.pms.finance.fleet.internal;

import com.pms.finance.fleet.internal.BulkBookings.BulkInput;
import com.pms.finance.fleet.internal.BulkBookings.BulkView;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Bulk bookings", description = "Several trucks booked at once for a vessel's discharge or a large order, and their collective weight")
@RestController
@RequestMapping("/api/v1/operations/bulk-bookings")
@PreAuthorize("hasAnyAuthority('PERM_APPOINTMENTS_MANAGE', 'PERM_OPERATIONS_OVERSIGHT', 'PERM_OPERATIONS_APPROVE', 'PERM_FLEET_TRACK', "
        + "'PERM_SUPPLY_MANAGE', 'PERM_RAW_MATERIALS_MANAGE', 'PERM_FINISHED_GOODS_MANAGE')")
class BulkBookingsController {

    private final BulkBookings bulk;

    BulkBookingsController(BulkBookings bulk) {
        this.bulk = bulk;
    }

    @Operation(summary = "Bulk bookings, newest first (state ACTIVE, DONE or ALL), with their trucks, loads and collective weight")
    @GetMapping
    List<BulkView> list(@RequestParam(required = false) String state) {
        return bulk.list(state);
    }

    @Operation(summary = "A bulk booking with each truck's booking and every weighing of its trucks")
    @GetMapping("/{id}")
    Map<String, Object> detail(@PathVariable UUID id) {
        return bulk.detail(id);
    }

    @Operation(summary = "Book several trucks at once: for a vessel's discharge (chosen, or opened from the vessel's details) or a confirmed order")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('PERM_APPOINTMENTS_MANAGE')")
    BulkView book(@RequestBody BulkInput in) {
        return bulk.book(in);
    }
}
