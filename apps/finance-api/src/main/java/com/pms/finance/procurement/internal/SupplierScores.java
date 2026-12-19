// A supplier's score over the last 12 months: delivered on time, accepted quality and price against the lowest quote, in plain bands.
package com.pms.finance.procurement.internal;

import com.pms.finance.ledger.LedgerApi;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.procurement.ProcurementViews.SupplierScoreView;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
class SupplierScores {

    static final int MOST_PER_SUPPLIER_QUOTES = 200;
    private static final int ENOUGH = 3;

    private final JdbcClient jdbc;
    private final FinanceClock clock;
    private final LedgerApi ledger;

    SupplierScores(JdbcClient jdbc, FinanceClock clock, LedgerApi ledger) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.ledger = ledger;
    }

    @Transactional(readOnly = true)
    SupplierScoreView score(UUID supplierId) {
        LocalDate since = clock.today().minusMonths(12);
        Map<String, Object> r = jdbc.sql("""
                SELECT count(*) AS receipts,
                       count(*) FILTER (WHERE r.received_on <= o.deliver_by) AS on_time
                FROM procurement.receipts r JOIN procurement.orders o ON o.id = r.order_id
                WHERE o.supplier_id = :s AND r.voided_at IS NULL AND r.received_on >= :since
                """).param("s", supplierId).param("since", since).query().singleRow();
        int receipts = ((Number) r.get("receipts")).intValue();
        if (receipts < ENOUGH) {
            return new SupplierScoreView(receipts, false, null, null, null, null, null);
        }
        int onTime = percent(((Number) r.get("on_time")).doubleValue(), receipts);
        Map<String, Object> q = jdbc.sql("""
                SELECT coalesce(sum(rl.received), 0) AS received, coalesce(sum(rl.received - %s), 0) AS accepted
                FROM procurement.receipt_lines rl JOIN procurement.receipts r ON r.id = rl.receipt_id JOIN procurement.orders o ON o.id = r.order_id
                WHERE o.supplier_id = :s AND r.voided_at IS NULL AND r.received_on >= :since
                """.formatted(PurchaseRules.REJECTED_QTY)).param("s", supplierId).param("since", since).query().singleRow();
        BigDecimal received = (BigDecimal) q.get("received");
        Integer quality = received.signum() == 0 ? null : percent(((BigDecimal) q.get("accepted")).doubleValue(), received.doubleValue());
        Integer price = price(supplierId, since);
        double weighted = onTime * 40.0 + (quality == null ? 0 : quality * 40.0) + (price == null ? 0 : price * 20.0);
        double weights = 40.0 + (quality == null ? 0 : 40.0) + (price == null ? 0 : 20.0);
        int score = (int) Math.round(weighted / weights);
        return new SupplierScoreView(receipts, true, onTime, quality, price, score, score >= 80 ? "GOOD" : score >= 60 ? "FAIR" : "POOR");
    }

    private Integer price(UUID supplierId, LocalDate since) {
        List<Map<String, Object>> awarded = jdbc.sql("""
                SELECT o.quote_id, q.quote_request_id FROM procurement.orders o JOIN procurement.quotes q ON q.id = o.quote_id
                WHERE o.supplier_id = :s AND o.created_at::date >= :since AND o.status NOT IN ('REJECTED','CANCELLED') LIMIT :max
                """).param("s", supplierId).param("since", since).param("max", MOST_PER_SUPPLIER_QUOTES).query().listOfRows();
        if (awarded.isEmpty()) {
            return null;
        }
        double above = 0;
        for (Map<String, Object> a : awarded) {
            List<Map<String, Object>> quotes = jdbc.sql("SELECT id, currency, total FROM procurement.quotes WHERE quote_request_id = :r AND status = 'RECEIVED'")
                    .param("r", a.get("quote_request_id")).query().listOfRows();
            BigDecimal lowest = null;
            BigDecimal chosen = null;
            for (Map<String, Object> q : quotes) {
                BigDecimal ghs = ((BigDecimal) q.get("total")).multiply(ledger.fxRate((String) q.get("currency"), clock.today()));
                lowest = lowest == null || ghs.compareTo(lowest) < 0 ? ghs : lowest;
                if (q.get("id").equals(a.get("quote_id"))) {
                    chosen = ghs;
                }
            }
            if (lowest != null && chosen != null && lowest.signum() > 0) {
                above += chosen.subtract(lowest).divide(lowest, 6, RoundingMode.HALF_UP).doubleValue() * 100;
            }
        }
        return (int) Math.max(0, Math.round(100 - above / awarded.size()));
    }

    private static int percent(double part, double whole) {
        return (int) Math.round(part * 100.0 / whole);
    }
}
