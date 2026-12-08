/**
 * Credit control: the decision dispatch asks for before a truck is loaded. Exposure is what the
 * customer owes, plus deliveries not yet billed, plus loads already reserved. Holds (manual, or
 * automatic when an account is overdue too long), reservations that expire, and over-limit
 * overrides approved by someone else.
 */
@ApplicationModule(displayName = "Credit control")
package com.pms.finance.creditcontrol;

import org.springframework.modulith.ApplicationModule;
