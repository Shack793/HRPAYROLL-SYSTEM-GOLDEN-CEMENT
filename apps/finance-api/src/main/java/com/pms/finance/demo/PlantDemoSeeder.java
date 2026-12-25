package com.pms.finance.demo;

import static com.pms.finance.inventory.InventoryApi.FINISHED_GOODS;
import static com.pms.finance.inventory.InventoryApi.RAW_MATERIALS;

import com.pms.finance.fleet.internal.Appointments;
import com.pms.finance.fleet.internal.Appointments.AppointmentView;
import com.pms.finance.fleet.internal.Appointments.BookingInput;
import com.pms.finance.fleet.internal.FleetRegister;
import com.pms.finance.fleet.internal.FleetRegister.DriverInput;
import com.pms.finance.fleet.internal.FleetRegister.VehicleInput;
import com.pms.finance.inventory.InventoryApi;
import com.pms.finance.inventory.InventoryApi.Posting;
import com.pms.finance.inventory.internal.StockControl;
import com.pms.finance.inventory.internal.StockControl.AdjustmentInput;
import com.pms.finance.inventory.internal.StockLedger;
import com.pms.finance.inventory.internal.StockLedger.ItemInput;
import com.pms.finance.inventory.internal.StockLedger.PackagingReceipt;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.SeedFlag;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.platform.security.Roles;
import com.pms.finance.production.internal.BillsOfQuantities;
import com.pms.finance.production.internal.BillsOfQuantities.BoqInput;
import com.pms.finance.production.internal.ProductionOrders;
import com.pms.finance.production.internal.ProductionOrders.DemandView;
import com.pms.finance.production.internal.ProductionOrders.MaterialView;
import com.pms.finance.production.internal.ProductionOrders.MaterialsInput;
import com.pms.finance.production.internal.ProductionOrders.OutputInput;
import com.pms.finance.production.internal.ProductionOrders.PlanInput;
import com.pms.finance.weighbridge.internal.Gate;
import com.pms.finance.weighbridge.internal.Tickets;
import com.pms.finance.weighbridge.internal.Tickets.ManualEntry;
import com.pms.finance.weighbridge.internal.Tickets.Review;
import com.pms.finance.weighbridge.internal.Tickets.TicketView;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Development only: the plant side of the demo, once the sales demo has finished. The raw materials,
 * paper bags and cements as stock items with their go-live opening stock; an approved bill of quantities
 * for each cement; the company trucks and drivers; a week of supplier deliveries over the
 * weighbridge; today's raw-material pickups at each step and a delivery booking; production runs
 * (closed, running, planned, and one waiting for the supervisor's loss decision); and a held ticket,
 * a stock adjustment and a new bill of quantities on the operations supervisor's desk. Everything
 * goes through the real services as the plant users pinned in infra/keycloak/realm-pms.json.
 */
@Component
@ConditionalOnProperty(name = "finance.seed.demo-data", havingValue = "true")
public class PlantDemoSeeder {

    private static final Logger log = LoggerFactory.getLogger(PlantDemoSeeder.class);

    /** Pinned in infra/keycloak/realm-pms.json. */
    static final CurrentUser APPOINTMENTS = SalesDemoSeeder.staff("7d2c4e81-3a5f-4b9e-8c10-4f6a2b9d1e01", "appointments", "Kofi Ansah",
            Roles.APPOINTMENT_OFFICER);
    static final CurrentUser WEIGHBRIDGE = SalesDemoSeeder.staff("7d2c4e81-3a5f-4b9e-8c10-4f6a2b9d1e02", "weighbridge", "Yaw Mensah",
            Roles.WEIGHBRIDGE_OPERATOR);
    static final CurrentUser RAW = SalesDemoSeeder.staff("7d2c4e81-3a5f-4b9e-8c10-4f6a2b9d1e03", "rawmaterials", "Akosua Boateng",
            Roles.RAW_MATERIAL_OFFICER);
    static final CurrentUser FINISHED = SalesDemoSeeder.staff("7d2c4e81-3a5f-4b9e-8c10-4f6a2b9d1e04", "finishedgoods", "Kwesi Appiah",
            Roles.FINISHED_GOODS_OFFICER);
    static final CurrentUser SUPERVISOR = SalesDemoSeeder.staff("7d2c4e81-3a5f-4b9e-8c10-4f6a2b9d1e05", "opsupervisor", "Adwoa Frimpong",
            Roles.OPERATIONS_SUPERVISOR);
    static final CurrentUser GATE = SalesDemoSeeder.staff("5b8e2f40-9c1d-4a7e-b3f6-2d9a7c4e8f15", "gate", "Kofi Boakye", Roles.WEIGHBRIDGE_OPERATOR);

    private static final String BAG_42 = "CEM-II-42.5R-50KG";
    private static final String BAG_32 = "CEM-II-32.5R-50KG";
    private static final String BULK_52 = "CEM-I-52.5N-BULK";
    private static final String[] HAULIERS = {"GN 7731-21", "GE 5512-20", "GT 9045-22", "GW 3318-19", "GR 6620-21", "GN 1184-23"};

    private final JdbcClient jdbc;
    private final StockLedger ledger;
    private final StockControl control;
    private final FleetRegister register;
    private final Appointments appointments;
    private final Tickets tickets;
    private final ScaleSoftware scale;
    private final Gate gate;
    private final BillsOfQuantities boqs;
    private final ProductionOrders production;
    private final FinanceClock clock;
    private final FleetDemoSeeder fleetDemo;
    private final Map<String, UUID> items = new HashMap<>();
    private final Map<String, UUID> trucks = new HashMap<>();
    private final Map<String, UUID> drivers = new HashMap<>();
    private UUID clinkerSupplier;
    private UUID gypsumSupplier;

    public PlantDemoSeeder(JdbcClient jdbc, StockLedger ledger, StockControl control, FleetRegister register, Appointments appointments,
                           Tickets tickets, ScaleSoftware scale, Gate gate, BillsOfQuantities boqs, ProductionOrders production,
                           FinanceClock clock, FleetDemoSeeder fleetDemo) {
        this.jdbc = jdbc;
        this.ledger = ledger;
        this.control = control;
        this.register = register;
        this.appointments = appointments;
        this.tickets = tickets;
        this.scale = scale;
        this.gate = gate;
        this.boqs = boqs;
        this.production = production;
        this.clock = clock;
        this.fleetDemo = fleetDemo;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onReady() {
        Thread.ofVirtual().name("plant-demo-seeder").start(() -> {
            try {
                // Wait for the sales demo: its confirmed orders are what production plans against.
                long until = System.currentTimeMillis() + 45 * 60_000L;
                while (System.currentTimeMillis() < until && (SeedFlag.active() || count("sales.orders") == 0)) {
                    Thread.sleep(2_000);
                }
                // Cement weighed today already added finished goods to the stock list; the fleet register says whether this ran.
                if (count("fleet.vehicles") > 0 || count("sales.orders") == 0) {
                    return;
                }
                long started = System.currentTimeMillis();
                log.info("Seeding the plant (stock, bills of quantities, fleet, weighbridge, production) ...");
                SeedFlag.set(true);
                try {
                    seed();
                } finally {
                    SeedFlag.set(false);
                }
                log.info("Plant demo ready in {} s", (System.currentTimeMillis() - started) / 1000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (RuntimeException e) {
                log.error("Plant demo seeding stopped", e);
            }
        });
    }

    void seed() {
        clinkerSupplier = supplier("%clinker%");
        gypsumSupplier = supplier("%gypsum%");
        step("materials", this::materials);
        step("opening stock", this::openingStock);
        step("bills of quantities", this::billsOfQuantities);
        step("fleet", this::fleet);
        step("places and routes", fleetDemo::places);
        step("supplier deliveries", this::supplierDeliveries);
        step("packaging", this::packaging);
        step("company trips", this::companyTrips);
        step("production", this::production);
        step("supervisor's desk", this::supervisorDesk);
        step("discharge, tracked trip and fuel", fleetDemo::extras);
    }

    /* ================================================================ stock */

    private void materials() {
        as(SUPERVISOR, () -> {
            item("CLINKER", "Clinker", "RAW_MATERIAL", "2000");
            item("LIMESTONE", "Limestone", "RAW_MATERIAL", "500");
            item("GYPSUM", "Gypsum", "RAW_MATERIAL", "200");
            bag("PAPER-BAG-32.5R", "Paper bag, 32.5R", "50000");
            bag("PAPER-BAG-42.5R", "Paper bag, 42.5R", "30000");
            spare("SP-BEARING-6310", "Bearing 6310, mill drive", "PIECE", "4", true);
            spare("SP-HYD-OIL", "Hydraulic oil", "LITRE", "200", false);
            spare("SP-BELT-EP400", "Conveyor belt EP400", "METRE", "30", true);
            jdbc.sql("""
                    SELECT sku, name, base_uom, kg_per_unit FROM pricing.products
                    WHERE category IN ('CEMENT_BAGGED','CEMENT_BULK') AND active ORDER BY sku
                    """).query().listOfRows().forEach(p -> {
                String sku = (String) p.get("sku");
                boolean bag = "BAG".equals(p.get("base_uom"));
                UUID id = ledger.finishedGood(sku).map(InventoryApi.Item::id).orElseGet(() -> ledger.saveItem(null, new ItemInput(sku,
                        (String) p.get("name"), "FINISHED_GOOD", bag ? "BAG" : "TONNE", sku, bag ? (BigDecimal) p.get("kg_per_unit") : null,
                        new BigDecimal(bag ? "2000" : "100"), true)).id());
                items.put(sku, id);
            });
        });
    }

    private void spare(String code, String name, String uom, String reorderLevel, boolean critical) {
        items.put(code, ledger.saveItem(null, new ItemInput(code, name, "SPARE", uom, null, null, new BigDecimal(reorderLevel), true, critical)).id());
    }

    private void item(String code, String name, String kind, String reorderLevel) {
        items.put(code, ledger.saveItem(null, new ItemInput(code, name, kind, null, null, null, new BigDecimal(reorderLevel), true)).id());
    }

    private void bag(String code, String name, String reorderLevel) {
        UUID id = ledger.item(code).map(InventoryApi.Item::id).orElse(null);
        items.put(code, ledger.saveItem(id, new ItemInput(code, name, "PACKAGING", null, null, null, new BigDecimal(reorderLevel), true)).id());
    }

    /** Go-live a week ago: the stock take, topped up to the target where dispatches already took finished goods. */
    private void openingStock() {
        OffsetDateTime goLive = at(clock.today().minusDays(7), 6, 0);
        as(RAW, () -> {
            opening("CLINKER", RAW_MATERIALS, "6500", goLive);
            opening("LIMESTONE", RAW_MATERIALS, "1800", goLive);
            opening("GYPSUM", RAW_MATERIALS, "420", goLive);
            opening("PAPER-BAG-32.5R", RAW_MATERIALS, "110000", goLive);
            opening("PAPER-BAG-42.5R", RAW_MATERIALS, "70000", goLive);
            opening("SP-BEARING-6310", InventoryApi.STORES, "9", goLive);
            opening("SP-HYD-OIL", InventoryApi.STORES, "640", goLive);
            opening("SP-BELT-EP400", InventoryApi.STORES, "18", goLive);
        });
        as(FINISHED, () -> {
            opening(BAG_42, FINISHED_GOODS, "24000", goLive);
            opening(BAG_32, FINISHED_GOODS, "12000", goLive);
            opening(BULK_52, FINISHED_GOODS, "350", goLive);
        });
    }

    private void opening(String code, String location, String target, OffsetDateTime at) {
        UUID item = items.get(code);
        if (item == null) {
            return;
        }
        BigDecimal qty = new BigDecimal(target).subtract(ledger.balance(item, location));
        if (qty.signum() > 0) {
            ledger.post(new Posting("OPENING", "OPENING", Ids.newId(), "Go-live stock take", at, "Opening stock counted at go-live",
                    List.of(new Posting.Line(item, location, qty))));
        }
    }

    private void packaging() {
        UUID bags32 = items.get("PAPER-BAG-32.5R");
        UUID bags42 = items.get("PAPER-BAG-42.5R");
        String supplier = jdbc.sql("SELECT name FROM payables.suppliers WHERE status = 'ACTIVE' AND category = 'PACKAGING' ORDER BY code LIMIT 1")
                .query(String.class).optional().orElse(null);
        if (bags32 != null && bags42 != null && supplier != null) {
            as(RAW, () -> {
                ledger.receivePackaging(new PackagingReceipt(Ids.newId(), bags32, new BigDecimal("60000"), supplier, "PSG-DN-55120",
                        "One container of 32.5R paper bags"));
                ledger.receivePackaging(new PackagingReceipt(Ids.newId(), bags42, new BigDecimal("40000"), supplier, "PSG-DN-55121",
                        "One container of 42.5R paper bags"));
            });
        }
    }

    /* ================================================================ bills of quantities */

    private void billsOfQuantities() {
        bill(BAG_42, "Mix ratios from the DCS recipe for CEM II/A-L 42.5R",
                line("CLINKER", "0.735", "1.0"), line("LIMESTONE", "0.200", "1.0"), line("GYPSUM", "0.065", "1.0"), line("PAPER-BAG-42.5R", "20", "1.5"));
        bill(BAG_32, "Mix ratios from the DCS recipe for CEM II/B-L 32.5R",
                line("CLINKER", "0.650", "1.0"), line("LIMESTONE", "0.300", "1.0"), line("GYPSUM", "0.050", "1.0"), line("PAPER-BAG-32.5R", "20", "1.5"));
        bill(BULK_52, "Mix ratios from the DCS recipe for CEM I 52.5N",
                line("CLINKER", "0.950", "1.0"), line("GYPSUM", "0.050", "1.0"));
    }

    private void bill(String sku, String note, BoqInput.BoqLine... lines) {
        if (!items.containsKey(sku)) {
            return;
        }
        UUID id = as(FINISHED, () -> {
            UUID draft = boqs.draft(new BoqInput(sku, note, List.of(lines))).id();
            boqs.submit(draft);
            return draft;
        });
        as(SUPERVISOR, () -> boqs.decide(id, true, "Matches the DCS recipe."));
    }

    private BoqInput.BoqLine line(String code, String perTonne, String allowancePct) {
        return new BoqInput.BoqLine(items.get(code), new BigDecimal(perTonne), new BigDecimal(allowancePct));
    }

    /* ================================================================ fleet and the weighbridge */

    private void fleet() {
        LocalDate today = clock.today();
        as(APPOINTMENTS, () -> {
            truck("GT 4410-24", "TIPPER", "Sinotruk Howo A7 tipper", "30", "AVAILABLE", today.plusDays(240), today.plusDays(150), "14800", null);
            truck("GT 4411-24", "TIPPER", "Sinotruk Howo A7 tipper", "30", "AVAILABLE", today.plusDays(200), today.plusDays(18), "14650", null);
            truck("GR 2215-23", "FLATBED", "Mercedes-Benz Actros 3340 flatbed", "32", "AVAILABLE", today.plusDays(300), today.plusDays(210), "13900", null);
            truck("GR 2216-23", "FLATBED", "MAN TGS 33.400 flatbed", "32", "MAINTENANCE", today.plusDays(120), today.plusDays(90), "13750",
                    "Clutch replacement at the workshop");
            truck("GW 8834-22", "TANKER", "Sinotruk bulk cement tanker", "34", "AVAILABLE", today.plusDays(100), today.plusDays(60), "15200", null);
            driver("Kwabena Darko", "024 412 8871", "DL-0412871", "E", today.plusDays(420));
            driver("Samuel Tetteh", "020 518 3302", "DL-0518330", "F", today.plusDays(280));
            driver("Ibrahim Alhassan", "055 731 2290", "DL-0731229", "E", today.plusDays(24));
            driver("Emmanuel Asante", "027 664 1185", "DL-0664118", "F", today.plusDays(700));
        });
    }

    private void truck(String reg, String kind, String model, String capacityT, String status, LocalDate roadworthy, LocalDate insured,
                       String tareKg, String notes) {
        trucks.put(reg, register.saveVehicle(null, new VehicleInput(reg, kind, model, new BigDecimal(capacityT), status, roadworthy, insured,
                new BigDecimal(tareKg), notes, null)).id());
    }

    private void driver(String name, String phone, String licence, String licenceClass, LocalDate until) {
        drivers.put(name, register.saveDriver(null, new DriverInput(name, phone, licence, licenceClass, until, true, null)).id());
    }

    /** The past week: two clinker trucks a day from the port, gypsum every other day. */
    private void supplierDeliveries() {
        int n = 0;
        for (int day = 6; day >= 1; day--) {
            LocalDate d = clock.today().minusDays(day);
            for (int k = 0; k < 2 && clinkerSupplier != null; k++, n++) {
                delivery(HAULIERS[n % HAULIERS.length], clinkerSupplier, "CLINKER", "CI-" + (20931 + n), 30_000, at(d, 8 + 3 * k, 5 + (7 * n) % 40), n, true);
            }
            if (gypsumSupplier != null && day % 2 == 0) {
                delivery(HAULIERS[(n + 3) % HAULIERS.length], gypsumSupplier, "GYPSUM", "GSC-" + (7710 + n), 25_000, at(d, 14, 10), n++, true);
            }
        }
    }

    /** A supplier truck through the weighbridge software: loaded on arrival, empty on the way out unless {@code complete} is false. */
    private TicketView delivery(String reg, UUID supplier, String item, String waybillNo, int waybillKg, OffsetDateTime arrived, int seq,
                                boolean complete) {
        int tare = 14_300 + (seq * 137) % 800;
        int net = waybillKg - 110 + (seq * 53) % 220;
        TicketView t = scale.receiptIn(reg, supplierCode(supplier), item, waybillNo, new BigDecimal(waybillKg), new BigDecimal(tare + net), arrived, null);
        return complete ? scale.second(t, new BigDecimal(tare), arrived.plusMinutes(35 + seq % 15)) : t;
    }

    private void companyTrips() {
        OffsetDateTime now = clock.now();
        LocalDate tomorrow = clock.today().plusDays(1);
        if (gypsumSupplier != null) {
            // Out through the gate to the gypsum depot, back loaded: its receipt ticket puts the gypsum in the store and closes the trip.
            AppointmentView trip = as(APPOINTMENTS, () -> appointments.book(pickup("GT 4410-24", "Kwabena Darko", now.minusMinutes(55),
                    now.plusHours(5), gypsumSupplier, "GYPSUM", "28", "Gypsum depot, Tema Free Zone")));
            fleetDemo.approveRoute(trip.id(), "gypsum", PlantDemoSeeder.APPOINTMENTS);
            as(GATE, () -> appointments.depart(trip.id()));
            TicketView back = scale.receiptIn("GT 4410-24", null, null, null, null, new BigDecimal("42870"), now.minusMinutes(14), "Kwabena Darko");
            scale.second(back, new BigDecimal("14820"), now.minusMinutes(4));
            // Tomorrow's run.
            as(APPOINTMENTS, () -> appointments.book(pickup("GT 4410-24", "Kwabena Darko", at(tomorrow, 7, 0), at(tomorrow, 13, 0),
                    gypsumSupplier, "GYPSUM", "28", "Gypsum depot, Tema Free Zone")));
        }
        if (clinkerSupplier != null) {
            // Out to the port for clinker, let out at the gate.
            AppointmentView trip = as(APPOINTMENTS, () -> appointments.book(pickup("GT 4411-24", "Samuel Tetteh", now.minusMinutes(40),
                    now.plusHours(6), clinkerSupplier, "CLINKER", "29", "Tema Port, clinker berth")));
            fleetDemo.approveRoute(trip.id(), "port", PlantDemoSeeder.APPOINTMENTS);
            as(GATE, () -> appointments.depart(trip.id()));
        }
        // A confirmed order to deliver tomorrow.
        as(APPOINTMENTS, () -> appointments.deliverableOrders().stream()
                .filter(o -> ((Number) o.get("booked")).longValue() == 0)
                .findFirst()
                .ifPresent(o -> appointments.book(new BookingInput("FINISHED_PRODUCT_DELIVERY",
                        trucks.get(Boolean.TRUE.equals(o.get("bulk")) ? "GW 8834-22" : "GR 2215-23"), drivers.get("Emmanuel Asante"),
                        at(tomorrow, 8, 0), at(tomorrow, 17, 0), null, null, null, null, (UUID) o.get("id"), null,
                        "Deliver with the loading slip", null))));
    }

    private BookingInput pickup(String reg, String driver, OffsetDateTime depart, OffsetDateTime back, UUID supplier, String item, String tonnes,
                                String place) {
        return new BookingInput("RAW_MATERIAL_PICKUP", trucks.get(reg), drivers.get(driver), depart, back, supplier, item, new BigDecimal(tonnes),
                place, null, null, null, null);
    }

    /* ================================================================ production */

    private void production() {
        LocalDate today = clock.today();
        UUID made = plan(BAG_42, "400", today, "Day shift, mill 1");
        if (made != null) {
            issueAll(made);
            as(FINISHED, () -> production.output(made, new OutputInput(new BigDecimal("7900"), "Packing line 1")));
            as(FINISHED, () -> production.complete(made));
            returnUnused(made, BigDecimal.ZERO, null);
            as(RAW, () -> production.close(made, null));
        }
        UUID bulk = plan(BULK_52, "150", today, "Mill 2 to bulk silo 3");
        if (bulk != null) {
            issueAll(bulk);
            as(FINISHED, () -> production.output(bulk, new OutputInput(new BigDecimal("148"), null)));
            as(FINISHED, () -> production.complete(bulk));
            returnUnused(bulk, new BigDecimal("1.150"), "CLINKER");
            as(RAW, () -> production.close(bulk, "1.15 t of clinker spilled at the mill feed during the belt repair."));
        }
        UUID running = plan(BAG_32, "200", today, "Night shift, mill 1");
        if (running != null) {
            issueAll(running);
            as(FINISHED, () -> production.output(running, new OutputInput(new BigDecimal("2400"), "Packing line 2")));
        }
        plan(BAG_42, "300", today.plusDays(1), "Day shift, mill 1");
    }

    /** A production order for {@code sku}, set against the confirmed orders still waiting for it. */
    private UUID plan(String sku, String tonnes, LocalDate day, String note) {
        if (!items.containsKey(sku)) {
            return null;
        }
        return as(FINISHED, () -> {
            BigDecimal left = new BigDecimal(tonnes);
            List<PlanInput.Demand> demands = new ArrayList<>();
            for (DemandView d : production.demand()) {
                if (sku.equals(d.sku()) && left.signum() > 0 && d.remaining().signum() > 0) {
                    BigDecimal take = d.remaining().min(left);
                    demands.add(new PlanInput.Demand(d.salesOrderId(), take));
                    left = left.subtract(take);
                }
            }
            return production.plan(new PlanInput(sku, new BigDecimal(tonnes), day, note, demands)).id();
        });
    }

    private void issueAll(UUID order) {
        List<MaterialsInput.MaterialLine> lines = materials(order).stream().filter(m -> m.required().compareTo(m.issued()) > 0)
                .map(m -> new MaterialsInput.MaterialLine(m.itemId(), m.required().subtract(m.issued()))).toList();
        as(RAW, () -> production.issue(order, new MaterialsInput("Issued from the raw-material store", lines)));
    }

    /** Everything left back to the store, except {@code keep} of {@code keepCode}. */
    private void returnUnused(UUID order, BigDecimal keep, String keepCode) {
        List<MaterialsInput.MaterialLine> lines = materials(order).stream()
                .map(m -> new MaterialsInput.MaterialLine(m.itemId(), m.itemCode().equals(keepCode) ? m.remaining().subtract(keep) : m.remaining()))
                .filter(l -> l.quantity().signum() > 0).toList();
        if (!lines.isEmpty()) {
            as(RAW, () -> production.returnUnused(order, new MaterialsInput("Unused material back to the store", lines)));
        }
    }

    @SuppressWarnings("unchecked")
    private List<MaterialView> materials(UUID order) {
        return as(RAW, () -> (List<MaterialView>) production.detail(order).get("materials"));
    }

    /* ================================================================ today at the bridge and the supervisor's desk */

    private void supervisorDesk() {
        OffsetDateTime now = clock.now();
        if (gypsumSupplier != null) {
            // On site offloading: weighed loaded, the empty weight comes on the way out.
            arrive(HAULIERS[1], gypsumSupplier, "Yaw Darko");
            delivery(HAULIERS[1], gypsumSupplier, "GYPSUM", "GSC-7731", 25_000, now.minusMinutes(75), 40, false);
            // The weighbridge software was offline this morning: logged by hand, waiting for the supervisor's review.
            as(WEIGHBRIDGE, () -> tickets.manual(manual("GC 3345-22", gypsumSupplier, "GYPSUM", "GSC-7735", "24000", "38560", "14530",
                    "Weighbridge software offline", null, "Yakubu Issah", now.minusMinutes(50))));
            // Typed with the wrong empty weight, then corrected by its operator: both stay, the first struck through.
            TicketView wrong = as(WEIGHBRIDGE, () -> tickets.manual(manual(HAULIERS[3], gypsumSupplier, "GYPSUM", "GSC-7728", "25000", "39800", "15800",
                    "Other: indicator display froze", null, "Kofi Mensah", now.minusMinutes(140))));
            as(WEIGHBRIDGE, () -> tickets.manual(new ManualEntry(HAULIERS[3], "RECEIPT", new BigDecimal("39800"), new BigDecimal("14800"), null,
                    gypsumSupplier, "GYPSUM", "GSC-7728", new BigDecimal("25000"), "Kofi Mensah", null, null, "Other: indicator display froze",
                    null, null, null, wrong.ticketNo(), null, ref(), now.minusMinutes(130))));
        }
        if (clinkerSupplier != null) {
            // The scale was down at dawn: logged by hand with the supervisor's name, and since approved.
            TicketView early = as(WEIGHBRIDGE, () -> tickets.manual(manual(HAULIERS[2], clinkerSupplier, "CLINKER", "CI-20958", "30000", "44120", "14260",
                    "Scale down", "Adwoa Frimpong", "Musah Ibrahim", now.minusHours(4))));
            as(SUPERVISOR, () -> tickets.review(new Review(java.util.List.of(early.id()), "APPROVED", "Checked against the port's weight note")));
            // On the bridge now, weighed loaded.
            arrive(HAULIERS[4], clinkerSupplier, null);
            scale.receiptIn(HAULIERS[4], supplierCode(clinkerSupplier), "CLINKER", "CI-20960", new BigDecimal("30000"), new BigDecimal("44910"),
                    now.minusMinutes(20), null);
        }
        UUID gypsum = items.get("GYPSUM");
        if (gypsum != null) {
            as(RAW, () -> control.requestAdjustment(new AdjustmentInput(gypsum, RAW_MATERIALS, new BigDecimal("-1.2"), "SPILLAGE",
                    "A bag split while offloading at the gypsum bay; swept up and discarded.")));
        }
        if (items.containsKey(BAG_32)) {
            as(FINISHED, () -> boqs.submit(boqs.draft(new BoqInput(BAG_32, "Less clinker after the October strength results",
                    List.of(line("CLINKER", "0.640", "1.0"), line("LIMESTONE", "0.310", "1.0"), line("GYPSUM", "0.050", "1.0"),
                            line("PAPER-BAG-32.5R", "20", "1.5")))).id()));
        }
    }

    /* ================================================================ helpers */

    private static ManualEntry manual(String reg, UUID supplier, String item, String waybill, String waybillKg, String gross, String tare,
                                      String reason, String supervisor, String driver, OffsetDateTime at) {
        return new ManualEntry(reg, "RECEIPT", new BigDecimal(gross), new BigDecimal(tare), null, supplier, item, waybill, new BigDecimal(waybillKg),
                driver, null, null, reason, supervisor, null, null, null, null, ref(), at);
    }

    private String supplierCode(UUID supplier) {
        return jdbc.sql("SELECT code FROM payables.suppliers WHERE id = :id").param("id", supplier).query(String.class).single();
    }

    /** A supplier's truck in at the gate. */
    private void arrive(String reg, UUID supplier, String driver) {
        String name = jdbc.sql("SELECT name FROM payables.suppliers WHERE id = :id").param("id", supplier).query(String.class).single();
        as(GATE, () -> gate.admitOther(new Gate.OtherEntry("SUPPLIER_DELIVERY", reg, name, driver, null)));
    }

    private UUID supplier(String namePattern) {
        return jdbc.sql("""
                SELECT id FROM payables.suppliers WHERE status = 'ACTIVE' AND category = 'RAW_MATERIAL' AND name ILIKE :n ORDER BY code LIMIT 1
                """).param("n", namePattern).query(UUID.class).optional().orElse(null);
    }

    private long count(String table) {
        return jdbc.sql("SELECT count(*) FROM " + table).query(Long.class).single();
    }

    private OffsetDateTime at(LocalDate day, int hour, int minute) {
        return day.atTime(hour, minute).atZone(clock.zone()).toOffsetDateTime();
    }

    private static String ref() {
        return "demo-" + Ids.newId();
    }

    private void step(String what, Runnable work) {
        try {
            work.run();
        } catch (RuntimeException e) {
            log.warn("Plant demo step '{}' skipped: {}", what, e.getMessage());
        }
    }

    private static <T> T as(CurrentUser user, Supplier<T> work) {
        return CurrentUserProvider.runAs(user, work);
    }

    private static void as(CurrentUser user, Runnable work) {
        CurrentUserProvider.runAs(user, work);
    }
}
