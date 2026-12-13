/**
 * General ledger: chart of accounts, fiscal months, the double-entry journal, manual journals,
 * exchange rates and the month-close checklist. Every other module posts through
 * {@link com.pms.finance.ledger.LedgerApi}; the database refuses unbalanced entries, edits to posted
 * lines and postings into a closed month.
 */
@ApplicationModule(displayName = "Ledger")
package com.pms.finance.ledger;

import org.springframework.modulith.ApplicationModule;
