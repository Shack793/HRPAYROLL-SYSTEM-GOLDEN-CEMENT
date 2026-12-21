package com.pms.finance.payables.internal;

import com.pms.finance.inventory.InventoryApi;
import com.pms.finance.platform.Json;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Uses the stock pool's remaining share at posting, without changing physical inventory quantities. */
@Component
class LandedCostPosting {
    private final InventoryApi inventory;
    private final JdbcClient jdbc;
    private final Json json;

    LandedCostPosting(InventoryApi inventory, JdbcClient jdbc, Json json) {
        this.inventory = inventory;
        this.jdbc = jdbc;
        this.json = json;
    }

    BigDecimal stockShare(String grn) {
        String raw = jdbc.sql("SELECT lines::text FROM payables.goods_received WHERE grn_no = :g").param("g", grn).query(String.class).single();
        List<Map<String, Object>> received = json.readList(raw);
        BigDecimal basis = BigDecimal.ZERO;
        BigDecimal kept = BigDecimal.ZERO;
        for (Map<String, Object> l : received) {
            BigDecimal qty = new BigDecimal(String.valueOf(l.get("quantity")));
            BigDecimal cost = new BigDecimal(String.valueOf(l.get("unitCost")));
            BigDecimal weight = cost.signum() > 0 ? qty.multiply(cost) : qty;
            var item = l.get("sku") == null ? java.util.Optional.<InventoryApi.Item>empty() : inventory.item(String.valueOf(l.get("sku")));
            BigDecimal ratio = BigDecimal.ONE;
            if (item.isPresent() && item.get().uom().equalsIgnoreCase(String.valueOf(l.get("uom")))) {
                // Pool all receipts for this material so one on-hand balance cannot fully cover several receipts.
                BigDecimal pool = jdbc.sql("""
                        SELECT coalesce(sum((line->>'quantity')::numeric),0) FROM payables.goods_received g,
                          jsonb_array_elements(g.lines) line
                        WHERE g.voided_at IS NULL AND line->>'sku' = :sku AND line->>'uom' = :uom
                        """).param("sku", l.get("sku")).param("uom", l.get("uom")).query(BigDecimal.class).single();
                String location = "SPARE".equals(item.get().kind()) ? InventoryApi.STORES : InventoryApi.RAW_MATERIALS;
                BigDecimal onHand = inventory.balance(item.get().id(), location).max(BigDecimal.ZERO);
                ratio = pool.signum() > 0 ? onHand.divide(pool, 10, RoundingMode.HALF_UP).min(BigDecimal.ONE) : BigDecimal.ONE;
            }
            basis = basis.add(weight);
            kept = kept.add(weight.multiply(ratio));
        }
        return basis.signum() == 0 ? BigDecimal.ONE : kept.divide(basis, 6, RoundingMode.HALF_UP).max(BigDecimal.ZERO).min(BigDecimal.ONE);
    }
}
