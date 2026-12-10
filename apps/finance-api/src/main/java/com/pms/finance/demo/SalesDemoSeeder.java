package com.pms.finance.demo;

import com.pms.finance.approvals.internal.ApprovalService;
import com.pms.finance.creditcontrol.CreditControlApi;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.NumberSeries;
import com.pms.finance.platform.SeedFlag;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.platform.security.RoleGrants;
import com.pms.finance.platform.security.Roles;
import com.pms.finance.pricing.PricingApi;
import com.pms.finance.sales.internal.DistributorService;
import com.pms.finance.sales.internal.LoadingService;
import com.pms.finance.sales.internal.OrderService;
import com.pms.finance.sales.internal.Sales;
import com.pms.finance.weighbridge.internal.Gate;
import com.pms.finance.weighbridge.internal.LoadingBay;
import com.pms.finance.weighbridge.internal.Tickets;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Development only: the sales side of the demo. Once the finance demo data exists, it gives each
 * distributor a sales officer, sites and trucks; turns the two months of deliveries that carried an
 * order number into the orders behind them (so sales figures agree with billing); and sets up
 * today's desk through the real services: orders waiting for the sales manager, one returned, one
 * waiting for money, trucks loading and one held at the weighbridge, a claim, a payment notice and
 * new distributor applications.
 */
@Component
@ConditionalOnProperty(name = "finance.seed.demo-data", havingValue = "true")
public class SalesDemoSeeder {

    private static final Logger log = LoggerFactory.getLogger(SalesDemoSeeder.class);

    /** Pinned in infra/keycloak/realm-pms.json. */
    static final String MANAGER_ID = "7c1e2a90-5b3d-4f8e-9a61-2d4c8b0e5f13";
    static final String OFFICER_ID = "3f9b6d21-8e47-4a2c-b5d0-91e7c3a6f248";
    static final String OFFICER2_ID = "a2d58c7e-1f60-4b93-8c2e-5e0f7a9b3d61";
    static final String PORTAL_USER_ID = "d4544ee2-eaa5-4ce3-80cf-0fd24603e86a";

    static final CurrentUser MANAGER = staff(MANAGER_ID, "salesmanager", "Kwaku Mensah", Roles.SALES_MANAGER);
    static final CurrentUser EFUA = staff(OFFICER_ID, "salesofficer", "Efua Owusu", Roles.SALES_OFFICER);
    static final CurrentUser KOJO = staff(OFFICER2_ID, "salesofficer2", "Kojo Asamoah", Roles.SALES_OFFICER);
    static final CurrentUser CASHIER = staff("48d9313c-80ea-46cf-bfc2-26fdb978b40f", "cashier", "Kwame Boateng", Roles.CASHIER);
    static final CurrentUser WEIGHBRIDGE = new CurrentUser("service-account-inventory-service", "service-account-inventory-service",
            "Weighbridge", null, Set.of(), Set.of(), Set.of("finance.billable-events.write"), null, "inventory-service", "1", true);

    /** Who looks after whom. */
    static final Map<String, CurrentUser> OFFICER_OF = Map.ofEntries(
            Map.entry("Tema Depot Distributors", EFUA), Map.entry("Accra Ready-Mix Concrete", EFUA),
            Map.entry("Kasoa Cement Traders", EFUA), Map.entry("Coastal Roads Contractors", EFUA),
            Map.entry("Takoradi Hardware Centre", EFUA), Map.entry("Cape Coast Block Factory", EFUA),
            Map.entry("Kumasi Building Supplies", KOJO), Map.entry("Volta Housing Projects", KOJO),
            Map.entry("Sunyani Agro & Hardware", KOJO), Map.entry("Northern Star Blocks", KOJO),
            Map.entry("Ho Builders Mart", KOJO));

    /** name, address, GhanaPost digital address, zone. */
    static final Map<String, List<String[]>> SITES = Map.of(
            "Tema Depot Distributors", rows(new String[] {"Community 2 depot", "Plot 14, Harbour Road, Tema", "GT-021-4410", "A"},
                    new String[] {"Ashaiman shop", "Ashaiman Main Road, near the lorry station", "GT-145-2203", "A"}),
            "Accra Ready-Mix Concrete", rows(new String[] {"Spintex batching plant", "Spintex Road, Accra", "GA-492-1180", "A"}),
            "Coastal Roads Contractors", rows(new String[] {"Winneba site camp", "Winneba Junction, Central Region", "CE-118-3042", "B"}),
            "Kasoa Cement Traders", rows(new String[] {"Kasoa shop", "Old Market, Kasoa", "CX-024-6639", "B"}),
            "Takoradi Hardware Centre", rows(new String[] {"Market Circle store", "Market Circle, Takoradi", "WS-214-7710", "B"}),
            "Kumasi Building Supplies", rows(new String[] {"Adum warehouse", "Kejetia Road, Adum, Kumasi", "AK-039-5521", "B"}),
            "Volta Housing Projects", rows(new String[] {"Ho estate site", "Ho–Adidome Road, Ho", "VH-031-2207", "B"}));

    /** reg, kind, capacity, driver, phone. */
    static final Map<String, List<String[]>> TRUCKS = Map.ofEntries(
            Map.entry("Tema Depot Distributors", rows(new String[] {"GR 4521-22", "FLATBED", "30", "Kofi Asante", "+233 24 411 2201"},
                    new String[] {"GT 8812-21", "FLATBED", "30", "Yaw Mensah", "+233 24 411 2202"},
                    new String[] {"GN 3307-23", "FLATBED", "30", "Ibrahim Sulley", "+233 20 611 4403"})),
            Map.entry("Accra Ready-Mix Concrete", rows(new String[] {"GT 6650-23", "TANKER", "35", "Nii Armah", "+233 24 300 1188"},
                    new String[] {"GT 6651-23", "TANKER", "35", "Kwesi Appiah", "+233 24 300 1189"})),
            Map.entry("Coastal Roads Contractors", rows(new String[] {"CR 5521-19", "FLATBED", "30", "Ebo Quansah", "+233 27 455 0912"},
                    new String[] {"CR 5522-19", "FLATBED", "30", "Fiifi Mensah", "+233 27 455 0913"},
                    new String[] {"CR 7730-22", "FLATBED", "30", "Kobina Arthur", "+233 27 455 0914"})),
            Map.entry("Kasoa Cement Traders", rows(new String[] {"CR 2210-21", "FLATBED", "30", "Akwasi Darko", "+233 24 880 3301"})),
            Map.entry("Takoradi Hardware Centre", rows(new String[] {"WR 7745-22", "FLATBED", "30", "Kweku Eshun", "+233 24 902 7710"})),
            Map.entry("Kumasi Building Supplies", rows(new String[] {"AS 3310-23", "FLATBED", "30", "Osei Bonsu", "+233 24 512 6601"},
                    new String[] {"AS 3311-23", "FLATBED", "30", "Kwabena Frimpong", "+233 24 512 6602"},
                    new String[] {"AS 9120-20", "FLATBED", "30", "Yaw Boakye", "+233 24 512 6603"})),
            Map.entry("Volta Housing Projects", rows(new String[] {"VR 2231-21", "FLATBED", "30", "Selorm Agbeko", "+233 24 771 4520"})),
            Map.entry("Northern Star Blocks", rows(new String[] {"NR 1180-22", "FLATBED", "30", "Abdul-Rahman Issah", "+233 24 620 0081"})),
            Map.entry("Ho Builders Mart", rows(new String[] {"VR 4410-23", "FLATBED", "30", "Elikem Dzansi", "+233 24 771 9033"})),
            Map.entry("Cape Coast Block Factory", rows(new String[] {"CR 9012-20", "FLATBED", "30", "Paa Kwesi Ansah", "+233 24 330 6644"})),
            Map.entry("Sunyani Agro & Hardware", rows(new String[] {"BA 2290-21", "FLATBED", "30", "Kofi Owusu", "+233 24 245 8100"})));

    static final String[] DRIVERS = {"Kofi Asante", "Yaw Mensah", "Kwame Ofori", "Ibrahim Sulley", "Kwesi Appiah", "Osei Bonsu",
        "Ebo Quansah", "Selorm Agbeko", "Abdul-Rahman Issah", "Nii Armah"};

    private final JdbcClient jdbc;
    private final OrderService orders;
    private final LoadingService loading;
    private final DistributorService distributors;
    private final CreditControlApi credit;
    private final PricingApi pricing;
    private final NumberSeries numbers;
    private final ApprovalService approvals;
    private final ScaleSoftware scale;
    private final Gate gate;
    private final LoadingBay bay;
    private final TransactionTemplate tx;
    private final Random random = new Random(2611);
    private final Map<String, UUID> ids = new HashMap<>();

    public SalesDemoSeeder(JdbcClient jdbc, OrderService orders, LoadingService loading, DistributorService distributors,
                           CreditControlApi credit, PricingApi pricing, NumberSeries numbers, ApprovalService approvals,
                           ScaleSoftware scale, Gate gate, LoadingBay bay, PlatformTransactionManager txm) {
        this.jdbc = jdbc;
        this.orders = orders;
        this.loading = loading;
        this.distributors = distributors;
        this.credit = credit;
        this.pricing = pricing;
        this.numbers = numbers;
        this.approvals = approvals;
        this.scale = scale;
        this.gate = gate;
        this.bay = bay;
        this.tx = new TransactionTemplate(txm);
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onReady() {
        Thread.ofVirtual().name("sales-demo-seeder").start(() -> {
            try {
                // Wait for the finance demo (it creates the distributors) to finish.
                long until = System.currentTimeMillis() + 45 * 60_000L;
                while (System.currentTimeMillis() < until && (SeedFlag.active()
                        || jdbc.sql("SELECT count(*) FROM customers.customers").query(Long.class).single() == 0)) {
                    Thread.sleep(2_000);
                }
                if (jdbc.sql("SELECT count(*) FROM sales.orders").query(Long.class).single() > 0
                        || jdbc.sql("SELECT count(*) FROM customers.customers").query(Long.class).single() == 0) {
                    return;
                }
                long started = System.currentTimeMillis();
                log.info("Seeding the sales desk (assignments, two months of orders, today's pipeline) ...");
                SeedFlag.set(true);
                try {
                    seed();
                } finally {
                    SeedFlag.set(false);
                }
                log.info("Sales demo ready in {} s", (System.currentTimeMillis() - started) / 1000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (RuntimeException e) {
                log.error("Sales demo seeding stopped", e);
            }
        });
    }

    void seed() {
        jdbc.sql("SELECT id, name FROM customers.customers").query().listOfRows()
                .forEach(r -> ids.put((String) r.get("name"), (UUID) r.get("id")));
        int year = LocalDate.now().getYear();
        // Clear of the order numbers the finance demo printed on its delivery notes.
        for (int y : List.of(year - 1, year)) {
            jdbc.sql("""
                    INSERT INTO platform.number_series (series, year, next_no) VALUES ('SO', :y, 3001)
                    ON CONFLICT (series, year) DO UPDATE SET next_no = greatest(platform.number_series.next_no, 3001)
                    """).param("y", y).update();
        }
        inTx(this::reference);
        inTx(this::history);
        inTx(this::targets);
        today();
        inTx(this::desk);
    }

    /* ================================================================ who, where, which trucks */

    private void reference() {
        OFFICER_OF.forEach((name, officer) -> {
            UUID c = ids.get(name);
            if (c == null) {
                return;
            }
            jdbc.sql("""
                    INSERT INTO sales.assignments (customer_id, officer_id, officer_name, territory, assigned_by, assigned_at)
                    VALUES (:c, :o, :n, :t, :by, now() - interval '70 days') ON CONFLICT DO NOTHING
                    """).param("c", c).param("o", officer.id()).param("n", officer.displayName())
                    .param("t", officer == EFUA ? "Greater Accra & the coast" : "Ashanti, Volta & the north").param("by", MANAGER_ID).update();
        });
        SITES.forEach((name, sites) -> {
            UUID c = ids.get(name);
            for (String[] s : c == null ? List.<String[]>of() : sites) {
                jdbc.sql("""
                        INSERT INTO sales.delivery_sites (id, customer_id, name, address, digital_address, zone, contact_phone, created_at)
                        VALUES (:id, :c, :n, :a, :g, :z, :p, now() - interval '70 days')
                        """).param("id", Ids.newId()).param("c", c).param("n", s[0]).param("a", s[1]).param("g", s[2]).param("z", s[3])
                        .param("p", "+233 24 " + (100 + random.nextInt(899)) + " " + (1000 + random.nextInt(8999))).update();
            }
        });
        TRUCKS.forEach((name, trucks) -> {
            UUID c = ids.get(name);
            for (String[] t : c == null ? List.<String[]>of() : trucks) {
                jdbc.sql("""
                        INSERT INTO sales.trucks (id, customer_id, reg_no, kind, capacity_t, driver_name, driver_phone, created_at)
                        VALUES (:id, :c, :r, :k, :cap, :d, :p, now() - interval '70 days') ON CONFLICT DO NOTHING
                        """).param("id", Ids.newId()).param("c", c).param("r", t[0]).param("k", t[1]).param("cap", new BigDecimal(t[2]))
                        .param("d", t[3]).param("p", t[4]).update();
            }
        });
    }

    /* ================================================================ two months of orders, from the deliveries */

    /**
     * Each delivery the finance demo billed with an order number becomes a truck on that order: the
     * order, its lines, its loading slips (with the weighbridge's own weights and vehicle) and the
     * invoice links, with a timeline that ends where billing and payment say it does.
     */
    private void history() {
        LocalDate today = LocalDate.now();
        List<Map<String, Object>> heads = jdbc.sql("""
                SELECT DISTINCT ON (b.order_ref) b.order_ref, b.customer_id, c.account_type, c.name
                FROM billing.billable_items b JOIN customers.customers c ON c.id = b.customer_id
                WHERE b.order_ref LIKE 'SO-%' AND b.status <> 'CANCELLED'
                ORDER BY b.order_ref, b.occurred_at
                """).query().listOfRows();
        UUID lastTema = null;
        for (Map<String, Object> h : heads) {
            String no = (String) h.get("order_ref");
            UUID customer = (UUID) h.get("customer_id");
            List<Map<String, Object>> items = jdbc.sql("""
                    SELECT b.id, b.sku, b.description, b.quantity, b.uom, coalesce(b.tonnes, 0) AS tonnes, b.net_kg, b.vehicle,
                           b.weighbridge_ticket, b.occurred_at, b.delivery_date, b.status, b.invoice_id, i.invoice_no, i.status AS invoice_status,
                           coalesce(il.unit_price, b.unit_price_override, b.estimated_net / nullif(b.quantity, 0), 0) AS unit_price,
                           coalesce(il.net_amount, b.estimated_net, 0) AS net,
                           coalesce(il.tax_amount, b.estimated_total - b.estimated_net, 0) AS tax, p.name AS product_name, p.category
                    FROM billing.billable_items b
                    JOIN pricing.products p ON p.sku = b.sku
                    LEFT JOIN billing.invoice_lines il ON il.billable_item_id = b.id
                    LEFT JOIN billing.invoices i ON i.id = b.invoice_id
                    WHERE b.order_ref = :o AND b.customer_id = :c AND b.status <> 'CANCELLED'
                    ORDER BY b.occurred_at
                    """).param("o", no).param("c", customer).query().listOfRows();
            List<Map<String, Object>> trucks = items.stream().filter(i -> !"SERVICE".equals(i.get("category"))).toList();
            if (trucks.isEmpty()) {
                continue;
            }
            OffsetDateTime first = odt(trucks.getFirst().get("occurred_at"));
            OffsetDateTime last = odt(trucks.getLast().get("occurred_at"));
            LocalDate day = (LocalDate) toDate(trucks.getFirst().get("delivery_date"));
            boolean paid = items.stream().allMatch(i -> "PAID".equals(i.get("invoice_status")));
            boolean recent = !day.isBefore(today.minusDays(2));
            String name = (String) h.get("name");
            String status = recent ? "DISPATCHED" : paid ? "CLOSED" : "DELIVERED";
            CurrentUser officer = OFFICER_OF.get(name);
            boolean byOfficer = officer != null && random.nextDouble() < 0.35;
            String type = (String) h.get("account_type");
            boolean delivery = items.stream().anyMatch(i -> ((String) i.get("sku")).startsWith("SVC-HAUL"));
            UUID site = delivery ? jdbc.sql("SELECT id FROM sales.delivery_sites WHERE customer_id = :c ORDER BY name LIMIT 1")
                    .param("c", customer).query(UUID.class).optional().orElse(null) : null;
            boolean bulk = trucks.stream().allMatch(t -> "TONNE".equals(t.get("uom")));
            OffsetDateTime created = first.minusHours(18 + random.nextInt(40));
            OffsetDateTime decided = created.plusMinutes(25 + random.nextInt(110));
            BigDecimal net = sum(items, "net");
            BigDecimal tax = sum(items, "tax");
            BigDecimal tonnes = sum(trucks, "tonnes");
            UUID id = Ids.newId();
            String createdBy = byOfficer ? officer.id() : "Tema Depot Distributors".equals(name) ? PORTAL_USER_ID : "seed-portal-" + customer;
            String createdName = byOfficer ? officer.displayName() : "Tema Depot Distributors".equals(name) ? "Dede Tetteh" : "Accounts desk, " + name;
            jdbc.sql("""
                    INSERT INTO sales.orders (id, order_no, customer_id, channel, status, collection, site_id, requested_date, scheduled_date,
                        loading_point, payment_method, price_fixed_at, price_valid_until, net, tax, total, tonnes, trucks, created_by, created_name,
                        submitted_at, decided_by, decided_name, decided_at, delivered_at, version, created_at, updated_at)
                    VALUES (:id, :no, :c, :ch, :st, :col, :site, :d, :d, :lp, :pay, :cr, :valid, :net, :tax, :total, :t, :trucks, :by, :byName,
                        :cr, :mgr, 'Kwaku Mensah', :dec, :deliv, 6, :cr, :upd)
                    """).param("id", id).param("no", no).param("c", customer).param("ch", byOfficer ? "OFFICER" : "PORTAL").param("st", status)
                    .param("col", delivery ? "DELIVERY" : "PICKUP").param("site", site).param("d", day)
                    .param("lp", bulk ? null : 1 + random.nextInt(4))
                    .param("pay", switch (type) { case "ACCOUNT" -> "CREDIT"; case "PREPAID" -> "WALLET"; default -> "CASH"; })
                    .param("cr", created).param("valid", created.toLocalDate().plusDays(7)).param("net", net).param("tax", tax)
                    .param("total", net.add(tax)).param("t", tonnes).param("trucks", trucks.size()).param("by", createdBy)
                    .param("byName", createdName).param("mgr", MANAGER_ID).param("dec", decided)
                    .param("deliv", "DISPATCHED".equals(status) ? null : last.plusHours(20)).param("upd", last.plusHours(20)).update();
            // lines: one per product (and the delivery charge)
            Map<String, Object[]> lines = new LinkedHashMap<>();
            for (Map<String, Object> i : items) {
                Object[] l = lines.computeIfAbsent((String) i.get("sku"), k -> new Object[] {i.get("product_name"), BigDecimal.ZERO, i.get("uom"),
                        i.get("unit_price"), BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, i.get("category")});
                l[1] = ((BigDecimal) l[1]).add((BigDecimal) i.get("quantity"));
                l[4] = ((BigDecimal) l[4]).add((BigDecimal) i.get("net"));
                l[5] = ((BigDecimal) l[5]).add((BigDecimal) i.get("tax"));
                l[6] = ((BigDecimal) l[6]).add("SERVICE".equals(i.get("category")) ? BigDecimal.ZERO : (BigDecimal) i.get("tonnes"));
            }
            int n = 1;
            for (Map.Entry<String, Object[]> e : lines.entrySet()) {
                Object[] l = e.getValue();
                boolean service = "SERVICE".equals(l[7]);
                jdbc.sql("""
                        INSERT INTO sales.order_lines (id, order_id, line_no, sku, description, quantity, uom, unit_price, list_price, net,
                            tax_code, tax, tonnes, per_truck, kind)
                        VALUES (:id, :o, :n, :sku, :d, :q, :u, :p, :p, :net, 'STD', :tax, :t, :per, :k)
                        """).param("id", Ids.newId()).param("o", id).param("n", n++).param("sku", e.getKey()).param("d", l[0])
                        .param("q", l[1]).param("u", l[2]).param("p", ((BigDecimal) l[3]).setScale(4, RoundingMode.HALF_UP)).param("net", l[4])
                        .param("tax", l[5]).param("t", l[6]).param("per", service ? null : "TONNE".equals(l[2]) ? new BigDecimal("35") : new BigDecimal("600"))
                        .param("k", service ? "DELIVERY" : "PRODUCT").update();
            }
            // trucks
            int seq = 1;
            for (Map<String, Object> t : trucks) {
                OffsetDateTime out = odt(t.get("occurred_at"));
                BigDecimal netKg = t.get("net_kg") == null ? ((BigDecimal) t.get("tonnes")).multiply(new BigDecimal("1000")) : (BigDecimal) t.get("net_kg");
                BigDecimal tare = BigDecimal.valueOf(14_200 + random.nextInt(2_300));
                jdbc.sql("""
                        INSERT INTO sales.loading_slips (id, slip_no, token, order_id, truck_seq, sku, quantity, uom, tonnes, status, vehicle_reg,
                            driver_name, driver_phone, loading_point, tare_kg, gross_kg, net_kg, bags_loaded, weighbridge_ticket, weighed_in_at,
                            loaded_at, dispatched_at, received_at, invoice_id, invoice_no, created_at)
                        VALUES (:id, :no, :tok, :o, :seq, :sku, :q, :u, :t, 'DISPATCHED', :reg, :drv, :ph, :lp, :tare, :gross, :net, :bags, :tk,
                            :in, :ld, :out, :rcv, :inv, :invNo, :cr)
                        """).param("id", Ids.newId()).param("no", numbers.next("LS", day.getYear())).param("tok", Ids.newToken())
                        .param("o", id).param("seq", seq++).param("sku", t.get("sku")).param("q", t.get("quantity")).param("u", t.get("uom"))
                        .param("t", t.get("tonnes")).param("reg", t.get("vehicle")).param("drv", DRIVERS[random.nextInt(DRIVERS.length)])
                        .param("ph", "+233 24 " + (300 + random.nextInt(600)) + " " + (1000 + random.nextInt(8999)))
                        .param("lp", "TONNE".equals(t.get("uom")) ? null : 1 + random.nextInt(4)).param("tare", tare).param("gross", tare.add(netKg))
                        .param("net", netKg).param("bags", "BAG".equals(t.get("uom")) ? t.get("quantity") : null).param("tk", t.get("weighbridge_ticket"))
                        .param("in", out.minusMinutes(55)).param("ld", out.minusMinutes(20)).param("out", out)
                        .param("rcv", "DISPATCHED".equals(status) ? null : out.plusHours(20)).param("inv", t.get("invoice_id"))
                        .param("invNo", t.get("invoice_no")).param("cr", decided).update();
            }
            // the timeline
            event(id, created, createdBy, createdName, "CREATED", null, "DRAFT", null);
            event(id, created.plusMinutes(1), createdBy, createdName, "SUBMITTED", "DRAFT", "SUBMITTED", null);
            event(id, decided, MANAGER_ID, "Kwaku Mensah", "APPROVED", "SUBMITTED", "APPROVED", null);
            event(id, decided, MANAGER_ID, "Kwaku Mensah", "CONFIRMED", "APPROVED", "CONFIRMED", null);
            // The officer sent it for loading an hour or so before the first truck, and marked it loaded.
            CurrentUser sender = officer != null ? officer : EFUA;
            event(id, first.minusMinutes(90), sender.id(), sender.displayName(), "SENT_FOR_LOADING", "CONFIRMED", "LOADING", null);
            event(id, last.minusMinutes(2), sender.id(), sender.displayName(), "MARKED_LOADED", "LOADING", "LOADING",
                    trucks.size() + (trucks.size() == 1 ? " truck loaded" : " trucks loaded"));
            event(id, last, WEIGHBRIDGE.id(), "Weighbridge", "DISPATCHED", "LOADING", "DISPATCHED", "All trucks have left the plant");
            if (!"DISPATCHED".equals(status)) {
                event(id, last.plusHours(20), createdBy, createdName, "DELIVERED", "DISPATCHED", "DELIVERED", null);
            }
            if ("CLOSED".equals(status)) {
                event(id, last.plusDays(3), "system", "Sales desk", "CLOSED", "DELIVERED", "CLOSED", "Delivered and paid");
            }
            if ("Tema Depot Distributors".equals(name) && recent) {
                lastTema = id;
            }
        }
        // Only the portal distributor's latest order waits for "confirm receipt"; the rest have arrived.
        jdbc.sql("""
                UPDATE sales.orders SET status = 'DELIVERED', delivered_at = updated_at WHERE status = 'DISPATCHED' AND id <> :keep
                """).param("keep", lastTema == null ? UUID.randomUUID() : lastTema).update();
    }

    private void targets() {
        LocalDate month = LocalDate.now().withDayOfMonth(1);
        for (CurrentUser o : List.of(EFUA, KOJO)) {
            for (LocalDate m : List.of(month.minusMonths(1), month)) {
                BigDecimal last = jdbc.sql("""
                        SELECT coalesce(sum(o.tonnes), 0) FROM sales.orders o JOIN sales.assignments a ON a.customer_id = o.customer_id
                        WHERE a.officer_id = :off AND o.scheduled_date >= :m AND o.scheduled_date < :next
                        """).param("off", o.id()).param("m", month.minusMonths(1)).param("next", month).query(BigDecimal.class).single();
                BigDecimal target = last.multiply(new BigDecimal("1.12")).divide(new BigDecimal("50"), 0, RoundingMode.CEILING)
                        .multiply(new BigDecimal("50")).max(new BigDecimal("600"));
                jdbc.sql("""
                        INSERT INTO sales.targets (officer_id, month, officer_name, tonnes, set_by) VALUES (:o, :m, :n, :t, :by)
                        ON CONFLICT (officer_id, month) DO NOTHING
                        """).param("o", o.id()).param("m", m).param("n", o.displayName()).param("t", target).param("by", MANAGER_ID).update();
            }
        }
    }

    /* ================================================================ today's desk, through the real services */

    private void today() {
        LocalDate today = LocalDate.now();
        LocalDate tomorrow = today.plusDays(1);
        UUID tema = ids.get("Tema Depot Distributors");
        CurrentUser dede = portal(PORTAL_USER_ID, "Dede Tetteh", tema);

        // Tema Depot: loading now (the first truck loaded and waiting for its weigh-out, the second at the gate), one waiting, one draft.
        step("tema loading", () -> {
            Sales.OrderView o = as(dede, () -> orders.create(order(tema, "CEM-II-42.5R-50KG", 1200, "PICKUP", null, today, "Two trucks, both ours")));
            approve(o, 1);
            override(o, "Tema Depot's cheque for last month clears on Friday; keep their depot stocked");
            assign(dede, o, "Tema Depot Distributors");
            sendForLoading(o, "Tema Depot Distributors", "Both trucks are at the gate");
            List<Sales.SlipView> slips = loading.forOrder(o.id());
            arrive(slips.get(0));
            weighInAndLoad(slips.get(0), "15240");
            arrive(slips.get(1));
            backdate(o.id(), 26 * 60);
        });
        step("tema waiting", () -> {
            Sales.OrderView o = as(dede, () -> orders.create(order(tema, "CEM-II-32.5R-50KG", 1200, "DELIVERY",
                    site(tema), tomorrow, "Deliver to the depot before noon please")));
            backdate(o.id(), 25);
        });
        step("tema draft", () -> as(dede, () -> orders.create(new Sales.OrderInput(tema,
                List.of(new Sales.LineInput("CEM-II-42.5R-50KG", new BigDecimal("600"))), "PICKUP", null, today.plusDays(6), null,
                "For the Ashaiman shop", false))));

        // Kumasi: Kojo took a big order by phone this morning; it has waited too long.
        UUID kumasi = ids.get("Kumasi Building Supplies");
        step("kumasi waiting", () -> {
            Sales.OrderView o = as(KOJO, () -> orders.create(order(kumasi, "CEM-II-32.5R-50KG", 2400, "PICKUP", null, today.plusDays(2),
                    "Phoned in by Mr Bonsu; they are restocking for the Easter rush")));
            backdate(o.id(), 3 * 60 + 10);
        });
        // Volta: overdue, so the checks stop it.
        UUID volta = ids.get("Volta Housing Projects");
        step("volta waiting", () -> {
            Sales.OrderView o = as(portal("seed-portal-volta", "Accounts desk, Volta Housing Projects", volta),
                    () -> orders.create(order(volta, "CEM-II-42.5R-50KG", 600, "DELIVERY", site(volta), today.plusDays(2), null)));
            backdate(o.id(), 70);
        });
        // Takoradi and Cape Coast: clean orders, ready for "approve all clear".
        UUID takoradi = ids.get("Takoradi Hardware Centre");
        step("takoradi waiting", () -> {
            Sales.OrderView o = as(EFUA, () -> orders.create(order(takoradi, "CEM-II-32.5R-50KG", 600, "DELIVERY", site(takoradi),
                    today.plusDays(3), null)));
            backdate(o.id(), 45);
        });
        UUID cape = ids.get("Cape Coast Block Factory");
        step("cape waiting", () -> {
            Sales.OrderView o = as(portal("seed-portal-cape", "Accounts desk, Cape Coast Block Factory", cape),
                    () -> orders.create(order(cape, "CEM-II-32.5R-50KG", 600, "PICKUP", null, today.plusDays(2), null)));
            backdate(o.id(), 12);
        });
        // Kasoa: sent back with a note.
        UUID kasoa = ids.get("Kasoa Cement Traders");
        step("kasoa returned", () -> {
            Sales.OrderView o = as(EFUA, () -> orders.create(order(kasoa, "CEM-II-42.5R-50KG", 1800, "DELIVERY", site(kasoa), tomorrow, null)));
            as(MANAGER, () -> orders.returnOrder(o.id(), "Tomorrow's delivery trucks are full. Split it: two trucks tomorrow, one on Thursday."));
            backdate(o.id(), 4 * 60);
        });
        // Northern Star (prepaid): approved, waiting for money, and they have said they paid.
        UUID northern = ids.get("Northern Star Blocks");
        step("northern credit hold", () -> {
            CurrentUser buyer = portal("seed-portal-northern", "Accounts desk, Northern Star Blocks", northern);
            int truckloads = trucksBeyond(northern, "CEM-II-32.5R-50KG");
            Sales.OrderView o = as(buyer, () -> orders.create(order(northern, "CEM-II-32.5R-50KG", 600 * truckloads, "PICKUP", null,
                    today.plusDays(2), null)));
            approve(o, null);
            Sales.OrderView now = orders.get(o.id());
            if ("CREDIT_HOLD".equals(now.status())) {
                as(buyer, () -> distributors.paymentNotice(o.id(), new DistributorService.NoticeInput(now.total(), "MOMO",
                        "MP" + (260000000L + random.nextInt(99999999)), today), "momo-receipt.pdf", "application/pdf", tinyPdf("MoMo receipt")));
            }
            backdate(o.id(), 5 * 60);
        });
        // Accra Ready-Mix: two bulk tankers tomorrow.
        UUID readyMix = ids.get("Accra Ready-Mix Concrete");
        step("readymix confirmed", () -> {
            Sales.OrderView o = as(EFUA, () -> orders.create(order(readyMix, "CEM-I-52.5N-BULK", 70, "PICKUP", null, tomorrow,
                    "Tankers to the Spintex plant")));
            approve(o, null);
            override(o, "Motorway pour scheduled; Ready-Mix has paid on time all year");
            assign(portal("seed-portal-" + readyMix, "Accra Ready-Mix Concrete", readyMix), o, "Accra Ready-Mix Concrete");
            // Confirmed with the tankers Ready-Mix named on the portal: Efua sends it for loading in the morning.
            backdate(o.id(), 6 * 60);
        });
        // Coastal Roads: three of their trucks to Winneba today; one gone, one held at the weighbridge, one being loaded.
        UUID coastal = ids.get("Coastal Roads Contractors");
        step("coastal loading", () -> {
            Sales.OrderView o = as(EFUA, () -> orders.create(order(coastal, "CEM-II-42.5R-50KG", 1800, "PICKUP", null, today,
                    "Our trucks to the Winneba site: it's needed before the concrete pour on Friday")));
            approve(o, 3);
            override(o, "Government road contract: the ministry payment is in the pipeline");
            assign(portal("seed-portal-" + coastal, "Coastal Roads Contractors", coastal), o, "Coastal Roads Contractors");
            sendForLoading(o, "Coastal Roads Contractors", null);
            List<Sales.SlipView> slips = loading.forOrder(o.id());
            Sales.SlipView a = slips.get(0);
            Sales.SlipView b = slips.get(1);
            Sales.SlipView c = slips.get(2);
            // On weight: dispatched, billed and out of the gate with its invoice.
            arrive(a);
            leave(a, weighOut(weighInAndLoad(a, "14880"), "44910"));
            // 710 kg light against the 600 bags: held for the sales manager.
            arrive(b);
            weighOut(weighInAndLoad(b, "15020"), "44310");
            // Weighed in empty and on the loading bay now.
            arrive(c);
            weighIn(c, "15110");
            backdate(o.id(), 20 * 60);
        });
        // Ho Builders (prepaid, funded): confirmed for tomorrow.
        UUID ho = ids.get("Ho Builders Mart");
        step("ho confirmed", () -> {
            Sales.OrderView o = as(portal("seed-portal-ho", "Accounts desk, Ho Builders Mart", ho),
                    () -> orders.create(order(ho, "CEM-II-32.5R-50KG", 600, "PICKUP", null, tomorrow, null)));
            approve(o, 4);
            backdate(o.id(), 8 * 60);
        });
        // Volta Housing: delivered on a Golden Cement truck tomorrow; the appointment officer books the truck, which names it on the slip.
        UUID voltaHousing = ids.get("Volta Housing Projects");
        step("volta delivery", () -> {
            Sales.OrderView o = as(KOJO, () -> orders.create(order(voltaHousing, "CEM-II-42.5R-50KG", 600, "DELIVERY", site(voltaHousing), tomorrow,
                    "Block 7 foundations; the site foreman takes delivery")));
            approve(o, 2);
            override(o, "Housing authority instalment is due this week; deliveries keep the site on schedule");
            backdate(o.id(), 7 * 60);
        });
    }

    /* ================================================================ the rest of the desk */

    private void desk() {
        LocalDate today = LocalDate.now();
        UUID tema = ids.get("Tema Depot Distributors");
        // A claim on the order Tema Depot received last week.
        jdbc.sql("""
                SELECT o.id, (SELECT l.id FROM sales.loading_slips l WHERE l.order_id = o.id ORDER BY truck_seq LIMIT 1) AS slip
                FROM sales.orders o WHERE o.customer_id = :c AND o.status IN ('DELIVERED','CLOSED') AND o.scheduled_date >= :since
                ORDER BY o.scheduled_date DESC LIMIT 1
                """).param("c", tema).param("since", today.minusDays(10)).query().listOfRows().stream().findFirst().ifPresent(r -> {
            UUID claim = Ids.newId();
            jdbc.sql("""
                    INSERT INTO sales.claims (id, claim_no, order_id, slip_id, kind, quantity, description, raised_by, raised_name, created_at)
                    VALUES (:id, :no, :o, :s, 'BROKEN', 14, :d, :by, 'Dede Tetteh', now() - interval '20 hours')
                    """).param("id", claim).param("no", numbers.next("CL", today.getYear())).param("o", r.get("id")).param("s", r.get("slip"))
                    .param("d", "14 bags burst in the truck; the driver says the top layer was loaded wet. Photos sent to Efua on WhatsApp.")
                    .param("by", PORTAL_USER_ID).update();
            jdbc.sql("""
                    INSERT INTO sales.order_events (order_id, at, actor_id, actor_name, kind, note)
                    VALUES (:o, now() - interval '20 hours', :by, 'Dede Tetteh', 'CLAIM_RAISED', 'Broken bags: 14')
                    """).param("o", r.get("id")).param("by", PORTAL_USER_ID).update();
        });
        // Calls, visits and follow-ups.
        activity("Kasoa Cement Traders", EFUA, "CALL", "Called about the split delivery; they're fine with Thursday for the third truck.", null, true, 3);
        activity("Takoradi Hardware Centre", EFUA, "VISIT", "Visit the Market Circle store: they want to stock 42.5R too.", today.plusDays(1), false, 26);
        activity("Coastal Roads Contractors", EFUA, "CALL", "Confirm the site can take three trucks before 2 pm.", today, false, 30);
        activity("Accra Ready-Mix Concrete", EFUA, "NOTE", "Ready-Mix are tendering for the Tema motorway works: could double bulk volumes from January.", null, true, 72);
        activity("Kumasi Building Supplies", KOJO, "VISIT", "Visited Adum warehouse. Stock low; they'll order 4 trucks a week through Easter.", null, true, 28);
        activity("Volta Housing Projects", KOJO, "CALL", "Chase the overdue invoices with Mr Agbeko before releasing more.", today, false, 50);
        activity("Sunyani Agro & Hardware", KOJO, "CALL", "Haven't ordered in three weeks: find out why.", today.minusDays(1), false, 100);
        // New distributors.
        application(EFUA, "Weija Blocks & Hardware", "C0012345678", "PREPAID", "Ama", "Quaye", "orders@weija-blocks.example", "+233 24 870 1122",
                "Greater Accra", "Weija Junction, off the Kasoa highway", "GA-575-0913", true);
        application(KOJO, "Tamale Builders Depot", null, "PREPAID", "Abdulai", "Seidu", "tamale.builders@example.gh", "+233 20 412 7788",
                "Northern", "Lamashegu, Tamale", "NT-0031-4412", false);
        // The manager's stand-in for next week's leave.
        jdbc.sql("""
                INSERT INTO sales.stand_ins (id, deputy_id, deputy_name, from_date, until_date, named_by) VALUES (:id, :d, 'Efua Owusu', :f, :u, :by)
                """).param("id", Ids.newId()).param("d", OFFICER_ID).param("f", today.plusDays(7)).param("u", today.plusDays(11))
                .param("by", MANAGER_ID).update();
    }

    private void activity(String customer, CurrentUser officer, String kind, String note, LocalDate due, boolean done, int hoursAgo) {
        UUID c = ids.get(customer);
        if (c == null) {
            return;
        }
        jdbc.sql("""
                INSERT INTO sales.activities (id, customer_id, officer_id, officer_name, kind, note, due_on, done, created_at)
                VALUES (:id, :c, :o, :n, :k, :note, :due, :done, now() - make_interval(hours => :h))
                """).param("id", Ids.newId()).param("c", c).param("o", officer.id()).param("n", officer.displayName()).param("k", kind)
                .param("note", note).param("due", due).param("done", done).param("h", hoursAgo).update();
    }

    private void application(CurrentUser officer, String business, String tin, String type, String first, String last, String email,
                             String phone, String region, String address, String gps, boolean submitted) {
        UUID id = Ids.newId();
        jdbc.sql("""
                INSERT INTO sales.applications (id, app_no, business_name, tin, account_type, contact_first, contact_last, email, phone, region,
                    address, digital_address, officer_id, officer_name, status, created_at, updated_at)
                VALUES (:id, :no, :b, :tin, :t, :f, :l, :e, :p, :r, :a, :g, :o, :on, :st, now() - interval '2 days', now() - interval '3 hours')
                """).param("id", id).param("no", numbers.next("DA", LocalDate.now().getYear())).param("b", business).param("tin", tin)
                .param("t", type).param("f", first).param("l", last).param("e", email).param("p", phone).param("r", region).param("a", address)
                .param("g", gps).param("o", officer.id()).param("on", officer.displayName()).param("st", submitted ? "SUBMITTED" : "DRAFT").update();
        if (submitted) {
            for (String[] f : List.of(new String[] {"REGISTRATION", "registrar-general-certificate.pdf"}, new String[] {"GHANA_CARD", "ghana-card-owner.pdf"})) {
                jdbc.sql("""
                        INSERT INTO sales.application_files (id, application_id, kind, filename, content_type, bytes)
                        VALUES (:id, :a, :k, :f, 'application/pdf', :b)
                        """).param("id", Ids.newId()).param("a", id).param("k", f[0]).param("f", f[1]).param("b", tinyPdf(business + ": " + f[0])).update();
            }
        }
    }

    /* ================================================================ helpers */

    private Sales.OrderInput order(UUID customer, String sku, int qty, String collection, UUID site, LocalDate day, String notes) {
        return new Sales.OrderInput(customer, List.of(new Sales.LineInput(sku, BigDecimal.valueOf(qty))), collection, site, day, null, notes, true);
    }

    private void approve(Sales.OrderView o, Integer point) {
        as(MANAGER, () -> orders.approve(o.id(), new Sales.DecisionInput(null, null, point)));
    }

    /**
     * The real path for an account over its limit: the sales manager asks finance, finance approves
     * in Approvals (credit control up to GHS 100,000, the finance manager above), and the order is confirmed.
     */
    private void override(Sales.OrderView o, String reason) {
        if (!"CREDIT_HOLD".equals(orders.get(o.id()).status())) {
            return;
        }
        as(MANAGER, () -> orders.requestOverride(o.id(), reason));
        UUID request = jdbc.sql("""
                SELECT r.id FROM approvals.requests r WHERE r.action_type = 'CREDIT_OVERRIDE' AND r.status = 'PENDING'
                  AND r.subject_ref LIKE '%' || :no ORDER BY r.requested_at DESC LIMIT 1
                """).param("no", o.orderNo()).query(UUID.class).single();
        boolean large = orders.get(o.id()).total().compareTo(new BigDecimal("100000")) > 0;
        as(large ? DemoDataSeeder.MANAGER : DemoDataSeeder.CREDIT, () -> approvals.decide(request, true, "Agreed for this order only"));
        as(MANAGER, () -> orders.recheck(o.id()));
    }

    /** The distributor's sales officer releases the order to the plant. */
    private void sendForLoading(Sales.OrderView o, String customer, String note) {
        as(OFFICER_OF.getOrDefault(customer, EFUA), () -> orders.sendForLoading(o.id(), note));
    }

    /* ================================================================ the gate and the weighbridge */

    /** The truck named on the slip comes in at the gate. */
    private void arrive(Sales.SlipView s) {
        as(PlantDemoSeeder.GATE, () -> gate.admitCement(s.slipNo()));
    }

    /** Weighed empty on the scale against its loading slip: the weighbridge software posts the ticket. */
    private Tickets.TicketView weighIn(Sales.SlipView s, String tareKg) {
        return scale.dispatchIn(s.vehicleReg(), s.slipNo(), new BigDecimal(tareKg), OffsetDateTime.now(), s.driverName());
    }

    /** Weighed empty, then packing confirms the bags put on it. */
    private Tickets.TicketView weighInAndLoad(Sales.SlipView s, String tareKg) {
        Tickets.TicketView t = weighIn(s, tareKg);
        as(PlantDemoSeeder.FINISHED, () -> bay.confirm(s.id(), null));
        return t;
    }

    /** Weighed loaded on the same ticket: dispatched and billed, or held for the sales manager when off the slip's weight. */
    private Tickets.TicketView weighOut(Tickets.TicketView t, String grossKg) {
        return scale.second(t, new BigDecimal(grossKg), OffsetDateTime.now());
    }

    /** Out at the gate once the driver's invoice (or the weighbridge ticket) is checked. */
    private void leave(Sales.SlipView s, Tickets.TicketView t) {
        String document = Optional.ofNullable(loading.get(s.id()).invoiceNo()).orElse(t.ticketNo());
        as(PlantDemoSeeder.GATE, () -> gate.onSite().stream().filter(p -> s.id().equals(p.slipId())).findFirst()
                .map(p -> gate.exit(p.id(), document)).orElse(null));
    }

    /** The distributor names their own trucks on the order's slips, on the portal. */
    private void assign(CurrentUser who, Sales.OrderView o, String customer) {
        List<String[]> trucks = TRUCKS.getOrDefault(customer, List.of());
        List<Sales.SlipView> slips = loading.forOrder(o.id());
        List<Sales.TruckAssignment> a = new ArrayList<>();
        for (int i = 0; i < slips.size() && i < trucks.size(); i++) {
            String[] t = trucks.get(i);
            a.add(new Sales.TruckAssignment(slips.get(i).id(), null, t[0], t[3], t[4]));
        }
        if (!a.isEmpty()) {
            as(who, () -> orders.assignTrucks(o.id(), a));
        }
    }

    /** Enough truckloads to go past what a prepaid account has paid in (so the order waits for money). */
    private int trucksBeyond(UUID customer, String sku) {
        CreditControlApi.Position p = credit.position(customer);
        BigDecimal perTruck = pricing.tryQuote(customer, sku, "BAG", new BigDecimal("600"), LocalDate.now())
                .map(q -> q.net().add(pricing.tax(q.taxCode(), q.net()).totalTax())).orElse(new BigDecimal("55000"));
        int n = p.available().divide(perTruck, 0, RoundingMode.FLOOR).intValue() + 1;
        return Math.max(1, Math.min(n, 4));
    }

    private UUID site(UUID customer) {
        return jdbc.sql("SELECT id FROM sales.delivery_sites WHERE customer_id = :c AND active ORDER BY name LIMIT 1").param("c", customer)
                .query(UUID.class).optional().orElse(null);
    }

    /** Moves an order's whole history back in time, so today's desk has orders that have waited a while. */
    private void backdate(UUID orderId, int minutes) {
        jdbc.sql("""
                UPDATE sales.orders SET created_at = created_at - make_interval(mins => :m), updated_at = updated_at - make_interval(mins => :m),
                    submitted_at = submitted_at - make_interval(mins => :m), decided_at = decided_at - make_interval(mins => :m),
                    price_fixed_at = price_fixed_at - make_interval(mins => :m) WHERE id = :id
                """).param("m", minutes).param("id", orderId).update();
        jdbc.sql("UPDATE sales.order_events SET at = at - make_interval(mins => :m) WHERE order_id = :id").param("m", minutes).param("id", orderId).update();
    }

    private void event(UUID order, OffsetDateTime at, String actor, String name, String kind, String from, String to, String note) {
        jdbc.sql("""
                INSERT INTO sales.order_events (order_id, at, actor_id, actor_name, kind, from_status, to_status, note, data)
                VALUES (:o, :at, :a, :n, :k, :f, :t, :note, '{}'::jsonb)
                """).param("o", order).param("at", at).param("a", actor).param("n", name).param("k", kind).param("f", from).param("t", to)
                .param("note", note).update();
    }

    private void step(String what, Runnable work) {
        try {
            inTx(work);
        } catch (RuntimeException e) {
            log.warn("Sales demo step '{}' skipped: {}", what, e.getMessage());
        }
    }

    private void inTx(Runnable work) {
        tx.executeWithoutResult(s -> work.run());
    }

    private static <T> T as(CurrentUser user, Supplier<T> work) {
        return CurrentUserProvider.runAs(user, work);
    }

    private static BigDecimal sum(List<Map<String, Object>> rows, String key) {
        return rows.stream().map(r -> (BigDecimal) r.get(key)).reduce(BigDecimal.ZERO, BigDecimal::add).setScale(key.equals("tonnes") ? 3 : 2, RoundingMode.HALF_UP);
    }

    private static OffsetDateTime odt(Object v) {
        if (v instanceof OffsetDateTime o) {
            return o;
        }
        if (v instanceof Timestamp t) {
            return t.toInstant().atOffset(ZoneOffset.UTC);
        }
        return OffsetDateTime.parse(v.toString());
    }

    private static Object toDate(Object v) {
        return v instanceof java.sql.Date d ? d.toLocalDate() : v;
    }

    /** A one-page PDF with a line of text: stands in for a scanned document. */
    static byte[] tinyPdf(String text) {
        String safe = text.replaceAll("[()\\\\]", " ");
        String stream = "BT /F1 14 Tf 72 760 Td (" + safe + ") Tj ET";
        String[] objs = {
            "<< /Type /Catalog /Pages 2 0 R >>",
            "<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
            "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] /Contents 4 0 R /Resources << /Font << /F1 5 0 R >> >> >>",
            "<< /Length " + stream.length() + " >>\nstream\n" + stream + "\nendstream",
            "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>"};
        StringBuilder b = new StringBuilder("%PDF-1.4\n");
        List<Integer> offsets = new ArrayList<>();
        for (int i = 0; i < objs.length; i++) {
            offsets.add(b.length());
            b.append(i + 1).append(" 0 obj\n").append(objs[i]).append("\nendobj\n");
        }
        int xref = b.length();
        b.append("xref\n0 ").append(objs.length + 1).append("\n0000000000 65535 f \n");
        offsets.forEach(o -> b.append("%010d 00000 n \n".formatted(o)));
        b.append("trailer\n<< /Size ").append(objs.length + 1).append(" /Root 1 0 R >>\nstartxref\n").append(xref).append("\n%%EOF\n");
        return b.toString().getBytes(StandardCharsets.ISO_8859_1);
    }

    private static List<String[]> rows(String[]... r) {
        return List.of(r);
    }

    static CurrentUser staff(String id, String username, String name, String role) {
        Set<String> roles = Set.of(role);
        return new CurrentUser(id, username, name, null, roles, RoleGrants.permissionsFor(roles), Set.of(), null, "finance-web", "2", false);
    }

    /** A distributor on the portal who has just confirmed with their authenticator code, as wallet payments need. */
    static CurrentUser portal(String id, String name, UUID customer) {
        Set<String> roles = Set.of(Roles.DISTRIBUTOR);
        return new CurrentUser(id, id, name, null, roles, RoleGrants.permissionsFor(roles), Set.of(), customer, "finance-web", "2", false,
                java.time.Instant.now());
    }
}
