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
    static final Set<String> STATUSES = Set.of("ACTIVE", "BLOCKED", "CLOSED");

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
        StringBuilder where = new StringBuilder(" WHERE 1=1");
        Map<String, Object> args = new LinkedHashMap<>();
        if (q != null && !q.isBlank()) {
            where.append(" AND (name ILIKE :q OR code ILIKE :q OR tin ILIKE :q OR coalesce(external_ref,'') ILIKE :q OR coalesce(phone,'') ILIKE :q)");
            args.put("q", "%" + q.trim() + "%");
        }
        if (segment != null && !segment.isBlank()) {
            where.append(" AND segment = :seg");
            args.put("seg", segment);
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

    @Override
    @Transactional
    public CustomerView create(NewDistributor d) {
        return create(new CustomerInput(null, d.name(), d.tin(), d.segment(), d.accountType(), null, BigDecimal.ZERO, null, null,
                null, null, null, d.email(), d.phone(), d.address(), d.region(), null, null, null));
    }

    @Transactional
    public CustomerView create(CustomerInput in) {
        validate(in, true);
        if (in.tin() != null && !in.tin().isBlank() && jdbc.sql("SELECT count(*) FROM customers.customers WHERE upper(tin) = upper(:t)")
                .param("t", in.tin().trim()).query(Long.class).single() > 0) {
            throw new BusinessRuleException("DUPLICATE_TIN", "A customer with TIN " + in.tin() + " already exists.");
        }
        UUID id = in.id() != null ? in.id() : Ids.newId();
        String code = numbers.nextPlain("CUS");
        String type = orDefault(in.accountType(), "ACCOUNT");
        jdbc.sql("""
                INSERT INTO customers.customers (id, code, name, tin, segment, account_type, terms_days, credit_limit, currency,
                    status, billing_policy, price_list_id, vat_registered, wht_agent, vat_withholding_agent, email, phone,
                    address, region, external_ref, wallet_low_threshold)
                VALUES (:id, :code, :name, :tin, :segment, :type, :terms, :limit, 'GHS', 'ACTIVE', :policy, :priceList, :vat,
                    :wht, :vatwh, :email, :phone, :address, :region, :ext, :low)
                """)
                .param("id", id).param("code", code).param("name", in.name().trim()).param("tin", trimToNull(in.tin()))
                .param("segment", orDefault(in.segment(), "DISTRIBUTOR")).param("type", type)
                .param("terms", "ACCOUNT".equals(type)
                        ? (in.termsDays() != null ? in.termsDays() : settings.integer(SettingKey.BILLING_DEFAULT_TERMS_DAYS)) : 0)
                .param("limit", "ACCOUNT".equals(type) ? Amounts.money(in.creditLimit()) : Amounts.ZERO)
                .param("policy", "ACCOUNT".equals(type)
                        ? orDefault(in.billingPolicy(), settings.text(SettingKey.BILLING_DEFAULT_POLICY)) : "PER_DELIVERY")
                .param("priceList", in.priceListId())
                .param("vat", Boolean.TRUE.equals(in.vatRegistered())).param("wht", Boolean.TRUE.equals(in.whtAgent()))
                .param("vatwh", Boolean.TRUE.equals(in.vatWithholdingAgent()))
                .param("email", trimToNull(in.email())).param("phone", trimToNull(in.phone()))
                .param("address", trimToNull(in.address())).param("region", trimToNull(in.region()))
                .param("ext", trimToNull(in.externalRef()))
                .param("low", in.walletLowThreshold() != null ? Amounts.money(in.walletLowThreshold())
                        : settings.decimal(SettingKey.WALLET_LOW_BALANCE))
                .update();
        CustomerView created = get(id);
        audit.record("customer.created", "customer", id, null, created);
        return created;
    }

    @Transactional
    public CustomerView update(UUID id, CustomerInput in) {
        CustomerView before = get(id);
        validate(in, false);
        String type = orDefault(in.accountType(), before.accountType());
        jdbc.sql("""
                UPDATE customers.customers SET
                  name = coalesce(:name, name), tin = coalesce(:tin, tin), segment = coalesce(:segment, segment),
                  account_type = :type, terms_days = coalesce(:terms, terms_days),
                  billing_policy = coalesce(:policy, billing_policy), price_list_id = CASE WHEN :plSet THEN :priceList ELSE price_list_id END,
                  vat_registered = coalesce(:vat, vat_registered), wht_agent = coalesce(:wht, wht_agent),
                  vat_withholding_agent = coalesce(:vatwh, vat_withholding_agent), email = coalesce(:email, email),
                  phone = coalesce(:phone, phone), address = coalesce(:address, address), region = coalesce(:region, region),
                  external_ref = coalesce(:ext, external_ref), wallet_low_threshold = coalesce(:low, wallet_low_threshold),
                  status = coalesce(:status, status), version = version + 1, updated_at = now()
                WHERE id = :id
                """)
                .param("name", trimToNull(in.name())).param("tin", trimToNull(in.tin())).param("segment", in.segment())
                .param("type", type).param("terms", in.termsDays()).param("policy", in.billingPolicy())
                .param("plSet", in.priceListId() != null).param("priceList", in.priceListId())
                .param("vat", in.vatRegistered()).param("wht", in.whtAgent()).param("vatwh", in.vatWithholdingAgent())
                .param("email", trimToNull(in.email())).param("phone", trimToNull(in.phone()))
                .param("address", trimToNull(in.address())).param("region", trimToNull(in.region()))
                .param("ext", trimToNull(in.externalRef()))
                .param("low", in.walletLowThreshold() == null ? null : Amounts.money(in.walletLowThreshold()))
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
        if (in.accountType() != null && !ACCOUNT_TYPES.contains(in.accountType())) {
            throw new BusinessRuleException("BAD_ACCOUNT_TYPE", "Account type is ACCOUNT, CASH or PREPAID.");
        }
        if (in.billingPolicy() != null && !POLICIES.contains(in.billingPolicy())) {
            throw new BusinessRuleException("BAD_POLICY", "Unknown billing policy " + in.billingPolicy());
        }
        if (in.status() != null && !STATUSES.contains(in.status())) {
            throw new BusinessRuleException("BAD_STATUS", "Status is ACTIVE, BLOCKED or CLOSED.");
        }
        if (in.termsDays() != null && (in.termsDays() < 0 || in.termsDays() > 365)) {
            throw new BusinessRuleException("BAD_TERMS", "Payment terms are between 0 and 365 days.");
        }
        if (in.creditLimit() != null && in.creditLimit().signum() < 0) {
            throw new BusinessRuleException("BAD_LIMIT", "A credit limit cannot be negative.");
        }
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
                   external_ref, wallet_low_threshold
            FROM customers.customers""";

    public record CustomerInput(UUID id, String name, String tin, String segment, String accountType, Integer termsDays,
                                BigDecimal creditLimit, String billingPolicy, UUID priceListId, Boolean vatRegistered,
                                Boolean whtAgent, Boolean vatWithholdingAgent, String email, String phone,
                                String address, String region, String externalRef, BigDecimal walletLowThreshold,
                                String status) {
    }

    public record Contact(UUID id, UUID customerId, String name, String role, String email, String phone,
                          boolean receivesStatements, OffsetDateTime createdAt) {
    }
}
