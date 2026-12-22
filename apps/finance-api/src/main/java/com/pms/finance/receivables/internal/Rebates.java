package com.pms.finance.receivables.internal;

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
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Volume rebates (sales module review, item 13). An agreement gives a customer tonnage tiers for each month or quarter:
 * the highest tier they reach sets a rate per tonne on every tonne invoiced in the period, less cement returned. At the
 * end of each period the rebates are worked out; finance raises each as a credit note to the customer's account, which
 * the sales manager reviews and the finance manager approves. Rebates post to their own contra-revenue account so they
 * don't distort profit per bag.
 */
@Service
public class Rebates {

    private static final Logger log = LoggerFactory.getLogger(Rebates.class);
    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH);
    private static final DateTimeFormatter SHORT = DateTimeFormatter.ofPattern("MMM", Locale.ENGLISH);

    private final JdbcClient jdbc;
    private final CustomersApi customers;
    private final PricingApi pricing;
    private final CorrectionsService corrections;
    private final AuditService audit;
    private final FinanceClock clock;
    private final Json json;

    public Rebates(JdbcClient jdbc, CustomersApi customers, PricingApi pricing, CorrectionsService corrections, AuditService audit,
                   FinanceClock clock, Json json) {
        this.jdbc = jdbc;
        this.customers = customers;
        this.pricing = pricing;
        this.corrections = corrections;
        this.audit = audit;
        this.clock = clock;
        this.json = json;
    }

    public record Tier(BigDecimal minTonnes, BigDecimal ratePerTonne) {
    }

    public record AgreementInput(UUID customerId, String period, LocalDate validFrom, LocalDate validTo, List<Tier> tiers, String notes) {
    }

    /* ================================================================ agreements */

    public List<Map<String, Object>> agreements() {
        LocalDate today = clock.today();
        return jdbc.sql("""
                SELECT a.id, a.customer_id, c.code AS customer_code, c.name AS customer_name, a.period, a.valid_from, a.valid_to,
                       a.tiers::text AS tiers, a.notes, a.created_name, a.created_at, a.ended_name, a.ended_at
                FROM receivables.rebate_agreements a JOIN customers.customers c ON c.id = a.customer_id
                ORDER BY a.created_at DESC
                """).query().listOfRows().stream().map(r -> {
            Map<String, Object> m = new LinkedHashMap<>(r);
            m.put("tiers", json.readList((String) r.get("tiers")));
            LocalDate from = day(r.get("valid_from"));
            LocalDate to = day(r.get("valid_to"));
            m.put("state", from.isAfter(today) ? "UPCOMING" : to != null && to.isBefore(today) ? "ENDED" : "ACTIVE");
            return (Map<String, Object>) m;
        }).toList();
    }

    @Transactional
    public Map<String, Object> create(AgreementInput in) {
        if (in == null || in.customerId() == null) {
            throw new BusinessRuleException("CUSTOMER_REQUIRED", "Choose the customer.");
        }
        CustomerView c = customers.get(in.customerId());
        if (!c.active()) {
            throw new BusinessRuleException("ACCOUNT_NOT_ACTIVE", c.name() + "'s account isn't active.");
        }
        if (!List.of("MONTH", "QUARTER").contains(in.period())) {
            throw new BusinessRuleException("BAD_PERIOD", "Choose monthly or quarterly.");
        }
        if (in.validFrom() == null) {
            throw new BusinessRuleException("DATE_REQUIRED", "Choose when the agreement starts.");
        }
        if (in.validTo() != null && in.validTo().isBefore(in.validFrom())) {
            throw new BusinessRuleException("BAD_DATES", "The agreement can't end before it starts.");
        }
        List<Tier> tiers = in.tiers() == null ? List.of() : in.tiers().stream().filter(t -> t != null && t.minTonnes() != null).toList();
        if (tiers.isEmpty() || tiers.size() > 6) {
            throw new BusinessRuleException("TIERS_REQUIRED", "Give one to six tiers: the tonnes to reach and the rebate per tonne.");
        }
        List<Map<String, Object>> stored = new ArrayList<>();
        BigDecimal last = BigDecimal.ZERO;
        for (Tier t : tiers) {
            if (t.minTonnes().signum() <= 0 || t.ratePerTonne() == null || t.ratePerTonne().signum() <= 0) {
                throw new BusinessRuleException("BAD_TIER", "Each tier needs tonnes above zero and a rebate per tonne above zero.");
            }
            if (t.minTonnes().compareTo(last) <= 0) {
                throw new BusinessRuleException("BAD_TIER", "List the tiers from the fewest tonnes to the most.");
            }
            last = t.minTonnes();
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("minTonnes", t.minTonnes().setScale(3, RoundingMode.HALF_UP));
            m.put("ratePerTonne", Amounts.money(t.ratePerTonne()));
            stored.add(m);
        }
        long overlap = jdbc.sql("""
                SELECT count(*) FROM receivables.rebate_agreements
                WHERE customer_id = :c AND (valid_to IS NULL OR valid_to >= :f) AND (CAST(:t AS date) IS NULL OR valid_from <= :t)
                """).param("c", c.id()).param("f", in.validFrom()).param("t", in.validTo()).query(Long.class).single();
        if (overlap > 0) {
            throw new BusinessRuleException("OVERLAP", c.name() + " already has a rebate agreement for those dates. End it first.");
        }
        CurrentUser u = CurrentUserProvider.current();
        UUID id = Ids.newId();
        String notes = in.notes() == null || in.notes().isBlank() ? null : in.notes().trim();
        if (notes != null && notes.length() > 500) {
            throw new BusinessRuleException("NOTES_TOO_LONG", "Keep the notes under 500 characters.");
        }
        jdbc.sql("""
                INSERT INTO receivables.rebate_agreements (id, customer_id, period, valid_from, valid_to, tiers, notes, created_by, created_name)
                VALUES (:id, :c, :p, :f, :t, CAST(:tiers AS jsonb), :n, :by, :name)
                """).param("id", id).param("c", c.id()).param("p", in.period()).param("f", in.validFrom()).param("t", in.validTo())
                .param("tiers", json.write(stored)).param("n", notes).param("by", u.id()).param("name", u.label()).update();
        audit.record("rebate_agreement.created", "rebate_agreement", id, null,
                Map.of("customer", c.code(), "period", in.period(), "from", in.validFrom().toString(), "tiers", json.write(stored)));
        return agreement(id);
    }

    /** Ends an agreement from today (or keeps an earlier end date). Rebates already worked out stay. */
    @Transactional
    public Map<String, Object> end(UUID id) {
        Map<String, Object> a = agreement(id);
        LocalDate today = clock.today();
        LocalDate to = day(a.get("valid_to"));
        if (to != null && to.isBefore(today)) {
            throw new BusinessRuleException("ALREADY_ENDED", "This agreement has already ended.");
        }
        LocalDate from = day(a.get("valid_from"));
        LocalDate end = from.isAfter(today.minusDays(1)) ? from : today.minusDays(1);
        CurrentUser u = CurrentUserProvider.current();
        jdbc.sql("UPDATE receivables.rebate_agreements SET valid_to = :t, ended_name = :n, ended_at = now() WHERE id = :id")
                .param("t", end).param("n", u.label()).param("id", id).update();
        audit.record("rebate_agreement.ended", "rebate_agreement", id, Map.of("validTo", String.valueOf(to)), Map.of("validTo", end.toString()));
        return agreement(id);
    }

    private Map<String, Object> agreement(UUID id) {
        return agreements().stream().filter(a -> id.equals(a.get("id"))).findFirst()
                .orElseThrow(() -> NotFoundException.of("Rebate agreement", id));
    }

    /* ================================================================ working out */

    @Scheduled(cron = "0 30 6 1 * *", zone = "Africa/Accra")
    @SchedulerLock(name = "receivables.rebates")
    public void scheduled() {
        try {
            CurrentUserProvider.runAs(CurrentUser.system("Volume rebates"), () -> workOut(YearMonth.from(clock.today()).minusMonths(1)));
        } catch (RuntimeException e) {
            log.warn("Volume rebates were not worked out: {}", e.getMessage());
        }
    }

    /**
     * Works out the rebates for a month that has ended: monthly agreements for that month, and quarterly ones when the
     * month closes a quarter. Already worked-out periods are left alone. Returns how many rebates are now due.
     */
    @Transactional
    public int workOut(YearMonth month) {
        if (!month.atEndOfMonth().isBefore(clock.today())) {
            throw new BusinessRuleException("PERIOD_NOT_OVER", "Rebates are worked out once the month is over.");
        }
        int made = workOut("MONTH", month.atDay(1), month.atEndOfMonth());
        if (month.getMonthValue() % 3 == 0) {
            made += workOut("QUARTER", month.minusMonths(2).atDay(1), month.atEndOfMonth());
        }
        return made;
    }

    private int workOut(String period, LocalDate start, LocalDate end) {
        List<Map<String, Object>> due = jdbc.sql("""
                SELECT a.id, a.customer_id, a.valid_from, a.valid_to, a.tiers::text AS tiers FROM receivables.rebate_agreements a
                WHERE a.period = :p AND a.valid_from <= :e AND (a.valid_to IS NULL OR a.valid_to >= :s)
                  AND NOT EXISTS (SELECT 1 FROM receivables.rebates r WHERE r.agreement_id = a.id AND r.period_start = :s)
                """).param("p", period).param("s", start).param("e", end).query().listOfRows();
        int made = 0;
        for (Map<String, Object> a : due) {
            LocalDate from = later(start, day(a.get("valid_from")));
            LocalDate to = a.get("valid_to") == null ? end : earlier(end, day(a.get("valid_to")));
            UUID customerId = (UUID) a.get("customer_id");
            BigDecimal tonnes = tonnes(customerId, from, to);
            Map<String, Object> tier = null;
            for (Map<String, Object> t : json.readList((String) a.get("tiers"))) {
                if (tonnes.compareTo(new BigDecimal(String.valueOf(t.get("minTonnes")))) >= 0) {
                    tier = t;
                }
            }
            if (tier == null) {
                continue;
            }
            BigDecimal rate = new BigDecimal(String.valueOf(tier.get("ratePerTonne")));
            BigDecimal net = Amounts.money(tonnes.multiply(rate));
            if (net.signum() <= 0) {
                continue;
            }
            CustomerView c = customers.get(customerId);
            String taxCode = c.taxCodeFor(cementTaxCode(customerId, from, to));
            PricingApi.TaxResult tax = pricing.tax(taxCode, net);
            List<Map<String, Object>> split = new ArrayList<>();
            for (PricingApi.TaxLine l : tax.lines()) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("component", l.component());
                m.put("account", l.outputAccount());
                m.put("amount", Amounts.money(l.amount()));
                split.add(m);
            }
            BigDecimal taxTotal = Amounts.money(tax.totalTax());
            jdbc.sql("""
                    INSERT INTO receivables.rebates (id, agreement_id, customer_id, period_start, period_end, tonnes, tier_min, rate,
                        net, tax, total, tax_split, status)
                    VALUES (:id, :a, :c, :s, :e, :t, :min, :rate, :net, :tax, :total, CAST(:split AS jsonb), 'DUE')
                    ON CONFLICT (agreement_id, period_start) DO NOTHING
                    """).param("id", Ids.newId()).param("a", a.get("id")).param("c", customerId).param("s", start).param("e", end)
                    .param("t", tonnes).param("min", new BigDecimal(String.valueOf(tier.get("minTonnes")))).param("rate", rate)
                    .param("net", net).param("tax", taxTotal).param("total", net.add(taxTotal)).param("split", json.write(split)).update();
            made++;
        }
        return made;
    }

    /** Cement invoiced to the customer in the period, less cement returned against those invoices. */
    BigDecimal tonnes(UUID customerId, LocalDate from, LocalDate to) {
        BigDecimal invoiced = jdbc.sql("""
                SELECT coalesce(sum(l.tonnes), 0) FROM billing.invoice_lines l
                JOIN billing.invoices i ON i.id = l.invoice_id JOIN pricing.products p ON p.sku = l.sku
                WHERE i.customer_id = :c AND i.kind = 'INVOICE' AND i.status NOT IN ('DRAFT','DISCARDED','VOID')
                  AND i.invoice_date BETWEEN :f AND :t AND p.category LIKE 'CEMENT%'
                """).param("c", customerId).param("f", from).param("t", to).query(BigDecimal.class).single();
        BigDecimal returned = jdbc.sql("""
                SELECT coalesce(sum(n.return_tonnes), 0) FROM receivables.credit_notes n JOIN billing.invoices i ON i.id = n.invoice_id
                WHERE n.customer_id = :c AND n.kind = 'RETURN' AND n.status = 'APPROVED' AND i.invoice_date BETWEEN :f AND :t
                """).param("c", customerId).param("f", from).param("t", to).query(BigDecimal.class).single();
        return invoiced.subtract(returned).max(BigDecimal.ZERO).setScale(3, RoundingMode.HALF_UP);
    }

    /** The tax code most of the customer's cement carried in the period (standard VAT if none). */
    private String cementTaxCode(UUID customerId, LocalDate from, LocalDate to) {
        return jdbc.sql("""
                SELECT l.tax_code FROM billing.invoice_lines l
                JOIN billing.invoices i ON i.id = l.invoice_id JOIN pricing.products p ON p.sku = l.sku
                WHERE i.customer_id = :c AND i.kind = 'INVOICE' AND i.status NOT IN ('DRAFT','DISCARDED','VOID')
                  AND i.invoice_date BETWEEN :f AND :t AND p.category LIKE 'CEMENT%' AND l.tax_code IS NOT NULL
                GROUP BY l.tax_code ORDER BY sum(l.net_amount) DESC LIMIT 1
                """).param("c", customerId).param("f", from).param("t", to).query(String.class).optional()
                .orElseGet(() -> jdbc.sql("SELECT tax_code FROM pricing.products WHERE category LIKE 'CEMENT%' AND tax_code IS NOT NULL LIMIT 1")
                        .query(String.class).optional().orElse("STANDARD"));
    }

    /* ================================================================ rebates due */

    public List<Map<String, Object>> rebates(String status) {
        return jdbc.sql("""
                SELECT r.id, r.agreement_id, r.customer_id, c.code AS customer_code, c.name AS customer_name, r.period_start, r.period_end,
                       a.period, r.tonnes, r.tier_min, r.rate, r.net, r.tax, r.total, r.status, r.credit_note_id, n.cn_no,
                       n.status AS credit_note_status, n.approval_request_id, r.worked_out_at
                FROM receivables.rebates r JOIN receivables.rebate_agreements a ON a.id = r.agreement_id
                JOIN customers.customers c ON c.id = r.customer_id
                LEFT JOIN receivables.credit_notes n ON n.id = r.credit_note_id
                WHERE (CAST(:s AS text) IS NULL OR r.status = :s)
                ORDER BY r.period_end DESC, r.worked_out_at DESC LIMIT 300
                """).param("s", status == null || status.isBlank() ? null : status).query().listOfRows().stream().map(r -> {
            Map<String, Object> m = new LinkedHashMap<>(r);
            m.put("periodLabel", periodLabel(day(r.get("period_start")), day(r.get("period_end"))));
            return (Map<String, Object>) m;
        }).toList();
    }

    public UUID raise(UUID rebateId) {
        return corrections.requestRebate(rebateId);
    }

    /** A date column as JDBC returns it (java.sql.Date or LocalDate). */
    static LocalDate day(Object o) {
        if (o == null) return null;
        if (o instanceof LocalDate d) return d;
        if (o instanceof java.sql.Date d) return d.toLocalDate();
        return LocalDate.parse(o.toString().substring(0, 10));
    }

    static String periodLabel(LocalDate start, LocalDate end) {
        if (YearMonth.from(start).equals(YearMonth.from(end))) {
            return MONTH.format(start);
        }
        return "Q" + ((start.getMonthValue() - 1) / 3 + 1) + " " + start.getYear() + " (" + SHORT.format(start) + "–" + SHORT.format(end) + ")";
    }

    private static LocalDate later(LocalDate a, LocalDate b) {
        return a.isAfter(b) ? a : b;
    }

    private static LocalDate earlier(LocalDate a, LocalDate b) {
        return a.isBefore(b) ? a : b;
    }
}
