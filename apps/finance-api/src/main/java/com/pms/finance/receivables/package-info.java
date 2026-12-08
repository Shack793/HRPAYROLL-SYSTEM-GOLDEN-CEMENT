/**
 * Receivables: receipts (from the Payments module or a cashier), allocation to invoices, customer
 * credit (deposits and prepaid balances), withholding tax and VAT withholding certificates, credit
 * notes, write-offs, refunds, receipt reversals and customer statements.
 *
 * <p>A receipt posts Dr cash/bank/mobile money (+ Dr WHT and VAT-withheld receivable for amounts
 * the customer withheld under GRA certificates), Cr trade receivables for what is applied and
 * Cr customer deposits for the rest.
 */
@ApplicationModule(displayName = "Receivables")
package com.pms.finance.receivables;

import org.springframework.modulith.ApplicationModule;
