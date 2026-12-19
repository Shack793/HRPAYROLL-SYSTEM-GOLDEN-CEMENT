// What the buyers see of stock and the production plan: raw materials and packaging, and the materials the planned runs still need.
package com.pms.finance.procurement.internal;

import com.pms.finance.inventory.InventoryApi;
import com.pms.finance.operations.OperationsAccess;
import com.pms.finance.platform.security.Permission;
import com.pms.finance.procurement.ProcurementViews.PurchasePlanMaterialView;
import com.pms.finance.procurement.ProcurementViews.PurchasePlanOrderView;
import com.pms.finance.procurement.ProcurementViews.PurchasePlanView;
import com.pms.finance.procurement.ProcurementViews.PurchaseStockView;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
class PurchaseStock {

    private static final Map<String, String> PLAN_WORDS = Map.of("PLANNED", "Planned", "IN_PROGRESS", "In progress");

    private final JdbcClient jdbc;
    private final OperationsAccess access;
    private final InventoryApi inventory;

    PurchaseStock(JdbcClient jdbc, OperationsAccess access, InventoryApi inventory) {
        this.jdbc = jdbc;
        this.access = access;
        this.inventory = inventory;
    }

    List<PurchaseStockView> stock() {
        access.require(Permission.PROCUREMENT_VIEW, "see the stock");
        return inventory.purchasableStock().stream().filter(s -> !"SPARE".equals(s.kind())).map(s -> new PurchaseStockView(s.id(), s.code(), s.name(), s.kind(), s.uom(), s.critical(), s.onHand(),
                s.inProduction(), s.reorderLevel(), s.belowReorder())).toList();
    }

    PurchasePlanView plan() {
        access.require(Permission.PROCUREMENT_VIEW, "see the production plan");
        List<PurchasePlanOrderView> plans = jdbc.sql("""
                SELECT o.id, o.prod_no, i.name AS cement, o.planned_for, o.planned_tonnes, o.status
                FROM production.orders o JOIN inventory.items i ON i.id = o.item_id
                WHERE o.status IN ('PLANNED','IN_PROGRESS') ORDER BY o.planned_for, o.prod_no
                """).query((rs, n) -> new PurchasePlanOrderView(rs.getObject("id", UUID.class), rs.getString("prod_no"), rs.getString("cement"),
                rs.getObject("planned_for", LocalDate.class), rs.getBigDecimal("planned_tonnes"), rs.getString("status"),
                PurchaseRules.words(PLAN_WORDS, rs.getString("status")))).list();
        Map<UUID, InventoryApi.StockLine> held = inventory.purchasableStock().stream().collect(Collectors.toMap(InventoryApi.StockLine::id, Function.identity()));
        List<PurchasePlanMaterialView> materials = jdbc.sql("""
                SELECT m.item_id, sum(greatest(o.planned_tonnes * m.qty_per_tonne * (1 + m.allowance_pct / 100) - m.issued, 0)) AS needed
                FROM production.order_materials m JOIN production.orders o ON o.id = m.order_id
                WHERE o.status IN ('PLANNED','IN_PROGRESS') GROUP BY m.item_id
                """).query((rs, n) -> Map.entry(rs.getObject("item_id", UUID.class), rs.getBigDecimal("needed").setScale(3, java.math.RoundingMode.HALF_UP))).list().stream()
                .filter(e -> held.containsKey(e.getKey()))
                .map(e -> {
                    InventoryApi.StockLine s = held.get(e.getKey());
                    return new PurchasePlanMaterialView(s.id(), s.code(), s.name(), s.kind(), s.uom(), e.getValue(), s.onHand(), e.getValue().subtract(s.onHand()).max(BigDecimal.ZERO));
                })
                .sorted(Comparator.comparing(PurchasePlanMaterialView::shortBy).reversed().thenComparing(PurchasePlanMaterialView::name)).toList();
        return new PurchasePlanView(plans, materials);
    }
}
