/**
 * Production: the bill of quantities (BOQ) for each cement product, and production orders planned
 * from confirmed sales orders. The raw-material officer issues material from the warehouse; the
 * finished-goods officer records the bags or tonnes made, which puts them in the finished-goods store
 * and consumes the raw materials at the BOQ rate (the net weight made, times the BOQ, comes off the
 * material issued); whatever is left unused goes back to the warehouse. An order closes with nothing
 * left in production, or with a loss the operations supervisor approves.
 */
@ApplicationModule(displayName = "Production")
package com.pms.finance.production;

import org.springframework.modulith.ApplicationModule;
