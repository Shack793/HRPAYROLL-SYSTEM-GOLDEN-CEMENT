// Development only: eight weeks of believable procurement records, run through the real services as the plant's own users.
package com.pms.finance.procurement.internal;

import com.pms.finance.inventory.InventoryApi;
import com.pms.finance.inventory.InventoryApi.Posting;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.SeedFlag;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.platform.security.RoleGrants;
import com.pms.finance.platform.security.Roles;
import com.pms.finance.procurement.ProcurementInputs.PurchaseBudgetInput;
import com.pms.finance.procurement.ProcurementInputs.PurchaseDirectInput;
import com.pms.finance.procurement.ProcurementInputs.PurchaseInvoiceInput;
import com.pms.finance.procurement.ProcurementInputs.PurchaseLineInput;
import com.pms.finance.procurement.ProcurementInputs.PurchaseNote;
import com.pms.finance.procurement.ProcurementInputs.PurchaseReceiptInput;
import com.pms.finance.procurement.ProcurementInputs.PurchaseReceiptLineInput;
import com.pms.finance.procurement.ProcurementInputs.PurchaseTermsInput;
import com.pms.finance.procurement.ProcurementInputs.QuoteAwardInput;
import com.pms.finance.procurement.ProcurementInputs.QuotePriceInput;
import com.pms.finance.procurement.ProcurementInputs.QuoteRecordInput;
import com.pms.finance.procurement.ProcurementInputs.QuoteRequestInput;
import com.pms.finance.procurement.ProcurementInputs.RequisitionInput;
import com.pms.finance.procurement.ProcurementInputs.RequisitionLineInput;
import com.pms.finance.procurement.ProcurementInputs.SupplierContactInput;
import com.pms.finance.procurement.ProcurementInputs.SupplierCreateInput;
import com.pms.finance.procurement.ProcurementInputs.SupplierStatusInput;
import com.pms.finance.procurement.ProcurementViews.PurchaseOrderView;
import com.pms.finance.procurement.ProcurementViews.QuoteRequestView;
import com.pms.finance.procurement.ProcurementViews.RequisitionView;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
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
import org.springframework.web.multipart.MultipartFile;

@Component
@ConditionalOnProperty(name = "finance.seed.demo-data", havingValue = "true")
class ProcurementDemoSeeder {

    private static final Logger log = LoggerFactory.getLogger(ProcurementDemoSeeder.class);

    private static final CurrentUser PROCUREMENT = staff("aa3eaf14-9a83-45bf-b375-09d17cd7920b", "procurement", "Yaw Ofori", Roles.PROCUREMENT_OFFICER);
    private static final CurrentUser GM = staff("05e0e773-0e9b-4acb-b561-f8b054b7db65", "gm", "Nana Addo", Roles.GENERAL_MANAGER);
    private static final CurrentUser FINANCE = staff("645f030b-469a-4cfd-adff-d55c391395b1", "officer", "Abena Asante", Roles.FINANCE_OFFICER);
    private static final CurrentUser STORE = staff("7d2c4e81-3a5f-4b9e-8c10-4f6a2b9d1e03", "rawmaterials", "Akosua Boateng", Roles.RAW_MATERIAL_OFFICER);
    private static final CurrentUser PRODUCTION = staff("7d2c4e81-3a5f-4b9e-8c10-4f6a2b9d1e05", "opsupervisor", "Adwoa Frimpong", Roles.OPERATIONS_SUPERVISOR);
    private static final CurrentUser MAINTENANCE = staff("7d2c4e81-3a5f-4b9e-8c10-4f6a2b9d1e06", "opsviewer", "Ebo Quansah", Roles.OPERATIONS_VIEWER);
    private static final CurrentUser HSE = staff("b351e9d5-3373-5eb1-b332-a4b304ce3ea7", "hse", "Esi Quaye", Roles.HSE_OFFICER);
    private static final CurrentUser LAB = staff("2f84240b-cca1-5e30-9b25-aad60fb7de52", "lab", "Efua Sarpong", Roles.LAB_ANALYST);
    private static final CurrentUser FLEET = staff("7d2c4e81-3a5f-4b9e-8c10-4f6a2b9d1e01", "appointments", "Kofi Ansah", Roles.APPOINTMENT_OFFICER);

    private final JdbcClient jdbc;
    private final FinanceClock clock;
    private final InventoryApi inventory;
    private final PurchaseSuppliers suppliers;
    private final PurchaseSettings settings;
    private final PurchaseFiles files;
    private final Requisitions requisitions;
    private final Quotes quotes;
    private final Orders orders;
    private final Receiving receiving;
    private final Invoices invoices;
    private final Map<String, UUID> supplier = new HashMap<>();
    private final Map<String, UUID> item = new HashMap<>();
    private final Map<String, Scenario> done = new HashMap<>();

    ProcurementDemoSeeder(JdbcClient jdbc, FinanceClock clock, InventoryApi inventory, PurchaseSuppliers suppliers, PurchaseSettings settings,
                          PurchaseFiles files, Requisitions requisitions, Quotes quotes, Orders orders, Receiving receiving, Invoices invoices) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.inventory = inventory;
        this.suppliers = suppliers;
        this.settings = settings;
        this.files = files;
        this.requisitions = requisitions;
        this.quotes = quotes;
        this.orders = orders;
        this.receiving = receiving;
        this.invoices = invoices;
    }

    private static final class Scenario {
        UUID requisition;
        UUID rfq;
        UUID order;
        List<UUID> requisitionLines = new ArrayList<>();
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onReady() {
        Thread.ofVirtual().name("procurement-demo-seeder").start(() -> {
            try {
                long until = System.currentTimeMillis() + 45 * 60_000L;
                Thread.sleep(10_000);
                while (System.currentTimeMillis() < until && SeedFlag.active()) {
                    Thread.sleep(2_000);
                }
                if (count("procurement.requisitions") >= 5) {
                    return;
                }
                long started = System.currentTimeMillis();
                log.info("Seeding procurement (suppliers, requisitions, quotes, orders, deliveries, an invoice) ...");
                SeedFlag.set(true);
                try {
                    seed();
                } finally {
                    SeedFlag.set(false);
                }
                log.info("Procurement demo ready in {} s", (System.currentTimeMillis() - started) / 1000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (RuntimeException e) {
                log.error("Procurement demo seeding stopped", e);
            }
        });
    }

    void seed() {
        step("stock items", this::stockItems);
        step("suppliers", this::suppliers);
        step("requisitions", this::requisitionsRaised);
        step("decisions", this::decisions);
        step("quotes and orders", this::buying);
        step("deliveries", this::deliveries);
        step("invoice", this::invoice);
        step("budgets", this::budgets);
        step("dates", this::backdate);
        step("blocked supplier", () -> as(PROCUREMENT, () -> suppliers.setStatus(supplier.get("nsawam"), new SupplierStatusInput("BLOCKED"))));
    }

    private void stockItems() {
        spare("SP-BEARING-22320", "SKF 22320 spherical roller bearing", "PIECE", "8", true, "3");
        spare("SP-LINER-BM", "Ball mill liner plate, chrome-moly", "PIECE", "20", true, "10");
        spare("SP-BELT-800EP400", "Conveyor belt 800 mm EP400", "METRE", "60", false, "20");
        spare("SP-BRICK-KILN", "Kiln refractory brick, magnesia-spinel", "PIECE", "600", false, "900");
        spare("SP-HYD-OIL", "Hydraulic oil ISO VG 46", "LITRE", "400", false, "120");
        for (String code : List.of("GYPSUM", "SACK-50KG", "SP-BEARING-22320", "SP-LINER-BM", "SP-BELT-800EP400", "SP-BRICK-KILN", "SP-HYD-OIL")) {
            inventory.item(code).ifPresent(i -> item.put(code, i.id()));
        }
    }

    private void spare(String code, String name, String uom, String reorder, boolean critical, String opening) {
        boolean created = jdbc.sql("""
                INSERT INTO inventory.items (id, code, name, kind, uom, reorder_level, active, critical)
                SELECT :id, :code, :name, 'SPARE', :uom, :reorder, true, :critical WHERE NOT EXISTS (SELECT 1 FROM inventory.items WHERE code = :code)
                """).param("id", Ids.newId()).param("code", code).param("name", name).param("uom", uom).param("reorder", new BigDecimal(reorder))
                .param("critical", critical).update() == 1;
        if (created) {
            UUID id = inventory.item(code).orElseThrow().id();
            as(STORE, () -> inventory.post(new Posting("OPENING", "DEMO_OPENING", Ids.newId(), "Opening stock", at(56, 7),
                    "Stock take at go-live", List.of(new Posting.Line(id, InventoryApi.STORES, new BigDecimal(opening))))));
        }
    }

    private void suppliers() {
        as(PROCUREMENT, () -> {
            addSupplier("gypsum", "Takoradi Gypsum & Minerals Ltd", "RAW_MATERIAL", "C0043218765", "+233 31 202 4471", "sales@takoradigypsum.example",
                    "Plot 14, Harbour Road, Takoradi", true, 30, "Nana Yaa Sackey", "Gypsum and limestone additive, delivered by tipper over the weighbridge.");
            addSupplier("fuel", "Kpone Petroleum Services Ltd", "ENERGY", "C0051187342", "+233 30 395 2210", "orders@kponepetroleum.example",
                    "Kpone Industrial Area, Tema", true, 14, "Daniel Teye", "Diesel and HFO by bowser, price follows the monthly NPA pump price.");
            addSupplier("bearings", "Tema Bearing & Belt Centre Ltd", "SPARES", "C0038820914", "+233 30 321 8890", "quotes@temabearings.example",
                    "Community 11, Tema Heavy Industrial Area", true, 30, "Michael Armah", "Bearings, belts, liner plates and general mechanical spares.");
            addSupplier("refractory", "Sekondi Refractory Products Ltd", "SPARES", "C0046672058", "+233 31 204 9936", "info@sekondirefractory.example",
                    "Ketan Road, Sekondi", true, 45, "Ing. Joseph Quainoo", "Magnesia-spinel and alumina bricks, castables and mortar.");
            addSupplier("nsawam", "Nsawam Engineering Works", "SPARES", "P0012457836", "+233 24 411 3075", "nsawameng@example.com",
                    "Old Suhum Road, Nsawam", false, 14, "Kwasi Danquah", "Blocked after two orders delivered late and one short.");
            addSupplier("safety", "Afrimec Safety & Tools Ltd", "OTHER", "C0049930126", "+233 30 266 7742", "sales@afrimecsafety.example",
                    "Spintex Road, Accra", true, 30, "Gifty Opoku", "PPE, hand tools and consumables.");
            addSupplier("workwear", "Madina Workwear & Safety Ltd", "OTHER", "C0052203781", "+233 30 250 1169", "orders@madinaworkwear.example",
                    "Madina Estates, Accra", true, 30, "Abdul Rahman Issah", "Safety boots, helmets and workwear.");
            addSupplier("steel", "Kumasi Steel Fabricators Ltd", "OTHER", "C0040715529", "+233 32 202 6618", "projects@kumasisteel.example",
                    "Suame Magazine Industrial Area, Kumasi", true, 30, "Ing. Samuel Boadu", "Fans, ducting and structural fabrication.");
            addSupplier("packaging", "Ashanti Kraft Packaging Ltd", "PACKAGING", "C0037468890", "+233 32 204 3351", "orders@ashantikraft.example",
                    "Kaasi Industrial Area, Kumasi", true, 30, "Priscilla Mensah-Bonsu", "50 kg three-ply kraft paper cement bags, printed.");
            addSupplier("haulage", "Ghana Bulk Haulage Ltd", "LOGISTICS", "C0044109623", "+233 30 297 4408", "dispatch@ghbulkhaulage.example",
                    "Kpone, Tema", true, 30, "Emmanuel Tetteh", "Tipper and bulker haulage for raw materials.");
            addSupplier("compressors", "Accra Power & Compressor Services Ltd", "SERVICES", "C0050098127", "+233 30 277 5530", "service@accrapower.example",
                    "Industrial Area, Accra", true, 30, "Ing. Lawrence Ankrah", "Compressor, generator and electrical maintenance contracts.");
            files.upload("SUPPLIER", supplier.get("safety"), "REGISTRATION", clock.today().plusDays(21), new Pdf("registration-certificate.pdf"));
            files.upload("SUPPLIER", supplier.get("bearings"), "TIN", null, new Pdf("tin-certificate.pdf"));
        });
    }

    private void addSupplier(String key, String name, String category, String tin, String phone, String email, String address, boolean vat, int terms,
                             String contact, String notes) {
        UUID id = suppliers.create(new SupplierCreateInput(name, category, tin, phone, email, address)).id();
        jdbc.sql("UPDATE payables.suppliers SET vat_registered = :v, terms_days = :t WHERE id = :id").param("v", vat).param("t", terms).param("id", id).update();
        suppliers.saveProfile(id, new SupplierContactInput(contact, notes));
        supplier.put(key, id);
    }

    private void requisitionsRaised() {
        String breakdown = jdbc.sql("SELECT breakdown_no FROM fleet.breakdowns ORDER BY created_at LIMIT 1").query(String.class).optional().orElse(null);
        raise("liners", PRODUCTION, 52, "PRODUCTION", "SPARES", "Ball mill 2 liner plates, one chamber", "Liner wear measured at 70% in the November inspection; replace before the next campaign.",
                "NORMAL", "STOCK_PLAN", "Stock plan: SP-LINER-BM", 20, line("Ball mill liner plate, chrome-moly", "24", "PIECE", "5200", "SP-LINER-BM"));
        raise("bearings", MAINTENANCE, 44, "MAINTENANCE", "SPARES", "SKF 22320 bearings for the mill trunnion", "Stock fell below the reorder level after the last changeout.",
                "URGENT", "REORDER", "SP-BEARING-22320", 7, line("SKF 22320 CC/W33 spherical roller bearing", "6", "PIECE", "4850", "SP-BEARING-22320"));
        raise("refractory", PRODUCTION, 40, "PRODUCTION", "SPARES", "Kiln refractory bricks, burning zone", "Relining of the burning zone is due at the January stop.",
                "NORMAL", "OTHER", null, 21, line("Magnesia-spinel brick, 230 x 150 x 100", "1500", "PIECE", "96", "SP-BRICK-KILN"));
        raise("sacks", STORE, 36, "WAREHOUSE", "PACKAGING", "50 kg kraft paper bags, 3-ply printed", "Stock covers 11 days of packing at the current rate.",
                "NORMAL", "STOCK_PLAN", "Stock plan: packaging cover", 14, line("Kraft paper bag, 50 kg, 3-ply, printed", "60000", "PIECE", "2.60", "SACK-50KG"));
        raise("belts", MAINTENANCE, 30, "MAINTENANCE", "SPARES", "Conveyor belt 800 mm EP400 and fasteners", "Belt to the cement silo is cracked along both edges.",
                "NORMAL", "STOCK_PLAN", "Stock plan: SP-BELT-800EP400", 14, line("Conveyor belt 800 mm EP400, 4-ply", "120", "METRE", "410", "SP-BELT-800EP400"),
                line("Belt fastener set, bolt-on", "10", "SET", "850", null));
        raise("diesel", FLEET, 29, "FLEET", "FUEL", "Diesel for company trucks and the loader", "Tank is at 20% and trucks are loading daily.",
                "NORMAL", "OTHER", null, 7, line("Diesel, automotive gas oil", "8000", "LITRE", "15.80", null));
        raise("umbrellas", FLEET, 20, "SALES", "CONSUMABLES", "Branded umbrellas and caps for the distributors' day", "Gifts for the year-end distributors' day.",
                "NORMAL", "OTHER", null, 25, line("Branded umbrella", "120", "PIECE", "55", null), line("Branded cap", "120", "PIECE", "35", null));
        raise("fan", PRODUCTION, 18, "PRODUCTION", "CAPEX", "Bag-filter ID fan, 55 kW, replacement", "The fan wheel is out of balance and the filter cannot hold its draught.",
                "NORMAL", "OTHER", null, 30, line("Bag-filter induced-draught fan, 55 kW, with wheel and motor base", "1", "PIECE", "180000", null));
        raise("compressor", MAINTENANCE, 14, "MAINTENANCE", "SERVICES", "Annual service of the two screw compressors", "Both compressors reach 8,000 running hours this month.",
                "NORMAL", "OTHER", null, 7, line("Compressor annual service, 2 units: oil, filters, separator, air-end check", "1", "JOB", "18500", null));
        raise("ppe", HSE, 12, "HSE", "CONSUMABLES", "Safety boots and helmets for the new shift", "Twenty operators joined this month; boots and helmets are issued on joining.",
                "NORMAL", "OTHER", null, 21, line("Safety boots, steel toe, sizes 41 to 46", "60", "PIECE", "285", null),
                line("Safety helmet, white, with chin strap", "60", "PIECE", "65", null));
        raise("gypsum", STORE, 9, "WAREHOUSE", "RAW_MATERIALS", "Gypsum, 600 tonnes", "Stock covers 9 days at the current mill feed.",
                "NORMAL", "STOCK_PLAN", "Stock plan: gypsum cover", 12, line("Gypsum, run of mine", "600", "TONNE", "285", "GYPSUM"));
        raise("furnace", LAB, 7, "QUALITY", "CAPEX", "Muffle furnace, 1,200 C, 14 litres", "The old furnace trips on the loss-on-ignition tests.",
                "NORMAL", "OTHER", null, 30, line("Laboratory muffle furnace, 1,200 C, 14 litres", "1", "PIECE", "38500", null));
        raise("oil", MAINTENANCE, 5, "MAINTENANCE", "SPARES", "Hydraulic oil for the mill and press", "Stock is well under the reorder level.",
                "NORMAL", "REORDER", "SP-HYD-OIL", 10, line("Hydraulic oil ISO VG 46, 208-litre drum", "20", "DRUM", "3950", null));
        raise("xrf", LAB, 2, "QUALITY", "CONSUMABLES", "XRF flux and sample cups, quarter supply", "Daily kiln-feed and cement analysis uses about 40 pellets a day.",
                "NORMAL", "OTHER", null, 14, line("Lithium tetraborate flux, 1 kg", "5", "KG", "1450", null), line("Pressed-pellet sample cups", "500", "PIECE", "6.50", null));
        raise("clutch", FLEET, 1, "FLEET", "SPARES", "Clutch kit for the company tipper", "Tipper has been out of service since the clutch failed at the workshop yard.",
                "URGENT", breakdown == null ? "OTHER" : "BREAKDOWN", breakdown, 4, line("Clutch kit, 430 mm, pressure plate and disc", "1", "SET", "14800", null));
        raise("fire", HSE, 0, "HSE", "CONSUMABLES", "Fire extinguishers and eyewash stations", "The annual fire inspection found extinguishers past their test date; the bagging line eyewash is out of service.",
                "URGENT", "OTHER", null, 5, line("Dry powder extinguisher, 9 kg", "12", "PIECE", "780", null), line("Wall-mounted emergency eyewash station", "2", "PIECE", "2450", null));
    }

    private record Line(String description, String quantity, String unit, String price, String itemCode) {
    }

    private static Line line(String description, String quantity, String unit, String price, String itemCode) {
        return new Line(description, quantity, unit, price, itemCode);
    }

    private void raise(String key, CurrentUser by, int daysAgo, String department, String category, String title, String reason, String urgency,
                       String sourceType, String sourceRef, int neededInDays, Line... lines) {
        List<RequisitionLineInput> in = new ArrayList<>();
        for (Line l : lines) {
            in.add(new RequisitionLineInput(l.description(), new BigDecimal(l.quantity()), l.unit(), new BigDecimal(l.price()),
                    l.itemCode() == null ? null : item.get(l.itemCode())));
        }
        RequisitionView v = as(by, () -> requisitions.create(new RequisitionInput(title, department, category, reason, clock.today().plusDays(neededInDays), urgency,
                sourceType, sourceRef, in)));
        Scenario s = new Scenario();
        s.requisition = v.id();
        v.lines().forEach(l -> s.requisitionLines.add(l.id()));
        done.put(key, s);
    }

    private void decisions() {
        for (String key : List.of("liners", "bearings", "refractory", "sacks", "belts", "diesel", "fan", "compressor", "ppe", "gypsum", "oil")) {
            String note = switch (key) {
                case "liners" -> "Approved. Replace both chambers' worn rows only.";
                case "bearings" -> "Approved, urgent. Do not let the mill run without a spare on the shelf.";
                case "fan" -> "Approved as capex from the 2026 maintenance reserve.";
                case "sacks" -> "Approved, within the annual packaging contract.";
                default -> null;
            };
            approve(key, note);
        }
        as(GM, () -> requisitions.giveBack(done.get("furnace").requisition, new PurchaseNote("Please attach two quotes and confirm with maintenance that the existing furnace cannot be repaired.")));
        as(GM, () -> requisitions.reject(done.get("umbrellas").requisition, new PurchaseNote("Not in the 2026 sales promotion plan. Resubmit with the 2027 budget if still needed.")));
    }

    private void approve(String key, String note) {
        Scenario s = done.get(key);
        as(GM, () -> requisitions.approve(s.requisition, new PurchaseNote(note)));
    }

    private void buying() {
        liners();
        direct("bearings", "bearings", "Urgent breakdown spare; supplier holds the genuine SKF stock", 14, "Pay within 30 days of the invoice.", "4920");
        direct("refractory", "refractory", "Single source: the approved supplier of the kiln brick grade for this lining", 21, "Delivery to the kiln store.", "99");
        direct("sacks", "packaging", "Annual supply contract; the unit price is fixed until March", 14, "Printed bags, pallets of 1,000.", "2.60");
        direct("diesel", "fuel", "Fuel contract supplier; the price follows the monthly pump price", 7, "Delivered by bowser to the plant tank.", "15.65");
        direct("belts", "bearings", "Contract supplier; the belt matches the 800 mm EP400 already installed", 14, "Belt on 40 m rolls.", "395", "860");
        ppeQuotes();
        direct("compressor", "compressors", "Service contract holder for both compressors", 7, "Service visit booked with the maintenance planner.", "18500");
        direct("fan", "steel", "Single source: the fan wheel is built to the existing housing", 30, "Includes dynamic balancing certificate.", "214000");
    }

    private void liners() {
        Scenario s = done.get("liners");
        List<UUID> asked = List.of(supplier.get("bearings"), supplier.get("steel"), supplier.get("nsawam"));
        QuoteRequestView rfq = as(PROCUREMENT, () -> quotes.create(s.requisition, new QuoteRequestInput(asked, clock.today().plusDays(7), "Chrome-moly liners, OEM profile.")));
        s.rfq = rfq.id();
        quote(s, "bearings", "5350", 10, "30 days from invoice");
        quote(s, "steel", "4980", 42, "30 days from invoice");
        quote(s, "nsawam", "5600", 14, "Cash on delivery");
        PurchaseOrderView o = as(PROCUREMENT, () -> quotes.award(s.rfq, new QuoteAwardInput(supplier.get("bearings"),
                "Not the lowest, but delivers in 10 days against 6 weeks, and holds the OEM liner profile in stock.", awardTerms(14, "Delivery to the main store."))));
        s.order = o.id();
        as(PROCUREMENT, () -> orders.issue(s.order));
    }

    private void ppeQuotes() {
        Scenario s = done.get("ppe");
        List<UUID> asked = List.of(supplier.get("safety"), supplier.get("workwear"), supplier.get("bearings"));
        s.rfq = as(PROCUREMENT, () -> quotes.create(s.requisition, new QuoteRequestInput(asked, clock.today().plusDays(3), "Boots in sizes 41 to 46, delivered to the stores."))).id();
        quote(s, "safety", new String[]{"292", "62"}, 7, "30 days from invoice");
        quote(s, "workwear", new String[]{"275", "68"}, 5, "30 days from invoice");
        quote(s, "bearings", new String[]{"310", "60"}, 10, "Pay on delivery");
    }

    private void quote(Scenario s, String key, String price, int days, String terms) {
        quote(s, key, new String[]{price}, days, terms);
    }

    private void quote(Scenario s, String key, String[] prices, int days, String terms) {
        UUID quoteId = jdbc.sql("SELECT id FROM procurement.quotes WHERE quote_request_id = :r AND supplier_id = :s").param("r", s.rfq).param("s", supplier.get(key))
                .query(UUID.class).single();
        List<QuotePriceInput> in = new ArrayList<>();
        for (int i = 0; i < s.requisitionLines.size(); i++) {
            in.add(new QuotePriceInput(s.requisitionLines.get(i), new BigDecimal(prices[Math.min(i, prices.length - 1)])));
        }
        as(PROCUREMENT, () -> {
            files.upload("QUOTE", quoteId, null, null, new Pdf("quotation-" + key + ".pdf"));
            quotes.record(s.rfq, supplier.get(key), new QuoteRecordInput(false, "GHS", days, terms, clock.today().plusDays(30), null, in));
        });
    }

    private void direct(String key, String supplierKey, String reason, int deliverInDays, String terms, String... prices) {
        Scenario s = done.get(key);
        PurchaseOrderView o = as(PROCUREMENT, () -> orders.direct(s.requisition,
                new PurchaseDirectInput(supplier.get(supplierKey), reason, terms(deliverInDays, terms, s, prices))));
        s.order = o.id();
        if ("APPROVED".equals(o.status())) {
            as(PROCUREMENT, () -> orders.issue(s.order));
        }
    }

    private PurchaseTermsInput awardTerms(int deliverInDays, String text) {
        return new PurchaseTermsInput("GHS", null, null, clock.today().plusDays(deliverInDays), null, null, null, text, null);
    }

    private PurchaseTermsInput terms(int deliverInDays, String text, Scenario s, String... prices) {
        List<PurchaseLineInput> lines = new ArrayList<>();
        for (int i = 0; i < s.requisitionLines.size(); i++) {
            lines.add(new PurchaseLineInput(s.requisitionLines.get(i), null, new BigDecimal(prices[Math.min(i, prices.length - 1)]), null));
        }
        return new PurchaseTermsInput("GHS", null, null, clock.today().plusDays(deliverInDays), null, null, null, text, lines);
    }

    private void deliveries() {
        receive("bearings", PROCUREMENT, "TBB-DN-30871", "4", "0", null);
        as(PROCUREMENT, () -> orders.close(done.get("bearings").order, new PurchaseNote("Supplier could not supply the last 2 from stock; to be reordered next month.")));
        receive("liners", PROCUREMENT, "TBB-DN-31140", "24", "0", null);
        receive("diesel", PROCUREMENT, "KPS-DN-77012", "8000", "0", null);
        receive("sacks", PROCUREMENT, "AKP-DN-5521", "60000", "0", null);
        PurchaseOrderView belts = orders.get(done.get("belts").order);
        UUID beltLine = belts.lines().get(0).id();
        UUID fastenerLine = belts.lines().get(1).id();
        as(PROCUREMENT, () -> receiving.receive(belts.id(), new PurchaseReceiptInput("TBB-DN-31702", clock.today(), "First lorry; balance to follow.", List.of(
                new PurchaseReceiptLineInput(beltLine, new BigDecimal("100"), new BigDecimal("10"), "Last 10 m of the roll has a torn edge and delaminated plies"),
                new PurchaseReceiptLineInput(fastenerLine, new BigDecimal("10"), BigDecimal.ZERO, null)))));
    }

    private void receive(String key, CurrentUser by, String note, String received, String rejected, String reason) {
        PurchaseOrderView o = orders.get(done.get(key).order);
        as(by, () -> receiving.receive(o.id(), new PurchaseReceiptInput(note, clock.today(), null, List.of(
                new PurchaseReceiptLineInput(o.lines().get(0).id(), new BigDecimal(received), new BigDecimal(rejected), reason)))));
    }

    private void invoice() {
        PurchaseOrderView o = orders.get(done.get("sacks").order);
        List<UUID> lines = o.receipts().stream().flatMap(r -> r.lines().stream()).map(l -> l.id()).toList();
        jdbc.sql("UPDATE payables.suppliers SET tin = 'C0098765432' WHERE id = :id AND tin IS NULL").param("id", o.supplierId()).update();
        UUID invoiceId = Ids.newId();
        as(FINANCE, () -> {
            files.upload("INVOICE", invoiceId, null, null, new Pdf("supplier-invoice-1183.pdf"));
            invoices.record(o.id(), new PurchaseInvoiceInput("AKP/INV/2026/1183", clock.today().minusDays(21), o.total(), lines, null, invoiceId));
        });
    }

    private void budgets() {
        int year = clock.today().getYear();
        Map<String, Double> factor = Map.of("PRODUCTION", 1.7, "MAINTENANCE", 1.0 / 0.9, "WAREHOUSE", 1.6, "HSE", 3.5, "QUALITY", 6.0);
        as(GM, () -> {
            factor.forEach((department, f) -> {
                BigDecimal committed = settings.committed(department, year, null);
                BigDecimal budget = committed.multiply(BigDecimal.valueOf(f)).divide(new BigDecimal("5000"), 0, RoundingMode.UP).multiply(new BigDecimal("5000"));
                settings.setBudget(new PurchaseBudgetInput(department, year, budget.max(new BigDecimal("50000"))));
            });
            settings.setBudget(new PurchaseBudgetInput("FLEET", year, new BigDecimal("100000")));
            settings.setBudget(new PurchaseBudgetInput("SALES", year, new BigDecimal("60000")));
        });
    }

    private void backdate() {
        Scenario s;
        s = done.get("liners");
        stamp(s, 52, 51);
        order(s, 45, 45, 34);
        rfq(s, 50, -44, 45, 49, 47, 46);
        receipts(s, 34);
        s = done.get("bearings");
        stamp(s, 44, 44);
        order(s, 43, 43, 36);
        receipts(s, 36);
        jdbc.sql("UPDATE procurement.orders SET closed_at = :at WHERE id = :id").param("at", at(30, 15)).param("id", s.order).update();
        s = done.get("refractory");
        stamp(s, 40, 39);
        order(s, 38, 38, 6);
        s = done.get("sacks");
        stamp(s, 36, 35);
        order(s, 34, 34, 24);
        receipts(s, 24);
        s = done.get("belts");
        stamp(s, 30, 29);
        order(s, 27, 27, -6);
        receipts(s, 10);
        s = done.get("diesel");
        stamp(s, 29, 28);
        order(s, 28, 28, 25);
        receipts(s, 25);
        stamp(done.get("umbrellas"), 20, 19);
        s = done.get("fan");
        stamp(s, 18, 17);
        order(s, 6, 0, -30);
        s = done.get("compressor");
        stamp(s, 14, 13);
        order(s, 12, 12, -5);
        s = done.get("ppe");
        stamp(s, 12, 11);
        rfq(s, 9, 3, 0, 7, 5, 4);
        stamp(done.get("gypsum"), 9, 8);
        stamp(done.get("furnace"), 7, 6);
        stamp(done.get("oil"), 5, 4);
        stamp(done.get("xrf"), 2, 0);
        stamp(done.get("clutch"), 1, 0);
        stamp(done.get("fire"), 0, 0);
        jdbc.sql("UPDATE procurement.invoices SET created_at = :at WHERE order_id = :id").param("at", at(20, 11)).param("id", done.get("sacks").order).update();
        jdbc.sql("UPDATE payables.bills SET created_at = :at WHERE po_ref = (SELECT po_no FROM procurement.orders WHERE id = :id)").param("at", at(20, 11))
                .param("id", done.get("sacks").order).update();
    }

    private void stamp(Scenario s, int requested, int decided) {
        jdbc.sql("""
                UPDATE procurement.requisitions SET created_at = :c, decided_at = CASE WHEN decided_by IS NULL THEN NULL ELSE :d END, updated_at = :d,
                    needed_by = CASE WHEN :r >= 10 THEN CAST(:c AS date) + 21 ELSE needed_by END WHERE id = :id
                """).param("r", requested).param("c", at(requested, 9)).param("d", at(decided, 14)).param("id", s.requisition).update();
    }

    private void order(Scenario s, int createdDaysAgo, int issuedDaysAgo, int deliverByDaysAgo) {
        jdbc.sql("""
                UPDATE procurement.orders SET created_at = :c, decided_at = CASE WHEN decided_by IS NULL THEN NULL ELSE :c END,
                    issued_at = CASE WHEN issued_at IS NULL THEN NULL ELSE :i END, deliver_by = :by, updated_at = :i WHERE id = :id
                """).param("c", at(createdDaysAgo, 10)).param("i", at(issuedDaysAgo, 11)).param("by", clock.today().minusDays(deliverByDaysAgo)).param("id", s.order).update();
    }

    private void rfq(Scenario s, int createdDaysAgo, int closesInDays, int awardedDaysAgo, int first, int second, int third) {
        jdbc.sql("""
                UPDATE procurement.quote_requests SET created_at = :c, closes_on = :cl, decided_at = CASE WHEN decided_by IS NULL THEN NULL ELSE :a END, updated_at = :c
                WHERE id = :id
                """).param("c", at(createdDaysAgo, 9)).param("cl", clock.today().plusDays(closesInDays)).param("a", at(awardedDaysAgo, 10)).param("id", s.rfq).update();
        List<UUID> ids = jdbc.sql("SELECT id FROM procurement.quotes WHERE quote_request_id = :id ORDER BY recorded_at").param("id", s.rfq).query(UUID.class).list();
        int[] days = {first, second, third};
        for (int i = 0; i < ids.size(); i++) {
            OffsetDateTime when = at(days[i], 10 + i);
            jdbc.sql("UPDATE procurement.quotes SET created_at = :c, recorded_at = :w, valid_until = :v WHERE id = :id").param("c", at(createdDaysAgo, 9)).param("w", when)
                    .param("v", clock.today().plusDays(30 - days[i])).param("id", ids.get(i)).update();
            jdbc.sql("UPDATE procurement.files SET uploaded_at = :w WHERE subject_id = :id").param("w", when).param("id", ids.get(i)).update();
        }
    }

    private void receipts(Scenario s, int daysAgo) {
        jdbc.sql("UPDATE procurement.receipts SET created_at = :c, received_on = :on WHERE order_id = :id").param("c", at(daysAgo, 13))
                .param("on", clock.today().minusDays(daysAgo)).param("id", s.order).update();
    }

    private OffsetDateTime at(int daysAgo, int hour) {
        return clock.today().minusDays(daysAgo).atTime(hour, 15).atZone(clock.zone()).toOffsetDateTime();
    }

    private long count(String table) {
        return jdbc.sql("SELECT count(*) FROM " + table).query(Long.class).single();
    }

    private void step(String what, Runnable work) {
        try {
            work.run();
        } catch (RuntimeException e) {
            log.warn("Procurement demo step '{}' skipped: {}", what, e.getMessage());
        }
    }

    private static <T> T as(CurrentUser user, Supplier<T> work) {
        return CurrentUserProvider.runAs(user, work);
    }

    private static void as(CurrentUser user, Runnable work) {
        CurrentUserProvider.runAs(user, work);
    }

    private static CurrentUser staff(String id, String username, String name, String role) {
        Set<String> roles = Set.of(role);
        return new CurrentUser(id, username, name, null, roles, RoleGrants.permissionsFor(roles), Set.of(), null, "finance-web", "2", false);
    }

    private static final class Pdf implements MultipartFile {

        private final String name;
        private final byte[] bytes;

        Pdf(String name) {
            this.name = name;
            List<String> objects = List.of("<</Type/Catalog/Pages 2 0 R>>", "<</Type/Pages/Kids[3 0 R]/Count 1>>",
                    "<</Type/Page/Parent 2 0 R/MediaBox[0 0 200 200]>>");
            StringBuilder out = new StringBuilder("%PDF-1.4\n");
            List<Integer> offsets = new ArrayList<>();
            for (int i = 0; i < objects.size(); i++) {
                offsets.add(out.length());
                out.append(i + 1).append(" 0 obj\n").append(objects.get(i)).append("\nendobj\n");
            }
            int xref = out.length();
            out.append("xref\n0 4\n0000000000 65535 f \n");
            offsets.forEach(o -> out.append(String.format("%010d 00000 n \n", o)));
            out.append("trailer\n<</Size 4/Root 1 0 R>>\nstartxref\n").append(xref).append("\n%%EOF\n");
            this.bytes = out.toString().getBytes(StandardCharsets.ISO_8859_1);
        }

        @Override
        public String getName() {
            return "file";
        }

        @Override
        public String getOriginalFilename() {
            return name;
        }

        @Override
        public String getContentType() {
            return "application/pdf";
        }

        @Override
        public boolean isEmpty() {
            return false;
        }

        @Override
        public long getSize() {
            return bytes.length;
        }

        @Override
        public byte[] getBytes() {
            return bytes;
        }

        @Override
        public InputStream getInputStream() {
            return new java.io.ByteArrayInputStream(bytes);
        }

        @Override
        public void transferTo(File dest) throws IOException {
            java.nio.file.Files.write(dest.toPath(), bytes);
        }
    }
}
