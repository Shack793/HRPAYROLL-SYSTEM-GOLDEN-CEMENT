/**
 * Reporting: the live command centre (figures pushed over Server-Sent Events as postings commit),
 * the report library (receivables ageing, collections, revenue, VAT return, trial balance,
 * income statement, balance sheet, tonnage, withholding certificates, payables ageing, margins)
 * with CSV and Excel export, and the PMS ledger exports (journals and transactions CSV). Read-only; it may read every module's tables.
 */
@ApplicationModule(displayName = "Reporting")
package com.pms.finance.reporting;

import org.springframework.modulith.ApplicationModule;
