package com.pms.finance.payables.internal;

import com.pms.finance.ledger.AccountPurpose;
import com.pms.finance.ledger.JournalRequest;
import com.pms.finance.ledger.LedgerApi;
import com.pms.finance.ledger.PeriodCloseCheck;
import com.pms.finance.payables.PayablesApi.SubLedgerTie;
import com.pms.finance.platform.Amounts;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.Json;
import com.pms.finance.platform.NumberSeries;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The month-end side of payables: goods returned before they were invoiced, purchase price variance closed to cost of
 * sales (or part of it kept in stock), and the sub-ledgers tied out to the general ledger.
 */
@Service
public class PayablesAccruals {

    /** Differences below this (rounding of foreign-currency bills) are not reported as a tie-out break. */
    static final BigDecimal TIE_OUT_TOLERANCE = new BigDecimal("1.00");

    private final JdbcClient jdbc;
    private final LedgerApi ledger;
    private final NumberSeries numbers;
    private final AuditService audit;
    private final FinanceClock clock;
    private final Json json;

    public PayablesAccruals(JdbcClient jdbc, LedgerApi ledger, NumberSeries numbers, AuditService audit, FinanceClock clock, Json json) {
        this.jdbc = jdbc;
        this.ledger = ledger;
        this.numbers = numbers;
        this.audit = audit;
        this.clock = clock;
        this.json = json;
    }

    public record ReturnInput(String sku, BigDecimal quantity, String reason) {
    }

    public record PpvCloseInput(String period, BigDecimal inventoryPercent) {
    }

    /* ================================================================ returns before the invoice */

    /**
     * Goods sent back before the supplier billed them: the received quantity falls, so no bill can charge for them, and a
     * receipt that was valued is reversed for what went back (Dr goods received not invoiced, Cr stock).
     */
    @Transactional
    public Map<String, Object> returnGoods(String grnNo, ReturnInput in) {
        Map<String, Object> g = jdbc.sql("""
                SELECT g.*, s.name AS supplier_name FROM payables.goods_received g JOIN payables.suppliers s ON s.id = g.supplier_id
                WHERE g.grn_no = :n FOR UPDATE OF g
                """).param("n", grnNo).query().listOfRows().stream().findFirst().orElseThrow(() -> NotFoundException.of("Goods received note", grnNo));
        if (g.get("voided_at") != null) {
            throw new BusinessRuleException("GRN_VOIDED", grnNo + " was voided.");
        }
        if (in.quantity() == null || in.quantity().signum() <= 0) {
            throw new BusinessRuleException("QUANTITY_REQUIRED", "Enter the quantity sent back.");
        }
        if (in.reason() == null || in.reason().trim().length() < 3) {
            throw new BusinessRuleException("REASON_REQUIRED", "Say why the goods went back.");
        }
        String sku = in.sku() == null || in.sku().isBlank() ? null : in.sku().trim();
        List<Map<String, Object>> receiptLines = json.readList((String) jdbc.sql("SELECT lines::text FROM payables.goods_received WHERE id = :id")
                .param("id", g.get("id")).query(String.class).single());
        if (sku == null && receiptLines.size() > 1) {
            throw new BusinessRuleException("GRN_LINE_REQUIRED", "Choose the material code being returned from " + grnNo + ".");
        }
        String selectedSku = sku != null ? sku : receiptLines.isEmpty() ? null : (String) receiptLines.getFirst().get("sku");
        List<Map<String, Object>> lines = receiptLines.stream().filter(r -> selectedSku == null || selectedSku.equals(r.get("sku"))).toList();
        if (lines.isEmpty()) {
            throw new BusinessRuleException("NOT_ON_GRN", sku + " is not on " + grnNo + ".");
        }
        BigDecimal received = lines.stream().map(r -> new BigDecimal(String.valueOf(r.get("quantity")))).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal cost = new BigDecimal(String.valueOf(lines.getFirst().get("unitCost")));
        BigDecimal returned = jdbc.sql("SELECT coalesce(sum(quantity), 0) FROM payables.grn_returns WHERE grn_id = :g AND (CAST(:sku AS text) IS NULL OR sku IS NULL OR sku = :sku)")
                .param("g", g.get("id")).param("sku", selectedSku).query(BigDecimal.class).single();
        BigDecimal billed = jdbc.sql("""
                SELECT coalesce(sum(l.quantity), 0) FROM payables.bill_lines l JOIN payables.bills b ON b.id = l.bill_id
                WHERE l.grn_no = :n AND (CAST(:sku AS text) IS NULL OR l.sku IS NULL OR l.sku = :sku) AND b.status NOT IN ('REJECTED','VOID')
                """).param("n", grnNo).param("sku", selectedSku).query(BigDecimal.class).single();
        BigDecimal left = received.subtract(returned).subtract(billed);
        BigDecimal qty = Amounts.quantity(in.quantity());
        if (qty.compareTo(left) > 0) {
            throw new BusinessRuleException("RETURN_TOO_LARGE", "Only " + Amounts.quantityText(left.max(BigDecimal.ZERO)) + " of " + grnNo
                    + " is neither billed nor returned. Goods already billed go back on the supplier's credit note.");
        }
        BigDecimal base = Amounts.money(qty.multiply(cost).multiply((BigDecimal) g.get("fx_rate")));
        UUID id = Ids.newId();
        String no = numbers.next("GRR", clock.today().getYear());
        UUID entry = null;
        if (g.get("posted_entry_id") != null && base.signum() > 0) {
            entry = ledger.post(JournalRequest.on(clock.today()).source("goods_returned", id, no)
                    .memo("Returned to " + g.get("supplier_name") + " before billing · " + grnNo + " · " + in.reason().trim())
                    .debit(AccountPurpose.GRNI, base).supplier((UUID) g.get("supplier_id"))
                    .credit((String) g.get("inventory_account"), base)
                    .build()).id();
        }
        CurrentUser u = CurrentUserProvider.current();
        jdbc.sql("""
                INSERT INTO payables.grn_returns (id, return_no, grn_id, sku, quantity, base_amount, reason, entry_id, created_by, created_name)
                VALUES (:id, :no, :g, :sku, :q, :base, :reason, :e, :by, :name)
                """).param("id", id).param("no", no).param("g", g.get("id")).param("sku", selectedSku).param("q", qty)
                .param("base", entry == null ? Amounts.ZERO : base).param("reason", in.reason().trim()).param("e", entry)
                .param("by", u.id()).param("name", u.label()).update();
        audit.record("goods.returned", "goods_received", (UUID) g.get("id"), null, Map.of("returnNo", no, "grnNo", grnNo,
                "quantity", qty.toPlainString(), "value", (entry == null ? Amounts.ZERO : base).toPlainString()));
        return Map.of("id", id, "returnNo", no, "quantity", qty, "value", entry == null ? Amounts.ZERO : base);
    }

    public List<Map<String, Object>> returns(String grnNo) {
        return jdbc.sql("""
                SELECT r.*, g.grn_no FROM payables.grn_returns r JOIN payables.goods_received g ON g.id = r.grn_id
                WHERE (CAST(:n AS text) IS NULL OR g.grn_no = :n) ORDER BY r.created_at DESC, r.id DESC LIMIT 200
                """).param("n", grnNo).query().listOfRows();
    }

    /* ================================================================ purchase price variance */

    /** The month's purchase price variance still in its account, and what was closed already. */
    public Map<String, Object> ppv(String period) {
        YearMonth ym = period == null || period.isBlank() ? YearMonth.from(clock.today()) : YearMonth.parse(period);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("period", ym.toString());
        out.put("open", ppvOpen(ym));
        out.put("closes", jdbc.sql("SELECT * FROM payables.ppv_closes WHERE period = :p ORDER BY closed_at").param("p", ym.toString())
                .query().listOfRows());
        out.put("lines", jdbc.sql("""
                SELECT b.id AS bill_id, b.bill_no, s.name AS supplier_name, l.grn_no, l.description, l.quantity, l.ppv, l.fx_difference
                FROM payables.bill_lines l JOIN payables.bills b ON b.id = l.bill_id JOIN payables.suppliers s ON s.id = b.supplier_id
                JOIN ledger.journal_entries e ON e.id = b.posted_entry_id
                WHERE l.ppv <> 0 AND e.entry_date BETWEEN :f AND :t ORDER BY e.entry_date, b.bill_no
                """).param("f", ym.atDay(1)).param("t", ym.atEndOfMonth()).query().listOfRows());
        return out;
    }

    private BigDecimal ppvOpen(YearMonth ym) {
        return jdbc.sql("""
                SELECT coalesce(sum(l.debit - l.credit), 0) FROM ledger.journal_lines l
                WHERE l.account_code = (SELECT code FROM ledger.accounts WHERE purpose = 'ppv') AND l.entry_date BETWEEN :f AND :t
                """).param("f", ym.atDay(1)).param("t", ym.atEndOfMonth()).query(BigDecimal.class).single();
    }

    /**
     * Closes the month's purchase price variance: the part of it in goods still in stock (IAS 2), if any, to raw materials,
     * the rest to cost of sales. Dated the month's last day; a later bill dated in the month leaves a new balance to close.
     */
    @Transactional
    public Map<String, Object> closePpv(PpvCloseInput in) {
        YearMonth ym = in.period() == null || in.period().isBlank() ? YearMonth.from(clock.today()) : YearMonth.parse(in.period());
        BigDecimal pct = in.inventoryPercent() == null ? BigDecimal.ZERO : in.inventoryPercent();
        if (pct.signum() < 0 || pct.compareTo(Amounts.HUNDRED) > 0) {
            throw new BusinessRuleException("BAD_PERCENT", "The part kept in stock is between 0% and 100%.");
        }
        LocalDate date = ym.atEndOfMonth();
        if ("CLOSED".equals(ledger.periodStatus(date))) {
            throw new BusinessRuleException("PERIOD_CLOSED", ym + " is closed.");
        }
        BigDecimal open = ppvOpen(ym);
        if (open.signum() == 0) {
            throw new BusinessRuleException("NOTHING_TO_CLOSE", "There is no purchase price variance left in " + ym + ".");
        }
        BigDecimal toStock = Amounts.money(open.multiply(pct).divide(Amounts.HUNDRED, 10, RoundingMode.HALF_UP));
        BigDecimal toCost = open.subtract(toStock);
        UUID id = Ids.newId();
        JournalRequest.Builder j = JournalRequest.on(date).source("ppv_close", id, "PPV-" + ym)
                .memo("Purchase price variance for " + ym + " closed" + (toStock.signum() != 0 ? ", " + Amounts.quantityText(pct) + "% kept in stock" : ""));
        if (toCost.signum() != 0) {
            j.signed(AccountPurpose.COST_OF_SALES, toCost);
        }
        if (toStock.signum() != 0) {
            j.signed(AccountPurpose.INVENTORY_RAW, toStock);
        }
        j.signed(AccountPurpose.PPV, open.negate());
        LedgerApi.PostedEntry e = ledger.post(j.build());
        CurrentUser u = CurrentUserProvider.current();
        jdbc.sql("""
                INSERT INTO payables.ppv_closes (id, period, ppv_total, to_inventory, to_cost_of_sales, entry_id, closed_by, closed_name)
                VALUES (:id, :p, :total, :stock, :cost, :e, :by, :name)
                """).param("id", id).param("p", ym.toString()).param("total", open).param("stock", toStock).param("cost", toCost)
                .param("e", e.id()).param("by", u.id()).param("name", u.label()).update();
        audit.record("ppv.closed", "ppv_close", id, null, Map.of("period", ym.toString(), "total", open.toPlainString(),
                "toInventory", toStock.toPlainString(), "entryNo", e.entryNo()));
        return ppv(ym.toString());
    }

    /* ================================================================ tie-out */

    /**
     * The payables records against the general ledger at a date: open bills against trade payables, open advances against
     * advances to suppliers, and receipts not yet billed against goods received not invoiced. The month-end revaluation of
     * foreign bills (reversed the next day) is left out of the ledger side, since the bills are carried at their own rate.
     */
    public List<SubLedgerTie> tieOut(LocalDate asAt) {
        LocalDate at = asAt != null ? asAt : clock.today();
        BigDecimal bills = jdbc.sql("""
                SELECT coalesce(sum(x.amount), 0) FROM (
                  SELECT round(b.total * b.fx_rate, 2) AS amount FROM payables.bills b JOIN ledger.journal_entries e ON e.id = b.posted_entry_id
                  WHERE e.entry_date <= :at
                  UNION ALL
                  SELECT -round(i.amount * b.fx_rate, 2) FROM payables.payment_run_items i JOIN payables.bills b ON b.id = i.bill_id
                  JOIN ledger.journal_entries e ON e.id = i.paid_entry_id WHERE i.status = 'PAID' AND e.entry_date <= :at
                  UNION ALL
                  SELECT -round(n.total * n.fx_rate, 2) FROM payables.debit_notes n JOIN ledger.journal_entries e ON e.id = n.posted_entry_id
                  WHERE n.status = 'POSTED' AND e.entry_date <= :at
                  UNION ALL
                  SELECT -x.base_amount FROM payables.advance_applications x JOIN ledger.journal_entries e ON e.id = x.entry_id
                  WHERE e.entry_date <= :at) x
                """).param("at", at).query(BigDecimal.class).single();
        BigDecimal advances = jdbc.sql("""
                SELECT coalesce(sum(x.amount), 0) FROM (
                  SELECT round(a.amount * a.fx_rate, 2) AS amount FROM payables.advances a JOIN ledger.journal_entries e ON e.id = a.paid_entry_id
                  WHERE e.entry_date <= :at
                  UNION ALL
                  SELECT -round(x.amount * a.fx_rate, 2) FROM payables.advance_applications x JOIN payables.advances a ON a.id = x.advance_id
                  JOIN ledger.journal_entries e ON e.id = x.entry_id WHERE e.entry_date <= :at) x
                """).param("at", at).query(BigDecimal.class).single();
        BigDecimal grni = jdbc.sql("""
                SELECT coalesce(sum(x.amount), 0) FROM (
                  SELECT g.base_total AS amount FROM payables.goods_received g JOIN ledger.journal_entries e ON e.id = g.posted_entry_id
                  WHERE e.entry_date <= :at AND NOT EXISTS (SELECT 1 FROM ledger.journal_entries r WHERE r.reversal_of = e.id AND r.entry_date <= :at)
                  UNION ALL
                  SELECT -l.grn_cost FROM payables.bill_lines l JOIN payables.bills b ON b.id = l.bill_id
                  JOIN ledger.journal_entries e ON e.id = b.posted_entry_id WHERE l.grn_cost IS NOT NULL AND e.entry_date <= :at
                  UNION ALL
                  SELECT -r.base_amount FROM payables.grn_returns r JOIN ledger.journal_entries e ON e.id = r.entry_id WHERE e.entry_date <= :at) x
                """).param("at", at).query(BigDecimal.class).single();
        List<SubLedgerTie> out = new ArrayList<>();
        out.add(row("Trade payables", bills, ledgerBalance("payables", at, true)));
        out.add(row("Advances to suppliers", advances, ledgerBalance("supplier_advances", at, false)));
        out.add(row("Goods received not invoiced", grni, ledgerBalance("grni", at, true)));
        return out;
    }

    private static SubLedgerTie row(String area, BigDecimal sub, BigDecimal gl) {
        return new SubLedgerTie(area, sub, gl, gl.subtract(sub));
    }

    /** The account's balance on its normal side, leaving out revaluation entries and their reversals. */
    private BigDecimal ledgerBalance(String purpose, LocalDate at, boolean credit) {
        BigDecimal debitLessCredit = jdbc.sql("""
                SELECT coalesce(sum(l.debit - l.credit), 0) FROM ledger.journal_lines l JOIN ledger.journal_entries e ON e.id = l.entry_id
                WHERE l.account_code = (SELECT code FROM ledger.accounts WHERE purpose = :p) AND l.entry_date <= :at
                  AND e.source_type <> 'fx_revaluation'
                  AND NOT EXISTS (SELECT 1 FROM ledger.journal_entries o WHERE o.id = e.reversal_of AND o.source_type = 'fx_revaluation')
                """).param("p", purpose).param("at", at).query(BigDecimal.class).single();
        return credit ? debitLessCredit.negate() : debitLessCredit;
    }

    /* ================================================================ month-end checklist */

    @Component
    static class PayablesCloseCheck implements PeriodCloseCheck {
        private final JdbcClient jdbc;
        private final PayablesAccruals accruals;

        PayablesCloseCheck(JdbcClient jdbc, PayablesAccruals accruals) {
            this.jdbc = jdbc;
            this.accruals = accruals;
        }

        @Override
        public List<Issue> check(String period, LocalDate from, LocalDate to) {
            List<Issue> out = new ArrayList<>();
            long unposted = jdbc.sql("SELECT count(*) FROM payables.bills WHERE status IN ('DRAFT','PENDING_APPROVAL') AND bill_date BETWEEN :f AND :t")
                    .param("f", from).param("t", to).query(Long.class).single();
            if (unposted > 0) {
                out.add(new Issue("Payables", "UNPOSTED_BILLS", unposted + " supplier bill(s) dated in the month are not approved yet", unposted, true,
                        "/finance/payables/bills"));
            }
            long held = jdbc.sql("SELECT count(*) FROM payables.bills WHERE status = 'ON_HOLD' AND bill_date <= :t").param("t", to)
                    .query(Long.class).single();
            if (held > 0) {
                out.add(new Issue("Payables", "BILLS_ON_HOLD", held + " supplier bill(s) on hold for a match difference", held, false,
                        "/finance/payables/bills?status=ON_HOLD"));
            }
            long oldGrni = jdbc.sql("""
                    SELECT count(*) FROM payables.goods_received g
                    WHERE g.posted_entry_id IS NOT NULL AND g.voided_at IS NULL AND g.received_on < CAST(:t AS date) - 30
                      AND g.base_total - coalesce((SELECT sum(r.base_amount) FROM payables.grn_returns r WHERE r.grn_id = g.id), 0)
                        - coalesce((SELECT sum(l.grn_cost) FROM payables.bill_lines l JOIN payables.bills b ON b.id = l.bill_id
                                    WHERE l.grn_no = g.grn_no AND b.status IN ('POSTED','PART_PAID','PAID')), 0) > 0
                    """).param("t", to).query(Long.class).single();
            if (oldGrni > 0) {
                out.add(new Issue("Payables", "GRNI_OVER_30_DAYS", oldGrni + " receipt(s) received over 30 days ago are still not invoiced", oldGrni, false,
                        "/finance/payables/received"));
            }
            long expired = jdbc.sql("SELECT count(*) FROM payables.suppliers WHERE wht_exempt AND wht_exempt_expires_on < :t AND status = 'ACTIVE'")
                    .param("t", to).query(Long.class).single();
            if (expired > 0) {
                out.add(new Issue("Payables", "WHT_EXEMPTION_EXPIRED", expired + " supplier withholding exemption(s) have expired: tax is withheld again",
                        expired, false, "/finance/payables/suppliers"));
            }
            BigDecimal ppv = accruals.ppvOpen(YearMonth.parse(period));
            if (ppv.signum() != 0) {
                out.add(new Issue("Payables", "PPV_NOT_CLOSED", "GHS " + Amounts.moneyText(ppv) + " purchase price variance not closed to cost of sales",
                        1, false, "/finance/payables/received"));
            }
            for (SubLedgerTie t : accruals.tieOut(to)) {
                if (t.difference().abs().compareTo(TIE_OUT_TOLERANCE) > 0) {
                    out.add(new Issue("Payables", "TIE_OUT", t.area() + " differs from the ledger by GHS " + Amounts.moneyText(t.difference()),
                            1, false, "/finance/reports/payables-tie-out"));
                }
            }
            return out;
        }
    }
}
