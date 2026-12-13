package com.pms.finance.ledger;

import java.time.LocalDate;
import java.util.List;

/**
 * Contributes items to the month-close checklist. Each module that can leave a month unfinished
 * (unbilled deliveries, draft invoices, unmatched bank lines, unapproved bills) implements this.
 */
public interface PeriodCloseCheck {

    List<Issue> check(String period, LocalDate from, LocalDate to);

    /**
     * @param blocking a blocking issue stops the hard close; a warning does not
     * @param link     the web route where the issue is fixed
     */
    record Issue(String area, String code, String message, long count, boolean blocking, String link) {
    }
}
