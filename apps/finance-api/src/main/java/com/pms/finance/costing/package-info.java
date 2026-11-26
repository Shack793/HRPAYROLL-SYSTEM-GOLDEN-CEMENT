/**
 * Production costing: monthly production reports from Inventory/Production (materials, energy,
 * packaging, labour, overheads and tonnes produced) give a standard cost per tonne for each cement
 * product. Cost of sales is posted when a delivery is invoiced, and margins are reported by
 * product and customer.
 */
@ApplicationModule(displayName = "Costing")
package com.pms.finance.costing;

import org.springframework.modulith.ApplicationModule;
