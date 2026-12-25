package com.pms.finance.billing.internal;

import com.pms.finance.ledger.PeriodCloseCheck;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** A month cannot close with deliveries still unbilled or drafts still open in it. */
@Component
class BillingCloseCheck implements PeriodCloseCheck {

    private final JdbcClient jdbc;

    BillingCloseCheck(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<Issue> check(String period, LocalDate from, LocalDate to) {
        List<Issue> issues = new ArrayList<>();
        long unbilled = jdbc.sql("""
                SELECT count(*) FROM billing.billable_items WHERE status IN ('UNBILLED','ON_DRAFT') AND delivery_date BETWEEN :f AND :t
                """).param("f", from).param("t", to).query(Long.class).single();
        if (unbilled > 0) {
            issues.add(new Issue("Billing", "UNBILLED", unbilled + " delivery line(s) in the month are not invoiced yet",
                    unbilled, true, "/finance/billing/unbilled"));
        }
        long drafts = jdbc.sql("""
                SELECT count(*) FROM billing.invoices WHERE status = 'DRAFT' AND bill_date BETWEEN :f AND :t
                """).param("f", from).param("t", to).query(Long.class).single();
        if (drafts > 0) {
            issues.add(new Issue("Billing", "DRAFTS", drafts + " draft invoice(s) for the month are not issued or discarded",
                    drafts, true, "/finance/billing/invoices?status=DRAFT"));
        }
        long unsigned = jdbc.sql("""
                SELECT count(*) FROM billing.invoices WHERE evat_status IN ('PENDING','FAILED') AND invoice_date BETWEEN :f AND :t
                """).param("f", from).param("t", to).query(Long.class).single();
        if (unsigned > 0) {
            issues.add(new Issue("Billing", "EVAT_UNSIGNED", unsigned + " invoice(s) are not yet signed through GRA E-VAT",
                    unsigned, false, "/finance/billing/invoices?evat=FAILED"));
        }
        // Sales controls, section 4: open customer balances must equal Trade receivables in the ledger.
        java.math.BigDecimal difference = jdbc.sql("""
                SELECT coalesce((SELECT sum(total - paid_total - credited_total - written_off_total) FROM billing.invoices
                                 WHERE status IN ('ISSUED','PART_PAID')), 0)
                     - coalesce((SELECT sum(debit) - sum(credit) FROM ledger.journal_lines
                                 WHERE account_code = (SELECT code FROM ledger.accounts WHERE purpose = 'receivables')), 0)
                """).query(java.math.BigDecimal.class).single();
        if (difference != null && difference.abs().compareTo(java.math.BigDecimal.ONE) > 0) {
            issues.add(new Issue("Billing", "RECEIVABLES_TIE_OUT", "Open customer balances differ from Trade receivables in the ledger by GHS "
                    + String.format("%,.2f", difference), 1, true, "/finance/reports/receivables-tie-out"));
        }
        return issues;
    }
}
