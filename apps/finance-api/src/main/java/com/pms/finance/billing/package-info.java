/**
 * Billing: billable events from other modules (deliveries, weighbridge tickets, services), billing
 * runs that group them into draft invoices by each customer's billing policy, issuing (number, lock,
 * post), debit notes, pro-forma invoices, GRA E-VAT signing and invoice documents.
 *
 * <pre>
 *   billable event ──▶ unbilled item ──(run)──▶ draft ──(issue: number, lock, post)──▶ issued invoice
 * </pre>
 */
@ApplicationModule(displayName = "Billing")
package com.pms.finance.billing;

import org.springframework.modulith.ApplicationModule;
