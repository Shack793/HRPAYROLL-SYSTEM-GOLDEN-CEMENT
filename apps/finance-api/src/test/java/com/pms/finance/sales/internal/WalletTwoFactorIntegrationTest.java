package com.pms.finance.sales.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.pms.finance.customers.CustomersApi.CustomerView;
import com.pms.finance.customers.internal.CustomerService;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.platform.security.RoleGrants;
import com.pms.finance.platform.security.Roles;
import com.pms.finance.pricing.internal.PricingService;
import com.pms.finance.receivables.ReceivablesApi;
import com.pms.finance.staff.StaffApi;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * Wallet money moves only with a fresh second factor (2FA): a distributor who signed in with only a password, or whose
 * code is older than the window, can't pay from the wallet or send an order the wallet pays; one who confirmed in the
 * last few minutes can, and the order then shows it was verified. Only wallet-funded payments require confirmation; other payment methods and top-ups do not.
 * The sales manager resets a distributor's 2FA after a lost phone.
 */
@SpringBootTest(properties = {"finance.security.wallet-step-up=true", "finance.security.wallet-step-up-minutes=15"})
@ActiveProfiles("test")
class WalletTwoFactorIntegrationTest {

    static final CurrentUser FINANCE = person("t-fin", "Test Finance", Roles.FINANCE_OFFICER);
    static final CurrentUser MANAGER = person("t-salesmanager", "Kwaku Mensah", Roles.SALES_MANAGER);
    static final CurrentUser CASHIER = person("test-cashier", "Test cashier", Roles.CASHIER);

    @Autowired JdbcClient jdbc;
    @Autowired CustomerService customers;
    @Autowired PricingService pricing;
    @Autowired OrderService orders;
    @Autowired OrderReads reads;
    @Autowired DistributorService distributors;
    @Autowired DistributorWallet wallet;
    @Autowired OrderPaymentVerification paymentVerification;
    @Autowired ReceivablesApi receivables;
    @Autowired WalletConfirmation confirmation;
    @Autowired WalletConfirmation.PortalController portalController;
    @Autowired WalletConfirmation.StaffController staffController;
    @MockitoBean StaffApi staff;

    UUID priceList;

    @org.junit.jupiter.api.AfterEach void restoreAutoApproval() {
        as(CurrentUser.system("Test cleanup"), () -> autoApproval.update(com.pms.finance.platform.settings.SettingKey.SALES_AUTO_APPROVE_OWN_ORDERS.key(), "false"));
    }

    @Autowired com.pms.finance.platform.settings.SettingsService autoApproval;
    @BeforeEach
    void setUp() {
        as(CurrentUser.system("Manager approval test"), () -> autoApproval.update(com.pms.finance.platform.settings.SettingKey.SALES_AUTO_APPROVE_OWN_ORDERS.key(), "false"));
        when(staff.distributorSecondFactors(anyString())).thenReturn(new StaffApi.SecondFactors(true, 0));
        as(FINANCE, () -> {
            pricing.upsertProduct(new PricingService.ProductInput("CEM-SALES-50", "Test cement 42.5R, 50 kg", "CEMENT_BAGGED", "BAG",
                    new BigDecimal("50"), null, "STD", true, "LOCAL"));
            return null;
        });
        priceList = jdbc.sql("SELECT id FROM pricing.price_lists WHERE code = 'TEST-SALES'").query(UUID.class).optional().orElseGet(() -> {
            UUID id = Ids.newId();
            jdbc.sql("INSERT INTO pricing.price_lists (id, code, name) VALUES (:id, 'TEST-SALES', 'Test sales prices')").param("id", id).update();
            jdbc.sql("""
                    INSERT INTO pricing.price_list_items (id, price_list_id, sku, uom, min_qty, unit_price, valid_from)
                    VALUES (:i, :l, 'CEM-SALES-50', 'BAG', 0, 75.00, '2025-01-01')
                    """).param("i", Ids.newId()).param("l", id).update();
            return id;
        });
    }

    @Test
    void aPasswordAloneCannotSendAnOrderTheWalletPays() {
        CustomerView c = distributor("PREPAID");
        String person = "t-2fa-" + Ids.newToken().substring(0, 8);
        CurrentUser password = portal(c, person, "1", Instant.now());
        CurrentUser stale = portal(c, person, "2", Instant.now().minus(Duration.ofMinutes(16)));
        CurrentUser fresh = portal(c, person, "2", Instant.now().minus(Duration.ofMinutes(1)));

        // What the portal is told: asked, for how long, and nothing confirmed yet.
        when(staff.distributorSecondFactors(person)).thenReturn(new StaffApi.SecondFactors(true, 0));
        Map<String, Object> before = withAuthorities(password, portalController::status, "PERM_PORTAL_SELF");
        assertThat(before).containsEntry("required", true).containsEntry("minutes", 15).containsEntry("authenticator", true);
        assertThat(before.get("confirmedUntil")).isNull();
        assertThat(withAuthorities(stale, portalController::status, "PERM_PORTAL_SELF").get("confirmedUntil")).as("a code older than 15 minutes").isNull();
        assertThat((Instant) withAuthorities(fresh, portalController::status, "PERM_PORTAL_SELF").get("confirmedUntil"))
                .isCloseTo(Instant.now().plus(Duration.ofMinutes(14)), org.assertj.core.api.Assertions.within(5, ChronoUnit.SECONDS));

        // Placing and sending at once: refused before anything is written, so the same request can be sent again.
        long count = orderCount(c);
        BusinessRuleException refused = rule(() -> as(password, () -> orders.create(order(c, 600, "WALLET", true))));
        assertThat(refused.code()).isEqualTo(WalletConfirmation.REQUIRED);
        assertThat(refused.getMessage()).isEqualTo("Confirm it's you with your authenticator code to send this order.");
        assertThat(refused.details()).containsEntry("minutes", 15);
        assertThat(orderCount(c)).isEqualTo(count);
        assertThat(rule(() -> as(stale, () -> orders.create(order(c, 600, "WALLET", true)))).code()).isEqualTo(WalletConfirmation.REQUIRED);

        // A draft is only saved: no money moves, nothing asked. Sending it is.
        Sales.OrderView draft = as(password, () -> orders.create(order(c, 600, "WALLET", false)));
        assertThat(draft.status()).isEqualTo("DRAFT");
        assertThat(rule(() -> as(password, () -> orders.submit(draft.id()))).code()).isEqualTo(WalletConfirmation.REQUIRED);
        Sales.OrderView sent = as(fresh, () -> orders.submit(draft.id()));
        assertThat(sent.status()).isEqualTo("SUBMITTED");
        assertThat(confirmed(sent.id())).containsEntry("wallet_confirmed_name", "Portal " + c.name());
        assertThat(confirmed(sent.id()).get("wallet_confirmed_at")).isNotNull();

        // Changing it while it waits sends it again: asked again.
        assertThat(rule(() -> as(password, () -> orders.update(sent.id(), order(c, 1200, "WALLET", false)))).code())
                .isEqualTo(WalletConfirmation.REQUIRED);
        assertThat(as(fresh, () -> orders.update(sent.id(), order(c, 1200, "WALLET", false))).status()).isEqualTo("SUBMITTED");

        // Reporting incoming money does not spend from the wallet and needs no second factor.
        byte[] proof = "%PDF-1.4 test proof".getBytes(StandardCharsets.US_ASCII);
        var topUp = new DistributorService.NoticeInput(new BigDecimal("1000"), "MOMO", "TOPUP-" + Ids.newToken(), LocalDate.now());
        assertThat(as(password, () -> wallet.topUp(topUp, "proof.pdf", "application/pdf", proof)).get("id")).isNotNull();
        assertThat(as(password, wallet::summary)).containsKey("available");
    }

    @Test
    @SuppressWarnings("unchecked")
    void payingFromTheWalletNeedsAFreshCodeAndShowsItWasVerified() {
        CustomerView c = distributor("PREPAID");
        String person = "t-2fa-" + Ids.newToken().substring(0, 8);
        CurrentUser password = portal(c, person, "1", Instant.now());
        CurrentUser fresh = portal(c, person, "2", Instant.now());

        // The first order is paid by bank transfer; the second waits with nothing free in the wallet.
        Sales.OrderView first = as(fresh, () -> orders.create(order(c, 600, "BANK_TRANSFER", true)));
        as(MANAGER, () -> orders.approve(first.id(), null));
        UUID notice = (UUID) as(password, () -> distributors.paymentNotice(first.id(), new DistributorService.NoticeInput(
                new BigDecimal("54000"), "BANK_TRANSFER", "2FA-" + Ids.newToken(), LocalDate.now()), "proof.pdf", "application/pdf",
                "%PDF-1.4 test proof".getBytes(StandardCharsets.US_ASCII))).get("id");
        as(CASHIER, () -> paymentVerification.decide(notice, new OrderPaymentVerification.Decision("CONFIRMED", new BigDecimal("54000"),
                "BANK_TRANSFER", null, "Checked against the statement")));
        assertThat(orders.get(first.id()).status()).isEqualTo("CONFIRMED");
        Sales.OrderView second = as(fresh, () -> orders.create(order(c, 600, "WALLET", true)));
        as(MANAGER, () -> orders.approve(second.id(), null));
        assertThat(orders.get(second.id()).status()).isEqualTo("CREDIT_HOLD");

        // Checking again would take wallet money: asked, like paying.
        assertThat(rule(() -> as(password, () -> orders.recheck(second.id()))).code()).isEqualTo(WalletConfirmation.REQUIRED);

        // The first order's collection time runs out: its money is free again.
        jdbc.sql("UPDATE sales.orders SET pickup_deadline = now() - interval '1 second' WHERE id = :id").param("id", first.id()).update();
        as(MANAGER, () -> orders.expirePickup(first.id()));
        assertThat((BigDecimal) as(password, wallet::summary).get("available")).isEqualByComparingTo("54000");

        BusinessRuleException refused = rule(() -> as(password, () -> orders.payFromWallet(second.id())));
        assertThat(refused.code()).isEqualTo(WalletConfirmation.REQUIRED);
        assertThat(refused.getMessage()).isEqualTo("Confirm it's you with your authenticator code to pay from your wallet.");
        assertThat(orders.get(second.id()).status()).as("nothing moved").isEqualTo("CREDIT_HOLD");
        assertThat((BigDecimal) as(password, wallet::summary).get("available")).isEqualByComparingTo("54000");

        Sales.OrderView paid = as(fresh, () -> orders.payFromWallet(second.id()));
        assertThat(paid.status()).isEqualTo("CONFIRMED");
        assertThat(as(fresh, () -> reads.detail(second.id())).events()).filteredOn(e -> "WALLET_PAYMENT".equals(e.kind())).singleElement()
                .satisfies(e -> assertThat(e.note()).isEqualTo("Paid GHS 54,000.00 from the wallet, verified with 2FA"));
        // The money held for it shows on the wallet as verified, with who confirmed it.
        assertThat((List<Map<String, Object>>) as(password, wallet::wallet).get("holds")).filteredOn(h -> second.orderNo().equals(h.get("orderNo")))
                .singleElement().satisfies(h -> {
                    assertThat(h.get("verifiedAt")).isNotNull();
                    assertThat(h.get("verifiedBy")).isEqualTo("Portal " + c.name());
                });
    }

    @Test
    void onlyWalletFundedOrdersNeedConfirmation() {
        CustomerView account = distributor("ACCOUNT");
        CurrentUser password = portal(account, "t-2fa-" + Ids.newToken().substring(0, 8), "1", Instant.now());
        Sales.OrderView onCredit = as(password, () -> orders.create(order(account, 600, "CREDIT", true)));
        assertThat(onCredit.status()).isEqualTo("SUBMITTED");
        assertThat(confirmed(onCredit.id()).get("wallet_confirmed_at")).isNull();
        // An order on credit moved to the wallet is a wallet payment: that is asked.
        assertThat(rule(() -> as(password, () -> orders.create(order(account, 600, "WALLET", true)))).code()).isEqualTo(WalletConfirmation.REQUIRED);

        CustomerView prepaid = distributor("PREPAID");
        CurrentUser payer = portal(prepaid, "t-bank-" + Ids.newToken().substring(0, 8), "1", Instant.now());
        for (String method : List.of("BANK_TRANSFER", "MOMO")) {
            Sales.OrderView sent = as(payer, () -> orders.create(order(prepaid, 600, method, true)));
            assertThat(sent.status()).isEqualTo("SUBMITTED");
            assertThat(confirmed(sent.id()).get("wallet_confirmed_at")).isNull();
        }
        // Staff keep their own sign-in policy.
        Sales.OrderView taken = as(MANAGER, () -> orders.create(order(prepaid, 600, "BANK_TRANSFER", true)));
        assertThat(taken.status()).isEqualTo("SUBMITTED");
        assertThat(confirmed(taken.id()).get("wallet_confirmed_at")).as("only portal confirmations are stamped").isNull();
        assertThat(as(MANAGER, () -> confirmation.required())).isFalse();
    }

    @Test
    void removingTheLastFactorInvalidatesAnUnexpiredConfirmation() {
        CustomerView c = distributor("PREPAID");
        String id = "t-disabled-" + Ids.newToken().substring(0, 8);
        CurrentUser fresh = portal(c, id, "2", Instant.now());
        assertThat(as(fresh, confirmation::confirmed)).isTrue();
        when(staff.distributorSecondFactors(id)).thenReturn(new StaffApi.SecondFactors(false, 0));
        assertThat(as(fresh, confirmation::confirmed)).isFalse();
        assertThat(rule(() -> as(fresh, () -> orders.create(order(c, 600, "WALLET", true)))).code()).isEqualTo(WalletConfirmation.REQUIRED);
    }

    @Test
    void theSalesManagerResetsALostAuthenticatorAndTheDistributorIsTold() {
        CustomerView c = distributor("PREPAID");
        String owner = "kc-owner-" + Ids.newToken().substring(0, 6);
        String email = owner + "@test.invalid";
        StaffApi.PortalSignIn withPhone = new StaffApi.PortalSignIn(owner, email, "Ama Owner", email, true, false,
                new StaffApi.SecondFactors(true, 1));
        StaffApi.PortalSignIn retailer = new StaffApi.PortalSignIn("kc-retailer", "kofi@test.invalid", "Kofi Retail", "kofi@test.invalid",
                true, true, new StaffApi.SecondFactors(false, 0));
        when(staff.distributorSignIns(c.id())).thenReturn(List.of(withPhone, retailer));
        when(staff.resetDistributorSecondFactor(owner)).thenReturn(List.of("authenticator", "passkey"));

        // Sales staff see who signs in and whether they have 2FA; only the sales manager resets it.
        assertThat(withAuthorities(MANAGER, () -> staffController.signIns(c.id()), "PERM_SALES_VIEW")).hasSize(2);
        assertThatThrownBy(() -> withAuthorities(MANAGER, () -> staffController.reset(c.id(), owner), "PERM_SALES_VIEW"))
                .isInstanceOf(AccessDeniedException.class);
        verify(staff, never()).resetDistributorSecondFactor(anyString());

        // Someone else's sign-in, or one with nothing set up, can't be reset from this distributor's page.
        assertThatThrownBy(() -> withAuthorities(MANAGER, () -> staffController.reset(c.id(), "kc-stranger"), "PERM_SALES_VIEW", "PERM_SALES_APPROVE"))
                .isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> withAuthorities(MANAGER, () -> staffController.reset(c.id(), "kc-retailer"), "PERM_SALES_VIEW", "PERM_SALES_APPROVE"))
                .isInstanceOf(BusinessRuleException.class).hasMessage("Kofi Retail has no authenticator or passkey to reset.");

        withAuthorities(MANAGER, () -> staffController.reset(c.id(), owner), "PERM_SALES_VIEW", "PERM_SALES_APPROVE");
        verify(staff).resetDistributorSecondFactor(owner);
        assertThat(jdbc.sql("SELECT count(*) FROM platform.audit_log WHERE action = 'distributor.second_factor_reset' AND entity_id = :c")
                .param("c", c.id().toString()).query(Long.class).single()).isEqualTo(1);
        assertThat(jdbc.sql("SELECT subject FROM notifications.outbox WHERE recipient = :to").param("to", email).query(String.class).list())
                .containsExactly("Your two-step sign-in was reset");
    }

    @Test
    void theSalesManagerGivesADistributorPortalSignInsAndNewPasswords() {
        CustomerView c = distributor("PREPAID");
        String tag = Ids.newToken().substring(0, 6).toLowerCase(java.util.Locale.ROOT);
        String ama = "ama." + tag + "@test.invalid";
        String kojo = "kojo." + tag + "@test.invalid";
        String amaId = "kc-ama-" + tag;
        String kojoId = "kc-kojo-" + tag;
        when(staff.createDistributorLogin(org.mockito.ArgumentMatchers.eq(c.id()), org.mockito.ArgumentMatchers.eq("Ama"),
                org.mockito.ArgumentMatchers.eq("Mensah"), org.mockito.ArgumentMatchers.eq(ama), org.mockito.ArgumentMatchers.eq("Start-Here-2026!")))
                .thenReturn(new StaffApi.PortalLogin(amaId, ama, null, false));
        when(staff.createDistributorLogin(org.mockito.ArgumentMatchers.eq(c.id()), org.mockito.ArgumentMatchers.eq("Kojo"),
                org.mockito.ArgumentMatchers.eq("Asare"), org.mockito.ArgumentMatchers.eq(kojo), org.mockito.ArgumentMatchers.isNull()))
                .thenReturn(new StaffApi.PortalLogin(kojoId, kojo, null, true));
        var first = new WalletConfirmation.StaffController.NewSignIn("Ama", "Mensah", "  AMA." + tag.toUpperCase(java.util.Locale.ROOT) + "@Test.Invalid ", "Start-Here-2026!");

        // Only the sales manager gives sign-ins.
        assertThatThrownBy(() -> withAuthorities(MANAGER, () -> staffController.create(c.id(), first), "PERM_SALES_VIEW"))
                .isInstanceOf(AccessDeniedException.class);
        verify(staff, never()).createDistributorLogin(org.mockito.ArgumentMatchers.any(), anyString(), anyString(), anyString(), org.mockito.ArgumentMatchers.any());

        // The first sign-in is the account's main owner, with the password the manager hands over; the address is tidied.
        Map<String, Object> made = withAuthorities(MANAGER, () -> staffController.create(c.id(), first), "PERM_SALES_VIEW", "PERM_SALES_APPROVE");
        assertThat(made).containsEntry("userId", amaId).containsEntry("email", ama).containsEntry("mainOwner", true)
                .containsEntry("passwordSet", true).containsEntry("invitationSent", false);
        assertThat(jdbc.sql("SELECT access, primary_owner, invited_by, name FROM sales.distributor_users WHERE user_id = :u").param("u", amaId)
                .query().singleRow()).containsEntry("access", "OWNER").containsEntry("primary_owner", true)
                .containsEntry("invited_by", MANAGER.id()).containsEntry("name", "Ama Mensah");

        // A second one, without a password, is emailed a link; it isn't the main owner.
        Map<String, Object> second = withAuthorities(MANAGER, () -> staffController.create(c.id(),
                new WalletConfirmation.StaffController.NewSignIn("Kojo", "Asare", kojo, "")), "PERM_SALES_VIEW", "PERM_SALES_APPROVE");
        assertThat(second).containsEntry("mainOwner", false).containsEntry("passwordSet", false).containsEntry("invitationSent", true);

        // The same address twice is refused before the sign-in service is asked.
        assertThat(rule(() -> withAuthorities(MANAGER, () -> staffController.create(c.id(), first), "PERM_SALES_VIEW", "PERM_SALES_APPROVE")).code())
                .isEqualTo("ALREADY_ON_TEAM");
        assertThat(jdbc.sql("SELECT count(*) FROM platform.audit_log WHERE action = 'sales.portal_sign_in_created' AND entity_id = :c")
                .param("c", c.id().toString()).query(Long.class).single()).isEqualTo(2);

        // A new password: only for someone who signs in for this distributor, and not while they're suspended.
        when(staff.distributorSignIns(c.id())).thenReturn(List.of(
                new StaffApi.PortalSignIn(amaId, ama, "Ama Mensah", ama, true, false, new StaffApi.SecondFactors(false, 0)),
                new StaffApi.PortalSignIn(kojoId, kojo, "Kojo Asare", kojo, true, false, new StaffApi.SecondFactors(false, 0))));
        var fresh = new WalletConfirmation.StaffController.NewPassword("New-Start-2026!");
        assertThatThrownBy(() -> withAuthorities(MANAGER, () -> staffController.password(c.id(), "kc-stranger", fresh), "PERM_SALES_VIEW", "PERM_SALES_APPROVE"))
                .isInstanceOf(NotFoundException.class);
        jdbc.sql("UPDATE sales.distributor_users SET active = false WHERE user_id = :u").param("u", kojoId).update();
        assertThat(rule(() -> withAuthorities(MANAGER, () -> staffController.password(c.id(), kojoId, fresh), "PERM_SALES_VIEW", "PERM_SALES_APPROVE")).code())
                .isEqualTo("SUSPENDED");
        withAuthorities(MANAGER, () -> staffController.password(c.id(), amaId, fresh), "PERM_SALES_VIEW", "PERM_SALES_APPROVE");
        verify(staff).setDistributorPassword(amaId, "New-Start-2026!");
        verify(staff, never()).setDistributorPassword(org.mockito.ArgumentMatchers.eq(kojoId), anyString());
        assertThat(jdbc.sql("SELECT count(*) FROM platform.audit_log WHERE action = 'sales.portal_password_set' AND entity_id = :c")
                .param("c", c.id().toString()).query(Long.class).single()).isEqualTo(1);
    }

    /* ------------------------------------------------------------ helpers */

    private long orderCount(CustomerView c) {
        return jdbc.sql("SELECT count(*) FROM sales.orders WHERE customer_id = :c").param("c", c.id()).query(Long.class).single();
    }

    private Map<String, Object> confirmed(UUID orderId) {
        return jdbc.sql("SELECT wallet_confirmed_at, wallet_confirmed_name FROM sales.orders WHERE id = :id").param("id", orderId)
                .query().singleRow();
    }

    private CustomerView distributor(String type) {
        return as(FINANCE, () -> customers.create(new CustomerService.CustomerInput(null, "2FA distributor " + Ids.newToken().substring(0, 6),
                null, "DISTRIBUTOR", type, "ACCOUNT".equals(type) ? 30 : 0, "ACCOUNT".equals(type) ? new BigDecimal("1000000") : BigDecimal.ZERO,
                "PER_DELIVERY", priceList, true, false, false, null, null, null, "Greater Accra", null, null, null)));
    }

    private static Sales.OrderInput order(CustomerView c, int bags, String payment, boolean submit) {
        return new Sales.OrderInput(c.id(), List.of(new Sales.LineInput("CEM-SALES-50", BigDecimal.valueOf(bags))), "PICKUP", null,
                LocalDate.now().plusDays(1), payment, null, submit);
    }

    /** The distributor's owner on the portal: signed in with {@code acr} (2 = with a second factor) at {@code authTime}. */
    private static CurrentUser portal(CustomerView c, String id, String acr, Instant authTime) {
        Set<String> roles = Set.of(Roles.DISTRIBUTOR);
        return new CurrentUser(id, id, "Portal " + c.name(), null, roles, RoleGrants.permissionsFor(roles), Set.of(), c.id(),
                "finance-web", acr, false, authTime);
    }

    static CurrentUser person(String id, String name, String role) {
        Set<String> roles = Set.of(role);
        return new CurrentUser(id, id, name, null, roles, RoleGrants.permissionsFor(roles), Set.of(), null, "test", "2", false);
    }

    private static <T> T as(CurrentUser user, Supplier<T> work) {
        return CurrentUserProvider.runAs(user, work);
    }

    /** Calls a controller as {@code user}, with only these authorities for its @PreAuthorize checks. */
    private static <T> T withAuthorities(CurrentUser user, Supplier<T> work, String... authorities) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(user.id(), "",
                java.util.Arrays.stream(authorities).map(SimpleGrantedAuthority::new).toList()));
        try {
            return as(user, work);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private static BusinessRuleException rule(Runnable r) {
        try {
            r.run();
        } catch (BusinessRuleException e) {
            return e;
        }
        throw new AssertionError("expected a business rule to stop it");
    }
}
