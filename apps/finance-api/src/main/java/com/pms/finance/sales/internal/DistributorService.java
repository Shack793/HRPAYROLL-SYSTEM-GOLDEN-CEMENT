package com.pms.finance.sales.internal;

import com.pms.finance.creditcontrol.CreditControlApi;
import com.pms.finance.customers.CustomersApi;
import com.pms.finance.customers.CustomersApi.CustomerView;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.Tin;
import com.pms.finance.platform.NumberSeries;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.Permission;
import com.pms.finance.platform.security.Roles;
import com.pms.finance.sales.internal.Sales.ClaimView;
import com.pms.finance.sales.internal.Sales.OrderView;
import com.pms.finance.staff.StaffApi;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Everything around the orders: who looks after each distributor, the distributor's own people,
 * trucks and sites, the officers' calls and visits, targets, the manager's stand-in, new
 * distributor applications, claims and "I've paid" notices.
 */
@Service
@Transactional
public class DistributorService {

    static final long MAX_FILE = 5L * 1024 * 1024;
    /** Photos or PDFs that can prove one payment. */
    static final int MAX_PROOFS = 5;
    /** Each file proving a payment: up to 3 MB. */
    static final int MAX_PROOF_FILE = 3 * 1024 * 1024;
    private static final Set<String> IMAGE_OR_PDF = Set.of("image/jpeg", "image/png", "image/webp", "image/heic", "application/pdf");
    static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");
    private static final Pattern GHANA_POST = Pattern.compile("^[A-Z]{2}-\\d{3,4}-\\d{3,4}$");

    private final JdbcClient jdbc;
    private final SalesAccess access;
    private final OrderService orders;
    private final CustomersApi customers;
    private final CreditControlApi credit;
    private final StaffApi staff;
    private final NumberSeries numbers;
    private final AuditService audit;
    private final FinanceClock clock;
    private final SalesNotices notices;
    private final OrderPaymentVerification paymentVerification;
    private final DistributorStock stock;

    public DistributorService(JdbcClient jdbc, SalesAccess access, OrderService orders, CustomersApi customers, CreditControlApi credit,
                              StaffApi staff, NumberSeries numbers, AuditService audit, FinanceClock clock, SalesNotices notices,
                              OrderPaymentVerification paymentVerification, DistributorStock stock) {
        this.stock = stock;
        this.jdbc = jdbc;
        this.access = access;
        this.orders = orders;
        this.customers = customers;
        this.credit = credit;
        this.staff = staff;
        this.numbers = numbers;
        this.audit = audit;
        this.clock = clock;
        this.notices = notices;
        this.paymentVerification = paymentVerification;
    }

    /* ================================================================ distributors, for sales staff */

    @Transactional(readOnly = true)
    public List<Map<String, Object>> distributors(String q, String scope) {
        boolean mine = "MINE".equalsIgnoreCase(scope) || (!access.canDecide() && access.isOfficer());
        return jdbc.sql("""
                SELECT c.id, c.code, c.name, c.segment, c.account_type, c.status, c.region, c.phone, c.email,
                       a.officer_id, a.officer_name, a.territory,
                       (SELECT max(o.created_at) FROM sales.orders o WHERE o.customer_id = c.id AND o.status <> 'DRAFT') AS last_order_at,
                       -- Sold means invoiced: only trucks that have left the gate (or were delivered by Golden Cement) count.
                       (SELECT coalesce(sum(l.tonnes), 0) FROM billing.invoices i JOIN billing.invoice_lines l ON l.invoice_id = i.id
                          WHERE i.customer_id = c.id AND i.kind = 'INVOICE' AND i.status IN (:invoiced) AND l.sku NOT LIKE 'SVC-%'
                          AND i.invoice_date >= date_trunc('month', current_date)) AS month_tonnes,
                       (SELECT coalesce(sum(l.tonnes), 0) FROM billing.invoices i JOIN billing.invoice_lines l ON l.invoice_id = i.id
                          WHERE i.customer_id = c.id AND i.kind = 'INVOICE' AND i.status IN (:invoiced) AND l.sku NOT LIKE 'SVC-%'
                          AND i.invoice_date >= date_trunc('month', current_date) - interval '1 month'
                          AND i.invoice_date < date_trunc('month', current_date)) AS last_month_tonnes,
                       (SELECT coalesce(sum(l.tonnes), 0) FROM billing.invoices i JOIN billing.invoice_lines l ON l.invoice_id = i.id
                          WHERE i.customer_id = c.id AND i.kind = 'INVOICE' AND i.status IN (:invoiced) AND l.sku NOT LIKE 'SVC-%'
                          AND i.invoice_date >= date_trunc('month', current_date) - interval '1 month'
                          AND i.invoice_date <= current_date - interval '1 month') AS last_month_to_date_tonnes,
                       (SELECT count(*) FROM sales.orders o WHERE o.customer_id = c.id AND o.status IN (:active)) AS open_orders
                FROM customers.customers c LEFT JOIN sales.assignments a ON a.customer_id = c.id
                WHERE (CAST(:q AS text) IS NULL OR c.name ILIKE :q OR c.code ILIKE :q OR c.region ILIKE :q)
                  AND (NOT :mine OR a.officer_id = :me)
                ORDER BY c.name LIMIT 500
                """).param("invoiced", SalesDashboards.INVOICED).param("active", Sales.ACTIVE)
                .param("q", q == null || q.isBlank() ? null : "%" + q.trim() + "%").param("mine", mine).param("me", access.user().id())
                .query().listOfRows();
    }

    @Transactional(readOnly = true)
    public Map<String, Object> distributor(UUID customerId) {
        access.requireCustomer(customerId);
        CustomerView c = customers.get(customerId);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("customer", c);
        out.put("position", credit.position(customerId));
        out.put("assignment", jdbc.sql("SELECT officer_id, officer_name, territory, assigned_at FROM sales.assignments WHERE customer_id = :c")
                .param("c", customerId).query().listOfRows().stream().findFirst().orElse(null));
        out.put("sites", sites(customerId));
        out.put("trucks", trucks(customerId));
        out.put("team", teamOf(customerId));
        out.put("activities", activities(customerId));
        out.put("orders", jdbc.sql(OrderService.SELECT + " WHERE o.customer_id = :c AND " + Sales.SENT + " ORDER BY o.created_at DESC, o.id DESC LIMIT 100")
                .param("c", customerId).query(OrderView.class).list());
        out.put("monthly", jdbc.sql("""
                SELECT to_char(date_trunc('month', i.invoice_date), 'YYYY-MM') AS month,
                       sum((SELECT coalesce(sum(l.tonnes), 0) FROM billing.invoice_lines l WHERE l.invoice_id = i.id AND l.sku NOT LIKE 'SVC-%')) AS tonnes,
                       sum(i.total) AS value, count(DISTINCT i.order_ref) AS orders
                FROM billing.invoices i WHERE i.customer_id = :c AND i.kind = 'INVOICE' AND i.status IN (:invoiced)
                  AND i.invoice_date >= date_trunc('month', current_date) - interval '11 months'
                GROUP BY 1 ORDER BY 1
                """).param("c", customerId).param("invoiced", SalesDashboards.INVOICED).query().listOfRows());
        out.put("stages", jdbc.sql("""
                SELECT status, count(*) AS orders, coalesce(sum(tonnes), 0) AS tonnes, coalesce(sum(total), 0) AS value
                FROM sales.orders o WHERE customer_id = :c AND status <> 'DRAFT' AND """ + Sales.SENT + """
                GROUP BY status
                """).param("c", customerId).query().listOfRows());
        // Last month up to this day, so a month just started is compared like for like.
        out.put("lastMonthToDateTonnes", jdbc.sql("""
                SELECT coalesce(sum(l.tonnes), 0) FROM billing.invoices i JOIN billing.invoice_lines l ON l.invoice_id = i.id
                WHERE i.customer_id = :c AND i.kind = 'INVOICE' AND i.status IN (:invoiced) AND l.sku NOT LIKE 'SVC-%'
                  AND i.invoice_date >= date_trunc('month', current_date) - interval '1 month'
                  AND i.invoice_date <= current_date - interval '1 month'
                """).param("c", customerId).param("invoiced", SalesDashboards.INVOICED).query(BigDecimal.class).single());
        return out;
    }

    /** The sales manager gives a distributor to an officer. */
    public Map<String, Object> assign(UUID customerId, String officerId, String territory) {
        requireManager();
        CustomerView c = customers.get(customerId);
        StaffApi.Member m = salesPerson(officerId);
        Map<String, Object> before = jdbc.sql("SELECT officer_id, officer_name FROM sales.assignments WHERE customer_id = :c")
                .param("c", customerId).query().listOfRows().stream().findFirst().orElse(null);
        jdbc.sql("""
                INSERT INTO sales.assignments (customer_id, officer_id, officer_name, territory, assigned_by)
                VALUES (:c, :o, :n, :t, :by)
                ON CONFLICT (customer_id) DO UPDATE SET officer_id = EXCLUDED.officer_id, officer_name = EXCLUDED.officer_name,
                    territory = coalesce(EXCLUDED.territory, sales.assignments.territory), assigned_by = EXCLUDED.assigned_by, assigned_at = now()
                """).param("c", customerId).param("o", m.id()).param("n", m.name()).param("t", blank(territory))
                .param("by", access.user().id()).update();
        audit.record("sales.assigned", "customer", customerId, before, Map.of("officer", m.name(), "distributor", c.code()));
        return Map.of("customerId", customerId, "officerId", m.id(), "officerName", m.name());
    }

    /** Sales officers (and the manager), for assigning and targets. */
    @Transactional(readOnly = true)
    public List<StaffApi.Member> salesTeam() {
        Map<String, StaffApi.Member> out = new LinkedHashMap<>();
        staff.withRole(Roles.SALES_MANAGER).forEach(m -> out.put(m.id(), m));
        staff.withRole(Roles.SALES_OFFICER).forEach(m -> out.putIfAbsent(m.id(), m));
        return new ArrayList<>(out.values());
    }

    private StaffApi.Member salesPerson(String id) {
        return salesTeam().stream().filter(m -> m.id().equals(id)).findFirst()
                .orElseThrow(() -> new BusinessRuleException("NOT_SALES_STAFF", "Choose a sales officer."));
    }

    /* ================================================================ calls, visits and notes */

    @Transactional(readOnly = true)
    public List<Map<String, Object>> activities(UUID customerId) {
        return jdbc.sql("""
                SELECT id, customer_id, officer_id, officer_name, kind, note, due_on, done, created_at
                FROM sales.activities WHERE customer_id = :c ORDER BY created_at DESC LIMIT 50
                """).param("c", customerId).query().listOfRows();
    }

    public Map<String, Object> addActivity(UUID customerId, ActivityInput in) {
        access.requireCustomer(customerId);
        if (!access.isOfficer()) {
            throw new BusinessRuleException("FORBIDDEN", "Only sales staff log calls and visits.");
        }
        String kind = Objects.toString(in.kind(), "NOTE").toUpperCase(Locale.ROOT);
        if (!Set.of("CALL", "VISIT", "NOTE").contains(kind)) {
            throw new BusinessRuleException("BAD_KIND", "Choose call, visit or note.");
        }
        if (in.note() == null || in.note().isBlank()) {
            throw new BusinessRuleException("NOTE_REQUIRED", "Write what was said or agreed.");
        }
        CurrentUser u = access.user();
        UUID id = Ids.newId();
        boolean done = in.dueOn() == null || !in.dueOn().isAfter(clock.today()) ? !Boolean.FALSE.equals(in.done()) : false;
        jdbc.sql("""
                INSERT INTO sales.activities (id, customer_id, officer_id, officer_name, kind, note, due_on, done)
                VALUES (:id, :c, :o, :n, :k, :note, :due, :done)
                """).param("id", id).param("c", customerId).param("o", u.id()).param("n", u.label()).param("k", kind)
                .param("note", in.note().trim()).param("due", in.dueOn()).param("done", done).update();
        return jdbc.sql("SELECT * FROM sales.activities WHERE id = :id").param("id", id).query().singleRow();
    }

    public void completeActivity(UUID id) {
        UUID customer = jdbc.sql("SELECT customer_id FROM sales.activities WHERE id = :id").param("id", id).query(UUID.class).optional()
                .orElseThrow(() -> NotFoundException.of("Activity", id));
        access.requireCustomer(customer);
        jdbc.sql("UPDATE sales.activities SET done = true WHERE id = :id").param("id", id).update();
    }

    /* ================================================================ targets */

    @Transactional(readOnly = true)
    public List<Map<String, Object>> targets(LocalDate month) {
        LocalDate m = (month == null ? clock.today() : month).withDayOfMonth(1);
        return jdbc.sql("""
                SELECT t.officer_id, t.officer_name, t.month, t.tonnes AS target,
                       coalesce((SELECT sum(l.tonnes) FROM billing.invoices i JOIN billing.invoice_lines l ON l.invoice_id = i.id
                                   JOIN sales.assignments a ON a.customer_id = i.customer_id
                                 WHERE a.officer_id = t.officer_id AND i.kind = 'INVOICE' AND i.status IN (:invoiced) AND l.sku NOT LIKE 'SVC-%'
                                   AND i.invoice_date >= t.month AND i.invoice_date < t.month + interval '1 month'), 0) AS actual
                FROM sales.targets t WHERE t.month = :m ORDER BY t.officer_name
                """).param("m", m).param("invoiced", SalesDashboards.INVOICED).query().listOfRows();
    }

    public Map<String, Object> setTarget(String officerId, LocalDate month, BigDecimal tonnes) {
        requireManager();
        StaffApi.Member m = salesPerson(officerId);
        if (tonnes == null || tonnes.signum() < 0) {
            throw new BusinessRuleException("BAD_TARGET", "Enter a target in tonnes.");
        }
        LocalDate first = (month == null ? clock.today() : month).withDayOfMonth(1);
        jdbc.sql("""
                INSERT INTO sales.targets (officer_id, month, officer_name, tonnes, set_by) VALUES (:o, :m, :n, :t, :by)
                ON CONFLICT (officer_id, month) DO UPDATE SET tonnes = EXCLUDED.tonnes, officer_name = EXCLUDED.officer_name, set_by = EXCLUDED.set_by
                """).param("o", m.id()).param("m", first).param("n", m.name()).param("t", tonnes).param("by", access.user().id()).update();
        audit.record("sales.target_set", "officer", null, null, Map.of("officer", m.name(), "month", first.toString(), "tonnes", tonnes));
        return Map.of("officerId", m.id(), "month", first, "tonnes", tonnes);
    }

    /* ================================================================ the manager's stand-in */

    @Transactional(readOnly = true)
    public List<Map<String, Object>> standIns() {
        return jdbc.sql("""
                SELECT id, deputy_id, deputy_name, from_date, until_date, (current_date BETWEEN from_date AND until_date) AS active
                FROM sales.stand_ins WHERE until_date >= current_date - 30 ORDER BY from_date DESC
                """).query().listOfRows();
    }

    public Map<String, Object> nameStandIn(String deputyId, LocalDate from, LocalDate until) {
        if (!access.isManager()) {
            throw new BusinessRuleException("NOT_MANAGER", "Only the sales manager names a stand-in.");
        }
        if (deputyId.equals(access.user().id())) {
            throw new BusinessRuleException("SELF", "Choose someone else to stand in for you.");
        }
        StaffApi.Member m = staff.withRole(Roles.SALES_OFFICER).stream().filter(x -> x.id().equals(deputyId)).findFirst()
                .orElseThrow(() -> new BusinessRuleException("NOT_SALES_STAFF", "Choose a sales officer."));
        if (from == null || until == null || until.isBefore(from) || until.isBefore(clock.today())) {
            throw new BusinessRuleException("BAD_DATES", "Choose the days they stand in, ending today or later.");
        }
        if (until.isAfter(from.plusDays(31))) {
            throw new BusinessRuleException("TOO_LONG", "A stand-in covers at most a month at a time.");
        }
        UUID id = Ids.newId();
        jdbc.sql("""
                INSERT INTO sales.stand_ins (id, deputy_id, deputy_name, from_date, until_date, named_by)
                VALUES (:id, :d, :n, :f, :u, :by)
                """).param("id", id).param("d", m.id()).param("n", m.name()).param("f", from).param("u", until)
                .param("by", access.user().id()).update();
        audit.record("sales.stand_in_named", "user", m.id(), null, Map.of("deputy", m.name(), "from", from.toString(), "until", until.toString()));
        return Map.of("id", id, "deputyName", m.name(), "from", from, "until", until);
    }

    public void endStandIn(UUID id) {
        if (!access.isManager()) {
            throw new BusinessRuleException("NOT_MANAGER", "Only the sales manager changes the stand-in.");
        }
        int n = jdbc.sql("UPDATE sales.stand_ins SET until_date = greatest(from_date, current_date - 1) WHERE id = :id").param("id", id).update();
        if (n == 0) {
            throw NotFoundException.of("Stand-in", id);
        }
        audit.record("sales.stand_in_ended", "stand_in", id, null, Map.of("ended", clock.today().toString()));
    }

    /* ================================================================ sites and trucks */

    private UUID own(UUID customerId, boolean change) {
        if (access.isPortal()) {
            if (change) {
                access.requirePortal(SalesAccess.ORDERING, "change trucks and sites");
            }
            return access.portalCustomer();
        }
        Objects.requireNonNull(customerId, "customerId");
        access.requireCustomer(customerId);
        return customerId;
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> sites(UUID customerId) {
        UUID c = own(customerId, false);
        return jdbc.sql("""
                SELECT id, name, address, digital_address, zone, contact_phone FROM sales.delivery_sites
                WHERE customer_id = :c AND active ORDER BY name
                """).param("c", c).query().listOfRows();
    }

    public Map<String, Object> saveSite(UUID customerId, UUID siteId, SiteInput in) {
        UUID c = own(customerId, true);
        if (siteId != null && access.isRetailer()) {
            access.requireOwner("change the account's saved sites"); // retailers add their own; changing others' is the owner's
        }
        if (in.name() == null || in.name().isBlank() || in.address() == null || in.address().isBlank()) {
            throw new BusinessRuleException("SITE_DETAILS", "Give the site a name and an address.");
        }
        String gps = blank(in.digitalAddress());
        if (gps != null) {
            gps = gps.toUpperCase(Locale.ROOT).replace(' ', '-');
            if (!GHANA_POST.matcher(gps).matches()) {
                throw new BusinessRuleException("DIGITAL_ADDRESS", "A GhanaPost digital address looks like GA-123-4567.");
            }
        }
        // Zone sets the delivery price: staff choose it; a distributor's own site is zone A in Greater Accra, otherwise B.
        String zone = !access.isPortal() && in.zone() != null ? in.zone().toUpperCase(Locale.ROOT)
                : (gps != null && gps.startsWith("G") ? "A" : "Greater Accra".equalsIgnoreCase(Objects.toString(in.region(), "")) ? "A" : "B");
        if (!Set.of("A", "B").contains(zone)) {
            throw new BusinessRuleException("BAD_ZONE", "Zone is A or B.");
        }
        UUID id = siteId != null ? siteId : Ids.newId();
        if (siteId != null) {
            int n = jdbc.sql("""
                    UPDATE sales.delivery_sites SET name = :n, address = :a, digital_address = :g, zone = :z, contact_phone = :p
                    WHERE id = :id AND customer_id = :c AND active
                    """).param("n", in.name().trim()).param("a", in.address().trim()).param("g", gps).param("z", zone)
                    .param("p", blank(in.contactPhone())).param("id", id).param("c", c).update();
            if (n == 0) {
                throw NotFoundException.of("Site", siteId);
            }
        } else {
            jdbc.sql("""
                    INSERT INTO sales.delivery_sites (id, customer_id, name, address, digital_address, zone, contact_phone)
                    VALUES (:id, :c, :n, :a, :g, :z, :p)
                    """).param("id", id).param("c", c).param("n", in.name().trim()).param("a", in.address().trim()).param("g", gps)
                    .param("z", zone).param("p", blank(in.contactPhone())).update();
        }
        return jdbc.sql("SELECT id, name, address, digital_address, zone, contact_phone FROM sales.delivery_sites WHERE id = :id")
                .param("id", id).query().singleRow();
    }

    public void removeSite(UUID customerId, UUID siteId) {
        UUID c = own(customerId, true);
        if (siteId != null && access.isRetailer()) {
            access.requireOwner("change the account's saved sites"); // retailers add their own; changing others' is the owner's
        }
        if (jdbc.sql("UPDATE sales.delivery_sites SET active = false WHERE id = :id AND customer_id = :c").param("id", siteId).param("c", c).update() == 0) {
            throw NotFoundException.of("Site", siteId);
        }
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> trucks(UUID customerId) {
        UUID c = own(customerId, false);
        return jdbc.sql("""
                SELECT t.id, t.reg_no, t.kind, t.capacity_t, t.driver_name, t.driver_phone,
                       (SELECT max(l.dispatched_at) FROM sales.loading_slips l WHERE l.truck_id = t.id) AS last_trip
                FROM sales.trucks t WHERE t.customer_id = :c AND t.active ORDER BY t.reg_no
                """).param("c", c).query().listOfRows();
    }

    public Map<String, Object> saveTruck(UUID customerId, UUID truckId, TruckInput in) {
        UUID c = own(customerId, true);
        if (truckId != null && access.isRetailer()) {
            access.requireOwner("change the account's saved trucks"); // retailers add their own; changing others' is the owner's
        }
        String reg = blank(in.regNo());
        if (reg == null) {
            throw new BusinessRuleException("REG_REQUIRED", "Enter the registration number, for example GR 4521-22.");
        }
        reg = reg.toUpperCase(Locale.ROOT).replaceAll("\\s+", " ");
        String kind = Objects.toString(in.kind(), "FLATBED").toUpperCase(Locale.ROOT);
        if (!Set.of("FLATBED", "TANKER").contains(kind)) {
            throw new BusinessRuleException("BAD_KIND", "A truck is a flatbed (bags) or a tanker (bulk).");
        }
        BigDecimal cap = in.capacityT() != null ? in.capacityT() : new BigDecimal("50");
        UUID id = truckId != null ? truckId : Ids.newId();
        try {
            if (truckId != null) {
                int n = jdbc.sql("""
                        UPDATE sales.trucks SET reg_no = :r, kind = :k, capacity_t = :cap, driver_name = :d, driver_phone = :p
                        WHERE id = :id AND customer_id = :c AND active
                        """).param("r", reg).param("k", kind).param("cap", cap).param("d", blank(in.driverName()))
                        .param("p", blank(in.driverPhone())).param("id", id).param("c", c).update();
                if (n == 0) {
                    throw NotFoundException.of("Truck", truckId);
                }
            } else {
                jdbc.sql("""
                        INSERT INTO sales.trucks (id, customer_id, reg_no, kind, capacity_t, driver_name, driver_phone)
                        VALUES (:id, :c, :r, :k, :cap, :d, :p)
                        ON CONFLICT (customer_id, reg_no) DO UPDATE SET active = true, kind = EXCLUDED.kind, capacity_t = EXCLUDED.capacity_t,
                            driver_name = EXCLUDED.driver_name, driver_phone = EXCLUDED.driver_phone
                        """).param("id", id).param("c", c).param("r", reg).param("k", kind).param("cap", cap)
                        .param("d", blank(in.driverName())).param("p", blank(in.driverPhone())).update();
                id = jdbc.sql("SELECT id FROM sales.trucks WHERE customer_id = :c AND reg_no = :r").param("c", c).param("r", reg).query(UUID.class).single();
            }
        } catch (org.springframework.dao.DuplicateKeyException e) {
            throw new BusinessRuleException("DUPLICATE_TRUCK", reg + " is already on your list.");
        }
        return jdbc.sql("SELECT id, reg_no, kind, capacity_t, driver_name, driver_phone FROM sales.trucks WHERE id = :id")
                .param("id", id).query().singleRow();
    }

    public void removeTruck(UUID customerId, UUID truckId) {
        UUID c = own(customerId, true);
        if (truckId != null && access.isRetailer()) {
            access.requireOwner("change the account's saved trucks"); // retailers add their own; changing others' is the owner's
        }
        if (jdbc.sql("UPDATE sales.trucks SET active = false WHERE id = :id AND customer_id = :c").param("id", truckId).param("c", c).update() == 0) {
            throw NotFoundException.of("Truck", truckId);
        }
    }

    /* ================================================================ the distributor's own people */

    private List<Map<String, Object>> teamOf(UUID customerId) {
        return jdbc.sql("""
                SELECT user_id, name, email, access, active, primary_owner, suspended_at, last_seen_at, created_at
                FROM sales.distributor_users
                WHERE customer_id = :c AND deleted_at IS NULL ORDER BY primary_owner DESC, active DESC, name
                """).param("c", customerId).query().listOfRows();
    }

    /* ================================================================ claims */

    @Transactional(readOnly = true)
    public List<ClaimView> claims(String status) {
        if (access.isPortal()) {
            return jdbc.sql(OrderReads.CLAIM_SELECT + " WHERE o.customer_id = :c AND (NOT :retailer OR o.created_by = :me) ORDER BY k.created_at DESC")
                    .param("c", access.portalCustomer()).param("retailer", access.isRetailer()).param("me", access.user().id())
                    .query(ClaimView.class).list();
        }
        boolean mine = !access.canDecide() && access.isOfficer();
        return jdbc.sql(OrderReads.CLAIM_SELECT + """
                 WHERE (CAST(:s AS text) IS NULL OR k.status = :s)
                   AND (NOT :mine OR EXISTS (SELECT 1 FROM sales.assignments a WHERE a.customer_id = o.customer_id AND a.officer_id = :me))
                 ORDER BY k.created_at DESC, k.id DESC LIMIT 300""")
                .param("s", blank(status) == null || "ALL".equalsIgnoreCase(status) ? null : status.toUpperCase(Locale.ROOT))
                .param("mine", mine).param("me", access.user().id()).query(ClaimView.class).list();
    }

    public ClaimView raiseClaim(UUID orderId, ClaimInput in) {
        OrderView o = orders.lock(orderId);
        if (!access.isPortal() || !o.customerId().equals(access.portalCustomer())) {
            throw NotFoundException.of("Order", orderId);
        }
        access.requirePortal(SalesAccess.ORDERING, "report problems with deliveries");
        access.requireOwnOrder(orderId, o.createdBy());
        boolean recent = o.deliveredAt() == null || o.deliveredAt().isAfter(clock.now().minusDays(14));
        if (!(Set.of("DISPATCHED", "DELIVERED").contains(o.status()) || ("CLOSED".equals(o.status()) && recent))) {
            throw new BusinessRuleException("NOT_DELIVERED", "Claims are raised once the cement has left the plant, within 14 days of delivery.");
        }
        String kind = Objects.toString(in.kind(), "OTHER").toUpperCase(Locale.ROOT);
        if (!Set.of("SHORT", "BROKEN", "OTHER").contains(kind)) {
            throw new BusinessRuleException("BAD_KIND", "Choose short, broken or other.");
        }
        if (in.description() == null || in.description().trim().length() < 5) {
            throw new BusinessRuleException("DESCRIPTION_REQUIRED", "Say what was wrong.");
        }
        if (in.slipId() != null && jdbc.sql("SELECT count(*) FROM sales.loading_slips WHERE id = :s AND order_id = :o")
                .param("s", in.slipId()).param("o", orderId).query(Long.class).single() == 0) {
            throw NotFoundException.of("Loading slip", in.slipId());
        }
        UUID id = Ids.newId();
        String no = numbers.next("CL", clock.today().getYear());
        CurrentUser u = access.user();
        jdbc.sql("""
                INSERT INTO sales.claims (id, claim_no, order_id, slip_id, kind, quantity, description, raised_by, raised_name)
                VALUES (:id, :no, :o, :s, :k, :q, :d, :by, :name)
                """).param("id", id).param("no", no).param("o", orderId).param("s", in.slipId()).param("k", kind)
                .param("q", in.quantity()).param("d", in.description().trim()).param("by", u.id()).param("name", u.label()).update();
        orders.event(orderId, "CLAIM_RAISED", o.status(), o.status(), no + ": " + in.description().trim(), Map.of("claim", no, "kind", kind));
        audit.record("sales.claim_raised", "claim", id, null, Map.of("claimNo", no, "order", o.orderNo(), "kind", kind));
        notices.claimRaised(o, no, kind, in.description().trim());
        stock.settleClaims(orderId); // short or broken bags on a received order come off the distributor's store
        return claim(id);
    }

    public Map<String, Object> addClaimPhoto(UUID claimId, String filename, String contentType, byte[] bytes) {
        ClaimView k = claim(claimId);
        OrderView o = orders.get(k.orderId());
        if (!access.isPortal() || !o.customerId().equals(access.portalCustomer())
                || (access.isRetailer() && !access.user().id().equals(o.createdBy()))) {
            throw NotFoundException.of("Claim", claimId);
        }
        if (!"OPEN".equals(k.status())) {
            throw new BusinessRuleException("CLAIM_DECIDED", "This claim has been decided.");
        }
        checkFile(filename, contentType, bytes);
        if (k.photos() >= 6) {
            throw new BusinessRuleException("TOO_MANY", "Up to six photos per claim.");
        }
        UUID id = Ids.newId();
        jdbc.sql("INSERT INTO sales.claim_photos (id, claim_id, filename, content_type, bytes) VALUES (:id, :c, :f, :t, :b)")
                .param("id", id).param("c", claimId).param("f", safeName(filename)).param("t", contentType).param("b", bytes).update();
        return Map.of("id", id, "filename", safeName(filename));
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> claimPhotos(UUID claimId) {
        ClaimView k = claim(claimId);
        guardClaim(k);
        return jdbc.sql("SELECT id, filename, content_type, octet_length(bytes) AS size, created_at FROM sales.claim_photos WHERE claim_id = :c ORDER BY created_at")
                .param("c", claimId).query().listOfRows();
    }

    @Transactional(readOnly = true)
    public NamedFile claimPhoto(UUID claimId, UUID photoId) {
        guardClaim(claim(claimId));
        return jdbc.sql("SELECT filename, content_type, bytes FROM sales.claim_photos WHERE id = :p AND claim_id = :c")
                .param("p", photoId).param("c", claimId).query((rs, i) -> new NamedFile(rs.getString(1), rs.getString(2), rs.getBytes(3)))
                .optional().orElseThrow(() -> NotFoundException.of("Photo", photoId));
    }

    public ClaimView decideClaim(UUID claimId, String status, String resolution) {
        if (!access.canDecide()) {
            throw new BusinessRuleException("NOT_APPROVER", "Only the sales manager decides claims.");
        }
        ClaimView k = claim(claimId);
        if (!"OPEN".equals(k.status())) {
            throw new BusinessRuleException("CLAIM_DECIDED", "This claim has already been decided.");
        }
        String s = Objects.toString(status, "").toUpperCase(Locale.ROOT);
        if (!Set.of("ACCEPTED", "REJECTED").contains(s)) {
            throw new BusinessRuleException("BAD_STATUS", "Accept or reject the claim.");
        }
        if ("REJECTED".equals(s) && (resolution == null || resolution.trim().length() < 3)) {
            throw new BusinessRuleException("NOTE_REQUIRED", "Say why the claim is rejected.");
        }
        CurrentUser u = access.user();
        jdbc.sql("""
                UPDATE sales.claims SET status = :s, resolution = :r, decided_by = :by, decided_name = :n, decided_at = now() WHERE id = :id
                """).param("s", s).param("r", blank(resolution)).param("by", u.id()).param("n", u.label()).param("id", claimId).update();
        OrderView o = orders.get(k.orderId());
        orders.event(o.id(), "CLAIM_" + s, o.status(), o.status(), k.claimNo() + (resolution == null ? "" : ": " + resolution.trim()), Map.of("claim", k.claimNo()));
        audit.record("sales.claim_decided", "claim", claimId, Map.of("status", "OPEN"), Map.of("status", s));
        notices.claimDecided(o, k.claimNo(), s, blank(resolution));
        return claim(claimId);
    }

    ClaimView claim(UUID id) {
        return jdbc.sql(OrderReads.CLAIM_SELECT + " WHERE k.id = :id").param("id", id).query(ClaimView.class).optional()
                .orElseThrow(() -> NotFoundException.of("Claim", id));
    }

    private void guardClaim(ClaimView k) {
        OrderView o = orders.get(k.orderId());
        if (access.isPortal()) {
            if (!o.customerId().equals(access.portalCustomer()) || (access.isRetailer() && !access.user().id().equals(o.createdBy()))) {
                throw NotFoundException.of("Claim", k.id());
            }
        } else {
            access.requireCustomer(o.customerId());
        }
    }

    /* ================================================================ "I've paid" */

    public Map<String, Object> paymentNotice(UUID orderId, NoticeInput in, String filename, String contentType, byte[] slip) {
        return paymentNotice(orderId, in, slip == null ? List.of() : List.of(new NamedFile(filename, contentType, slip)));
    }

    /** "I've paid" for an order, with one to five photos or PDFs proving the payment. */
    public Map<String, Object> paymentNotice(UUID orderId, NoticeInput in, List<NamedFile> proof) {
        OrderView o = orders.lock(orderId);
        if (!access.isPortal() || !o.customerId().equals(access.portalCustomer())) {
            throw NotFoundException.of("Order", orderId);
        }
        access.requirePortal(SalesAccess.PAYING, "tell us about payments");
        if (Set.of("SUBMITTED", "RETURNED").contains(o.status()) && !"CREDIT".equals(o.paymentMethod())) {
            throw new BusinessRuleException("NOT_APPROVED_YET", "Please don't pay yet: the sales manager approves the order first. "
                    + "Once it's approved, pay against your pro-forma. We'll tell you.");
        }
        if (!OrderService.PAYABLE.contains(o.status()) || !Set.of("BANK_TRANSFER","MOMO").contains(o.paymentMethod())) {
            throw new BusinessRuleException("PAYMENT_NOT_ALLOWED", "Payment notices are accepted only for approved orders using an upfront payment method.");
        }
        if (in.amount() == null || in.amount().signum() <= 0 || in.amount().scale()>2 || in.amount().precision()-in.amount().scale()>17) {
            throw new BusinessRuleException("AMOUNT_REQUIRED", "Enter the amount paid.");
        }
        String method = Objects.toString(in.method(), "").toUpperCase(Locale.ROOT);
        if (!Set.of("BANK_TRANSFER", "BANK_DEPOSIT", "MOMO").contains(method)) {
            throw new BusinessRuleException("BAD_METHOD", "Choose bank transfer, bank deposit or mobile money.");
        }
        // A wallet order the wallet couldn't cover in full: the rest comes by bank or mobile money.
        if (!"WALLET".equals(o.paymentMethod()) && !method.equals(o.paymentMethod())) throw new BusinessRuleException("PAYMENT_METHOD_MISMATCH", "Use the payment method selected on this order.");
        if (blank(in.reference()) == null || in.reference().length()>200) {
            throw new BusinessRuleException("REFERENCE_REQUIRED", "Enter the bank or mobile money reference.");
        }
        LocalDate paid = in.paidOn() == null ? clock.today() : in.paidOn();
        if (paid.isAfter(clock.today()) || paid.isBefore(clock.today().minusDays(30))) {
            throw new BusinessRuleException("BAD_DATE", "Enter the day you paid (within the last 30 days).");
        }
        List<NamedFile> files = checkProof(proof);
        String key=OrderPaymentVerification.referenceKey(method,in.reference());
        OrderPaymentVerification.lockReference(jdbc,key);
        var again = repeatedReference(key, method, orderId, o.customerId(), in.amount(), paid, in.reference());
        if (again.isPresent()) return again.get();
        BigDecimal expected = orders.paymentAmount(orderId);
        if (expected.signum() <= 0 || in.amount().compareTo(expected) != 0)
            throw new BusinessRuleException("PAYMENT_AMOUNT_CHANGED", "The payment amount is fixed to the outstanding order amount. Refresh the order before reporting payment.");
        UUID id = Ids.newId();
        CurrentUser u = access.user();
        jdbc.sql("""
                INSERT INTO sales.payment_notices (id, order_id, customer_id, amount, method, reference, paid_on, raised_by, raised_name, reference_key)
                VALUES (:id, :o, :c, :a, :m, :r, :p, :by, :name, :key)
                """).param("id", id).param("o", orderId).param("c", o.customerId()).param("a", in.amount()).param("m", method).param("r", in.reference().trim())
                .param("p", paid).param("by", u.id()).param("name", u.label()).param("key",key).update();
        saveProof(id, files);
        orders.event(orderId, "PAYMENT_NOTICE", o.status(), o.status(), "Paid GHS " + SalesNotices.money(in.amount()) + " by "
                + method.toLowerCase(Locale.ROOT).replace('_', ' ') + " (ref " + in.reference().trim() + ")", Map.of("amount", in.amount()));
        notices.paymentNotice(o, in.amount(), method, in.reference().trim());
        return Map.of("id", id, "status", "NEW");
    }

    /**
     * A wallet top-up: the distributor paid Golden Cement by bank or mobile money and tells us, with the reference and
     * proof. The cashier checks it like any other payment; once verified, the receipt puts the money in the wallet, and
     * orders waiting for payment are paid from it, oldest first.
     */
    public Map<String, Object> topUpNotice(NoticeInput in, List<NamedFile> proof) {
        if (!access.isPortal()) {
            throw new BusinessRuleException("PORTAL_ONLY", "Distributors top up their wallet on the portal.");
        }
        access.requirePortal(SalesAccess.PAYING, "top up the wallet");
        UUID customer = access.portalCustomer();
        if (in.amount() == null || in.amount().signum() <= 0 || in.amount().scale() > 2 || in.amount().precision() - in.amount().scale() > 17) {
            throw new BusinessRuleException("AMOUNT_REQUIRED", "Enter the amount you paid, with at most two decimal places.");
        }
        String method = Objects.toString(in.method(), "").toUpperCase(Locale.ROOT);
        if (!Set.of("BANK_TRANSFER", "MOMO").contains(method)) {
            throw new BusinessRuleException("BAD_METHOD", "Choose bank transfer or mobile money.");
        }
        if (blank(in.reference()) == null || in.reference().length() > 200) {
            throw new BusinessRuleException("REFERENCE_REQUIRED", "Enter the bank or mobile money reference.");
        }
        LocalDate paid = in.paidOn() == null ? clock.today() : in.paidOn();
        if (paid.isAfter(clock.today()) || paid.isBefore(clock.today().minusDays(30))) {
            throw new BusinessRuleException("BAD_DATE", "Enter the day you paid (within the last 30 days).");
        }
        List<NamedFile> files = checkProof(proof);
        String key = OrderPaymentVerification.referenceKey(method, in.reference());
        OrderPaymentVerification.lockReference(jdbc, key);
        var again = repeatedReference(key, method, null, customer, in.amount(), paid, in.reference());
        if (again.isPresent()) return again.get();
        UUID id = Ids.newId();
        CurrentUser u = access.user();
        jdbc.sql("""
                INSERT INTO sales.payment_notices (id, order_id, customer_id, amount, method, reference, paid_on, raised_by, raised_name, reference_key)
                VALUES (:id, NULL, :c, :a, :m, :r, :p, :by, :name, :key)
                """).param("id", id).param("c", customer).param("a", in.amount()).param("m", method).param("r", in.reference().trim())
                .param("p", paid).param("by", u.id()).param("name", u.label()).param("key", key).update();
        saveProof(id, files);
        audit.record("sales.wallet_top_up_reported", "payment_notice", id, null,
                Map.of("amount", in.amount(), "method", method, "reference", in.reference().trim()));
        notices.topUpReported(customer, id, in.amount(), method, in.reference().trim());
        return Map.of("id", id, "status", "NEW");
    }

    /**
     * A payment reference number already reported. Sending the same payment again is harmless and gives back its notice,
     * still in the cashier's queue. A reference is one payment, so it can't pay a second order or top-up, and a payment
     * that was received and then reversed can't come back under the same reference: the cashier could never verify it,
     * and the order would sit unpaid with nothing to check.
     */
    private Optional<Map<String, Object>> repeatedReference(String key, String method, UUID orderId, UUID customer, BigDecimal amount, LocalDate paid, String reference) {
        var found = jdbc.sql("""
                SELECT n.id, n.order_id, n.customer_id, n.amount, n.paid_on, n.status, o.order_no, r.status AS receipt_status
                FROM sales.payment_notices n LEFT JOIN sales.orders o ON o.id = n.order_id LEFT JOIN receivables.receipts r ON r.id = n.receipt_id
                WHERE n.reference_key = :key AND n.status <> 'NOT_FOUND' ORDER BY n.created_at DESC LIMIT 1
                """).param("key", key).query(new org.springframework.jdbc.core.ColumnMapRowMapper()).optional();
        if (found.isPresent()) {
            var e = found.get();
            if ("REVERSED".equals(e.get("receipt_status"))) {
                throw new BusinessRuleException("PAYMENT_REVERSED", "This payment reference number was received and then reversed, so it can't pay again. Pay again and send the new payment's reference.");
            }
            boolean same = Objects.equals(orderId, e.get("order_id")) && customer.equals(e.get("customer_id"))
                    && amount.compareTo((BigDecimal) e.get("amount")) == 0 && paid.equals(((java.sql.Date) e.get("paid_on")).toLocalDate());
            if (!same) {
                // Name the order only to the account that sent it.
                String where = !customer.equals(e.get("customer_id")) ? "another payment"
                        : e.get("order_no") != null ? "order " + e.get("order_no") : "a wallet top-up";
                throw new BusinessRuleException("PAYMENT_REFERENCE_IN_USE", "This payment reference number is already used for " + where + ". One payment pays once: check the reference.");
            }
            return Optional.of(Map.of("id", e.get("id"), "status", e.get("status")));
        }
        // The cashier may have receipted it for another distributor already: say so now, not when the cashier checks it.
        Set<String> methods = "MOMO".equals(method) ? Set.of("MTN_MOMO", "TELECEL_CASH", "AT_MONEY") : Set.of("BANK_TRANSFER");
        long elsewhere = jdbc.sql("SELECT count(*) FROM receivables.receipts WHERE upper(trim(reference)) = :r AND method IN (:m) AND status = 'POSTED' AND customer_id <> :c")
                .param("r", reference.trim().toUpperCase(Locale.ROOT)).param("m", methods).param("c", customer).query(Long.class).single();
        if (elsewhere > 0) {
            throw new BusinessRuleException("PAYMENT_REFERENCE_IN_USE", "This payment reference number is already used for another payment. One payment pays once: check the reference.");
        }
        return Optional.empty();
    }

    /** Cashiers' list of payments distributors say they made. */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> paymentNotices(String status) {
        if (!access.user().has(Permission.RECEIPTS_RECORD) && !access.isOfficer()) {
            throw new BusinessRuleException("FORBIDDEN", "Your role does not allow this.");
        }
        return jdbc.sql("""
                SELECT n.id, n.order_id, o.order_no, n.order_id IS NULL AS top_up, c.id AS customer_id, c.name AS customer_name, c.code AS customer_code, n.amount,
                       n.method, n.reference, n.paid_on, CASE WHEN r.status='REVERSED' THEN 'REVERSED' ELSE n.status END AS status, n.raised_name, pf.files > 0 AS has_slip, pf.files AS file_count, n.created_at,
                       n.receipt_id,n.verified_amount,n.checked_name,n.checked_at,n.check_note,r.receipt_no,
                       o.loading_point, o.scheduled_date, EXISTS (SELECT 1 FROM sales.order_lines ol WHERE ol.order_id = o.id AND ol.kind = 'PRODUCT' AND ol.uom = 'BAG') AS bagged
                FROM sales.payment_notices n LEFT JOIN sales.orders o ON o.id = n.order_id JOIN customers.customers c ON c.id = n.customer_id
                LEFT JOIN receivables.receipts r ON r.id=n.receipt_id
                CROSS JOIN LATERAL (SELECT count(*) AS files FROM sales.payment_notice_files f WHERE f.notice_id = n.id) pf
                WHERE (CAST(:s AS text) IS NULL OR (CASE WHEN r.status='REVERSED' THEN 'REVERSED' ELSE n.status END) = :s)
                  AND (NOT :mine OR EXISTS (SELECT 1 FROM sales.assignments a WHERE a.customer_id=n.customer_id AND a.officer_id=:me)) ORDER BY n.created_at DESC, n.id DESC LIMIT 300
                """).param("s", blank(status) == null || "ALL".equalsIgnoreCase(status) ? null : status.toUpperCase(Locale.ROOT)).param("mine",!access.user().has(Permission.RECEIPTS_RECORD)&&!access.canDecide()).param("me",access.user().id())
                .query().listOfRows();
    }

    public Map<String,Object> markNotice(UUID id,OrderPaymentVerification.Decision in){return paymentVerification.decide(id,in);}

    /** The first file proving a payment (links made before a payment could carry several). */
    @Transactional(readOnly = true)
    public NamedFile noticeSlip(UUID id) {
        noticeAccess(id);
        return jdbc.sql("SELECT filename, content_type, bytes FROM sales.payment_notice_files WHERE notice_id = :id ORDER BY position LIMIT 1")
                .param("id", id).query((rs, i) -> new NamedFile(rs.getString(1), rs.getString(2), rs.getBytes(3))).optional()
                .orElseThrow(() -> new NotFoundException("No slip was attached"));
    }

    /** The photos or PDFs proving a payment, in the order they were sent: id, filename, content type and size. */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> noticeFiles(UUID id) {
        noticeAccess(id);
        return jdbc.sql("SELECT id, filename, content_type, octet_length(bytes) AS size FROM sales.payment_notice_files WHERE notice_id = :id ORDER BY position")
                .param("id", id).query().listOfRows();
    }

    @Transactional(readOnly = true)
    public NamedFile noticeFile(UUID id, UUID fileId) {
        noticeAccess(id);
        return jdbc.sql("SELECT filename, content_type, bytes FROM sales.payment_notice_files WHERE id = :f AND notice_id = :id")
                .param("f", fileId).param("id", id).query((rs, i) -> new NamedFile(rs.getString(1), rs.getString(2), rs.getBytes(3))).optional()
                .orElseThrow(() -> NotFoundException.of("Attachment", fileId));
    }

    /** The distributor who sent it (not their retailers), their sales officer, and the cashiers see a payment's proof. */
    private void noticeAccess(UUID id) {
        UUID customer = jdbc.sql("SELECT customer_id FROM sales.payment_notices WHERE id = :id").param("id", id).query(UUID.class).optional()
                .orElseThrow(() -> NotFoundException.of("Payment notice", id));
        if (access.isPortal()) {
            if (!customer.equals(access.portalCustomer()) || access.isRetailer()) {
                throw NotFoundException.of("Payment notice", id);
            }
        } else if (!access.user().has(Permission.RECEIPTS_RECORD)) {
            access.requireCustomer(customer);
        }
    }

    /** The photos or PDFs proving a payment: at least one, at most {@link #MAX_PROOFS}, each a real image or PDF up to 3 MB. */
    static List<NamedFile> checkProof(List<NamedFile> proof) {
        List<NamedFile> files = proof == null ? List.of() : proof.stream().filter(f -> f != null && f.bytes() != null && f.bytes().length > 0).toList();
        if (files.isEmpty()) {
            throw new BusinessRuleException("PAYMENT_PROOF_REQUIRED", "Attach your payment slip or transfer confirmation.");
        }
        if (files.size() > MAX_PROOFS) {
            throw new BusinessRuleException("TOO_MANY_FILES", "Attach up to " + MAX_PROOFS + " photos or PDFs.");
        }
        for (NamedFile f : files) {
            if (f.bytes().length > MAX_PROOF_FILE) {
                throw new BusinessRuleException("FILE_TOO_LARGE", "Payment evidence files can be up to 3 MB each.");
            }
            checkFile(f.filename(), f.contentType(), f.bytes());
        }
        return files;
    }

    private void saveProof(UUID noticeId, List<NamedFile> files) {
        int position = 0;
        for (NamedFile f : files) {
            jdbc.sql("""
                    INSERT INTO sales.payment_notice_files (id, notice_id, position, filename, content_type, bytes)
                    VALUES (:id, :n, :p, :f, :t, :b)
                    """).param("id", Ids.newId()).param("n", noticeId).param("p", ++position).param("f", safeName(f.filename()))
                    .param("t", f.contentType().toLowerCase(Locale.ROOT)).param("b", f.bytes()).update();
        }
    }

    /* ================================================================ new distributors */

    static final String APP_SELECT = """
            SELECT a.id, a.app_no, a.business_name, a.trade_name, a.tin, a.segment, a.category, a.tax_class, a.account_type, a.contact_first,
                   a.contact_last, a.email, a.phone,
                   a.region, a.address, a.digital_address, a.officer_id, a.officer_name, a.status, a.note, a.decided_name, a.decided_at,
                   a.customer_id, a.source, a.created_at, a.updated_at,
                   (SELECT count(*) FROM sales.application_files f WHERE f.application_id = a.id)::int AS files
            FROM sales.applications a
            """;

    @Transactional(readOnly = true)
    public List<Map<String, Object>> applications(String status) {
        boolean mine = !access.canDecide();
        return jdbc.sql(APP_SELECT + """
                 WHERE (CAST(:s AS text) IS NULL OR a.status = :s) AND (NOT :mine OR a.officer_id = :me)
                 ORDER BY a.created_at DESC, a.id DESC LIMIT 300""")
                .param("s", blank(status) == null || "ALL".equalsIgnoreCase(status) ? null : status.toUpperCase(Locale.ROOT))
                .param("mine", mine).param("me", access.user().id()).query().listOfRows();
    }

    @Transactional(readOnly = true)
    public Map<String, Object> application(UUID id) {
        Map<String, Object> a = appRow(id);
        Map<String, Object> out = new LinkedHashMap<>(a);
        out.put("documents", jdbc.sql("SELECT id, kind, filename, content_type, octet_length(bytes) AS size, uploaded_at FROM sales.application_files WHERE application_id = :a ORDER BY uploaded_at")
                .param("a", id).query().listOfRows());
        return out;
    }

    private Map<String, Object> appRow(UUID id) {
        Map<String, Object> a = jdbc.sql(APP_SELECT + " WHERE a.id = :id").param("id", id).query().listOfRows().stream().findFirst()
                .orElseThrow(() -> NotFoundException.of("Application", id));
        if (!access.canDecide() && !access.user().id().equals(a.get("officer_id"))) {
            throw NotFoundException.of("Application", id);
        }
        return a;
    }

    public Map<String, Object> saveApplication(UUID id, ApplicationInput in) {
        if (!access.isOfficer()) {
            throw new BusinessRuleException("FORBIDDEN", "Sales officers prepare applications.");
        }
        requireText(in.businessName(), "Enter the business name.");
        requireText(in.contactFirst(), "Enter the contact's first name.");
        requireText(in.contactLast(), "Enter the contact's last name.");
        requireText(in.phone(), "Enter a phone number.");
        String email = Objects.toString(in.email(), "").trim().toLowerCase(Locale.ROOT);
        if (!EMAIL.matcher(email).matches()) {
            throw new BusinessRuleException("EMAIL_INVALID", "Enter the contact's email: it becomes their portal sign-in.");
        }
        String type = Objects.toString(in.accountType(), "PREPAID").toUpperCase(Locale.ROOT);
        if (!Set.of("PREPAID", "CASH", "ACCOUNT").contains(type)) {
            throw new BusinessRuleException("BAD_TYPE", "Choose prepaid, cash or credit account.");
        }
        CurrentUser u = access.user();
        String segment = Objects.toString(blank(in.segment()), "DISTRIBUTOR").toUpperCase(Locale.ROOT);
        if (id == null) {
            id = Ids.newId();
            jdbc.sql("""
                    INSERT INTO sales.applications (id, app_no, business_name, tin, segment, category, account_type, contact_first, contact_last,
                        email, phone, region, address, digital_address, officer_id, officer_name)
                    VALUES (:id, :no, :b, :tin, :seg, :cat, :t, :f, :l, :e, :p, :r, :a, :g, :o, :on)
                    """).param("id", id).param("no", numbers.next("DA", clock.today().getYear())).param("b", in.businessName().trim())
                    .param("tin", Tin.required(in.tin())).param("seg", segment).param("cat", Registrations.categoryOf(segment))
                    .param("t", type).param("f", in.contactFirst().trim()).param("l", in.contactLast().trim()).param("e", email)
                    .param("p", in.phone().trim()).param("r", blank(in.region())).param("a", blank(in.address()))
                    .param("g", blank(in.digitalAddress())).param("o", u.id()).param("on", u.label()).update();
        } else {
            Map<String, Object> a = appRow(id);
            if (!Set.of("DRAFT", "REJECTED").contains(a.get("status"))) {
                throw new BusinessRuleException("NOT_EDITABLE", "This application is with the sales manager.");
            }
            jdbc.sql("""
                    UPDATE sales.applications SET business_name = :b, tin = :tin, segment = :seg, category = :cat, account_type = :t, contact_first = :f,
                        contact_last = :l, email = :e, phone = :p, region = :r, address = :a, digital_address = :g, status = 'DRAFT', updated_at = now()
                    WHERE id = :id
                    """).param("b", in.businessName().trim()).param("tin", Tin.required(in.tin()))
                    .param("seg", segment).param("cat", Registrations.categoryOf(segment)).param("t", type)
                    .param("f", in.contactFirst().trim()).param("l", in.contactLast().trim()).param("e", email).param("p", in.phone().trim())
                    .param("r", blank(in.region())).param("a", blank(in.address())).param("g", blank(in.digitalAddress())).param("id", id).update();
        }
        return application(id);
    }

    /**
     * A sales officer registers a distributor on the full registration form: the same details, checks and documents as
     * the public page, without the e-mailed link (the officer is signed in). It goes straight to the sales manager.
     * {@code id}: an application the manager sent back, corrected; new files for a document replace the old ones.
     */
    public Map<String, Object> registerApplication(UUID id, Registrations.SignUp in, String accountType, List<Registrations.Upload> files) {
        if (!access.isOfficer()) {
            throw new BusinessRuleException("FORBIDDEN", "Sales staff register new customers.");
        }
        Map<String, Object> d = Registrations.details(in);
        String type = Objects.toString(blank(accountType), "PREPAID").toUpperCase(Locale.ROOT);
        if (!Set.of("PREPAID", "CASH", "ACCOUNT").contains(type)) {
            throw new BusinessRuleException("BAD_TYPE", "Choose prepaid, cash or credit account.");
        }
        Map<String, Object> before = id == null ? null : appRow(id);
        if (before != null && !Set.of("DRAFT", "REJECTED").contains(before.get("status"))) {
            throw new BusinessRuleException("NOT_EDITABLE", "This application is with the sales manager.");
        }
        if (before != null && "SELF".equals(before.get("source"))) {
            throw new BusinessRuleException("NOT_EDITABLE", "The customer registered this one online; it can't be changed here.");
        }
        String category = (String) d.get("category");
        List<Registrations.Upload> uploads = before == null ? Registrations.documents(files, category) : Registrations.uploads(files);
        if (before != null) {
            Set<String> kinds = new HashSet<>(jdbc.sql("SELECT DISTINCT kind FROM sales.application_files WHERE application_id = :a")
                    .param("a", id).query(String.class).list());
            uploads.forEach(u -> kinds.add(u.kind()));
            Registrations.requireDocuments(kinds, category);
        }
        Registrations.requireNewTin(jdbc, (String) d.get("tin"), id);
        String email = (String) d.get("email");
        boolean taken = jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM sales.distributor_users WHERE lower(email) = :e)
                    OR EXISTS (SELECT 1 FROM sales.applications WHERE lower(email) = :e AND status IN ('DRAFT','SUBMITTED','APPROVED')
                               AND id IS DISTINCT FROM :id)
                """).param("e", email).param("id", id).query(Boolean.class).single();
        if (taken) {
            throw new BusinessRuleException("EMAIL_TAKEN", "This email already has a portal sign-in or an application waiting.");
        }
        CurrentUser u = access.user();
        if (before == null) {
            id = Ids.newId();
            jdbc.sql("""
                    INSERT INTO sales.applications (id, app_no, business_name, trade_name, tin, segment, category, tax_class, account_type,
                        contact_first, contact_last, email, phone, region, address, digital_address, officer_id, officer_name, source, status)
                    VALUES (:id, :no, :b, :tn, :tin, :seg, :cat, :tax, :t, :f, :l, :e, :p, :r, :a, :g, :o, :on, 'OFFICER', 'SUBMITTED')
                    """).param("id", id).param("no", numbers.next("DA", clock.today().getYear()))
                    .param("b", d.get("businessName")).param("tn", d.get("tradeName")).param("tin", d.get("tin"))
                    .param("seg", Registrations.segmentOf(category)).param("cat", category).param("tax", d.get("taxClass"))
                    .param("t", type).param("f", d.get("contactFirst"))
                    .param("l", d.get("contactLast")).param("e", email).param("p", d.get("phone")).param("r", d.get("region"))
                    .param("a", d.get("address")).param("g", d.get("digitalAddress")).param("o", u.id()).param("on", u.label()).update();
        } else {
            jdbc.sql("""
                    UPDATE sales.applications SET business_name = :b, trade_name = :tn, tin = :tin, segment = :seg, category = :cat,
                        tax_class = :tax, account_type = :t, contact_first = :f, contact_last = :l, email = :e, phone = :p, region = :r,
                        address = :a, digital_address = :g, status = 'SUBMITTED', note = NULL, updated_at = now()
                    WHERE id = :id
                    """).param("b", d.get("businessName")).param("tn", d.get("tradeName")).param("tin", d.get("tin"))
                    .param("seg", Registrations.segmentOf(category)).param("cat", category).param("tax", d.get("taxClass"))
                    .param("t", type).param("f", d.get("contactFirst"))
                    .param("l", d.get("contactLast")).param("e", email).param("p", d.get("phone")).param("r", d.get("region"))
                    .param("a", d.get("address")).param("g", d.get("digitalAddress")).param("id", id).update();
            for (String kind : uploads.stream().map(Registrations.Upload::kind).distinct().toList()) {
                jdbc.sql("DELETE FROM sales.application_files WHERE application_id = :a AND kind = :k").param("a", id).param("k", kind).update();
            }
        }
        for (Registrations.Upload f : uploads) {
            jdbc.sql("INSERT INTO sales.application_files (id, application_id, kind, filename, content_type, bytes) VALUES (:id, :a, :k, :f, :t, :b)")
                    .param("id", Ids.newId()).param("a", id).param("k", f.kind()).param("f", safeName(f.filename()))
                    .param("t", f.contentType().toLowerCase(Locale.ROOT)).param("b", f.bytes()).update();
        }
        Map<String, Object> a = appRow(id);
        audit.record("sales.application_submitted", "application", id, null, Map.of("appNo", a.get("app_no"), "business", a.get("business_name")));
        notices.applicationSubmitted((String) a.get("app_no"), (String) a.get("business_name"), u.label(), id);
        return application(id);
    }

    public Map<String, Object> addApplicationFile(UUID id, String kind, String filename, String contentType, byte[] bytes) {
        Map<String, Object> a = appRow(id);
        if (!Set.of("DRAFT", "REJECTED", "SUBMITTED").contains(a.get("status"))) {
            throw new BusinessRuleException("NOT_EDITABLE", "This application has been decided.");
        }
        String k = Objects.toString(kind, "OTHER").toUpperCase(Locale.ROOT);
        if (!Set.of("REGISTRATION", "TIN", "GHANA_CARD", "OTHER").contains(k)) {
            throw new BusinessRuleException("BAD_KIND", "Choose the kind of document.");
        }
        checkFile(filename, contentType, bytes);
        UUID fid = Ids.newId();
        jdbc.sql("INSERT INTO sales.application_files (id, application_id, kind, filename, content_type, bytes) VALUES (:id, :a, :k, :f, :t, :b)")
                .param("id", fid).param("a", id).param("k", k).param("f", safeName(filename)).param("t", contentType).param("b", bytes).update();
        return Map.of("id", fid, "kind", k, "filename", safeName(filename));
    }

    @Transactional(readOnly = true)
    public NamedFile applicationFile(UUID id, UUID fileId) {
        appRow(id);
        return jdbc.sql("SELECT filename, content_type, bytes FROM sales.application_files WHERE id = :f AND application_id = :a")
                .param("f", fileId).param("a", id).query((rs, i) -> new NamedFile(rs.getString(1), rs.getString(2), rs.getBytes(3)))
                .optional().orElseThrow(() -> NotFoundException.of("Document", fileId));
    }

    public Map<String, Object> submitApplication(UUID id) {
        Map<String, Object> a = appRow(id);
        if (!Set.of("DRAFT", "REJECTED").contains(a.get("status"))) {
            throw new BusinessRuleException("NOT_A_DRAFT", "This application was already sent.");
        }
        if (((Number) a.get("files")).intValue() == 0) {
            throw new BusinessRuleException("DOCUMENTS_REQUIRED", "Attach the business registration and the owner's Ghana Card first.");
        }
        jdbc.sql("UPDATE sales.applications SET status = 'SUBMITTED', note = NULL, updated_at = now() WHERE id = :id").param("id", id).update();
        audit.record("sales.application_submitted", "application", id, null, Map.of("appNo", a.get("app_no"), "business", a.get("business_name")));
        notices.applicationSubmitted((String) a.get("app_no"), (String) a.get("business_name"), (String) a.get("officer_name"), id);
        return application(id);
    }

    /**
     * Approving opens the distributor's account (no credit: finance sets limits), gives it to the
     * officer who brought it in (for a self-registered distributor, the officer the manager names),
     * and invites the contact to the portal as the account owner.
     */
    public Map<String, Object> decideApplication(UUID id, boolean approve, String note, String officerId) {
        if (!access.isManager()) {
            throw new BusinessRuleException("NOT_MANAGER", "Only the sales manager approves new customers.");
        }
        Map<String, Object> a = appRow(id);
        if (!"SUBMITTED".equals(a.get("status"))) {
            throw new BusinessRuleException("NOT_SUBMITTED", "This application isn't waiting for a decision.");
        }
        boolean self = "SELF".equals(a.get("source"));
        CurrentUser u = access.user();
        if (!approve) {
            requireText(note, "Say what is missing or why it is declined.");
            jdbc.sql("""
                    UPDATE sales.applications SET status = 'REJECTED', note = :n, decided_by = :by, decided_name = :name, decided_at = now(),
                        updated_at = now() WHERE id = :id
                    """).param("n", note.trim()).param("by", u.id()).param("name", u.label()).param("id", id).update();
            audit.record("sales.application_rejected", "application", id, null, Map.of("note", note.trim()));
            if (self) {
                notices.applicantDecided((String) a.get("email"), (String) a.get("contact_first"), (String) a.get("business_name"), false,
                        "We could not open an account for " + a.get("business_name") + " (" + a.get("app_no") + ").\n\n" + note.trim()
                                + "\n\nYou can register again with the missing details.", id);
            } else {
                notices.applicationDecided(officerEmail((String) a.get("officer_id")), (String) a.get("app_no"), (String) a.get("business_name"),
                        "REJECTED", note.trim(), id);
            }
            return application(id);
        }
        if (self) {
            if (officerId == null || officerId.isBlank()) {
                throw new BusinessRuleException("OFFICER_REQUIRED", "Choose the sales officer who will look after this distributor.");
            }
            StaffApi.Member officer = salesPerson(officerId);
            jdbc.sql("UPDATE sales.applications SET officer_id = :o, officer_name = :n, updated_at = now() WHERE id = :id")
                    .param("o", officer.id()).param("n", officer.name()).param("id", id).update();
            a = appRow(id);
        }
        if (a.get("tin") == null || ((String) a.get("tin")).isBlank()) {
            throw new BusinessRuleException("TIN_REQUIRED", "Add the distributor's TIN to the application before approving it: it prints on every invoice.");
        }
        CustomerView c = customers.create(new CustomersApi.NewDistributor((String) a.get("business_name"), Tin.required((String) a.get("tin")),
                (String) a.get("segment"), (String) a.get("account_type"), (String) a.get("email"), (String) a.get("phone"),
                (String) a.get("address"), (String) a.get("region"), (String) a.get("digital_address"), (String) a.get("category"),
                (String) a.get("trade_name"), (String) a.get("tax_class")));
        jdbc.sql("""
                INSERT INTO sales.assignments (customer_id, officer_id, officer_name, assigned_by) VALUES (:c, :o, :n, :by)
                ON CONFLICT (customer_id) DO NOTHING
                """).param("c", c.id()).param("o", a.get("officer_id")).param("n", a.get("officer_name")).param("by", u.id()).update();
        if (a.get("address") != null) {
            String gps = (String) a.get("digital_address");
            jdbc.sql("""
                    INSERT INTO sales.delivery_sites (id, customer_id, name, address, digital_address, zone, contact_phone)
                    VALUES (:id, :c, 'Main store', :a, :g, :z, :p)
                    """).param("id", Ids.newId()).param("c", c.id()).param("a", a.get("address")).param("g", gps)
                    .param("z", "Greater Accra".equalsIgnoreCase(Objects.toString(a.get("region"), "")) ? "A" : "B")
                    .param("p", a.get("phone")).update();
        }
        StaffApi.PortalLogin login = staff.createDistributorLogin(c.id(), (String) a.get("contact_first"), (String) a.get("contact_last"),
                (String) a.get("email"));
        jdbc.sql("""
                INSERT INTO sales.distributor_users (user_id, customer_id, name, email, access, invited_by, primary_owner)
                VALUES (:u, :c, :n, :e, 'OWNER', :by,
                        NOT EXISTS (SELECT 1 FROM sales.distributor_users WHERE customer_id = :c AND primary_owner AND deleted_at IS NULL))
                """).param("u", login.id()).param("c", c.id()).param("n", a.get("contact_first") + " " + a.get("contact_last"))
                .param("e", a.get("email")).param("by", u.id()).update();
        jdbc.sql("""
                UPDATE sales.applications SET status = 'APPROVED', note = :n, decided_by = :by, decided_name = :name, decided_at = now(),
                    customer_id = :c, updated_at = now() WHERE id = :id
                """).param("n", blank(note)).param("by", u.id()).param("name", u.label()).param("c", c.id()).param("id", id).update();
        audit.record("sales.application_approved", "application", id, null, Map.of("customer", c.code(), "business", c.name()));
        notices.applicationDecided(officerEmail((String) a.get("officer_id")), (String) a.get("app_no"), (String) a.get("business_name"),
                "APPROVED", "Account " + c.code() + " is open and waits for the finance manager's approval before the distributor can order. " + (login.invitationSent()
                        ? "The owner has been emailed a link to choose their password."
                        : "Give the owner this temporary password: " + login.temporaryPassword()), id);
        if (self) {
            notices.applicantDecided((String) a.get("email"), (String) a.get("contact_first"), c.name(), true,
                    "Your distributor account " + c.code() + " is open. You can order once our finance team approves it, usually within a working day. " + (login.invitationSent()
                            ? "A separate email has a link to choose your password for the distributor portal."
                            : a.get("officer_name") + ", your sales officer, will give you your sign-in details.")
                            + " " + a.get("officer_name") + " looks after your account.", id);
        }
        Map<String, Object> out = new LinkedHashMap<>(application(id));
        out.put("customerCode", c.code());
        out.put("invitationSent", login.invitationSent());
        out.put("temporaryPassword", login.temporaryPassword());
        return out;
    }

    private String officerEmail(String officerId) {
        try {
            return staff.member(officerId).map(StaffApi.Member::email).orElse(null);
        } catch (RuntimeException e) {
            return null;
        }
    }

    /* ================================================================ helpers */

    private void requireManager() {
        if (!access.isManager()) {
            throw new BusinessRuleException("NOT_MANAGER", "Only the sales manager can do this.");
        }
    }

    static void checkFile(String contentType, byte[] bytes) {
        checkFile(null, contentType, bytes);
    }

    static void checkFile(String fileName, String contentType, byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            throw new BusinessRuleException("FILE_EMPTY", "The file is empty.");
        }
        if (bytes.length > MAX_FILE) {
            throw new BusinessRuleException("FILE_TOO_LARGE", "Files can be up to 5 MB.");
        }
        if (contentType == null || !IMAGE_OR_PDF.contains(contentType.toLowerCase(Locale.ROOT))) {
            throw new BusinessRuleException("FILE_TYPE", "Attach a photo (JPEG, PNG, WebP, HEIC) or a PDF.");
        }
        if (!looksLike(contentType.toLowerCase(Locale.ROOT), bytes)) {
            throw new BusinessRuleException("FILE_TYPE", "The file's contents don't match its type.");
        }
        com.pms.finance.platform.files.FileGuard.check(fileName, bytes, IMAGE_OR_PDF, MAX_FILE);
    }

    /** Checks the first bytes, so a renamed file can't pass as a photo or PDF. */
    private static boolean looksLike(String type, byte[] b) {
        return switch (type) {
            case "application/pdf" -> b.length > 4 && b[0] == '%' && b[1] == 'P' && b[2] == 'D' && b[3] == 'F';
            case "image/png" -> b.length > 8 && (b[0] & 0xFF) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G';
            case "image/jpeg" -> b.length > 3 && (b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xD8;
            case "image/webp" -> b.length > 12 && b[0] == 'R' && b[1] == 'I' && b[2] == 'F' && b[3] == 'F' && b[8] == 'W' && b[9] == 'E';
            case "image/heic" -> b.length > 12 && b[4] == 'f' && b[5] == 't' && b[6] == 'y' && b[7] == 'p';
            default -> false;
        };
    }

    static String safeName(String name) {
        String n = Objects.toString(name, "file").replaceAll("[^A-Za-z0-9._ -]", "_").trim();
        return n.isEmpty() ? "file" : n.length() > 120 ? n.substring(n.length() - 120) : n;
    }

    private static void requireText(String s, String message) {
        if (s == null || s.isBlank()) {
            throw new BusinessRuleException("REQUIRED", message);
        }
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    /* ================================================================ shapes */

    public record ActivityInput(String kind, String note, LocalDate dueOn, Boolean done) {
    }

    public record SiteInput(String name, String address, String digitalAddress, String region, String zone, String contactPhone) {
    }

    public record TruckInput(String regNo, String kind, BigDecimal capacityT, String driverName, String driverPhone) {
    }

    public record ClaimInput(UUID slipId, String kind, BigDecimal quantity, String description) {
    }

    public record NoticeInput(BigDecimal amount, String method, String reference, LocalDate paidOn) {
    }

    public record ApplicationInput(String businessName, String tin, String segment, String accountType, String contactFirst,
                                   String contactLast, String email, String phone, String region, String address, String digitalAddress) {
    }

    public record NamedFile(String filename, String contentType, byte[] bytes) {
    }
}
