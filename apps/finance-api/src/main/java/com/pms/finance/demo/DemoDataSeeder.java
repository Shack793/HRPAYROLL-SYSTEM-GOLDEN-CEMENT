package com.pms.finance.demo;

import com.pms.finance.approvals.internal.ApprovalService;
import com.pms.finance.banking.internal.BankingService;
import com.pms.finance.billing.BillableEvent;
import com.pms.finance.billing.BillingApi;
import com.pms.finance.billing.internal.BillingRunService;
import com.pms.finance.billing.internal.InvoiceService;
import com.pms.finance.budgets.internal.BudgetService;
import com.pms.finance.collections.internal.CollectionsService;
import com.pms.finance.costing.CostingApi;
import com.pms.finance.creditcontrol.CreditControlApi;
import com.pms.finance.creditcontrol.internal.CreditControlService;
import com.pms.finance.customers.CustomersApi.CustomerView;
import com.pms.finance.customers.internal.CustomerService;
import com.pms.finance.ledger.JournalRequest;
import com.pms.finance.ledger.LedgerApi;
import com.pms.finance.ledger.internal.LedgerAdminService;
import com.pms.finance.payables.PayablesApi;
import com.pms.finance.payables.internal.PayablesService;
import com.pms.finance.platform.Amounts;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.SeedFlag;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.platform.security.RoleGrants;
import com.pms.finance.platform.security.Roles;
import com.pms.finance.platform.settings.SettingKey;
import com.pms.finance.platform.settings.SettingsService;
import com.pms.finance.pricing.internal.PricingService;
import com.pms.finance.receivables.ReceivablesApi;
import com.pms.finance.receivables.internal.CorrectionsService;
import com.pms.finance.receivables.internal.ReceiptService;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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

/**
 * Development only: fills an empty database with about two months of a Ghanaian cement plant's
 * finance activity, through the real services, so every figure on screen traces to real postings.
 * Off in the {@code prod} profile. Excluded from the module rules (see ModularityTests).
 */
@Component
@ConditionalOnProperty(name = "finance.seed.demo-data", havingValue = "true")
public class DemoDataSeeder {

    private static final Logger log = LoggerFactory.getLogger(DemoDataSeeder.class);

    static final UUID PORTAL_CUSTOMER = UUID.fromString("0193f6b8-2a4c-7f10-8d3e-61c0b7a95e24");
    static final UUID OPERATING_ACCOUNT = UUID.fromString("0193f6c0-0000-7000-8000-000000000001");

    static final CurrentUser OFFICER = person("seed-officer", "Abena Asante", Roles.FINANCE_OFFICER);
    static final CurrentUser SUPERVISOR = person("seed-supervisor", "Akua Mensah", Roles.FINANCE_SUPERVISOR);
    static final CurrentUser MANAGER = person("seed-manager", "Esi Adjei", Roles.FINANCE_MANAGER);
    static final CurrentUser EXECUTIVE = person("seed-executive", "Kojo Darko", Roles.EXECUTIVE);
    static final CurrentUser CREDIT = person("seed-credit", "Yaw Owusu", Roles.CREDIT_CONTROLLER);
    static final CurrentUser CASHIER = person("seed-cashier", "Kwame Boateng", Roles.CASHIER);
    static final CurrentUser SALES_MANAGER = person("seed-sales-manager", "Efua Sarpong", Roles.SALES_MANAGER);
    static final CurrentUser INVENTORY = service("inventory-service");
    static final CurrentUser PAYMENTS = service("payments-service");

    /** A customer and how it behaves: how many days it takes to pay and how it pays. */
    record Spec(UUID id, String name, String segment, String type, long limit, int terms, String policy, boolean wht,
                boolean vatWh, int payDelay, String method, int weight, boolean bulk, String region, String phone) {
    }

    static final List<Spec> CUSTOMERS = List.of(
            new Spec(PORTAL_CUSTOMER, "Tema Depot Distributors", "DISTRIBUTOR", "ACCOUNT", 3_500_000, 30, "ORDER_ELSE_DAILY", false, false, 27, "BANK_TRANSFER", 14, false, "Greater Accra", "+233 20 000 0101"),
            new Spec(null, "Kumasi Building Supplies", "DISTRIBUTOR", "ACCOUNT", 4_000_000, 30, "DAILY", false, false, 33, "BANK_TRANSFER", 12, false, "Ashanti", "+233 20 000 0102"),
            new Spec(null, "Accra Ready-Mix Concrete", "CONTRACTOR", "ACCOUNT", 3_000_000, 30, "WEEKLY", true, true, 31, "BANK_TRANSFER", 9, true, "Greater Accra", "+233 20 000 0103"),
            new Spec(null, "Coastal Roads Contractors", "CONTRACTOR", "ACCOUNT", 2_500_000, 45, "PER_ORDER", true, true, 49, "CHEQUE", 7, false, "Central", "+233 20 000 0104"),
            new Spec(null, "Takoradi Hardware Centre", "RETAILER", "ACCOUNT", 650_000, 21, "DAILY", false, false, 22, "MTN_MOMO", 8, false, "Western", "+233 20 000 0105"),
            new Spec(null, "Kasoa Cement Traders", "DISTRIBUTOR", "ACCOUNT", 2_000_000, 30, "ORDER_ELSE_DAILY", false, false, 38, "BANK_TRANSFER", 9, false, "Central", "+233 20 000 0106"),
            new Spec(null, "Volta Housing Projects", "CONTRACTOR", "ACCOUNT", 1_000_000, 45, "MONTHLY", true, true, 74, "BANK_TRANSFER", 4, false, "Volta", "+233 20 000 0107"),
            new Spec(null, "Sunyani Agro & Hardware", "RETAILER", "ACCOUNT", 250_000, 14, "DAILY", false, false, 66, "MTN_MOMO", 5, false, "Bono", "+233 20 000 0108"),
            new Spec(null, "Northern Star Blocks", "RETAILER", "PREPAID", 0, 0, "PER_DELIVERY", false, false, 0, "MTN_MOMO", 6, false, "Northern", "+233 20 000 0109"),
            new Spec(null, "Ho Builders Mart", "RETAILER", "PREPAID", 0, 0, "PER_DELIVERY", false, false, 0, "TELECEL_CASH", 5, false, "Volta", "+233 20 000 0110"),
            new Spec(null, "Cape Coast Block Factory", "RETAILER", "PREPAID", 0, 0, "PER_DELIVERY", false, false, 0, "MTN_MOMO", 4, false, "Central", "+233 20 000 0111"),
            new Spec(null, "Walk-in cash sales", "WALK_IN", "CASH", 0, 0, "PER_DELIVERY", false, false, 0, "CASH", 5, false, "Greater Accra", null));

    private final JdbcClient jdbc;
    private final FinanceClock clock;
    private final SettingsService settings;
    private final CustomerService customers;
    private final PricingService pricing;
    private final BillingApi billing;
    private final BillingRunService runs;
    private final InvoiceService invoices;
    private final ReceiptService receipts;
    private final CorrectionsService corrections;
    private final ApprovalService approvals;
    private final CreditControlService credit;
    private final PayablesService payables;
    private final CostingApi costing;
    private final BudgetService budgets;
    private final LedgerAdminService ledger;
    private final LedgerApi postings;
    private final BankingService banking;
    private final CollectionsService collections;
    private final org.springframework.transaction.PlatformTransactionManager tx;

    private final Random random = new Random(2026);
    private final Map<UUID, Spec> specs = new LinkedHashMap<>();
    private final Map<LocalDate, List<PlannedPayment>> plan = new HashMap<>();
    private final List<String> bankRefs = new ArrayList<>();

    record PlannedPayment(UUID invoiceId, UUID customerId, BigDecimal fraction) {
    }

    public DemoDataSeeder(JdbcClient jdbc, FinanceClock clock, SettingsService settings, CustomerService customers,
                          PricingService pricing, BillingApi billing, BillingRunService runs, InvoiceService invoices,
                          ReceiptService receipts, CorrectionsService corrections, ApprovalService approvals,
                          CreditControlService credit, PayablesService payables, CostingApi costing, BudgetService budgets,
                          LedgerAdminService ledger, LedgerApi postings, BankingService banking, CollectionsService collections,
                          org.springframework.transaction.PlatformTransactionManager tx) {
        this.postings = postings;
        this.jdbc = jdbc;
        this.clock = clock;
        this.settings = settings;
        this.customers = customers;
        this.pricing = pricing;
        this.billing = billing;
        this.runs = runs;
        this.invoices = invoices;
        this.receipts = receipts;
        this.corrections = corrections;
        this.approvals = approvals;
        this.credit = credit;
        this.payables = payables;
        this.costing = costing;
        this.budgets = budgets;
        this.ledger = ledger;
        this.banking = banking;
        this.collections = collections;
        this.tx = tx;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onReady() {
        long existing = jdbc.sql("SELECT count(*) FROM customers.customers").query(Long.class).single();
        if (existing > 0) {
            return;
        }
        Thread.ofVirtual().name("demo-seeder").start(() -> {
            long started = System.currentTimeMillis();
            log.info("Seeding demo data (about two months of activity) ...");
            SeedFlag.set(true);
            try {
                seed();
                log.info("Demo data ready in {} s", (System.currentTimeMillis() - started) / 1000);
            } catch (RuntimeException e) {
                log.error("Demo data seeding stopped", e);
            } finally {
                clock.reset();
                SeedFlag.set(false);
            }
        });
    }

    void seed() {
        LocalDate today = LocalDate.now(clock.zone());
        LocalDate start = today.minusDays(62);
        as(OFFICER, start.atTime(7, 0), () -> {
            settings.update(SettingKey.COMPANY_ADDRESS.key(), "Tema Industrial Area, Greater Accra, Ghana");
            settings.update(SettingKey.COMPANY_TIN.key(), "C0000000000");
            settings.update(SettingKey.COMPANY_VAT_NUMBER.key(), "V0000000000");
            settings.update(SettingKey.COMPANY_PHONE.key(), "+233 30 000 0000");
            settings.update(SettingKey.COMPANY_EMAIL.key(), "accounts@cement.example");
            settings.update(SettingKey.COMPANY_BANK_DETAILS.key(), "Operating account xxxx-0001 (set real details in Settings)");
            settings.update(SettingKey.CREDIT_AUTO_HOLD_OVERDUE_DAYS.key(), "30");
            return null;
        });
        fxRates(start.minusDays(30), today);
        openingBalances(start.minusDays(1));
        products();
        priceLists(start);
        createCustomers(start);
        suppliersAndProduction(start, today);

        for (LocalDate day = start; !day.isAfter(today); day = day.plusDays(1)) {
            simulateDay(day, today);
        }
        finishingTouches(today);
        waitForListeners();
        closeOldMonth(today);
    }

    /* ================================================================ reference data */

    private void fxRates(LocalDate from, LocalDate to) {
        BigDecimal rate = new BigDecimal("11.40");
        for (LocalDate d = from; !d.isAfter(to); d = d.plusDays(1)) {
            rate = rate.add(BigDecimal.valueOf((random.nextDouble() - 0.42) * 0.03)).setScale(4, RoundingMode.HALF_UP);
            LocalDate day = d;
            BigDecimal r = rate;
            as(MANAGER, d.atTime(9, 0), () -> ledger.saveRate("USD", day, r, "Bank of Ghana reference (demo)"));
        }
    }

    /**
     * Opening position: capital in the bank accounts and materials on hand, through an approved manual journal. Cement
     * in the silos and warehouse opens from the stock count, as finished cement can't be put on the books by a journal.
     */
    private void openingBalances(LocalDate day) {
        as(OFFICER, day.atTime(9, 0), () -> {
            var mj = ledger.requestManualJournal(new LedgerAdminService.ManualJournalInput(day, "Opening balances",
                    List.of(new LedgerAdminService.ManualLine("1010", new BigDecimal("18500000.00"), null, null, null, null, "Operating account"),
                            new LedgerAdminService.ManualLine("1011", new BigDecimal("72400000.00"), null, null, null, null, "USD account, USD 6.35m"),
                            new LedgerAdminService.ManualLine("1200", new BigDecimal("4650000.00"), null, null, null, null, "Clinker and gypsum on hand"),
                            new LedgerAdminService.ManualLine("1210", new BigDecimal("690000.00"), null, null, null, null, "Paper bags on hand"),
                            new LedgerAdminService.ManualLine("3000", null, new BigDecimal("96240000.00"), null, null, null, "Stated capital"))));
            as(MANAGER, day.atTime(10, 0), () -> approvals.decide(mj.approvalRequestId(), true, "Agreed to the opening trial balance"));
            return null;
        });
        as(MANAGER, day.atTime(10, 5), () -> new org.springframework.transaction.support.TransactionTemplate(tx).execute(st ->
                postings.post(JournalRequest.on(day).source("opening_stock", null, "OPENING-STOCK")
                        .memo("Opening stock count: cement in silos and warehouse")
                        .debit("1220", new BigDecimal("3350000.00"))
                        .credit("3000", new BigDecimal("3350000.00"))
                        .build())));
    }

    private void products() {
        as(MANAGER, LocalDate.now(clock.zone()).minusDays(63).atTime(8, 0), () -> {
            pricing.upsertProduct(new PricingService.ProductInput("CEM-II-32.5R-50KG", "Cement CEM II/B-L 32.5R, 50 kg bag", "CEMENT_BAGGED", "BAG", new BigDecimal("50"), null, "STD", true, "PRODUCTS"));
            pricing.upsertProduct(new PricingService.ProductInput("CEM-II-42.5R-50KG", "Cement CEM II/A-L 42.5R, 50 kg bag", "CEMENT_BAGGED", "BAG", new BigDecimal("50"), null, "STD", true, "PRODUCTS"));
            pricing.upsertProduct(new PricingService.ProductInput("CEM-I-52.5N-BULK", "Cement CEM I 52.5N, bulk", "CEMENT_BULK", "TONNE", new BigDecimal("1000"), null, "STD", true, "PRODUCTS"));
            pricing.upsertProduct(new PricingService.ProductInput("SVC-HAUL-ZONE-A", "Delivery, Zone A (Greater Accra)", "SERVICE", "TONNE", null, null, "STD", true, "PRODUCTS"));
            pricing.upsertProduct(new PricingService.ProductInput("SVC-HAUL-ZONE-B", "Delivery, Zone B (up to 250 km)", "SERVICE", "TONNE", null, null, "STD", true, "PRODUCTS"));
            pricing.upsertProduct(new PricingService.ProductInput("PALLET-DEPOSIT", "Returnable pallet deposit", "OTHER", "EACH", null, "other_income", "EXEMPT", true, "PRODUCTS"));
            return null;
        });
    }

    private void priceLists(LocalDate from) {
        as(MANAGER, from.atTime(8, 0), () -> {
            UUID standard = pricing.createPriceList(new PricingService.PriceListInput("STD-2026", "Standard prices 2026", null, null, 0)).id();
            UUID dist = pricing.createPriceList(new PricingService.PriceListInput("DIST-2026", "Distributors 2026", "DISTRIBUTOR", null, 10)).id();
            UUID contract = pricing.createPriceList(new PricingService.PriceListInput("CONTRACT-2026", "Contractors 2026", "CONTRACTOR", null, 10)).id();
            LocalDate valid = from.minusDays(30);
            price(standard, "CEM-II-32.5R-50KG", "BAG", "0", "76.00", valid);
            price(standard, "CEM-II-42.5R-50KG", "BAG", "0", "84.50", valid);
            price(standard, "CEM-I-52.5N-BULK", "TONNE", "0", "1790.00", valid);
            price(standard, "SVC-HAUL-ZONE-A", "TONNE", "0", "45.00", valid);
            price(standard, "SVC-HAUL-ZONE-B", "TONNE", "0", "88.00", valid);
            price(standard, "PALLET-DEPOSIT", "EACH", "0", "120.00", valid);
            price(dist, "CEM-II-32.5R-50KG", "BAG", "0", "72.00", valid);
            price(dist, "CEM-II-32.5R-50KG", "BAG", "800", "70.50", valid);
            price(dist, "CEM-II-42.5R-50KG", "BAG", "0", "80.00", valid);
            price(dist, "CEM-II-42.5R-50KG", "BAG", "800", "78.50", valid);
            price(contract, "CEM-II-32.5R-50KG", "BAG", "0", "73.50", valid);
            price(contract, "CEM-II-42.5R-50KG", "BAG", "0", "81.50", valid);
            price(contract, "CEM-I-52.5N-BULK", "TONNE", "0", "1720.00", valid);
            price(contract, "CEM-I-52.5N-BULK", "TONNE", "100", "1695.00", valid);
            return null;
        });
    }

    private void price(UUID list, String sku, String uom, String minQty, String price, LocalDate from) {
        jdbc.sql("""
                INSERT INTO pricing.price_list_items (id, price_list_id, sku, uom, min_qty, unit_price, valid_from)
                VALUES (:id, :l, :s, :u, :m, :p, :f)
                """).param("id", Ids.newId()).param("l", list).param("s", sku).param("u", uom).param("m", new BigDecimal(minQty))
                .param("p", new BigDecimal(price)).param("f", from).update();
    }

    private void createCustomers(LocalDate from) {
        as(OFFICER, from.atTime(8, 30), () -> {
            for (Spec s : CUSTOMERS) {
                String tin = s.type().equals("CASH") ? null : "C00" + (10000000 + random.nextInt(89999999));
                CustomerView c = customers.create(new CustomerService.CustomerInput(s.id(), s.name(), tin, s.segment(), s.type(),
                        s.terms(), BigDecimal.valueOf(s.limit()), s.policy(), null, true, s.wht(), s.vatWh(),
                        s.phone() == null ? null : "accounts@" + s.name().toLowerCase().replaceAll("[^a-z]+", "-").replaceAll("^-|-$", "") + ".example",
                        s.phone(), s.region() + ", Ghana", s.region(), "SALES-" + (1000 + specs.size()),
                        s.type().equals("PREPAID") ? new BigDecimal("40000") : null, null));
                specs.put(c.id(), s);
            }
            return null;
        });
    }

    /* ================================================================ payables, costing, budget */

    private void suppliersAndProduction(LocalDate start, LocalDate today) {
        Map<String, UUID> sup = new HashMap<>();
        // the finance manager sets up tax profiles: an exemption needs their hand
        as(MANAGER, start.atTime(9, 0), () -> {
            sup.put("clinker", (UUID) payables.saveSupplier(null, new PayablesService.SupplierInput("Clinker Imports FZE (demo)", null, "RAW_MATERIAL", "USD", 45, "GOODS", false, "trade@clinker.example", null, "Jebel Ali, UAE", "Correspondent bank", "AE00 0000 0000 0001", null, "1200", false, null)).get("id"));
            sup.put("gypsum", (UUID) payables.saveSupplier(null, new PayablesService.SupplierInput("Gypsum Supply Company (demo)", "C0012345678", "RAW_MATERIAL", "GHS", 30, "GOODS", true, "sales@gypsum.example", "+233 20 000 0201", "Tema, Ghana", "Local bank", "xxxx-2201", null, "1200", true, null)).get("id"));
            sup.put("sacks", (UUID) payables.saveSupplier(null, new PayablesService.SupplierInput("Paper Bags Ghana (demo)", "C0023456789", "PACKAGING", "GHS", 30, "GOODS", true, "orders@sacks.example", "+233 20 000 0202", "Accra, Ghana", "Local bank", "xxxx-2202", null, "1210", true, null)).get("id"));
            sup.put("power", (UUID) payables.saveSupplier(null, new PayablesService.SupplierInput("Grid Power Distributor (demo)", "C0034567890", "ENERGY", "GHS", 21, "EXEMPT", true, "billing@power.example", "+233 20 000 0203", "Accra, Ghana", "Local bank", "xxxx-2203", null, "5200", true, null, true, "GRA/WHT/EX/2026/0412", start.plusYears(1))).get("id"));
            sup.put("haulage", (UUID) payables.saveSupplier(null, new PayablesService.SupplierInput("Tema Haulage Services (demo)", "C0045678901", "LOGISTICS", "GHS", 30, "SERVICES", true, "ops@haulage.example", "+233 20 000 0204", "Tema, Ghana", null, null, "+233 24 000 0204", "6400", true, null)).get("id"));
            return null;
        });

        YearMonth first = YearMonth.from(start);
        int monthNo = 0;
        for (YearMonth ym = first; !ym.isAfter(YearMonth.from(today)); ym = ym.plusMonths(1)) {
            monthNo++;
            LocalDate d = ym.atDay(Math.min(3, ym.lengthOfMonth()));
            if (d.isBefore(start)) {
                d = start;
            }
            LocalDate day = d;
            String period = ym.toString();
            String m = String.valueOf(monthNo);
            as(INVENTORY, day.atTime(10, 0), () -> {
                production(period, "CEM-II-32.5R-50KG", "9100", true);
                production(period, "CEM-II-42.5R-50KG", "7200", true);
                production(period, "CEM-I-52.5N-BULK", "3100", false);
                payables.receiveGoods(new PayablesApi.GoodsReceived("GRN-CLK-" + period, "PO-CLK-" + period, (String) jdbc.sql(
                        "SELECT code FROM payables.suppliers WHERE id = :id").param("id", sup.get("clinker")).query(String.class).single(),
                        day, "USD", "RAW", List.of(new PayablesApi.GoodsReceived.ReceivedLine("CLINKER", "Clinker, bulk vessel", new BigDecimal("8000"), "TONNE", new BigDecimal("56.40")))));
                payables.receiveGoods(new PayablesApi.GoodsReceived("GRN-SCK-" + period, "PO-SCK-" + period, (String) jdbc.sql(
                        "SELECT code FROM payables.suppliers WHERE id = :id").param("id", sup.get("sacks")).query(String.class).single(),
                        day, "GHS", "PACKAGING", List.of(new PayablesApi.GoodsReceived.ReceivedLine("PAPER-BAG-32.5R", "Paper bags, 32.5R", new BigDecimal("330000"), "EACH", new BigDecimal("2.10")))));
                return null;
            });
            boolean current = ym.equals(YearMonth.from(today));
            as(OFFICER, day.atTime(14, 0), () -> {
                UUID clinker = payables.createBill(new PayablesService.BillInput(sup.get("clinker"), "CLK-INV-" + period, day, null, "USD", null,
                        "PO-CLK-" + period, null, List.of(new PayablesService.BillLine("Clinker, 8,000 t", null, "GRN-CLK-" + period, "CLINKER",
                        new BigDecimal("8000"), new BigDecimal(current ? "57.10" : "56.40"), "EXEMPT"))));
                UUID sacks = payables.createBill(new PayablesService.BillInput(sup.get("sacks"), "PSG/" + period + "/" + m, day, null, "GHS", null,
                        "PO-SCK-" + period, null, List.of(new PayablesService.BillLine("Paper bags, 32.5R", null, "GRN-SCK-" + period, "PAPER-BAG-32.5R",
                        new BigDecimal("330000"), new BigDecimal("2.10"), "STD"))));
                UUID power = payables.createBill(new PayablesService.BillInput(sup.get("power"), "PWR-" + period, day, null, "GHS", null, null, null,
                        List.of(new PayablesService.BillLine("Electricity, grinding plant", "5200", null, null, BigDecimal.ONE, new BigDecimal("1620000.00"), "STD"))));
                UUID haul = payables.createBill(new PayablesService.BillInput(sup.get("haulage"), "THS-" + period, day, null, "GHS", null, null, null,
                        List.of(new PayablesService.BillLine("Delivery haulage, outsourced trucks", "6400", null, null, BigDecimal.ONE, new BigDecimal("212000.00"), "STD"))));
                UUID gyp = payables.createBill(new PayablesService.BillInput(sup.get("gypsum"), "GSC-" + period, day, null, "GHS", null, null, null,
                        List.of(new PayablesService.BillLine("Gypsum, 950 t", "1200", null, null, new BigDecimal("950"), new BigDecimal("395.00"), "STD"))));
                for (UUID b : List.of(clinker, sacks, power, haul, gyp)) {
                    if (current && b.equals(haul)) {
                        continue;
                    }
                    if ("ON_HOLD".equals(jdbc.sql("SELECT status FROM payables.bills WHERE id = :b").param("b", b).query(String.class).single())) {
                        continue; // this month's clinker price is above the order: it waits for a credit note or a PO amendment
                    }
                    var ticket = payables.submitBill(b);
                    as(ticket.requiredRole().equals(Roles.FINANCE_MANAGER) ? MANAGER : SUPERVISOR, day.atTime(15, 0),
                            () -> approvals.decide(ticket.id(), true, "Checked against the order and goods received"));
                }
                if (current) {
                    payables.submitBill(haul);
                }
                return null;
            });
            if (!current) {
                LocalDate payDay = ym.atEndOfMonth().minusDays(3);
                as(OFFICER, payDay.atTime(10, 0), () -> {
                    UUID run = payables.createRun(new PayablesService.RunInput(payDay, payDay.plusDays(40), null));
                    var t = payables.submitRun(run);
                    as(MANAGER, payDay.atTime(11, 0), () -> approvals.decide(t.id(), true, "Cash position checked"));
                    as(EXECUTIVE, payDay.atTime(11, 30), () -> approvals.decide(t.id(), true, "Second signature"));
                    for (Map<String, Object> item : jdbc.sql("SELECT id FROM payables.payment_run_items WHERE run_id = :r").param("r", run)
                            .query().listOfRows()) {
                        as(PAYMENTS, payDay.atTime(15, 0), () -> {
                            payables.confirmPayout((UUID) item.get("id"), "PAY-" + Ids.newToken().substring(0, 10).toUpperCase(), clock.now());
                            return null;
                        });
                    }
                    return null;
                });
            }
        }
        // a budget for the year, approved
        int year = today.getYear();
        as(OFFICER, start.atTime(16, 0), () -> {
            UUID b = budgets.create(year, "Operating budget " + year, null);
            budgets.setLines(b, List.of(
                    budgetLine("4000", 12_400_000), budgetLine("4010", 4_900_000), budgetLine("4100", 620_000),
                    budgetLine("5000", 10_300_000), budgetLine("5200", 1_650_000), budgetLine("6300", 880_000),
                    budgetLine("6400", 240_000), budgetLine("6100", 45_000), budgetLine("6000", 60_000)));
            var t = budgets.submit(b);
            as(MANAGER, start.atTime(17, 0), () -> approvals.decide(t.id(), true, "Approved by the board"));
            return null;
        });
    }

    private void production(String period, String sku, String tonnes, boolean bagged) {
        BigDecimal t = new BigDecimal(tonnes);
        List<CostingApi.ProductionReport.Input> inputs = new ArrayList<>();
        double clinkerShare = sku.contains("52.5") ? 0.95 : sku.contains("42.5") ? 0.80 : 0.68;
        inputs.add(input("MATERIAL", "Clinker", t.multiply(BigDecimal.valueOf(clinkerShare)), "TONNE", 662.0));
        inputs.add(input("MATERIAL", "Gypsum", t.multiply(new BigDecimal("0.05")), "TONNE", 395.0));
        inputs.add(input("MATERIAL", "Limestone and additives", t.multiply(BigDecimal.valueOf(1 - clinkerShare - 0.05)), "TONNE", 88.0));
        inputs.add(input("ENERGY", "Electricity, grinding", t.multiply(new BigDecimal("42")), "KWH", 1.68));
        if (bagged) {
            inputs.add(input("PACKAGING", "Paper bags", t.multiply(new BigDecimal("20")), "EACH", 2.10));
        }
        inputs.add(input("LABOUR", "Plant labour", t, "TONNE", 26.0));
        inputs.add(input("OVERHEAD", "Maintenance and plant overhead", t, "TONNE", 38.0));
        costing.recordProduction(new CostingApi.ProductionReport(period, sku, t, "PRD-" + period + "-" + sku, inputs));
    }

    private static CostingApi.ProductionReport.Input input(String type, String desc, BigDecimal qty, String uom, double unitCost) {
        return new CostingApi.ProductionReport.Input(type, desc, qty.setScale(3, RoundingMode.HALF_UP), uom,
                qty.multiply(BigDecimal.valueOf(unitCost)).setScale(2, RoundingMode.HALF_UP));
    }

    private static BudgetService.LineInput budgetLine(String account, long monthly) {
        List<BigDecimal> months = new ArrayList<>();
        for (int m = 1; m <= 12; m++) {
            double season = 1 + 0.12 * Math.sin((m - 3) / 12.0 * 2 * Math.PI);
            months.add(BigDecimal.valueOf(Math.round(monthly * season)));
        }
        return new BudgetService.LineInput(account, months);
    }

    /* ================================================================ one day at the plant */

    private void simulateDay(LocalDate day, LocalDate today) {
        boolean isToday = day.equals(today);
        LocalTime now = LocalTime.now(clock.zone());
        // morning: yesterday's deliveries are billed and issued
        if (!day.equals(today.minusDays(62))) {
            LocalTime runAt = LocalTime.of(7, 20);
            if (!isToday || now.isAfter(runAt)) {
                as(OFFICER, day.atTime(runAt), () -> {
                    var r = runs.run(new BillingRunService.RunScope(null, day.minusDays(1), null, null));
                    for (UUID id : r.invoiceIds()) {
                        try {
                            InvoiceService.Issued issued = new org.springframework.transaction.support.TransactionTemplate(tx).execute(s -> invoices.issue(id));
                            planPayment(issued.invoiceId(), day);
                        } catch (RuntimeException e) {
                            log.debug("Draft not issued: {}", e.getMessage());
                        }
                    }
                    return null;
                });
            }
        }
        int count = day.getDayOfWeek() == DayOfWeek.SUNDAY ? 1 + random.nextInt(2) : 5 + random.nextInt(5);
        List<LocalTime> times = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            times.add(LocalTime.of(7, 0).plusMinutes(random.nextInt(10 * 60 + 30)));
        }
        times.sort(LocalTime::compareTo);
        for (LocalTime t : times) {
            if (isToday && t.isAfter(now.minusMinutes(5))) {
                break;
            }
            delivery(day, t);
        }
        // receipts that fall due today
        for (PlannedPayment p : plan.getOrDefault(day, List.of())) {
            LocalTime t = LocalTime.of(9, 0).plusMinutes(random.nextInt(7 * 60));
            if (isToday && t.isAfter(now.minusMinutes(5))) {
                continue;
            }
            pay(p, day, t);
        }
    }

    private Spec pickCustomer() {
        int total = CUSTOMERS.stream().mapToInt(Spec::weight).sum();
        int r = random.nextInt(total);
        for (Map.Entry<UUID, Spec> e : specs.entrySet()) {
            r -= e.getValue().weight();
            if (r < 0) {
                return e.getValue();
            }
        }
        return CUSTOMERS.getFirst();
    }

    private UUID idOf(Spec s) {
        return specs.entrySet().stream().filter(e -> e.getValue() == s).map(Map.Entry::getKey).findFirst().orElseThrow();
    }

    private int deliverySeq = 4000;

    private void delivery(LocalDate day, LocalTime t) {
        Spec s = pickCustomer();
        UUID customerId = idOf(s);
        String dn = "DN-" + day.getYear() + "-" + "%06d".formatted(++deliverySeq);
        List<BillableEvent.DeliveryLine> lines = new ArrayList<>();
        BigDecimal tonnes;
        if (s.bulk() && random.nextDouble() < 0.8) {
            tonnes = BigDecimal.valueOf(26 + random.nextInt(9));
            lines.add(new BillableEvent.DeliveryLine("CEM-I-52.5N-BULK", tonnes, "TONNE", null, null));
        } else {
            int bags = switch (s.segment()) {
                case "DISTRIBUTOR" -> 600 + 100 * random.nextInt(5);
                case "CONTRACTOR" -> 400 + 100 * random.nextInt(5);
                case "WALK_IN" -> 20 + 10 * random.nextInt(9);
                default -> 120 + 40 * random.nextInt(8);
            };
            String sku = random.nextDouble() < 0.62 ? "CEM-II-32.5R-50KG" : "CEM-II-42.5R-50KG";
            lines.add(new BillableEvent.DeliveryLine(sku, BigDecimal.valueOf(bags), "BAG", null, null));
            tonnes = BigDecimal.valueOf(bags).multiply(new BigDecimal("0.05"));
        }
        if (!s.segment().equals("WALK_IN") && random.nextDouble() < 0.45) {
            lines.add(new BillableEvent.DeliveryLine(random.nextDouble() < 0.6 ? "SVC-HAUL-ZONE-A" : "SVC-HAUL-ZONE-B",
                    tonnes.setScale(3, RoundingMode.HALF_UP), "TONNE", null, null));
        }
        String order = s.policy().equals("PER_ORDER") || (s.type().equals("ACCOUNT") && random.nextDouble() < 0.5)
                ? "SO-" + day.getYear() + "-" + "%06d".formatted(800 + random.nextInt(400)) : null;
        BigDecimal kg = tonnes.multiply(BigDecimal.valueOf(1000)).add(BigDecimal.valueOf(random.nextInt(160) - 80));
        String plate = "GR " + (1000 + random.nextInt(8999)) + " - " + (20 + random.nextInt(6));
        OffsetDateTime at = day.atTime(t).atZone(clock.zone()).toOffsetDateTime();
        BillableEvent event = new BillableEvent(new BillableEvent.Source("inventory", "DELIVERY_NOTE", dn), at, customerId.toString(), order,
                lines, new BillableEvent.Weighbridge("WB-" + day.getYear() + "-" + "%06d".formatted(deliverySeq + 110000), kg, plate), Map.of());

        if (s.type().equals("PREPAID") || s.type().equals("CASH")) {
            BigDecimal estimate = estimate(customerId, lines, day);
            as(CASHIER, day.atTime(t.minusMinutes(8)), () -> {
                BigDecimal available = receipts.depositBalance(customerId).subtract(credit.reservedDeposits(customerId));
                if (available.compareTo(estimate) < 0) {
                    BigDecimal topUp = s.type().equals("CASH") ? estimate
                            : estimate.add(BigDecimal.valueOf(120_000 + 10_000L * random.nextInt(14)));
                    String method = s.method();
                    receipts.recordReceipt(new ReceivablesApi.RecordReceipt(customerId, method, Amounts.money(topUp), null, null, null, null,
                            method.equals("CASH") ? null : ref(method), s.name(), clock.now(), "pay-" + Ids.newToken().substring(0, 16),
                            List.of(), null, s.type().equals("CASH") ? "Paid at the gate" : "Wallet top-up"));
                }
                return null;
            });
            as(PAYMENTS, day.atTime(t.minusMinutes(3)), () -> credit.check(new CreditControlApi.CheckRequest(customerId.toString(),
                    estimate, dn, true, 6)));
        }
        as(INVENTORY, day.atTime(t), () -> billing.ingest(event));
    }

    private BigDecimal estimate(UUID customerId, List<BillableEvent.DeliveryLine> lines, LocalDate day) {
        BigDecimal total = BigDecimal.ZERO;
        for (BillableEvent.DeliveryLine l : lines) {
            var q = pricing.tryQuote(customerId, l.sku(), l.uom(), l.quantity(), day);
            if (q.isPresent()) {
                total = total.add(q.get().net().add(pricing.tax(q.get().taxCode(), q.get().net()).totalTax()));
            }
        }
        return Amounts.money(total);
    }

    private void planPayment(UUID invoiceId, LocalDate issuedOn) {
        BillingApi.InvoiceBalance b = billing.balance(invoiceId);
        Spec s = specs.get(b.customerId());
        if (s == null || !s.type().equals("ACCOUNT")) {
            return;
        }
        int jitter = random.nextInt(11) - 4;
        LocalDate when = issuedOn.plusDays(Math.max(3, s.payDelay() + jitter));
        BigDecimal fraction = random.nextDouble() < 0.14 ? new BigDecimal("0.70") : BigDecimal.ONE;
        plan.computeIfAbsent(when, k -> new ArrayList<>()).add(new PlannedPayment(invoiceId, b.customerId(), fraction));
        if (fraction.compareTo(BigDecimal.ONE) < 0) {
            plan.computeIfAbsent(when.plusDays(12 + random.nextInt(8)), k -> new ArrayList<>())
                    .add(new PlannedPayment(invoiceId, b.customerId(), BigDecimal.ONE));
        }
    }

    private void pay(PlannedPayment p, LocalDate day, LocalTime t) {
        BillingApi.InvoiceBalance b = billing.balance(p.invoiceId());
        if (b.balance().signum() <= 0 || !List.of("ISSUED", "PART_PAID").contains(b.status())) {
            return;
        }
        Spec s = specs.get(p.customerId());
        BigDecimal settle = Amounts.money(b.balance().multiply(p.fraction()));
        BigDecimal share = settle.divide(b.total(), 8, RoundingMode.HALF_UP);
        BigDecimal wht = s.wht() ? Amounts.money(b.subtotal().multiply(share).multiply(new BigDecimal("0.03"))) : Amounts.ZERO;
        BigDecimal vatwh = s.vatWh() ? Amounts.money(b.subtotal().multiply(share).multiply(new BigDecimal("0.07"))) : Amounts.ZERO;
        BigDecimal cash = settle.subtract(wht).subtract(vatwh);
        String reference = ref(s.method());
        as(PAYMENTS, day.atTime(t), () -> receipts.recordReceipt(new ReceivablesApi.RecordReceipt(p.customerId(), s.method(), cash,
                wht.signum() > 0 ? wht : null, wht.signum() > 0 ? "WHT-" + Ids.newToken().substring(0, 8).toUpperCase() : null,
                vatwh.signum() > 0 ? vatwh : null, vatwh.signum() > 0 ? "VWC-" + Ids.newToken().substring(0, 8).toUpperCase() : null,
                reference, s.name(), clock.now(), "pay-" + Ids.newToken().substring(0, 16),
                List.of(new ReceivablesApi.Allocation(p.invoiceId(), settle)), null, null)));
        if (s.method().equals("BANK_TRANSFER") && day.isAfter(LocalDate.now(clock.zone()).minusDays(8))) {
            bankRefs.add(reference + "|" + cash.toPlainString() + "|" + day + "|" + s.name());
        }
    }

    private String ref(String method) {
        return switch (method) {
            case "MTN_MOMO" -> "MP" + (100000000L + random.nextInt(899999999));
            case "TELECEL_CASH" -> "TC" + (100000000L + random.nextInt(899999999));
            case "AT_MONEY" -> "AT" + (100000000L + random.nextInt(899999999));
            case "CHEQUE" -> "CHQ " + (300000 + random.nextInt(99999));
            case "CASH" -> null;
            default -> "FT" + (26000000000L + Math.abs(random.nextLong() % 999999999L));
        };
    }

    /* ================================================================ things waiting for someone */

    private void finishingTouches(LocalDate today) {
        CurrentUserProvider.runAs(CurrentUser.system("Automatic credit hold"), credit::autoHolds);
        UUID kumasi = byName("Kumasi Building Supplies");
        UUID sunyani = byName("Sunyani Agro & Hardware");
        UUID volta = byName("Volta Housing Projects");
        UUID tema = PORTAL_CUSTOMER;
        UUID capeCoast = byName("Cape Coast Block Factory");
        LocalTime t = LocalTime.of(7, 45);
        as(OFFICER, today.atTime(t), () -> {
            // two approved credit notes in the past, one waiting
            List<UUID> paid = jdbc.sql("""
                    SELECT id FROM billing.invoices WHERE customer_id = :c AND status IN ('ISSUED','PART_PAID') ORDER BY invoice_date DESC LIMIT 3
                    """).param("c", kumasi).query(UUID.class).list();
            if (!paid.isEmpty()) {
                corrections.requestCreditNote(paid.getFirst(), "PARTIAL", new BigDecimal("1840.00"),
                        "23 bags torn in transit; customer kept the cement at a discount");
            }
            List<UUID> temaOpen = jdbc.sql("""
                    SELECT id FROM billing.invoices WHERE customer_id = :c AND status IN ('ISSUED','PART_PAID') ORDER BY invoice_date DESC LIMIT 2
                    """).param("c", tema).query(UUID.class).list();
            if (temaOpen.size() > 1) {
                UUID cn = corrections.requestCreditNote(temaOpen.get(1), "PARTIAL", new BigDecimal("960.00"), "Price agreed at DIST tier 800+ bags");
                UUID req = jdbc.sql("SELECT approval_request_id FROM receivables.credit_notes WHERE id = :id").param("id", cn).query(UUID.class).single();
                as(SALES_MANAGER, today.atTime(7, 40), () -> approvals.decide(req, true, "Tier price confirmed"));
                as(MANAGER, today.atTime(7, 50), () -> approvals.decide(req, true, "Tier price confirmed with sales"));
            }
            // a write-off waiting for the manager
            List<UUID> old = jdbc.sql("""
                    SELECT id FROM billing.invoices WHERE customer_id = :c AND status IN ('ISSUED','PART_PAID') ORDER BY invoice_date LIMIT 1
                    """).param("c", sunyani).query(UUID.class).list();
            if (!old.isEmpty()) {
                corrections.requestWriteOff(old.getFirst(), new BigDecimal("350.00"), "Haulage charge disputed since delivery; not recoverable");
            }
            // a refund of prepaid credit waiting
            BigDecimal ccCredit = receipts.depositBalance(capeCoast);
            if (ccCredit.compareTo(new BigDecimal("5000")) > 0) {
                corrections.requestRefund(capeCoast, new BigDecimal("5000.00"), "MTN_MOMO", "Cape Coast Block Factory", "+233 20 000 0111",
                        "Customer closing its Cape Coast yard; refund part of the prepaid balance");
            }
            // a manual journal waiting
            ledger.requestManualJournal(new LedgerAdminService.ManualJournalInput(today, "Accrue plant insurance for the month",
                    List.of(new LedgerAdminService.ManualLine("6300", new BigDecimal("84500.00"), null, null, null, null, "Insurance accrual"),
                            new LedgerAdminService.ManualLine("2010", null, new BigDecimal("84500.00"), null, null, null, "Accrued expense"))));
            return null;
        });
        as(CREDIT, today.atTime(8, 5), () -> {
            credit.requestOverride(sunyani, "SO-" + today.getYear() + "-001207", new BigDecimal("38400.00"),
                    "Customer paid GHS 60,000 at the branch today; receipt follows", 12);
            collections.addNote(sunyani, new CollectionsService.NoteInput("CALL", "Spoke to the owner. Paying GHS 60,000 this week, balance end of month.", today.plusDays(4)));
            collections.addPromise(sunyani, new CollectionsService.PromiseInput(null, new BigDecimal("60000.00"), today.plusDays(4), "Promised on call"));
            collections.addNote(volta, new CollectionsService.NoteInput("VISIT", "Met the project accountant. Payment certificate for phase 2 is with the client.", today.plusDays(7)));
            return null;
        });
        as(PAYMENTS, today.atTime(8, 10), () -> {
            credit.check(new CreditControlApi.CheckRequest(sunyani.toString(), new BigDecimal("38400.00"), "SO-" + today.getYear() + "-001207", false, null));
            credit.check(new CreditControlApi.CheckRequest(volta.toString(), new BigDecimal("122000.00"), "SO-" + today.getYear() + "-001211", false, null));
            return null;
        });
        importBankStatement(today);
    }

    private void importBankStatement(LocalDate today) {
        StringBuilder csv = new StringBuilder("Value Date,Narration,Reference,Debit,Credit,Balance\n");
        int n = 0;
        for (String r : bankRefs) {
            String[] p = r.split("\\|");
            csv.append(p[2]).append(",\"TRF FROM ").append(p[3].toUpperCase()).append("\",").append(p[0]).append(",,").append(p[1]).append(",\n");
            if (++n >= 8) {
                break;
            }
        }
        List<Map<String, Object>> open = jdbc.sql("""
                SELECT i.invoice_no, i.total - i.paid_total - i.credited_total - i.written_off_total AS balance, c.name
                FROM billing.invoices i JOIN customers.customers c ON c.id = i.customer_id
                WHERE i.status IN ('ISSUED','PART_PAID') AND c.account_type = 'ACCOUNT' ORDER BY i.invoice_date LIMIT 3
                """).query().listOfRows();
        for (Map<String, Object> o : open) {
            csv.append(today.minusDays(1)).append(",\"PAYMENT ").append(o.get("invoice_no")).append(" ").append(String.valueOf(o.get("name")).toUpperCase())
                    .append("\",FT").append(26100000000L + random.nextInt(99999999)).append(",,").append(o.get("balance")).append(",\n");
        }
        csv.append(today.minusDays(1)).append(",\"CASH DEPOSIT BRANCH 041\",,,15000.00,\n");
        csv.append(today.minusDays(1)).append(",\"BANK CHARGES NOV\",,245.50,,\n");
        csv.append(today).append(",\"MOMO SETTLEMENT BATCH\",STL").append(random.nextInt(999999)).append(",,8420.00,\n");
        as(OFFICER, today.atTime(8, 15), () -> banking.importStatement(OPERATING_ACCOUNT, "operating-statement-" + today + ".csv",
                csv.toString().getBytes(StandardCharsets.UTF_8), Map.of()));
    }

    private void waitForListeners() {
        for (int i = 0; i < 90; i++) {
            long open = jdbc.sql("SELECT count(*) FROM event_publication WHERE completion_date IS NULL").query(Long.class).single();
            if (open == 0) {
                return;
            }
            try {
                Thread.sleep(1000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    private void closeOldMonth(LocalDate today) {
        String period = YearMonth.from(today).minusMonths(2).toString();
        try {
            as(SUPERVISOR, today.atTime(8, 20), () -> {
                ledger.softClose(period);
                ledger.close(period, "Closed after review of the trial balance and receivables");
                return null;
            });
        } catch (RuntimeException e) {
            log.info("Month {} left open: {}", period, e.getMessage());
        }
    }

    private UUID byName(String name) {
        return specs.entrySet().stream().filter(e -> e.getValue().name().equals(name)).map(Map.Entry::getKey).findFirst().orElseThrow();
    }

    /* ================================================================ helpers */

    private <T> T as(CurrentUser user, java.time.LocalDateTime at, Supplier<T> work) {
        clock.use(Clock.fixed(at.atZone(clock.zone()).toInstant(), clock.zone()));
        return CurrentUserProvider.runAs(user, work);
    }

    static CurrentUser person(String id, String name, String role) {
        Set<String> roles = Set.of(role);
        return new CurrentUser(id, name.toLowerCase().replace(' ', '.'), name, null, roles, RoleGrants.permissionsFor(roles),
                Set.of(), null, "finance-web", "2", false);
    }

    static CurrentUser service(String client) {
        return new CurrentUser("service-account-" + client, "service-account-" + client, client, null, Set.of(),
                java.util.EnumSet.allOf(com.pms.finance.platform.security.Permission.class),
                Set.of("finance.billable-events.write", "finance.payments.write", "finance.credit-check", "finance.inventory.write"),
                null, client, "1", true);
    }
}
