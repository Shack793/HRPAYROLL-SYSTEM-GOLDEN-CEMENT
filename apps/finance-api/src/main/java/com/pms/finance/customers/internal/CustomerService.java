package com.pms.finance.customers.internal;

import com.pms.finance.approvals.ActionTypes;
import com.pms.finance.approvals.ApprovalHandler;
import com.pms.finance.approvals.ApprovalsApi;
import com.pms.finance.customers.CustomersApi;
import com.pms.finance.platform.Amounts;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.NumberSeries;
import com.pms.finance.platform.PageResult;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.platform.security.Roles;
import com.pms.finance.platform.settings.SettingKey;
import com.pms.finance.platform.settings.SettingsService;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CustomerService implements CustomersApi, ApprovalHandler {

    static final Set<String> SEGMENTS = Set.of("DISTRIBUTOR", "RETAILER", "CONTRACTOR", "INSTITUTION", "WALK_IN");
    static final Set<String> ACCOUNT_TYPES = Set.of("ACCOUNT", "CASH", "PREPAID");
    static final Set<String> POLICIES = Set.of("PER_DELIVERY", "PER_ORDER", "ORDER_ELSE_DAILY", "DAILY", "WEEKLY", "MONTHLY");
    static final Set<String> STATUSES = Set.of("PENDING", "ACTIVE", "BLOCKED", "CLOSED");
    /** Who the customer is, for tax: nine categories. The segment (for price lists) follows from it. */
    static final List<String> CATEGORIES = List.of("DISTRIBUTOR", "WHOLESALER", "RETAILER", "CONSTRUCTION", "REAL_ESTATE",
            "FACTORY", "NGO", "GOVERNMENT", "INDIVIDUAL");
    /** The categories that withhold tax from Golden Cement. Distributors, wholesalers, retailers and individuals don't. */
    static final Set<String> WHT_CATEGORIES = Set.of("CONSTRUCTION", "REAL_ESTATE", "FACTORY", "NGO", "GOVERNMENT");
    static final Set<String> TAX_CLASSES = Set.of("STANDARD", "EXEMPT", "ZERO_RATED");
    /** GhanaPost digital address: GA-123-4567 (two letters, 3 or 4 digits, 4 digits). */
    static final java.util.regex.Pattern GPS = java.util.regex.Pattern.compile("^[A-Z]{2}-\\d{3,4}-\\d{4}$");

    private final JdbcClient jdbc;
    private final NumberSeries numbers;
    private final AuditService audit;
    private final SettingsService settings;
    private final ApprovalsApi approvals;

    public CustomerService(JdbcClient jdbc, NumberSeries numbers, AuditService audit, SettingsService settings,
                           ApprovalsApi approvals) {
        this.jdbc = jdbc;
        this.numbers = numbers;
        this.audit = audit;
        this.settings = settings;
        this.approvals = approvals;
    }

    /* ---------------------------------------------------------------- API */

    @Override
    public CustomerView get(UUID id) {
        return find(id).orElseThrow(() -> NotFoundException.of("Customer", id));
    }

    @Override
    public Optional<CustomerView> find(UUID id) {
        return jdbc.sql(SELECT + " WHERE id = :id").param("id", id).query(CustomerView.class).optional();
    }

    @Override
    public Optional<CustomerView> findByReference(String reference) {
        if (reference == null || reference.isBlank()) {
            return Optional.empty();
        }
        String ref = reference.trim();
        try {
            Optional<CustomerView> byId = find(UUID.fromString(ref));
            if (byId.isPresent()) {
                return byId;
            }
        } catch (IllegalArgumentException ignored) {
            // not a UUID
        }
        return jdbc.sql(SELECT + " WHERE external_ref = :r OR code = :r OR upper(tin) = upper(:r) LIMIT 1")
                .param("r", ref).query(CustomerView.class).optional();
    }

    @Override
    public List<CustomerView> byIds(Collection<UUID> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        return jdbc.sql(SELECT + " WHERE id IN (:ids)").param("ids", ids).query(CustomerView.class).list();
    }

    @Override
    public List<CustomerView> byAccountType(String accountType) {
        return jdbc.sql(SELECT + " WHERE account_type = :t ORDER BY name").param("t", accountType)
                .query(CustomerView.class).list();
    }

    /* ---------------------------------------------------------------- list and edit */

    public PageResult<CustomerView> search(String q, String segment, String accountType, String status,
                                           Integer page, Integer size) {
        return search(q, segment, null, accountType, status, page, size);
    }

    public PageResult<CustomerView> search(String q, String segment, String category, String accountType, String status,
                                           Integer page, Integer size) {
        StringBuilder where = new StringBuilder(" WHERE 1=1");
        Map<String, Object> args = new LinkedHashMap<>();
        if (q != null && !q.isBlank()) {
            where.append(" AND (name ILIKE :q OR coalesce(trade_name,'') ILIKE :q OR code ILIKE :q OR tin ILIKE :q OR coalesce(external_ref,'') ILIKE :q OR coalesce(phone,'') ILIKE :q)");
            args.put("q", "%" + q.trim() + "%");
        }
        if (segment != null && !segment.isBlank()) {
            where.append(" AND segment = :seg");
            args.put("seg", segment);
        }
        if (category != null && !category.isBlank()) {
            where.append(" AND category = :cat");
            args.put("cat", category);
        }
        if (accountType != null && !accountType.isBlank()) {
            where.append(" AND account_type = :at");
            args.put("at", accountType);
        }
        if (status != null && !status.isBlank()) {
            where.append(" AND status = :st");
            args.put("st", status);
        }
        long total = jdbc.sql("SELECT count(*) FROM customers.customers" + where).params(args).query(Long.class).single();
        args.put("limit", PageResult.limit(size));
        args.put("offset", PageResult.offset(page, size));
        List<CustomerView> items = jdbc.sql(SELECT + where + " ORDER BY name LIMIT :limit OFFSET :offset")
                .params(args).query(CustomerView.class).list();
        return new PageResult<>(items, page == null ? 0 : page, PageResult.limit(size), total);
    }

    /**
     * A distributor account from an application the sales manager approved. It waits for the finance manager, who
     * approves its tax set-up before the distributor can order.
     */
    @Override
    @Transactional
    public CustomerView create(NewDistributor d) {
        String gps = d.gpsAddress() == null ? null : d.gpsAddress().trim().toUpperCase(java.util.Locale.ROOT).replace(' ', '-');
        Boolean wht = d.category() != null && WHT_CATEGORIES.contains(d.category()) ? Boolean.TRUE : null;
        CustomerView c = create(new CustomerInput(null, d.name(), d.tin(), d.segment(), d.accountType(), null, BigDecimal.ZERO, null, null,
                null, wht, null, d.email(), d.phone(), d.address(), d.region(), null, null, "PENDING", d.category(), d.tradeName(),
                gps != null && GPS.matcher(gps).matches() ? gps : null, d.taxClass()));
        return submit(c.id(), ActionTypes.DISTRIBUTOR_ACTIVATION);
    }

    /**
     * A customer opened in finance. It starts pending: the sales manager reviews it and the finance manager approves
     * its withholding-tax flag, credit limit and tax class before it can order or be invoiced.
     */
    @Transactional
    public CustomerView register(CustomerInput in) {
        CustomerView c = create(withStatus(in, "PENDING"));
        return submit(c.id(), ActionTypes.CUSTOMER_ACTIVATION);
    }

    /** Sends a pending customer for approval again, after a rejection and any corrections. */
    @Transactional
    public CustomerView resubmit(UUID id) {
        CustomerView c = lock(id);
        if (!c.pending()) {
            throw new BusinessRuleException("NOT_PENDING", c.name() + " is " + c.status().toLowerCase() + ", not waiting for approval.");
        }
        if (c.approvalRequestId() != null) {
            throw new BusinessRuleException("ALREADY_SUBMITTED", c.name() + " is already waiting for approval.");
        }
        return submit(id, ActionTypes.CUSTOMER_ACTIVATION);
    }

    /** Writes a customer. Starts ACTIVE unless the input says PENDING: people open customers through {@link #register}. */
    @Transactional
    public CustomerView create(CustomerInput in) {
        validate(in, true);
        if (in.tin() != null && !in.tin().isBlank() && jdbc.sql("SELECT count(*) FROM customers.customers WHERE upper(tin) = upper(:t)")
                .param("t", in.tin().trim()).query(Long.class).single() > 0) {
            throw new BusinessRuleException("DUPLICATE_TIN", "A customer with TIN " + in.tin() + " already exists.");
        }
        String category = in.category() != null ? in.category() : categoryOf(orDefault(in.segment(), "DISTRIBUTOR"));
        boolean wht = Boolean.TRUE.equals(in.whtAgent());
        if (wht && !WHT_CATEGORIES.contains(category)) {
            throw whtNotAllowed(category);
        }
        UUID id = in.id() != null ? in.id() : Ids.newId();
        String code = numbers.nextPlain("CUS");
        String type = orDefault(in.accountType(), "ACCOUNT");
        String status = "PENDING".equals(in.status()) ? "PENDING" : "ACTIVE";
        jdbc.sql("""
                INSERT INTO customers.customers (id, code, name, tin, segment, account_type, terms_days, credit_limit, currency,
                    status, billing_policy, price_list_id, vat_registered, wht_agent, vat_withholding_agent, email, phone,
                    address, region, external_ref, wallet_low_threshold, category, trade_name, gps_address, tax_class)
                VALUES (:id, :code, :name, :tin, :segment, :type, :terms, :limit, 'GHS', :status, :policy, :priceList, :vat,
                    :wht, :vatwh, :email, :phone, :address, :region, :ext, :low, :category, :trade, :gps, :taxClass)
                """)
                .param("id", id).param("code", code).param("name", in.name().trim()).param("tin", trimToNull(in.tin()))
                .param("segment", segmentOf(category)).param("type", type).param("status", status)
                .param("terms", "ACCOUNT".equals(type)
                        ? (in.termsDays() != null ? in.termsDays() : settings.integer(SettingKey.BILLING_DEFAULT_TERMS_DAYS)) : 0)
                .param("limit", "ACCOUNT".equals(type) ? Amounts.money(in.creditLimit()) : Amounts.ZERO)
                .param("policy", "ACCOUNT".equals(type)
                        ? orDefault(in.billingPolicy(), settings.text(SettingKey.BILLING_DEFAULT_POLICY)) : "PER_DELIVERY")
                .param("priceList", in.priceListId())
                .param("vat", Boolean.TRUE.equals(in.vatRegistered())).param("wht", wht)
                .param("vatwh", Boolean.TRUE.equals(in.vatWithholdingAgent()))
                .param("email", trimToNull(in.email())).param("phone", trimToNull(in.phone()))
                .param("address", trimToNull(in.address())).param("region", trimToNull(in.region()))
                .param("ext", trimToNull(in.externalRef()))
                .param("low", in.walletLowThreshold() != null ? Amounts.money(in.walletLowThreshold())
                        : settings.decimal(SettingKey.WALLET_LOW_BALANCE))
                .param("category", category).param("trade", trimToNull(in.tradeName())).param("gps", gps(in.gpsAddress()))
                .param("taxClass", orDefault(in.taxClass(), "STANDARD"))
                .update();
        CustomerView created = get(id);
        audit.record("customer.created", "customer", id, null, created);
        return created;
    }

    private CustomerView submit(UUID id, String actionType) {
        CustomerView c = get(id);
        String limit = "ACCOUNT".equals(c.accountType()) ? Amounts.moneyText(c.creditLimit()) : "none (" + c.accountType().toLowerCase() + ")";
        String summary = "Open " + c.name() + " (" + label(c.category()) + "): credit limit " + limit + ", tax class "
                + label(c.taxClass()) + ", " + (c.whtAgent() ? "withholds tax" : "doesn't withhold tax");
        Map<String, Object> facts = new LinkedHashMap<>();
        facts.put("category", c.category());
        facts.put("accountType", c.accountType());
        facts.put("creditLimit", c.creditLimit().toPlainString());
        facts.put("taxClass", c.taxClass());
        facts.put("whtAgent", c.whtAgent());
        facts.put("tin", String.valueOf(c.tin()));
        ApprovalsApi.Ticket t = approvals.submit(new ApprovalsApi.Submission(actionType, "customer", id,
                c.code() + " " + c.name(), c.creditLimit(), summary, Map.of("customerId", id.toString()),
                Map.of("status", "PENDING"), facts));
        CurrentUser u = CurrentUserProvider.current();
        jdbc.sql("""
                UPDATE customers.customers SET approval_request_id = :r, submitted_by_name = :by, submitted_at = now(),
                  version = version + 1, updated_at = now() WHERE id = :id
                """).param("r", t.id()).param("by", u.label()).param("id", id).update();
        audit.record("customer.submitted", "customer", id, null, Map.of("requestNo", t.requestNo(), "action", actionType));
        return get(id);
    }

    /** The finance manager approved: the customer can order and be invoiced. */
    void activate(ApprovalHandler.Decision d) {
        CustomerView before = lock(d.subjectId());
        if (!before.pending()) {
            return;
        }
        jdbc.sql("""
                UPDATE customers.customers SET status = 'ACTIVE', approved_by_name = :by, approved_at = now(),
                  version = version + 1, updated_at = now() WHERE id = :id
                """).param("by", d.decidedBy().label()).param("id", d.subjectId()).update();
        audit.record("customer.approved", "customer", d.subjectId(), Map.of("status", "PENDING"),
                Map.of("status", "ACTIVE", "approval", d.requestNo()));
    }

    /** Rejected: it stays pending, to be corrected and sent again (or closed). */
    void activationRejected(ApprovalHandler.Decision d) {
        jdbc.sql("UPDATE customers.customers SET approval_request_id = NULL, version = version + 1, updated_at = now() WHERE id = :id AND status = 'PENDING'")
                .param("id", d.subjectId()).update();
        audit.record("customer.approval_rejected", "customer", d.subjectId(), null,
                Map.of("approval", d.requestNo(), "note", String.valueOf(d.note())));
    }

    @Transactional
    public CustomerView update(UUID id, CustomerInput in) {
        CustomerView before = lock(id);
        validate(in, false);
        if ("PENDING".equals(in.status()) && !before.pending()) {
            throw new BusinessRuleException("BAD_STATUS", "A customer can't be put back to pending.");
        }
        if (before.pending() && in.status() != null && !"PENDING".equals(in.status())) {
            throw new BusinessRuleException("PENDING_APPROVAL", before.name()
                    + " is waiting for approval: it becomes active when the finance manager approves it.");
        }
        String type = orDefault(in.accountType(), before.accountType());
        String category = in.category() != null ? in.category()
                : in.segment() != null && !in.segment().equals(before.segment()) ? categoryOf(in.segment()) : before.category();
        boolean wht = in.whtAgent() != null ? in.whtAgent() : before.whtAgent();
        if (wht && !WHT_CATEGORIES.contains(category)) {
            if (Boolean.TRUE.equals(in.whtAgent())) {
                throw whtNotAllowed(category);
            }
            wht = false; // a category that doesn't withhold tax turns the flag off
        }
        String taxClass = orDefault(in.taxClass(), before.taxClass());
        if (!before.pending() && (wht != before.whtAgent() || !taxClass.equals(before.taxClass()))
                && !Roles.canApproveAs(CurrentUserProvider.current().roles(), Roles.FINANCE_MANAGER)) {
            throw new BusinessRuleException("FINANCE_MANAGER_ONLY",
                    "Only the finance manager changes whether a customer withholds tax, or their tax class.");
        }
        jdbc.sql("""
                UPDATE customers.customers SET
                  name = coalesce(:name, name), tin = coalesce(:tin, tin), segment = :segment, category = :category,
                  account_type = :type, terms_days = coalesce(:terms, terms_days),
                  billing_policy = coalesce(:policy, billing_policy), price_list_id = CASE WHEN :plSet THEN :priceList ELSE price_list_id END,
                  vat_registered = coalesce(:vat, vat_registered), wht_agent = :wht, tax_class = :taxClass,
                  vat_withholding_agent = coalesce(:vatwh, vat_withholding_agent), email = coalesce(:email, email),
                  phone = coalesce(:phone, phone), address = coalesce(:address, address), region = coalesce(:region, region),
                  external_ref = coalesce(:ext, external_ref), wallet_low_threshold = coalesce(:low, wallet_low_threshold),
                  trade_name = CASE WHEN :tradeSet THEN :trade ELSE trade_name END,
                  gps_address = CASE WHEN :gpsSet THEN :gps ELSE gps_address END,
                  status = coalesce(:status, status), version = version + 1, updated_at = now()
                WHERE id = :id
                """)
                .param("name", trimToNull(in.name())).param("tin", trimToNull(in.tin()))
                .param("segment", segmentOf(category)).param("category", category)
                .param("type", type).param("terms", in.termsDays()).param("policy", in.billingPolicy())
                .param("plSet", in.priceListId() != null).param("priceList", in.priceListId())
                .param("vat", in.vatRegistered()).param("wht", wht).param("taxClass", taxClass).param("vatwh", in.vatWithholdingAgent())
                .param("email", trimToNull(in.email())).param("phone", trimToNull(in.phone()))
                .param("address", trimToNull(in.address())).param("region", trimToNull(in.region()))
                .param("ext", trimToNull(in.externalRef()))
                .param("low", in.walletLowThreshold() == null ? null : Amounts.money(in.walletLowThreshold()))
                .param("tradeSet", in.tradeName() != null).param("trade", trimToNull(in.tradeName()))
                .param("gpsSet", in.gpsAddress() != null).param("gps", gps(in.gpsAddress()))
                .param("status", in.status()).param("id", id)
                .update();
        CustomerView after = get(id);
        audit.record("customer.updated", "customer", id, before, after);
        return after;
    }

    /** Lowering a limit applies at once; raising it goes to approval. */
    @Transactional
    public Map<String, Object> changeCreditLimit(UUID id, BigDecimal newLimit, String reason) {
        CustomerView c = get(id);
        BigDecimal limit = Amounts.money(newLimit);
        if (limit.signum() < 0) {
            throw new BusinessRuleException("BAD_LIMIT", "A credit limit cannot be negative.");
        }
        if (!"ACCOUNT".equals(c.accountType())) {
            throw new BusinessRuleException("NOT_ACCOUNT", "Only account customers have a credit limit.");
        }
        if (limit.compareTo(c.creditLimit()) <= 0) {
            applyLimit(id, limit, reason, null);
            return Map.of("status", "APPLIED", "creditLimit", limit);
        }
        if (reason == null || reason.trim().length() < 5) {
            throw new BusinessRuleException("REASON_REQUIRED", "Give the reason for raising the credit limit.");
        }
        ApprovalsApi.Ticket t = approvals.submit(new ApprovalsApi.Submission(ActionTypes.CREDIT_LIMIT_CHANGE, "customer", id,
                c.code() + " " + c.name(), limit,
                "Raise the credit limit of " + c.name() + " from " + Amounts.moneyText(c.creditLimit()) + " to " + Amounts.moneyText(limit),
                Map.of("newLimit", limit.toPlainString(), "reason", reason),
                Map.of("creditLimit", c.creditLimit().toPlainString()), Map.of("creditLimit", limit.toPlainString())));
        return Map.of("status", t.status(), "approvalRequestId", t.id(), "requestNo", t.requestNo());
    }

    private void applyLimit(UUID id, BigDecimal limit, String reason, String approval) {
        CustomerView before = get(id);
        jdbc.sql("UPDATE customers.customers SET credit_limit = :l, version = version + 1, updated_at = now() WHERE id = :id")
                .param("l", limit).param("id", id).update();
        audit.record("customer.credit_limit", "customer", id, Map.of("creditLimit", before.creditLimit().toPlainString()),
                Map.of("creditLimit", limit.toPlainString(), "reason", String.valueOf(reason),
                        "approval", String.valueOf(approval)));
    }

    @Override
    public String actionType() {
        return ActionTypes.CREDIT_LIMIT_CHANGE;
    }

    @Override
    public void approved(Decision d) {
        applyLimit(d.subjectId(), Amounts.money(String.valueOf(d.payload().get("newLimit"))),
                String.valueOf(d.payload().get("reason")), d.requestNo());
    }

    /* ---------------------------------------------------------------- contacts */

    public List<Contact> contacts(UUID customerId) {
        return jdbc.sql("""
                SELECT id, customer_id, name, role, email, phone, receives_statements, created_at
                FROM customers.contacts WHERE customer_id = :c ORDER BY name
                """).param("c", customerId).query(Contact.class).list();
    }

    @Transactional
    public Contact addContact(UUID customerId, Contact in) {
        get(customerId);
        if (in.name() == null || in.name().isBlank()) {
            throw new BusinessRuleException("NAME_REQUIRED", "A contact needs a name.");
        }
        UUID id = Ids.newId();
        jdbc.sql("""
                INSERT INTO customers.contacts (id, customer_id, name, role, email, phone, receives_statements)
                VALUES (:id, :c, :name, :role, :email, :phone, :st)
                """).param("id", id).param("c", customerId).param("name", in.name()).param("role", in.role())
                .param("email", in.email()).param("phone", in.phone()).param("st", in.receivesStatements()).update();
        audit.record("customer.contact_added", "customer", customerId, null, in);
        return contacts(customerId).stream().filter(c -> c.id().equals(id)).findFirst().orElseThrow();
    }

    @Transactional
    public void removeContact(UUID customerId, UUID contactId) {
        jdbc.sql("DELETE FROM customers.contacts WHERE id = :id AND customer_id = :c").param("id", contactId)
                .param("c", customerId).update();
        audit.record("customer.contact_removed", "customer", customerId, Map.of("contactId", contactId.toString()), null);
    }

    /* ---------------------------------------------------------------- helpers */

    private static void validate(CustomerInput in, boolean create) {
        if (create && (in.name() == null || in.name().isBlank())) {
            throw new BusinessRuleException("NAME_REQUIRED", "Enter the customer's name.");
        }
        if (in.segment() != null && !SEGMENTS.contains(in.segment())) {
            throw new BusinessRuleException("BAD_SEGMENT", "Unknown segment " + in.segment());
        }
        if (in.category() != null && !CATEGORIES.contains(in.category())) {
            throw new BusinessRuleException("BAD_CATEGORY", "Unknown customer category " + in.category());
        }
        if (in.taxClass() != null && !TAX_CLASSES.contains(in.taxClass())) {
            throw new BusinessRuleException("BAD_TAX_CLASS", "Tax class is standard, exempt or zero-rated.");
        }
        if (in.accountType() != null && !ACCOUNT_TYPES.contains(in.accountType())) {
            throw new BusinessRuleException("BAD_ACCOUNT_TYPE", "Account type is ACCOUNT, CASH or PREPAID.");
        }
        if (in.billingPolicy() != null && !POLICIES.contains(in.billingPolicy())) {
            throw new BusinessRuleException("BAD_POLICY", "Unknown billing policy " + in.billingPolicy());
        }
        if (in.status() != null && !STATUSES.contains(in.status())) {
            throw new BusinessRuleException("BAD_STATUS", "Status is PENDING, ACTIVE, BLOCKED or CLOSED.");
        }
        if (in.termsDays() != null && (in.termsDays() < 0 || in.termsDays() > 365)) {
            throw new BusinessRuleException("BAD_TERMS", "Payment terms are between 0 and 365 days.");
        }
        if (in.creditLimit() != null && in.creditLimit().signum() < 0) {
            throw new BusinessRuleException("BAD_LIMIT", "A credit limit cannot be negative.");
        }
    }

    /** The segment price lists match on, from the category. */
    static String segmentOf(String category) {
        return switch (category) {
            case "CONSTRUCTION", "REAL_ESTATE", "FACTORY" -> "CONTRACTOR";
            case "NGO", "GOVERNMENT" -> "INSTITUTION";
            case "RETAILER" -> "RETAILER";
            case "INDIVIDUAL" -> "WALK_IN";
            default -> "DISTRIBUTOR";
        };
    }

    /** The category for a customer given only a segment (older callers). */
    static String categoryOf(String segment) {
        return switch (segment) {
            case "CONTRACTOR" -> "CONSTRUCTION";
            case "INSTITUTION" -> "GOVERNMENT";
            case "RETAILER" -> "RETAILER";
            case "WALK_IN" -> "INDIVIDUAL";
            default -> "DISTRIBUTOR";
        };
    }

    static String label(String code) {
        if (code == null) {
            return "";
        }
        String s = code.replace('_', ' ').toLowerCase(java.util.Locale.ROOT);
        return switch (code) {
            case "NGO" -> "NGO";
            case "ZERO_RATED" -> "zero-rated";
            case "REAL_ESTATE" -> "real-estate developer";
            case "CONSTRUCTION" -> "construction firm";
            case "GOVERNMENT" -> "government agency";
            default -> s;
        };
    }

    private static BusinessRuleException whtNotAllowed(String category) {
        return new BusinessRuleException("WHT_NOT_ALLOWED", "A " + label(category)
                + " doesn't withhold tax. Only construction firms, real-estate developers, factories, NGOs and government agencies do.");
    }

    private static String gps(String value) {
        String v = trimToNull(value);
        if (v == null) {
            return null;
        }
        String g = v.toUpperCase(java.util.Locale.ROOT).replace(' ', '-');
        if (!GPS.matcher(g).matches()) {
            throw new BusinessRuleException("BAD_GPS", "Enter the GhanaPost GPS address like GA-123-4567.");
        }
        return g;
    }

    private static CustomerInput withStatus(CustomerInput in, String status) {
        return new CustomerInput(in.id(), in.name(), in.tin(), in.segment(), in.accountType(), in.termsDays(), in.creditLimit(),
                in.billingPolicy(), in.priceListId(), in.vatRegistered(), in.whtAgent(), in.vatWithholdingAgent(), in.email(),
                in.phone(), in.address(), in.region(), in.externalRef(), in.walletLowThreshold(), status, in.category(),
                in.tradeName(), in.gpsAddress(), in.taxClass());
    }

    private CustomerView lock(UUID id) {
        return jdbc.sql(SELECT + " WHERE id = :id FOR UPDATE").param("id", id).query(CustomerView.class).optional()
                .orElseThrow(() -> NotFoundException.of("Customer", id));
    }

    private static String orDefault(String v, String d) {
        return v == null || v.isBlank() ? d : v;
    }

    private static String trimToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    static final String SELECT = """
            SELECT id, code, name, tin, segment, account_type, terms_days, credit_limit, currency, status, billing_policy,
                   price_list_id, vat_registered, wht_agent, vat_withholding_agent, email, phone, address, region,
                   external_ref, wallet_low_threshold, category, trade_name, gps_address, tax_class, approval_request_id
            FROM customers.customers""";

    public record CustomerInput(UUID id, String name, String tin, String segment, String accountType, Integer termsDays,
                                BigDecimal creditLimit, String billingPolicy, UUID priceListId, Boolean vatRegistered,
                                Boolean whtAgent, Boolean vatWithholdingAgent, String email, String phone,
                                String address, String region, String externalRef, BigDecimal walletLowThreshold,
                                String status, String category, String tradeName, String gpsAddress, String taxClass) {

        /** Without the category, trade name, GPS address and tax class (the category follows from the segment). */
        public CustomerInput(UUID id, String name, String tin, String segment, String accountType, Integer termsDays,
                             BigDecimal creditLimit, String billingPolicy, UUID priceListId, Boolean vatRegistered,
                             Boolean whtAgent, Boolean vatWithholdingAgent, String email, String phone,
                             String address, String region, String externalRef, BigDecimal walletLowThreshold,
                             String status) {
            this(id, name, tin, segment, accountType, termsDays, creditLimit, billingPolicy, priceListId, vatRegistered,
                    whtAgent, vatWithholdingAgent, email, phone, address, region, externalRef, walletLowThreshold, status,
                    null, null, null, null);
        }
    }

    public record Contact(UUID id, UUID customerId, String name, String role, String email, String phone,
                          boolean receivesStatements, OffsetDateTime createdAt) {
    }
}
