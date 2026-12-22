package com.pms.finance.pricing.internal;

import com.pms.finance.approvals.ActionTypes;
import com.pms.finance.approvals.ApprovalHandler;
import com.pms.finance.approvals.ApprovalsApi;
import com.pms.finance.customers.CustomersApi;
import com.pms.finance.customers.CustomersApi.CustomerView;
import com.pms.finance.platform.Amounts;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.Json;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.pricing.PricingApi;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PricingService implements PricingApi, ApprovalHandler {

    static final Set<String> UOMS = Set.of("BAG", "TONNE", "KG", "TRIP", "EACH");
    static final Set<String> CATEGORIES = Set.of("CEMENT_BAGGED", "CEMENT_BULK", "SERVICE", "OTHER");

    private final JdbcClient jdbc;
    private final CustomersApi customers;
    private final ApprovalsApi approvals;
    private final AuditService audit;
    private final FinanceClock clock;
    private final Json json;
    private final Map<String, List<TaxCalculator.Component>> taxCache = new ConcurrentHashMap<>();
    private final org.springframework.beans.factory.ObjectProvider<WhtExemptions> exemptions;

    public PricingService(JdbcClient jdbc, CustomersApi customers, ApprovalsApi approvals, AuditService audit,
                          FinanceClock clock, Json json, org.springframework.beans.factory.ObjectProvider<WhtExemptions> exemptions) {
        this.jdbc = jdbc;
        this.exemptions = exemptions;
        this.customers = customers;
        this.approvals = approvals;
        this.audit = audit;
        this.clock = clock;
        this.json = json;
    }

    /* ---------------------------------------------------------------- quotes */

    @Override
    public Quote quote(UUID customerId, String sku, String uom, BigDecimal quantity, LocalDate date) {
        return tryQuote(customerId, sku, uom, quantity, date).orElseThrow(() -> new BusinessRuleException("NO_PRICE",
                "No price on " + date + " for " + sku + " (" + uom + ") for this customer.",
                Map.of("sku", sku, "uom", uom, "date", date.toString())));
    }

    @Override
    public Optional<Quote> tryQuote(UUID customerId, String sku, String uom, BigDecimal quantity, LocalDate date) {
        Product p = product(sku).orElseThrow(() -> new BusinessRuleException("UNKNOWN_PRODUCT",
                "Product " + sku + " is not known to finance. Sync it from the Products module first."));
        CustomerView c = customers.get(customerId);
        BigDecimal qty = Amounts.quantity(quantity);
        Optional<PriceRow> row = jdbc.sql("""
                SELECT i.unit_price, l.id AS list_id, l.code AS list_code, i.tax_code
                FROM pricing.price_list_items i JOIN pricing.price_lists l ON l.id = i.price_list_id
                WHERE l.status = 'ACTIVE' AND i.sku = :sku AND i.uom = :uom AND i.min_qty <= :qty
                  AND i.valid_from <= :d AND (i.valid_to IS NULL OR i.valid_to >= :d)
                  AND (l.customer_id = :cust OR l.id = :assigned
                       OR (l.customer_id IS NULL AND l.segment = :segment)
                       OR (l.customer_id IS NULL AND l.segment IS NULL))
                ORDER BY CASE WHEN l.customer_id = :cust THEN 0 WHEN l.id = :assigned THEN 1
                              WHEN l.segment = :segment THEN 2 ELSE 3 END,
                         l.priority DESC, i.min_qty DESC
                LIMIT 1
                """)
                .param("sku", sku).param("uom", uom).param("qty", qty).param("d", date).param("cust", customerId)
                .param("assigned", c.priceListId()).param("segment", c.segment())
                .query(PriceRow.class).optional();
        return row.map(r -> new Quote(sku, uom, qty, Amounts.unitPrice(r.unitPrice()),
                Amounts.extend(qty, r.unitPrice()), c.taxCodeFor(r.taxCode() != null ? r.taxCode() : p.taxCode()), r.listId(),
                r.listCode(), p.revenuePurpose(), p.name()));
    }

    @Override
    public Optional<WhtExemption> whtExemption(LocalDate on) {
        return exemptions.getObject().on(on);
    }

    @Override
    public TaxResult tax(String taxCode, BigDecimal net) {
        List<TaxCalculator.Component> components = taxCache.computeIfAbsent(taxCode, code -> {
            boolean exists = jdbc.sql("SELECT count(*) FROM pricing.tax_codes WHERE code = :c").param("c", code)
                    .query(Long.class).single() > 0;
            if (!exists) {
                throw new BusinessRuleException("UNKNOWN_TAX_CODE", "Tax code " + code + " does not exist.");
            }
            return jdbc.sql("""
                    SELECT component, rate, compound, output_purpose, input_purpose FROM pricing.tax_components
                    WHERE tax_code = :c ORDER BY seq
                    """).param("c", code).query((rs, i) -> new TaxCalculator.Component(rs.getString(1),
                    rs.getBigDecimal(2), rs.getBoolean(3), rs.getString(4), rs.getString(5))).list();
        });
        return TaxCalculator.compute(taxCode, net, components);
    }

    @Override
    public Optional<Product> product(String sku) {
        return jdbc.sql(PRODUCT_SELECT + " WHERE sku = :s").param("s", sku).query(Product.class).optional();
    }

    @Override
    public List<Product> products() {
        return jdbc.sql(PRODUCT_SELECT + " ORDER BY category, sku").query(Product.class).list();
    }

    @Override
    public BigDecimal tonnes(String sku, BigDecimal quantity, String uom) {
        if (quantity == null) {
            return BigDecimal.ZERO.setScale(3);
        }
        return switch (uom) {
            case "TONNE" -> Amounts.quantity(quantity);
            case "KG" -> quantity.divide(BigDecimal.valueOf(1000), 3, RoundingMode.HALF_UP);
            default -> product(sku).map(p -> p.kgPerUnit() == null ? BigDecimal.ZERO
                            : quantity.multiply(p.kgPerUnit()).divide(BigDecimal.valueOf(1000), 3, RoundingMode.HALF_UP))
                    .orElse(BigDecimal.ZERO.setScale(3));
        };
    }

    /* ---------------------------------------------------------------- products */

    @Override
    @Transactional
    public Product upsertProduct(ProductUpsert p) {
        return upsertProduct(new ProductInput(p.sku(), p.name(), p.category(), p.baseUom(), p.kgPerUnit(), null, p.taxCode(),
                p.active(), p.source()));
    }

    @Transactional
    public Product upsertProduct(ProductInput in) {
        if (in.sku() == null || !in.sku().matches("[A-Za-z0-9._-]{2,64}")) {
            throw new BusinessRuleException("BAD_SKU", "SKUs are 2 to 64 letters, digits, dots, dashes or underscores.");
        }
        if (in.baseUom() != null && !UOMS.contains(in.baseUom())) {
            throw new BusinessRuleException("BAD_UOM", "Units are BAG, TONNE, KG, TRIP or EACH.");
        }
        if (in.category() != null && !CATEGORIES.contains(in.category())) {
            throw new BusinessRuleException("BAD_CATEGORY", "Unknown product category " + in.category());
        }
        Optional<Product> before = product(in.sku());
        String category = in.category() != null ? in.category() : before.map(Product::category).orElse("OTHER");
        String revenue = in.revenuePurpose() != null ? in.revenuePurpose() : switch (category) {
            case "CEMENT_BAGGED" -> "sales_bagged";
            case "CEMENT_BULK" -> "sales_bulk";
            case "SERVICE" -> "haulage_income";
            default -> "other_income";
        };
        jdbc.sql("""
                INSERT INTO pricing.products (sku, name, category, base_uom, kg_per_unit, revenue_purpose, tax_code, active, source, updated_at)
                VALUES (:sku, :name, :cat, :uom, :kg, :rev, :tax, :active, :source, now())
                ON CONFLICT (sku) DO UPDATE SET name = EXCLUDED.name, category = EXCLUDED.category,
                  base_uom = EXCLUDED.base_uom, kg_per_unit = EXCLUDED.kg_per_unit, revenue_purpose = EXCLUDED.revenue_purpose,
                  tax_code = EXCLUDED.tax_code, active = EXCLUDED.active, source = EXCLUDED.source, updated_at = now()
                """)
                .param("sku", in.sku()).param("name", in.name() != null ? in.name() : before.map(Product::name).orElse(in.sku()))
                .param("cat", category)
                .param("uom", in.baseUom() != null ? in.baseUom() : before.map(Product::baseUom).orElse("EACH"))
                .param("kg", in.kgPerUnit() != null ? in.kgPerUnit() : before.map(Product::kgPerUnit).orElse(null))
                .param("rev", revenue)
                .param("tax", in.taxCode() != null ? in.taxCode() : before.map(Product::taxCode).orElse("STD"))
                .param("active", in.active() == null || in.active())
                .param("source", in.source() != null ? in.source() : "LOCAL")
                .update();
        Product after = product(in.sku()).orElseThrow();
        audit.record(before.isPresent() ? "product.updated" : "product.created", "product", in.sku(),
                before.orElse(null), after);
        return after;
    }

    /* ---------------------------------------------------------------- tax codes */

    public List<TaxCode> taxCodes() {
        List<TaxCode> codes = jdbc.sql("SELECT code, name, description, active FROM pricing.tax_codes ORDER BY code")
                .query((rs, i) -> new TaxCode(rs.getString(1), rs.getString(2), rs.getString(3), rs.getBoolean(4), new ArrayList<>()))
                .list();
        for (TaxCode t : codes) {
            t.components().addAll(jdbc.sql("""
                    SELECT seq, component, rate, compound, output_purpose, input_purpose FROM pricing.tax_components
                    WHERE tax_code = :c ORDER BY seq
                    """).param("c", t.code()).query(TaxComponentView.class).list());
        }
        return codes;
    }

    /* ---------------------------------------------------------------- price lists */

    public List<PriceList> priceLists() {
        return jdbc.sql(LIST_SELECT + " ORDER BY l.status, l.priority DESC, l.code").query(PriceList.class).list();
    }

    public PriceListDetail priceList(UUID id) {
        PriceList l = jdbc.sql(LIST_SELECT + " WHERE l.id = :id").param("id", id).query(PriceList.class).optional()
                .orElseThrow(() -> NotFoundException.of("Price list", id));
        List<PriceItem> items = jdbc.sql("""
                SELECT i.id, i.sku, p.name AS product_name, i.uom, i.min_qty, i.unit_price, i.tax_code, i.valid_from, i.valid_to
                FROM pricing.price_list_items i LEFT JOIN pricing.products p ON p.sku = i.sku
                WHERE i.price_list_id = :id ORDER BY i.sku, i.uom, i.min_qty, i.valid_from DESC
                """).param("id", id).query(PriceItem.class).list();
        List<PriceChange> changes = jdbc.sql("""
                SELECT id, change_no, price_list_id, effective_from, items::text AS items, reason, status,
                       approval_request_id, requested_name, created_at
                FROM pricing.price_changes WHERE price_list_id = :id ORDER BY created_at DESC
                """).param("id", id).query(PriceChange.class).list();
        return new PriceListDetail(l, items, changes);
    }

    @Transactional
    public PriceList createPriceList(PriceListInput in) {
        if (in.code() == null || in.code().isBlank() || in.name() == null || in.name().isBlank()) {
            throw new BusinessRuleException("CODE_REQUIRED", "A price list needs a code and a name.");
        }
        if (in.customerId() != null) {
            customers.get(in.customerId());
        }
        UUID id = Ids.newId();
        CurrentUser u = CurrentUserProvider.current();
        jdbc.sql("""
                INSERT INTO pricing.price_lists (id, code, name, currency, segment, customer_id, priority, status, created_name)
                VALUES (:id, :code, :name, 'GHS', :segment, :cust, :prio, 'ACTIVE', :by)
                """).param("id", id).param("code", in.code().trim().toUpperCase()).param("name", in.name().trim())
                .param("segment", in.segment()).param("cust", in.customerId())
                .param("prio", in.priority() == null ? 0 : in.priority()).param("by", u.label()).update();
        audit.record("price_list.created", "price_list", id, null, in);
        return priceList(id).list();
    }

    @Transactional
    public PriceList retirePriceList(UUID id) {
        PriceList before = priceList(id).list();
        jdbc.sql("UPDATE pricing.price_lists SET status = 'RETIRED' WHERE id = :id").param("id", id).update();
        audit.record("price_list.retired", "price_list", id, before, Map.of("status", "RETIRED"));
        return priceList(id).list();
    }

    /** New prices from a date. Nothing changes until the request is approved. */
    @Transactional
    public PriceChange requestPriceChange(UUID listId, PriceChangeInput in) {
        PriceList list = priceList(listId).list();
        if (in.items() == null || in.items().isEmpty()) {
            throw new BusinessRuleException("ITEMS_REQUIRED", "Add at least one price.");
        }
        LocalDate from = in.effectiveFrom() != null ? in.effectiveFrom() : clock.today();
        for (PriceChangeItem it : in.items()) {
            product(it.sku()).orElseThrow(() -> new BusinessRuleException("UNKNOWN_PRODUCT", "Unknown product " + it.sku()));
            if (!UOMS.contains(it.uom())) {
                throw new BusinessRuleException("BAD_UOM", "Unknown unit " + it.uom());
            }
            if (it.unitPrice() == null || it.unitPrice().signum() <= 0) {
                throw new BusinessRuleException("BAD_PRICE", "Every price must be above zero (" + it.sku() + ").");
            }
        }
        UUID id = Ids.newId();
        String no = "PC-" + from.getYear() + "-" + id.toString().substring(0, 8).toUpperCase();
        CurrentUser u = CurrentUserProvider.current();
        jdbc.sql("""
                INSERT INTO pricing.price_changes (id, change_no, price_list_id, effective_from, items, reason, status, requested_by, requested_name)
                VALUES (:id, :no, :list, :from, CAST(:items AS jsonb), :reason, 'PENDING_APPROVAL', :by, :name)
                """).param("id", id).param("no", no).param("list", listId).param("from", from)
                .param("items", json.write(in.items())).param("reason", in.reason()).param("by", u.id())
                .param("name", u.label()).update();
        audit.record("price_change.requested", "price_change", id, null, in);
        ApprovalsApi.Ticket t = approvals.submit(ApprovalsApi.Submission.of(ActionTypes.PRICE_LIST, "price_change", id,
                list.code() + " " + no, null,
                in.items().size() + " price(s) on " + list.name() + " from " + from + (in.reason() != null ? ": " + in.reason() : ""),
                Map.of("priceListId", listId.toString(), "changeNo", no)));
        jdbc.sql("UPDATE pricing.price_changes SET approval_request_id = :r WHERE id = :id AND approval_request_id IS NULL")
                .param("r", t.id()).param("id", id).update();
        return priceList(listId).changes().stream().filter(c -> c.id().equals(id)).findFirst().orElseThrow();
    }

    @Override
    public String actionType() {
        return ActionTypes.PRICE_LIST;
    }

    @Override
    @Transactional
    public void approved(Decision d) {
        Map<String, Object> change = jdbc.sql("""
                SELECT price_list_id, effective_from, items::text AS items, status FROM pricing.price_changes WHERE id = :id FOR UPDATE
                """).param("id", d.subjectId()).query().singleRow();
        if (!"PENDING_APPROVAL".equals(change.get("status"))) {
            throw new BusinessRuleException("NOT_PENDING", "This price change is no longer pending.");
        }
        UUID listId = (UUID) change.get("price_list_id");
        LocalDate from = ((java.sql.Date) change.get("effective_from")).toLocalDate();
        for (Map<String, Object> it : json.readList((String) change.get("items"))) {
            String sku = String.valueOf(it.get("sku"));
            String uom = String.valueOf(it.get("uom"));
            BigDecimal minQty = it.get("minQty") == null ? BigDecimal.ZERO : new BigDecimal(String.valueOf(it.get("minQty")));
            BigDecimal price = new BigDecimal(String.valueOf(it.get("unitPrice")));
            String taxCode = it.get("taxCode") == null ? null : String.valueOf(it.get("taxCode"));
            // end the version in force, drop versions that would start on or after the new date
            jdbc.sql("""
                    DELETE FROM pricing.price_list_items WHERE price_list_id = :l AND sku = :s AND uom = :u AND min_qty = :m
                      AND valid_from >= :from
                    """).param("l", listId).param("s", sku).param("u", uom).param("m", minQty).param("from", from).update();
            jdbc.sql("""
                    UPDATE pricing.price_list_items SET valid_to = :to WHERE price_list_id = :l AND sku = :s AND uom = :u
                      AND min_qty = :m AND (valid_to IS NULL OR valid_to >= :from)
                    """).param("to", from.minusDays(1)).param("l", listId).param("s", sku).param("u", uom)
                    .param("m", minQty).param("from", from).update();
            jdbc.sql("""
                    INSERT INTO pricing.price_list_items (id, price_list_id, sku, uom, min_qty, unit_price, tax_code, valid_from)
                    VALUES (:id, :l, :s, :u, :m, :p, :t, :from)
                    """).param("id", Ids.newId()).param("l", listId).param("s", sku).param("u", uom).param("m", minQty)
                    .param("p", Amounts.unitPrice(price)).param("t", taxCode).param("from", from).update();
        }
        jdbc.sql("UPDATE pricing.price_changes SET status = 'APPLIED' WHERE id = :id").param("id", d.subjectId()).update();
        audit.record("price_change.applied", "price_change", d.subjectId(), Map.of("status", "PENDING_APPROVAL"),
                Map.of("status", "APPLIED", "approval", d.requestNo()));
    }

    @Override
    public void rejected(Decision d) {
        jdbc.sql("UPDATE pricing.price_changes SET status = :s WHERE id = :id AND status = 'PENDING_APPROVAL'")
                .param("s", "CANCELLED".equals(d.outcome()) ? "CANCELLED" : "REJECTED").param("id", d.subjectId()).update();
    }

    /* ---------------------------------------------------------------- types */

    private static final String PRODUCT_SELECT = """
            SELECT sku, name, category, base_uom, kg_per_unit, revenue_purpose, tax_code, active, source FROM pricing.products""";

    private static final String LIST_SELECT = """
            SELECT l.id, l.code, l.name, l.currency, l.segment, l.customer_id, c.name AS customer_name, l.priority, l.status,
                   l.created_name, l.created_at,
                   (SELECT count(*) FROM pricing.price_list_items i WHERE i.price_list_id = l.id
                      AND i.valid_from <= current_date AND (i.valid_to IS NULL OR i.valid_to >= current_date)) AS prices_in_force,
                   (SELECT count(*) FROM pricing.price_changes pc WHERE pc.price_list_id = l.id AND pc.status = 'PENDING_APPROVAL') AS pending_changes
            FROM pricing.price_lists l LEFT JOIN customers.customers c ON c.id = l.customer_id""";

    record PriceRow(BigDecimal unitPrice, UUID listId, String listCode, String taxCode) {
    }

    public record ProductInput(String sku, String name, String category, String baseUom, BigDecimal kgPerUnit,
                               String revenuePurpose, String taxCode, Boolean active, String source) {
    }

    public record TaxCode(String code, String name, String description, boolean active, List<TaxComponentView> components) {
    }

    public record TaxComponentView(int seq, String component, BigDecimal rate, boolean compound, String outputPurpose,
                                   String inputPurpose) {
    }

    public record PriceList(UUID id, String code, String name, String currency, String segment, UUID customerId,
                            String customerName, int priority, String status, String createdName,
                            OffsetDateTime createdAt, long pricesInForce, long pendingChanges) {
    }

    public record PriceItem(UUID id, String sku, String productName, String uom, BigDecimal minQty, BigDecimal unitPrice,
                            String taxCode, LocalDate validFrom, LocalDate validTo) {
    }

    public record PriceChange(UUID id, String changeNo, UUID priceListId, LocalDate effectiveFrom, String items,
                              String reason, String status, UUID approvalRequestId, String requestedName,
                              OffsetDateTime createdAt) {
    }

    public record PriceListDetail(PriceList list, List<PriceItem> items, List<PriceChange> changes) {
    }

    public record PriceListInput(String code, String name, String segment, UUID customerId, Integer priority) {
    }

    public record PriceChangeItem(String sku, String uom, BigDecimal minQty, BigDecimal unitPrice, String taxCode) {
    }

    public record PriceChangeInput(LocalDate effectiveFrom, String reason, List<PriceChangeItem> items) {
    }
}
