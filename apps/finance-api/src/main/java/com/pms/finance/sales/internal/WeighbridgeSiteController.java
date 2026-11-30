package com.pms.finance.sales.internal;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.platform.security.Permission;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.*;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
@RestController
@RequestMapping("/api/v1/integration/weighbridge")
@Tag(name="Weighbridge site operations")
public class WeighbridgeSiteController {
 private final WeighbridgeSiteService site;
 public WeighbridgeSiteController(WeighbridgeSiteService site){this.site=site;}
 private boolean service(){return !CurrentUserProvider.current().has(Permission.WEIGHBRIDGE_VIEW);}
 @PostMapping("/{source}/trips") @PreAuthorize("hasAuthority('SCOPE_finance.billable-events.write')")
 public ResponseEntity<Map<String,Object>> open(@PathVariable String source,@RequestBody WeighbridgeSiteService.OpenTrip in){return ResponseEntity.accepted().body(site.open(source,in));}
 @PostMapping("/{source}/trips/{trip}/events") @PreAuthorize("hasAuthority('SCOPE_finance.billable-events.write')")
 public ResponseEntity<Map<String,Object>> receive(@PathVariable String source,@PathVariable String trip,@RequestBody WeighbridgeSiteService.WeightEvent in){return ResponseEntity.accepted().body(site.receive(source,trip,in));}
 @GetMapping("/{source}/trips") @PreAuthorize("hasAuthority('SCOPE_finance.read') or hasAuthority('PERM_WEIGHBRIDGE_VIEW')")
 public List<Map<String,Object>> list(@PathVariable String source,@RequestParam(defaultValue="false") boolean overdue){return site.list(source,overdue,service());}
 @GetMapping("/{source}/trips/{trip}") @PreAuthorize("hasAuthority('SCOPE_finance.read') or hasAuthority('PERM_WEIGHBRIDGE_VIEW')")
 public Map<String,Object> get(@PathVariable String source,@PathVariable String trip){return site.detail(source,trip,service());}
 @PostMapping("/{source}/trips/{trip}/events/{event}/approve") @PreAuthorize("hasAuthority('PERM_WEIGHBRIDGE_APPROVE')")
 public Map<String,Object> approve(@PathVariable String source,@PathVariable String trip,@PathVariable UUID event,@RequestBody WeighbridgeSiteService.Approval in){return site.approve(source,trip,event,in);}
 @PostMapping("/{source}/trips/{trip}/confirm-offload") @PreAuthorize("hasAuthority('PERM_WAREHOUSE_RECEIVE')")
 public Map<String,Object> confirm(@PathVariable String source,@PathVariable String trip,@RequestBody WeighbridgeSiteService.Confirmation in){return site.confirm(source,trip,in);}
 @PostMapping("/{source}/trips/{trip}/adjustments") @PreAuthorize("hasAuthority('PERM_WEIGHBRIDGE_APPROVE')")
 public Map<String,Object> adjust(@PathVariable String source,@PathVariable String trip,@RequestBody WeighbridgeSiteService.Adjustment in){return site.adjust(source,trip,in);}
 @PostMapping("/{source}/trips/{trip}/close") @PreAuthorize("hasAuthority('PERM_WEIGHBRIDGE_APPROVE')")
 public Map<String,Object> close(@PathVariable String source,@PathVariable String trip,@RequestBody WeighbridgeSiteService.Confirmation in){return site.close(source,trip,in);}
 @GetMapping("/{source}/receipts/summary") @PreAuthorize("hasAuthority('SCOPE_finance.read') or hasAuthority('PERM_WEIGHBRIDGE_VIEW')")
 public List<Map<String,Object>> summary(@PathVariable String source){return site.receiptSummary(source,service());}
 @GetMapping("/site-policy") @PreAuthorize("hasAuthority('PERM_WEIGHBRIDGE_VIEW') or hasAuthority('PERM_SETTINGS_EDIT')")
 public Map<String,Object> policy(){return site.policy();}
 @PutMapping("/site-policy") @PreAuthorize("hasAuthority('PERM_SETTINGS_EDIT')")
 public Map<String,Object> policy(@RequestBody WeighbridgeSiteService.Policy in){return site.policy(in);}
}
