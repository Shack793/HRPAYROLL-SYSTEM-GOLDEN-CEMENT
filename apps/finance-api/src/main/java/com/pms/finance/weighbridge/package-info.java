/**
 * Weighbridge for raw materials. A supplier truck is weighed loaded on arrival and empty on leaving; a
 * company truck empty on departure (its trip ticket opens against the raw-material pickup booked for
 * it) and loaded on return. The open ticket, not the gate direction, says which weight is the tare.
 * Weights from the scale are trusted; typed weights and stored tares wait for the operations supervisor.
 * Stock is received once the weights are complete and the warehouse, not the weighbridge, confirms the
 * offload. Cement leaving on distributors' orders is weighed through the sales loading slips.
 */
@ApplicationModule(displayName = "Weighbridge")
package com.pms.finance.weighbridge;

import org.springframework.modulith.ApplicationModule;
