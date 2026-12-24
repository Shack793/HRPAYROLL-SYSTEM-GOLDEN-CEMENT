/**
 * Warehouse and stock: raw materials and packaging in the warehouse, material issued to production,
 * and finished cement (bags and bulk). Every change is a movement in an append-only ledger; balances
 * follow in the same transaction and raw materials never go below zero. Raw materials come in only
 * from completed weighbridge tickets, paper bags by count; finished goods leave when sales dispatches a
 * truck. Adjustments and counts are decided by the operations supervisor.
 */
@ApplicationModule(displayName = "Warehouse and stock")
package com.pms.finance.inventory;

import org.springframework.modulith.ApplicationModule;
