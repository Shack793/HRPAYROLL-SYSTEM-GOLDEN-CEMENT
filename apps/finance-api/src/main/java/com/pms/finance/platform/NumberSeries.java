package com.pms.finance.platform;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Gapless document numbers (INV-2026-000001). A row-locked counter per series and year, taken
 * inside the transaction that uses the number: if that transaction rolls back, so does the number.
 * PostgreSQL sequences cannot be used for this because they skip numbers on rollback.
 */
@Service
public class NumberSeries {

    /** Golden Cement Ghana Ltd, in front of the numbers on its receipts, invoices and debit notes (GCGL-INV-2026-000001). */
    public static final String COMPANY_PREFIX = "GCGL-";

    private final JdbcClient jdbc;

    public NumberSeries(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Next number in a yearly series: {@code PREFIX-YYYY-NNNNNN}. */
    @Transactional(propagation = Propagation.MANDATORY)
    public String next(String series, int year) {
        long n = take(series, year);
        return "%s-%d-%06d".formatted(series, year, n);
    }

    /** Next number in a series that never restarts: {@code PREFIX-NNNNN} (customer and supplier codes). */
    @Transactional(propagation = Propagation.MANDATORY)
    public String nextPlain(String series) {
        long n = take(series, 0);
        return "%s-%05d".formatted(series, n);
    }

    private long take(String series, int year) {
        jdbc.sql("INSERT INTO platform.number_series (series, year, next_no) VALUES (:s, :y, 1) ON CONFLICT DO NOTHING")
                .param("s", series).param("y", year).update();
        return jdbc.sql("""
                UPDATE platform.number_series SET next_no = next_no + 1
                WHERE series = :s AND year = :y RETURNING next_no - 1
                """).param("s", series).param("y", year).query(Long.class).single();
    }
}
