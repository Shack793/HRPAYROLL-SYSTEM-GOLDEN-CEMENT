package com.pms.finance.reporting.internal;

import com.pms.finance.ledger.PeriodCloseCheck;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/** Independently compares transaction tax schedules with the posted control accounts, in base currency. */
@Service
public class TaxReconciliation implements PeriodCloseCheck {
    private final JdbcClient jdbc;
    public TaxReconciliation(JdbcClient jdbc) { this.jdbc = jdbc; }

    public List<Map<String, Object>> rows(LocalDate from, LocalDate to) {
        Map<String, BigDecimal> expected = new LinkedHashMap<>();
        jdbc.sql("""
                SELECT account, sum(amount) AS amount FROM (
                  SELECT bt.input_account AS account, round(bt.amount * b.fx_rate,2) AS amount
                  FROM payables.bill_taxes bt JOIN payables.bills b ON b.id=bt.bill_id
                  WHERE b.status IN ('POSTED','PART_PAID','PAID') AND b.bill_date BETWEEN :f AND :t
                  UNION ALL
                  SELECT bt.input_account, -round(n.tax_amount * bt.amount / b.tax_total * n.fx_rate,2)
                  FROM payables.debit_notes n JOIN payables.bills b ON b.id=n.bill_id
                  JOIN payables.bill_taxes bt ON bt.bill_id=b.id JOIN ledger.journal_entries e ON e.id=n.posted_entry_id
                  WHERE n.status='POSTED' AND n.tax_amount>0 AND b.tax_total>0 AND e.entry_date BETWEEN :f AND :t
                  UNION ALL
                  SELECT it.output_account, it.amount FROM billing.invoice_taxes it JOIN billing.invoices i ON i.id=it.invoice_id
                  WHERE i.kind IN ('INVOICE','DEBIT_NOTE') AND i.status NOT IN ('DRAFT','DISCARDED') AND i.invoice_date BETWEEN :f AND :t
                  UNION ALL
                  SELECT x->>'account', -(x->>'amount')::numeric FROM receivables.credit_notes n, jsonb_array_elements(n.tax_split) x
                  WHERE n.status='APPROVED' AND (n.decided_at AT TIME ZONE 'Africa/Accra')::date BETWEEN :f AND :t
                  UNION ALL
                  SELECT 'wht_payable', round(i.wht_amount * coalesce(i.payment_fx_rate,b.fx_rate),2)
                  FROM payables.payment_run_items i JOIN payables.bills b ON b.id=i.bill_id
                  WHERE i.status='PAID' AND (i.paid_at AT TIME ZONE 'Africa/Accra')::date BETWEEN :f AND :t
                ) x GROUP BY account
                """).param("f", from).param("t", to).query((rs, n) -> {
                    expected.merge(rs.getString("account"), rs.getBigDecimal("amount"), BigDecimal::add);
                    return 0;
                }).list();
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> a : jdbc.sql("""
                SELECT code,name,purpose FROM ledger.accounts WHERE purpose IN
                  ('vat_input','nhil_input','getfund_input','vat_output','nhil_output','getfund_output','covid_output','wht_payable')
                ORDER BY purpose,code
                """).query().listOfRows()) {
            String code = (String) a.get("code");
            String purpose = (String) a.get("purpose");
            boolean input = purpose.endsWith("_input");
            boolean wht = "wht_payable".equals(purpose);
            BigDecimal schedule = expected.getOrDefault(code, BigDecimal.ZERO).add(expected.getOrDefault(purpose, BigDecimal.ZERO));
            BigDecimal ledger = jdbc.sql("SELECT coalesce(sum(" + (wht ? "credit" : input ? "debit-credit" : "credit-debit")
                    + "),0) FROM ledger.journal_lines WHERE account_code=:a AND entry_date BETWEEN :f AND :t")
                    .param("a", code).param("f", from).param("t", to).query(BigDecimal.class).single();
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("account", code); r.put("tax", a.get("name"));
            r.put("basis", wht ? "WHT schedule / ledger credits raised" : input ? "Return input / net ledger debits" : "Return output / net ledger credits");
            r.put("schedule", schedule); r.put("ledger", ledger); r.put("difference", ledger.subtract(schedule));
            r.put("status", ledger.subtract(schedule).abs().compareTo(BigDecimal.ONE) > 0 ? "Review" : "Agrees");
            out.add(r);
        }
        return out;
    }

    @Override
    public List<Issue> check(String period, LocalDate from, LocalDate to) {
        long count = rows(from,to).stream().filter(r -> "Review".equals(r.get("status"))).count();
        return count == 0 ? List.of() : List.of(new Issue("Tax", "TAX_RECONCILIATION", count
                + " tax control account(s) differ from their schedules by more than GHS 1.00", count, false,
                "/finance/reports/tax-reconciliation?from=" + from + "&to=" + to));
    }
}
