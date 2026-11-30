package com.pms.finance.sales.internal;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.security.CurrentUserProvider;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import java.util.*;

@RestController
@RequestMapping("/api/v1/integration/weighbridge/{source}/tickets")
@Tag(name="Weighbridge tickets")
public class WeighbridgeTicketController {
 private final WeighbridgeTickets tickets;
 public WeighbridgeTicketController(WeighbridgeTickets tickets){this.tickets=tickets;}
 @PostMapping @PreAuthorize("hasAuthority('SCOPE_finance.billable-events.write')")
 public ResponseEntity<WeighbridgeTickets.Result> receive(@PathVariable String source,@RequestBody WeighbridgeTickets.Intake in){
  var result=tickets.intake(source,in);
  if(Set.of("RECEIVED","AWAITING_LOADING").contains(result.status()))result=process(source,result.ticketNo());
  return ResponseEntity.status(result.duplicate()?200:202).body(result);
 }
 @GetMapping @PreAuthorize("hasAuthority('SCOPE_finance.read') or hasAuthority('PERM_WEIGHBRIDGE_VIEW')")
 public List<Map<String,Object>> list(@PathVariable String source,@RequestParam(required=false) String status){return tickets.list(source,status,!CurrentUserProvider.current().has(com.pms.finance.platform.security.Permission.WEIGHBRIDGE_VIEW));}
 @GetMapping("/{ticket}") @PreAuthorize("hasAuthority('SCOPE_finance.read') or hasAuthority('PERM_WEIGHBRIDGE_VIEW')")
 public WeighbridgeTickets.Result get(@PathVariable String source,@PathVariable String ticket){return tickets.get(source,ticket,!CurrentUserProvider.current().has(com.pms.finance.platform.security.Permission.WEIGHBRIDGE_VIEW));}
 @PostMapping("/{ticket}/link") @PreAuthorize("hasAuthority('PERM_SALES_APPROVE')")
 public WeighbridgeTickets.Result link(@PathVariable String source,@PathVariable String ticket,@RequestBody Map<String,String> in){tickets.link(source,ticket,in.get("loadingSlipRef"));return process(source,ticket);}
 @PostMapping("/{ticket}/retry") @PreAuthorize("hasAuthority('PERM_WEIGHBRIDGE_APPROVE')")
 public WeighbridgeTickets.Result retry(@PathVariable String source,@PathVariable String ticket){return process(source,ticket);}
 @PostMapping("/{ticket}/gate-exit") @PreAuthorize("hasAuthority('PERM_WEIGHBRIDGE_GATE')")
 public Map<String,Object> gate(@PathVariable String source,@PathVariable String ticket,@RequestBody WeighbridgeSiteService.Confirmation in){return tickets.gateExit(source,ticket,in.reference());}
 private WeighbridgeTickets.Result process(String source,String ticket){try{return tickets.processTicket(source,ticket);}catch(BusinessRuleException ex){return tickets.error(source,ticket,ex.code()+": "+ex.getMessage());}}
}
