package com.pms.finance.fleet.internal;

import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.platform.error.BusinessRuleException;

import com.pms.finance.fleet.FleetApi;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Tag(name = "Distributor portal")
@PreAuthorize("hasAuthority('PERM_PORTAL_SELF')")
class CompanyTransportController {
    private final FleetApi fleet;
    CompanyTransportController(FleetApi fleet) { this.fleet = fleet; }
    @Operation(summary = "Golden Cement delivery trucks free now, for a distributor choosing company transport")
    @GetMapping("/api/v1/portal/company-vehicles")
    List<FleetApi.DeliveryVehicle> available() {
        if (CurrentUserProvider.current().customerId() == null) throw new BusinessRuleException("NOT_A_DISTRIBUTOR", "This sign-in is not linked to a distributor.");
        return fleet.availableDeliveryVehicles();
    }
}
