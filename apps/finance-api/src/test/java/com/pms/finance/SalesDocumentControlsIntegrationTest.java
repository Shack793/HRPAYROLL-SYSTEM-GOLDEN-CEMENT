package com.pms.finance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.pms.finance.approvals.internal.ApprovalService;
import com.pms.finance.banking.internal.BankReconciliationReview;
import com.pms.finance.banking.internal.BankingService;
import com.pms.finance.creditcontrol.internal.CreditControlService;
import com.pms.finance.creditcontrol.internal.HoldReleases;
import com.pms.finance.customers.CustomersApi.CustomerView;
import com.pms.finance.customers.internal.CustomerService;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.platform.security.RoleGrants;
import com.pms.finance.platform.security.Roles;
import com.pms.finance.platform.settings.SettingKey;
import com.pms.finance.platform.settings.SettingsService;
import com.pms.finance.pricing.internal.PricingService;
import com.pms.finance.sales.internal.OrderReads;
import com.pms.finance.sales.internal.OrderService;
import com.pms.finance.sales.internal.Sales;
import com.pms.finance.staff.StaffApi;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * The sales controls document, sections 4 to 6: a distributor's own order within its limit is approved by itself; a
 * credit limit is reviewed by the credit controller and approved by the finance manager or general manager; loading over
 * the limit and releasing a hold need the finance manager or general manager; a reconciled bank statement goes to the
 * finance manager for review.
 */
@SpringBootTest
@ActiveProfiles("test")
class SalesDocumentControlsIntegrationTest {

    static final String SKU = "CEM-CTRL-50";
    static final CurrentUser FINANCE = person("t-ctrl-fin", "Test Finance Officer", Roles.FINANCE_OFFICER);
    static final CurrentUser CONTROLLER = person("t-ctrl-cc", "Test Credit Controller", Roles.CREDIT_CONTROLLER);
    static final CurrentUser SUPERVISOR = person("t-ctrl-sup", "Test Finance Supervisor", Roles.FINANCE_SUPERVISOR);
    static final CurrentUser FM = person("t-ctrl-fm", "Test Finance Manager", Roles.FINANCE_MANAGER);
    static final CurrentUser GM = person("t-ctrl-gm", "Test General Manager", Roles.GENERAL_MANAGER);
    static final CurrentUser FM2 = person("t-ctrl-fm2", "Second Finance Manager", Roles.FINANCE_MANAGER);
    static final CurrentUser CONTROLLER2 = person("t-ctrl-cc2", "Second Credit Controller", Roles.CREDIT_CONTROLLER);
    static final CurrentUser SALES_MANAGER = person("t-ctrl-sm", "Test Sales Manager", Roles.SALES_MANAGER);

    @Autowired JdbcClient jdbc;
    @Autowired CustomerService customers;
    @Autowired PricingService pricing;
    @Autowired OrderService orders;
    @Autowired OrderReads reads;
    @Autowired CreditControlService credit;
    @Autowired HoldReleases holdReleases;
    @Autowired ApprovalService approvals;
    @Autowired BankingService banking;
    @Autowired BankReconciliationReview bankReview;
    @Autowired SettingsService settings;
    @MockitoBean StaffApi staff;

    UUID priceList;
    final LocalDate today = LocalDate.now();

    @BeforeEach
    void setUp() {
        as(CurrentUser.system("Controls test"), () -> settings.update(SettingKey.SALES_AUTO_APPROVE_OWN_ORDERS.key(), "true"));
        as(FINANCE, () -> {
            pricing.upsertProduct(new PricingService.ProductInput(SKU, "Controls test cement 50 kg", "CEMENT_BAGGED", "BAG",
                    new BigDecimal("50"), null, "STD", true, "LOCAL"));
            return null;
        });
        priceList = jdbc.sql("SELECT id FROM pricing.price_lists WHERE code = 'TEST-CTRL'").query(UUID.class).optional().orElseGet(() -> {
            UUID id = Ids.newId();
            jdbc.sql("INSERT INTO pricing.price_lists (id, code, name) VALUES (:id, 'TEST-CTRL', 'Controls test prices')").param("id", id).update();
            jdbc.sql("""
                    INSERT INTO pricing.price_list_items (id, price_list_id, sku, uom, min_qty, unit_price, valid_from)
                    VALUES (:i, :l, :sku, 'BAG', 0, 75.00, '2025-01-01')
                    """).param("i", Ids.newId()).param("l", id).param("sku", SKU).update();
            return id;
        });
    }

    @AfterEach
    void restore() {
        as(CurrentUser.system("Test cleanup"), () -> settings.update(SettingKey.SALES_AUTO_APPROVE_OWN_ORDERS.key(), "false"));
    }

    /* ================================================================ automatic approval */

    @Test
    void aDistributorsOwnOrderWithinItsLimitIsApprovedByItselfAndEveryExceptionGoesToTheSalesManager() {
        CustomerView c = distributor(new BigDecimal("1000000"));
        CurrentUser portal = portalUser(c);

        // Their own order, at list prices and within the limit: approved at once, by the system.
        Sales.OrderView own = as(portal, () -> orders.create(order(c)));
        assertThat(orders.get(own.id()).status()).isEqualTo("CONFIRMED");
        assertThat(reads.detail(own.id()).events()).anySatisfy(e -> {
            assertThat(e.toStatus()).isEqualTo("APPROVED");
            assertThat(e.actorName()).isEqualTo("Automatic approval");
            assertThat(e.note()).contains("Approved automatically");
        });

        // An order sales staff place for them waits for the sales manager.
        Sales.OrderView placed = as(SALES_MANAGER, () -> orders.create(order(c)));
        assertThat(orders.get(placed.id()).status()).isEqualTo("SUBMITTED");

        // Over the limit: waits for the sales manager.
        CustomerView small = distributor(new BigDecimal("1000"));
        Sales.OrderView over = as(portalUser(small), () -> orders.create(order(small)));
        assertThat(orders.get(over.id()).status()).isEqualTo("SUBMITTED");

        // On hold: waits for the sales manager.
        CustomerView held = distributor(new BigDecimal("1000000"));
        as(FINANCE, () -> credit.placeHold(held.id(), "MANUAL", "Cheque returned"));
        Sales.OrderView onHold = as(portalUser(held), () -> orders.create(order(held)));
        assertThat(orders.get(onHold.id()).status()).isEqualTo("SUBMITTED");

        // Switched off in Settings: every order waits for the sales manager.
        as(CurrentUser.system("Controls test"), () -> settings.update(SettingKey.SALES_AUTO_APPROVE_OWN_ORDERS.key(), "false"));
        Sales.OrderView manual = as(portal, () -> orders.create(order(c)));
        assertThat(orders.get(manual.id()).status()).isEqualTo("SUBMITTED");
    }

    @Test
    void distributorProformaIsAvailableOnlyAfterApproval() {
        as(CurrentUser.system("Controls test"), () -> settings.update(SettingKey.SALES_AUTO_APPROVE_OWN_ORDERS.key(), "false"));
        CustomerView c = distributor(new BigDecimal("1000000"));
        CurrentUser portal = portalUser(c);
        Sales.OrderView order = as(portal, () -> orders.create(order(c)));
        assertThat(as(portal, reads::proformas)).isEmpty();
        assertRule(() -> as(portal, () -> {
            reads.requireApprovedDocument(reads.detail(order.id()));
            return null;
        }), "NOT_APPROVED");

        as(SALES_MANAGER, () -> orders.approve(order.id(), new Sales.DecisionInput("Approved", null, null, null)));
        assertThat(as(portal, reads::proformas)).extracting(Sales.OrderView::id).contains(order.id());
        as(portal, () -> {
            reads.requireApprovedDocument(reads.detail(order.id()));
            return null;
        });
    }

    /* ================================================================ credit limits */

    @Test
    void aRaisedCreditLimitIsReviewedByTheCreditControllerAndApprovedByTheFinanceManagerOrGeneralManager() {
        CustomerView c = distributor(new BigDecimal("100000"));

        UUID first = limitRequest(c, "250000");
        // A finance supervisor can no longer approve a credit limit.
        assertRule(() -> as(SUPERVISOR, () -> approvals.decide(first, true, "ok")), "NOT_APPROVER");
        // The credit controller reviews first; the limit doesn't change on their signature alone.
        as(CONTROLLER, () -> approvals.decide(first, true, "Payment record checked"));
        assertThat(approvals.get(first).status()).isEqualTo("PENDING");
        assertThat(limit(c)).isEqualByComparingTo("100000");
        as(FM, () -> approvals.decide(first, true, "Approved"));
        assertThat(approvals.get(first).status()).isEqualTo("APPROVED");
        assertThat(limit(c)).isEqualByComparingTo("250000");

        // The general manager can give the final signature instead, and sees only what they may sign.
        UUID second = limitRequest(c, "400000");
        assertThat(as(GM, () -> approvals.list("PENDING", null, false, true, 0, 200)).items())
                .anyMatch(r -> r.id().equals(second))
                .allMatch(r -> "general_manager".equals(r.altRole()));
        as(GM, () -> approvals.decide(second, true, "Approved"));
        assertThat(limit(c)).as("waits for the credit controller's review").isEqualByComparingTo("250000");
        as(CONTROLLER, () -> approvals.decide(second, true, "Reviewed"));
        assertThat(limit(c)).isEqualByComparingTo("400000");

        // Two finance managers can't skip the credit controller's review, nor two credit controllers the approval.
        UUID third = limitRequest(c, "500000");
        as(FM, () -> approvals.decide(third, true, "ok"));
        assertRule(() -> as(FM2, () -> approvals.decide(third, true, "ok")), "CO_SIGNER_SIGNS_TOO");
        UUID fourth = limitRequest(c, "600000");
        as(CONTROLLER, () -> approvals.decide(fourth, true, "ok"));
        assertRule(() -> as(CONTROLLER2, () -> approvals.decide(fourth, true, "ok")), "APPROVER_SIGNS_TOO");
    }

    @Test
    void loadingOverTheLimitNeedsTheFinanceManagerOrGeneralManager() {
        CustomerView c = distributor(new BigDecimal("1000"));
        String no = as(FINANCE, () -> credit.requestOverride(c.id(), "SO-CTRL-" + Ids.newToken().substring(0, 6), new BigDecimal("5000"),
                "Long-standing customer, cheque in transit"));
        UUID request = requestId(no);
        assertRule(() -> as(CONTROLLER, () -> approvals.decide(request, true, "ok")), "NOT_APPROVER");
        assertRule(() -> as(SUPERVISOR, () -> approvals.decide(request, true, "ok")), "NOT_APPROVER");
        as(GM, () -> approvals.decide(request, true, "Agreed"));
        assertThat(approvals.get(request).status()).isEqualTo("APPROVED");
    }

    /* ================================================================ holds */

    @Test
    void releasingAHoldNeedsAReasonAndTheFinanceManagerOrGeneralManager() {
        CustomerView c = distributor(new BigDecimal("100000"));
        UUID hold = as(FINANCE, () -> credit.placeHold(c.id(), "MANUAL", "Cheque returned"));

        assertRule(() -> as(CONTROLLER, () -> holdReleases.release(hold, "ok")), "REASON_REQUIRED");
        // The credit controller asks; the hold stays until the finance manager approves.
        String no = as(CONTROLLER, () -> holdReleases.release(hold, "Cheque replaced by a bank transfer"));
        assertThat(no).isNotNull();
        assertThat(active(hold)).isTrue();
        assertRule(() -> as(CONTROLLER, () -> holdReleases.release(hold, "Asking again for the same hold")), "ALREADY_ASKED");
        UUID request = requestId(no);
        assertRule(() -> as(SUPERVISOR, () -> approvals.decide(request, true, "ok")), "NOT_APPROVER");
        as(FM, () -> approvals.decide(request, true, "Transfer seen on the statement"));
        assertThat(active(hold)).isFalse();
        assertThat(jdbc.sql("SELECT status FROM creditcontrol.hold_releases WHERE approval_request_id = :r").param("r", request)
                .query(String.class).single()).isEqualTo("APPROVED");

        // The finance manager or general manager releases at once, still with a reason.
        UUID again = as(FINANCE, () -> credit.placeHold(c.id(), "MANUAL", "Second hold"));
        assertThat(as(GM, () -> holdReleases.release(again, "Settled in full this morning"))).isNull();
        assertThat(active(again)).isFalse();
    }

    /* ================================================================ bank reconciliation review */

    @Test
    void aReconciledStatementGoesToTheFinanceManagerForReview() {
        UUID account = jdbc.sql("SELECT id FROM banking.bank_accounts WHERE ledger_account = (SELECT code FROM ledger.accounts WHERE purpose = 'bank') LIMIT 1")
                .query(UUID.class).single();
        String csv = "date,description,reference,amount\n" + today + ",BANK CHARGES " + Ids.newToken().substring(0, 6) + ",CHG-"
                + Ids.newToken().substring(0, 8) + ",-25.00\n";
        Map<String, Object> imp = as(FINANCE, () -> banking.importStatement(account, "ctrl-" + Ids.newToken().substring(0, 6) + ".csv",
                csv.getBytes(StandardCharsets.UTF_8), Map.of()));
        UUID importId = (UUID) imp.get("importId");

        // Not until every line is matched or set aside.
        assertRule(() -> as(FINANCE, () -> bankReview.submit(importId)), "NOT_RECONCILED");
        UUID line = jdbc.sql("SELECT id FROM banking.statement_lines WHERE import_id = :i").param("i", importId).query(UUID.class).single();
        as(FINANCE, () -> {
            banking.ignore(line, "Monthly bank charges");
            return null;
        });
        Map<String, Object> sent = as(FINANCE, () -> bankReview.submit(importId));
        assertThat(review(importId)).isEqualTo("PENDING");
        assertRule(() -> as(FINANCE, () -> bankReview.submit(importId)), "ALREADY_SENT");

        UUID request = requestId((String) sent.get("requestNo"));
        assertRule(() -> as(SUPERVISOR, () -> approvals.decide(request, true, "ok")), "NOT_APPROVER");
        // The general manager doesn't see bank reviews at all.
        assertThatThrownBy(() -> as(GM, () -> approvals.get(request))).isInstanceOf(NotFoundException.class);
        as(FM, () -> approvals.decide(request, true, "Agrees with the statement"));
        assertThat(review(importId)).isEqualTo("REVIEWED");
        assertThat(jdbc.sql("SELECT reviewed_name FROM banking.statement_imports WHERE id = :i").param("i", importId).query(String.class).single())
                .isEqualTo("Test Finance Manager");
    }

    /* ================================================================ helpers */

    private UUID limitRequest(CustomerView c, String amount) {
        Map<String, Object> r = as(FINANCE, () -> customers.changeCreditLimit(c.id(), new BigDecimal(amount), "Volumes up this quarter"));
        return (UUID) r.get("approvalRequestId");
    }

    private BigDecimal limit(CustomerView c) {
        return jdbc.sql("SELECT credit_limit FROM customers.customers WHERE id = :c").param("c", c.id()).query(BigDecimal.class).single();
    }

    private boolean active(UUID hold) {
        return jdbc.sql("SELECT active FROM creditcontrol.holds WHERE id = :h").param("h", hold).query(Boolean.class).single();
    }

    private String review(UUID importId) {
        return jdbc.sql("SELECT review_status FROM banking.statement_imports WHERE id = :i").param("i", importId).query(String.class).single();
    }

    private UUID requestId(String requestNo) {
        return jdbc.sql("SELECT id FROM approvals.requests WHERE request_no = :n").param("n", requestNo).query(UUID.class).single();
    }

    private Sales.OrderInput order(CustomerView c) {
        return new Sales.OrderInput(c.id(), List.of(new Sales.LineInput(SKU, oneTruck())), "PICKUP", null, today.plusDays(1), null, null, true);
    }

    private BigDecimal oneTruck() {
        return BigDecimal.valueOf(settings.integer(SettingKey.SALES_TRUCK_MAX_BAGS));
    }

    private CustomerView distributor(BigDecimal limit) {
        return as(FINANCE, () -> customers.create(new CustomerService.CustomerInput(null, "Controls distributor " + Ids.newToken().substring(0, 6),
                "C00" + String.format("%08d", (long) (Math.random() * 100_000_000L)), "DISTRIBUTOR", "ACCOUNT", 30, limit,
                "PER_DELIVERY", priceList, true, false, false, null, null, null, "Greater Accra", null, null, null)));
    }

    private static CurrentUser portalUser(CustomerView c) {
        Set<String> roles = Set.of(Roles.DISTRIBUTOR);
        String id = "t-portal-ctrl-" + Ids.newToken().substring(0, 8);
        return new CurrentUser(id, id, "Portal " + c.name(), null, roles, RoleGrants.permissionsFor(roles), Set.of(), c.id(),
                "finance-web", "1", false);
    }

    static CurrentUser person(String id, String name, String role) {
        Set<String> roles = Set.of(role);
        return new CurrentUser(id, id, name, null, roles, RoleGrants.permissionsFor(roles), Set.of(), null, "test", "2", false);
    }

    private static <T> T as(CurrentUser user, Supplier<T> work) {
        return CurrentUserProvider.runAs(user, work);
    }

    private static void assertRule(Runnable r, String code) {
        assertThatThrownBy(r::run).isInstanceOf(BusinessRuleException.class)
                .satisfies(e -> assertThat(((BusinessRuleException) e).code()).isEqualTo(code));
    }
}
