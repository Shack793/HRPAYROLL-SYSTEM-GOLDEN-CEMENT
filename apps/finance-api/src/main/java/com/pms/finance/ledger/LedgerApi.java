package com.pms.finance.ledger;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;

/** Posting and balances. Every method runs inside the caller's transaction. */
public interface LedgerApi {

    /** Posts a balanced entry in an open month and returns its number (JE-2026-000123). */
    PostedEntry post(JournalRequest request);

    /** Posts the mirror image of an entry, dated {@code date}. An entry can be reversed once. */
    PostedEntry reverse(UUID entryId, LocalDate date, String memo);

    /** The account code that carries a purpose (receivables, vat_output, ...). */
    String accountFor(String purpose);

    /**
     * Balance on an account's normal side (positive = what the account normally carries), optionally
     * for one customer or supplier, up to and including {@code asAt} (null = everything).
     */
    BigDecimal balance(String purposeOrCode, UUID customerId, UUID supplierId, LocalDate asAt);

    /** Movement per account code between two dates, signed on each account's normal side. */
    Map<String, BigDecimal> movements(LocalDate from, LocalDate to);

    /** OPEN, SOFT_CLOSED or CLOSED. */
    String periodStatus(LocalDate date);

    /** Cedis per one unit of {@code currency} on {@code date} (latest rate on or before it). GHS is 1. */
    BigDecimal fxRate(String currency, LocalDate date);

    record PostedEntry(UUID id, String entryNo, String period, LocalDate date, BigDecimal total) {
    }
}
