package com.pms.finance.receivables;

import java.time.LocalDate;
import java.util.UUID;

/** Customer statements for the portal and e-mails. */
public interface StatementsApi {

    /** The statement as data (opening balance, lines with running balance, closing, ageing). */
    Object statement(UUID customerId, LocalDate from, LocalDate to);

    byte[] statementPdf(UUID customerId, LocalDate from, LocalDate to);
}
