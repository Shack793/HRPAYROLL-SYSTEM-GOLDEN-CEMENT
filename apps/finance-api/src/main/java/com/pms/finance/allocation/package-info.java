/**
 * Cash allocation desk. Credit on account (overpayments, unapplied receipts, deposits) waiting to settle invoices: a
 * worklist ranked by what applying it would do (orders it releases, overdue it clears, how long it has waited), ways
 * to split it, settle-all, undo, a remittance advice to the distributor, the day's log and close-out sheet, a nightly
 * auto-apply for chosen distributors, and the money with no known owner yet. Money held for trucks being loaded is
 * never spent here.
 */
@ApplicationModule(displayName = "Cash allocation")
package com.pms.finance.allocation;

import org.springframework.modulith.ApplicationModule;
