package com.pms.finance.sales.internal;

import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.FinanceProperties;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.staff.StaffApi;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Wallet money moves only with a fresh second factor (2FA). A distributor confirms it's them with the six-digit code
 * from their authenticator app, or a passkey, on the sign-in page; the confirmation lasts a few minutes, so paying
 * several orders in a row needs one code. Someone who has never set one up is shown how, there and then.
 * <p>
 * Asked before: paying an order from the wallet, and sending (or re-sending after a change, or checking again) any order
 * not on credit, because approving such an order takes the wallet's free money for it. Seeing the wallet and reporting a
 * top-up need only the usual sign-in. Golden Cement staff acting for a distributor prove their own second factor at
 * sign-in, so this asks it of portal sign-ins only. Lost phone: the sales manager resets it from the distributor's page.
 */
@Component
class WalletConfirmation {

    static final String REQUIRED = "WALLET_CONFIRM_REQUIRED";
    private static final Logger log = LoggerFactory.getLogger(WalletConfirmation.class);

    private final JdbcClient jdbc;
    private final FinanceProperties properties;
    private final SalesAccess access;
    private final FinanceClock clock;
    private final StaffApi staff;

    WalletConfirmation(JdbcClient jdbc, FinanceProperties properties, SalesAccess access, FinanceClock clock, StaffApi staff) {
        this.jdbc = jdbc;
        this.properties = properties;
        this.access = access;
        this.clock = clock;
        this.staff = staff;
    }

    /** Does the signed-in person confirm with 2FA before wallet money moves? Distributors on the portal, when it's on. */
    boolean required() {
        return properties.security().walletStepUp() && access.isPortal();
    }

    /** Would this order draw on the wallet when it goes ahead? Every order but one on credit. */
    static boolean drawsOnWallet(String paymentMethod) {
        return !"CREDIT".equals(paymentMethod);
    }

    int minutes() {
        return Math.max(1, properties.security().walletStepUpMinutes());
    }

    /** Until when the signed-in person's last 2FA confirmation counts; null when they have none. */
    Instant until() {
        CurrentUser u = access.user();
        return u.secondFactorUntil(properties.security().stepUpAcr(), Duration.ofMinutes(minutes()));
    }

    boolean confirmed() {
        Instant until = until();
        return until != null && until.isAfter(clock.instant());
    }

    /** Stops a wallet payment the person hasn't confirmed with 2FA in the last few minutes, saying what it was for. */
    void require(String what) {
        if (required() && !confirmed()) {
            throw new BusinessRuleException(REQUIRED, "Confirm it's you with your authenticator code to " + what + ".",
                    Map.of("minutes", minutes()));
        }
    }

    /** Records on the order that its wallet payment was confirmed with 2FA, by whom: shown on the wallet as Verified. */
    void stamp(UUID orderId) {
        if (!required()) {
            return;
        }
        jdbc.sql("UPDATE sales.orders SET wallet_confirmed_at = now(), wallet_confirmed_name = :n WHERE id = :id")
                .param("n", access.user().label()).param("id", orderId).update();
    }

    /** What the portal shows: whether 2FA is asked, until when the last one counts, and what they have set up. */
    Map<String, Object> status() {
        access.portalCustomer();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("required", required());
        out.put("minutes", minutes());
        out.put("confirmedUntil", confirmed() ? until() : null);
        StaffApi.SecondFactors factors = null;
        try {
            factors = staff.distributorSecondFactors(access.user().id());
        } catch (RuntimeException e) {
            log.debug("Second factors unavailable: {}", e.getMessage());
        }
        // Unknown (null) when the sign-in service can't be asked: the page then says nothing either way.
        out.put("authenticator", factors == null ? null : factors.authenticator());
        out.put("passkeys", factors == null ? null : factors.passkeys());
        return out;
    }

    /* ------------------------------------------------------------ API */

    @Tag(name = "Distributor portal")
    @RestController
    @PreAuthorize("hasAuthority('PERM_PORTAL_SELF')")
    static class PortalController {

        private final WalletConfirmation confirmation;

        PortalController(WalletConfirmation confirmation) {
            this.confirmation = confirmation;
        }

        @Operation(summary = "Two-step sign-in (2FA) for the wallet: whether it's asked, until when the last code counts, and what is set up")
        @GetMapping("/api/v1/portal/second-factor")
        public Map<String, Object> status() {
            return confirmation.status();
        }
    }

    /**
     * Golden Cement's side: who signs in to the portal for a distributor and whether they have 2FA, and the sales
     * manager's reset after a lost or replaced phone.
     */
    @Tag(name = "Sales")
    @RestController
    @PreAuthorize("hasAuthority('PERM_SALES_VIEW')")
    static class StaffController {

        private final SalesAccess access;
        private final StaffApi staff;
        private final SalesNotices notices;
        private final AuditService audit;
        private final FinanceProperties properties;

        StaffController(SalesAccess access, StaffApi staff, SalesNotices notices, AuditService audit, FinanceProperties properties) {
            this.access = access;
            this.staff = staff;
            this.notices = notices;
            this.audit = audit;
            this.properties = properties;
        }

        @Operation(summary = "The distributor's portal sign-ins (the owner and their retailers), with whether each has set up 2FA")
        @GetMapping("/api/v1/sales/distributors/{id}/sign-ins")
        public List<StaffApi.PortalSignIn> signIns(@PathVariable UUID id) {
            access.requireCustomer(id);
            return staff.distributorSignIns(id);
        }

        @Operation(summary = "Reset a portal sign-in's 2FA after a lost or new phone: they set up a new authenticator when next asked (sales manager)")
        @PostMapping("/api/v1/sales/distributors/{id}/sign-ins/{userId}/reset-second-factor")
        @PreAuthorize("hasAuthority('PERM_SALES_APPROVE')")
        @Transactional
        public List<StaffApi.PortalSignIn> reset(@PathVariable UUID id, @PathVariable String userId) {
            access.requireCustomer(id);
            CurrentUser me = access.user();
            // Like any change to someone's sign-in, it needs the manager's own fresh second factor where step-up is on.
            if (properties.security().requireStepUp() && !me.isSystem() && me.acr().compareTo(properties.security().stepUpAcr()) < 0) {
                throw new BusinessRuleException("STEP_UP_REQUIRED", "Confirm it's you with your authenticator code before resetting someone's 2FA.");
            }
            StaffApi.PortalSignIn person = staff.distributorSignIns(id).stream().filter(s -> s.id().equals(userId)).findFirst()
                    .orElseThrow(() -> NotFoundException.of("Portal sign-in", userId));
            if (person.secondFactors() == null || !person.secondFactors().any()) {
                throw new BusinessRuleException("NO_SECOND_FACTOR", person.name() + " has no authenticator or passkey to reset.");
            }
            List<String> removed = staff.resetDistributorSecondFactor(userId);
            audit.record("distributor.second_factor_reset", "customer", id, null,
                    Map.of("signIn", person.username(), "removed", removed));
            notices.secondFactorReset(id, person.email(), person.name(), me.label(), userId);
            return staff.distributorSignIns(id);
        }
    }
}
