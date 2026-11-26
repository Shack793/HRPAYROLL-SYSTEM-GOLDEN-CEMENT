/**
 * Payables: suppliers (clinker, gypsum, fuel, packaging, services), goods received from Inventory
 * (Dr inventory, Cr goods received not invoiced), supplier bills matched three ways against the
 * order and goods received, withholding tax deducted at payment, payment runs paid out through the
 * Payments module, and foreign-currency bills with month-end revaluation.
 */
@ApplicationModule(displayName = "Payables")
package com.pms.finance.payables;

import org.springframework.modulith.ApplicationModule;
