package com.pms.finance.inventory.internal;

import com.pms.finance.inventory.InventoryApi;
import com.pms.finance.inventory.InventoryEvents;
import com.pms.finance.operations.OperationsAccess;
import com.pms.finance.platform.Excel;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.PageResult;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.ConflictException;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The stock ledger. Every change is one or more movements; the database keeps the balances and refuses
 * anything that would take raw materials or packaging below zero. A source (a ticket, a production
 * transaction, a loading slip, an adjustment) posts its movements once.
 */
@Service
@Transactional
public class StockLedger implements InventoryApi {

    static final Set<String> LOCATIONS = Set.of(RAW_MATERIALS, PRODUCTION, FINISHED_GOODS, STORES);
    private static final Set<String> KINDS = Set.of("RAW_MATERIAL", "PACKAGING", "FINISHED_GOOD", "SPARE");
    private static final Set<String> SPARE_UNITS = Set.of("PIECE", "SET", "LITRE", "KG", "METRE");
    private static final Pattern CODE = Pattern.compile("^[A-Z0-9][A-Z0-9.-]{1,39}$");
    private static final BigDecimal MAX_QTY = new BigDecimal("1000000");

    private static final String ITEM = "SELECT id, code, name, kind, uom, sku, kg_per_unit, active FROM inventory.items";

    private final JdbcClient jdbc;
    private final AuditService audit;
    private final FinanceClock clock;
    private final ApplicationEventPublisher events;

    public StockLedger(JdbcClient jdbc, AuditService audit, FinanceClock clock, ApplicationEventPublisher events) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.clock = clock;
        this.events = events;
    }

    /* ================================================================ InventoryApi */

    @Override
    @Transactional(readOnly = true)
    public Optional<Item> item(UUID id) {
        return jdbc.sql(ITEM + " WHERE id = :id").param("id", id).query(Item.class).optional();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Item> item(String code) {
        return code == null ? Optional.empty()
                : jdbc.sql(ITEM + " WHERE code = :c").param("c", code.strip().toUpperCase(Locale.ROOT)).query(Item.class).optional();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Item> finishedGood(String sku) {
        return sku == null ? Optional.empty() : jdbc.sql(ITEM + " WHERE sku = :s").param("s", sku).query(Item.class).optional();
    }

    @Override
    @Transactional
    public Optional<Item> finishedGoodFor(String sku, String uom) {
        Optional<Item> found = finishedGood(sku);
        if (found.isPresent() || sku == null) {
            return found;
        }
        Map<String, Object> p = jdbc.sql("SELECT name, category, kg_per_unit FROM pricing.products WHERE sku = :s").param("s", sku)
                .query().listOfRows().stream().findFirst().orElse(null);
        if (p == null || !String.valueOf(p.get("category")).startsWith("CEMENT") || !sku.matches("^[A-Z0-9][A-Z0-9.-]{1,39}$")) {
            return Optional.empty();
        }
        boolean bulk = "TONNE".equals(uom);
        jdbc.sql("""
                INSERT INTO inventory.items (id, code, name, kind, uom, sku, kg_per_unit)
                VALUES (:id, :code, :name, 'FINISHED_GOOD', :uom, :sku, :kg) ON CONFLICT DO NOTHING
                """).param("id", Ids.newId()).param("code", sku).param("name", p.get("name")).param("uom", bulk ? "TONNE" : "BAG")
                .param("sku", sku).param("kg", bulk ? null : p.get("kg_per_unit")).update();
        return finishedGood(sku);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Item> rawMaterials() {
        return jdbc.sql(ITEM + " WHERE kind = 'RAW_MATERIAL' AND active ORDER BY name").query(Item.class).list();
    }

    @Override
    @Transactional(readOnly = true)
    public List<Item> purchasable() {
        return jdbc.sql(ITEM + " WHERE kind IN ('RAW_MATERIAL','PACKAGING','SPARE') AND active ORDER BY name").query(Item.class).list();
    }

    @Override
    @Transactional(readOnly = true)
    public List<Shortage> belowReorder(int limit) {
        return items().stream().filter(StockLedger::isBelowReorder)
                .map(i -> new Shortage(i.id(), i.code(), i.name(), i.kind(), i.uom(), onHand(i), i.reorderLevel()))
                .sorted(Comparator.comparing((Shortage s) -> s.onHand().subtract(s.reorderLevel()))).limit(limit).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<StockLine> purchasableStock() {
        return items().stream().filter(i -> i.active() && List.of("RAW_MATERIAL", "PACKAGING", "SPARE").contains(i.kind()))
                .map(i -> new StockLine(i.id(), i.code(), i.name(), i.kind(), i.uom(), i.critical(), onHand(i), "RAW_MATERIAL".equals(i.kind()) ? i.inProduction() : null,
                        i.reorderLevel(), isBelowReorder(i)))
                .sorted(Comparator.comparing(StockLine::name)).toList();
    }

    private static BigDecimal onHand(StockItemView i) {
        return "SPARE".equals(i.kind()) ? i.inStores() : i.inWarehouse();
    }

    private static boolean isBelowReorder(StockItemView i) {
        return i.active() && i.reorderLevel() != null && !"FINISHED_GOOD".equals(i.kind()) && onHand(i).compareTo(i.reorderLevel()) < 0;
    }

    @Override
    @Transactional(readOnly = true)
    public BigDecimal balance(UUID itemId, String location) {
        return jdbc.sql("SELECT quantity FROM inventory.balances WHERE item_id = :i AND location = :l").param("i", itemId).param("l", location)
                .query(BigDecimal.class).optional().orElse(BigDecimal.ZERO.setScale(3));
    }

    @Override
    public void receive(UUID ticketId, String ticketNo, UUID itemId, BigDecimal tonnes, OffsetDateTime at, String note) {
        Item item = item(itemId).orElseThrow(() -> NotFoundException.of("Material", itemId));
        if (!"RAW_MATERIAL".equals(item.kind())) {
            throw new BusinessRuleException("NOT_RAW_MATERIAL", item.name() + " is not a raw material.");
        }
        boolean first = !posted("WEIGHBRIDGE_TICKET", ticketId, "RECEIPT");
        post(new Posting("RECEIPT", "WEIGHBRIDGE_TICKET", ticketId, ticketNo, at, note, List.of(new Posting.Line(itemId, RAW_MATERIALS, tonnes))));
        if (first) {
            events.publishEvent(new InventoryEvents.RawMaterialReceived(ticketId, ticketNo, itemId, tonnes, at));
        }
    }

    @Override
    public void correctReceipt(UUID correctionId, String ticketNo, UUID itemId, BigDecimal tonnesDifference, String note) {
        if (tonnesDifference.signum() == 0) {
            return;
        }
        post(new Posting("CORRECTION", "WEIGHBRIDGE_CORRECTION", correctionId, ticketNo, clock.now(), note,
                List.of(new Posting.Line(itemId, RAW_MATERIALS, tonnesDifference))));
    }

    @Override
    public void post(Posting p) {
        if (p.lines() == null || p.lines().isEmpty()) {
            return;
        }
        if (posted(p.sourceType(), p.sourceId(), p.kind())) {
            return; // the same source already posted these movements
        }
        CurrentUser u = CurrentUserProvider.current();
        OffsetDateTime at = p.at() != null ? p.at() : clock.now();
        for (Posting.Line line : p.lines()) {
            Item item = item(line.itemId()).orElseThrow(() -> NotFoundException.of("Material", line.itemId()));
            BigDecimal qty = line.quantity();
            if (qty == null || qty.signum() == 0) {
                continue;
            }
            if (qty.abs().compareTo(MAX_QTY) > 0 || qty.stripTrailingZeros().scale() > (whole(item) ? 0 : 3)) {
                throw new BusinessRuleException("BAD_QUANTITY", item.name() + " is counted in " + unit(item)
                        + (whole(item) ? " (whole numbers)" : " (up to three decimals)") + ".");
            }
            if (!LOCATIONS.contains(line.location())) {
                throw new IllegalArgumentException("Unknown location " + line.location());
            }
            jdbc.sql("""
                    INSERT INTO inventory.movements (occurred_at, item_id, location, kind, quantity, balance_after, source_type, source_id,
                        source_ref, note, actor_id, actor_name)
                    VALUES (:at, :item, :loc, :kind, :qty, 0, :st, :sid, :ref, :note, :actor, :actorName)
                    """).param("at", at).param("item", item.id()).param("loc", line.location()).param("kind", p.kind())
                    .param("qty", qty).param("st", p.sourceType()).param("sid", p.sourceId()).param("ref", p.sourceRef())
                    .param("note", OperationsAccess.text(p.note(), 500, "The note")).param("actor", u.id()).param("actorName", u.label())
                    .update();
        }
    }

    boolean posted(String sourceType, UUID sourceId, String kind) {
        return jdbc.sql("SELECT count(*) FROM inventory.movements WHERE source_type = :t AND source_id = :s AND kind = :k")
                .param("t", sourceType).param("s", sourceId).param("k", kind).query(Long.class).single() > 0;
    }

    static boolean whole(Item item) {
        return !Set.of("TONNE", "LITRE", "KG", "METRE").contains(item.uom());
    }

    static String unit(Item item) {
        return switch (item.uom()) {
            case "TONNE" -> "tonnes";
            case "BAG" -> "bags";
            case "SET" -> "sets";
            case "LITRE" -> "litres";
            case "KG" -> "kg";
            case "METRE" -> "metres";
            default -> "pieces";
        };
    }

    /* ================================================================ packaging, counted in */

    /**
     * Paper bags and other packaging arrive counted, not weighed. Raw materials never come in this way: only
     * through a weighbridge ticket. {@code id} comes from the screen, so pressing twice posts once.
     */
    public Map<String, Object> receivePackaging(PackagingReceipt in) {
        if (in.id() == null) {
            throw new BusinessRuleException("ID_REQUIRED", "Send the receipt id.");
        }
        Item item = item(in.itemId()).orElseThrow(() -> new BusinessRuleException("UNKNOWN_ITEM", "Choose the packaging received."));
        if (!"PACKAGING".equals(item.kind()) || !item.active()) {
            throw new BusinessRuleException("WEIGHBRIDGE_ONLY", item.name() + " is not packaging. Raw materials come in through the weighbridge only.");
        }
        BigDecimal qty = OperationsAccess.positive(in.quantity(), MAX_QTY, "Enter how many " + unit(item) + " were received.");
        String supplier = OperationsAccess.requiredText(in.supplierName(), 120, "Enter the supplier.");
        String deliveryNote = OperationsAccess.requiredText(in.deliveryNote(), 60, "Enter the supplier's delivery note number.");
        if (posted("PACKAGING_RECEIPT", in.id(), "RECEIPT")) {
            throw new ConflictException("This receipt was already recorded.");
        }
        post(new Posting("RECEIPT", "PACKAGING_RECEIPT", in.id(), deliveryNote, clock.now(), "From " + supplier
                + (in.note() == null || in.note().isBlank() ? "" : ". " + in.note().strip()), List.of(new Posting.Line(item.id(), RAW_MATERIALS, qty))));
        Map<String, Object> after = Map.of("item", item.code(), "quantity", qty, "supplier", supplier, "deliveryNote", deliveryNote);
        audit.record("inventory.packaging_received", "item", item.id(), null, after);
        return after;
    }

    /* ================================================================ items */

    @Transactional(readOnly = true)
    public List<StockItemView> items() {
        return jdbc.sql("""
                SELECT i.id, i.code, i.name, i.kind, i.uom, i.sku, i.kg_per_unit, i.reorder_level, i.active,
                       coalesce(rm.quantity, 0) AS in_warehouse, coalesce(pr.quantity, 0) AS in_production, coalesce(fg.quantity, 0) AS in_store,
                       coalesce(st.quantity, 0) AS in_stores, i.critical,
                       (SELECT max(m.occurred_at) FROM inventory.movements m WHERE m.item_id = i.id) AS last_movement
                FROM inventory.items i
                LEFT JOIN inventory.balances rm ON rm.item_id = i.id AND rm.location = 'RAW_MATERIALS'
                LEFT JOIN inventory.balances pr ON pr.item_id = i.id AND pr.location = 'PRODUCTION'
                LEFT JOIN inventory.balances fg ON fg.item_id = i.id AND fg.location = 'FINISHED_GOODS'
                LEFT JOIN inventory.balances st ON st.item_id = i.id AND st.location = 'STORES'
                ORDER BY NOT i.active, CASE i.kind WHEN 'RAW_MATERIAL' THEN 0 WHEN 'PACKAGING' THEN 1 WHEN 'SPARE' THEN 3 ELSE 2 END, i.name
                """).query(StockItemView.class).list();
    }

    public StockItemView saveItem(UUID id, ItemInput in) {
        String code = Optional.ofNullable(in.code()).orElse("").strip().toUpperCase(Locale.ROOT);
        if (!CODE.matcher(code).matches()) {
            throw new BusinessRuleException("BAD_CODE", "Use 2 to 40 capital letters, digits, dots or dashes for the code, for example CLINKER.");
        }
        String name = OperationsAccess.requiredText(in.name(), 120, "Enter the name.");
        String kind = Optional.ofNullable(in.kind()).orElse("").toUpperCase(Locale.ROOT);
        if (!KINDS.contains(kind)) {
            throw new BusinessRuleException("BAD_KIND", "Choose raw material, packaging, finished good or spare part.");
        }
        String uom = switch (kind) {
            case "RAW_MATERIAL" -> "TONNE";
            case "PACKAGING" -> "PIECE";
            case "SPARE" -> spareUnit(in.uom());
            default -> "TONNE".equalsIgnoreCase(in.uom()) ? "TONNE" : "BAG";
        };
        String sku = "FINISHED_GOOD".equals(kind) ? OperationsAccess.requiredText(in.sku(), 40, "Enter the product code it is sold as.") : null;
        if (sku != null && jdbc.sql("SELECT count(*) FROM pricing.products WHERE sku = :s").param("s", sku).query(Long.class).single() == 0) {
            throw new BusinessRuleException("UNKNOWN_PRODUCT", "No product " + sku + " is on the price lists.");
        }
        BigDecimal kg = "BAG".equals(uom) ? in.kgPerUnit() : null;
        if ("BAG".equals(uom) && (kg == null || kg.signum() <= 0 || kg.compareTo(new BigDecimal("100")) > 0)) {
            throw new BusinessRuleException("BAG_WEIGHT", "Enter the bag weight in kg (for example 50).");
        }
        BigDecimal reorder = in.reorderLevel();
        if (reorder != null && reorder.signum() < 0) {
            throw new BusinessRuleException("BAD_REORDER", "The reorder level can't be negative.");
        }
        boolean active = in.active() == null || in.active();
        boolean critical = "SPARE".equals(kind) && Boolean.TRUE.equals(in.critical());
        if (id == null) {
            id = Ids.newId();
            jdbc.sql("""
                    INSERT INTO inventory.items (id, code, name, kind, uom, sku, kg_per_unit, reorder_level, active, critical)
                    VALUES (:id, :code, :name, :kind, :uom, :sku, :kg, :reorder, :active, :critical)
                    """).param("id", id).param("code", code).param("name", name).param("kind", kind).param("uom", uom).param("sku", sku)
                    .param("kg", kg).param("reorder", reorder).param("active", active).param("critical", critical).update();
            StockItemView created = itemView(id);
            audit.record("inventory.item_added", "item", id, null, created);
            return created;
        }
        StockItemView before = itemView(id);
        boolean used = jdbc.sql("SELECT count(*) FROM inventory.movements WHERE item_id = :i").param("i", id).query(Long.class).single() > 0;
        if (used && (!before.kind().equals(kind) || !before.uom().equals(uom) || !before.code().equals(code)
                || (before.kgPerUnit() != null && kg != null && before.kgPerUnit().compareTo(kg) != 0))) {
            throw new BusinessRuleException("ITEM_IN_USE", before.name() + " already has stock movements: its code, kind and unit can't change.");
        }
        jdbc.sql("""
                UPDATE inventory.items SET code = :code, name = :name, kind = :kind, uom = :uom, sku = :sku, kg_per_unit = :kg,
                    reorder_level = :reorder, active = :active, critical = :critical, updated_at = now() WHERE id = :id
                """).param("code", code).param("name", name).param("kind", kind).param("uom", uom).param("sku", sku).param("kg", kg)
                .param("reorder", reorder).param("active", active).param("critical", critical).param("id", id).update();
        StockItemView after = itemView(id);
        audit.record("inventory.item_updated", "item", id, before, after);
        return after;
    }

    private static String spareUnit(String uom) {
        String u = uom == null || uom.isBlank() ? "PIECE" : uom.strip().toUpperCase(Locale.ROOT);
        if (!SPARE_UNITS.contains(u)) {
            throw new BusinessRuleException("BAD_UOM", "Count a spare part in pieces, sets, litres, kg or metres.");
        }
        return u;
    }

    @Transactional(readOnly = true)
    public StockItemView itemView(UUID id) {
        return items().stream().filter(i -> i.id().equals(id)).findFirst().orElseThrow(() -> NotFoundException.of("Material", id));
    }

    /* ================================================================ movements */

    @Transactional(readOnly = true)
    public PageResult<MovementView> movements(UUID itemId, String location, String kind, LocalDate from, LocalDate to, Integer page, Integer size) {
        return movements(itemId, location, kind, from, to, PageResult.limit(size), PageResult.offset(page, size), page);
    }

    @Transactional(readOnly = true)
    public Excel.Download movementsExcel(UUID itemId, String location, String kind, LocalDate from, LocalDate to) {
        LocalDate end = to == null ? clock.today() : to;
        LocalDate start = from == null ? end.minusDays(30) : from;
        if (start.isAfter(end) || ChronoUnit.DAYS.between(start, end) > 366) {
            throw new BusinessRuleException("BAD_RANGE", "Choose a date range of up to a year, the start before the end.");
        }
        List<MovementView> rows = movements(itemId, location, kind, start, end, 100_000, 0, 0).items().reversed();
        List<List<Object>> out = new java.util.ArrayList<>();
        for (MovementView m : rows) {
            out.add(java.util.Arrays.asList(m.occurredAt(), m.itemName(), m.location(), m.kind(), m.quantity(), m.uom(), m.balanceAfter(), m.sourceRef(),
                    m.note(), m.actorName()));
        }
        return Excel.download("stock-movements-" + start + "-to-" + end, "Stock movements, " + start + " to " + end,
                List.of("When", "Material", "Where", "Movement", "Quantity", "Unit", "Balance after", "Reference", "Note", "By"), out);
    }

    private PageResult<MovementView> movements(UUID itemId, String location, String kind, LocalDate from, LocalDate to, int limit, int offset,
                                               Integer page) {
        Map<String, Object> args = new LinkedHashMap<>();
        StringBuilder where = new StringBuilder(" WHERE 1=1");
        if (itemId != null) {
            where.append(" AND m.item_id = :item");
            args.put("item", itemId);
        }
        if (location != null && !location.isBlank()) {
            where.append(" AND m.location = :loc");
            args.put("loc", location.strip().toUpperCase(Locale.ROOT));
        }
        if (kind != null && !kind.isBlank()) {
            where.append(" AND m.kind = :kind");
            args.put("kind", kind.strip().toUpperCase(Locale.ROOT));
        }
        if (from != null) {
            where.append(" AND m.occurred_at >= :from");
            args.put("from", from.atStartOfDay(clock.zone()).toOffsetDateTime());
        }
        if (to != null) {
            where.append(" AND m.occurred_at < :to");
            args.put("to", to.plusDays(1).atStartOfDay(clock.zone()).toOffsetDateTime());
        }
        long total = jdbc.sql("SELECT count(*) FROM inventory.movements m" + where).params(args).query(Long.class).single();
        args.put("limit", limit);
        args.put("offset", offset);
        List<MovementView> items = jdbc.sql("""
                SELECT m.id, m.occurred_at, m.recorded_at, m.item_id, i.code AS item_code, i.name AS item_name, i.uom, m.location, m.kind,
                       m.quantity, m.balance_after, m.source_type, m.source_ref, m.note, m.actor_name
                FROM inventory.movements m JOIN inventory.items i ON i.id = m.item_id""" + where
                + " ORDER BY m.id DESC LIMIT :limit OFFSET :offset").params(args).query(MovementView.class).list();
        return new PageResult<>(items, page == null ? 0 : page, limit, total);
    }

    /* ================================================================ summary */

    @Transactional(readOnly = true)
    public Map<String, Object> summary() {
        List<StockItemView> items = items().stream().filter(StockItemView::active).toList();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", items);
        out.put("belowReorder", items.stream().filter(StockLedger::isBelowReorder).map(StockItemView::code).toList());
        out.put("unrecordedOutput", items.stream().filter(i -> i.inStore().signum() < 0).map(StockItemView::code).toList());
        out.put("pendingAdjustments", jdbc.sql("SELECT count(*) FROM inventory.adjustments WHERE status = 'PENDING'").query(Long.class).single());
        out.put("pendingCounts", jdbc.sql("SELECT count(*) FROM inventory.counts WHERE status = 'SUBMITTED'").query(Long.class).single());
        out.put("pendingDisposals", jdbc.sql("SELECT count(*) FROM inventory.disposals WHERE status = 'PENDING'").query(Long.class).single());
        LocalDate today = clock.today();
        out.put("receivedToday", jdbc.sql("""
                SELECT i.code, i.name, i.uom, sum(m.quantity) AS quantity FROM inventory.movements m JOIN inventory.items i ON i.id = m.item_id
                WHERE m.kind = 'RECEIPT' AND m.occurred_at >= :from GROUP BY i.code, i.name, i.uom ORDER BY i.name
                """).param("from", today.atStartOfDay(clock.zone()).toOffsetDateTime()).query().listOfRows());
        out.put("dispatchedToday", jdbc.sql("""
                SELECT i.code, i.name, i.uom, -sum(m.quantity) AS quantity FROM inventory.movements m JOIN inventory.items i ON i.id = m.item_id
                WHERE m.kind = 'DISPATCH' AND m.occurred_at >= :from GROUP BY i.code, i.name, i.uom ORDER BY i.name
                """).param("from", today.atStartOfDay(clock.zone()).toOffsetDateTime()).query().listOfRows());
        return out;
    }

    static BigDecimal tonnes(BigDecimal kg) {
        return kg.divide(new BigDecimal("1000"), 3, RoundingMode.HALF_UP);
    }

    /* ================================================================ shapes */

    public record StockItemView(UUID id, String code, String name, String kind, String uom, String sku, BigDecimal kgPerUnit,
                           BigDecimal reorderLevel, boolean active, BigDecimal inWarehouse, BigDecimal inProduction, BigDecimal inStore,
                           OffsetDateTime lastMovement, BigDecimal inStores, boolean critical) {
    }

    public record ItemInput(String code, String name, String kind, String uom, String sku, BigDecimal kgPerUnit, BigDecimal reorderLevel,
                            Boolean active, Boolean critical) {

        public ItemInput(String code, String name, String kind, String uom, String sku, BigDecimal kgPerUnit, BigDecimal reorderLevel,
                         Boolean active) {
            this(code, name, kind, uom, sku, kgPerUnit, reorderLevel, active, null);
        }
    }

    public record MovementView(long id, OffsetDateTime occurredAt, OffsetDateTime recordedAt, UUID itemId, String itemCode, String itemName,
                               String uom, String location, String kind, BigDecimal quantity, BigDecimal balanceAfter, String sourceType,
                               String sourceRef, String note, String actorName) {
    }

    public record PackagingReceipt(UUID id, UUID itemId, BigDecimal quantity, String supplierName, String deliveryNote, String note) {
    }
}
