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
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * A fresh second factor is required for wallet-funded payments, including submitting an order
 * explicitly paid from the wallet. Bank, mobile-money and credit orders, and wallet top-ups,
 * use the normal sign-in. Confirmation lasts for the configured window.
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
    private final WalletConfirmationProof proof;

    WalletConfirmation(JdbcClient jdbc, FinanceProperties properties, SalesAccess access, FinanceClock clock, StaffApi staff, WalletConfirmationProof proof) {
        this.proof = proof;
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

    /** Has the distributor explicitly chosen to pay this order from the wallet? */
    static boolean drawsOnWallet(String paymentMethod) {
        return "WALLET".equals(paymentMethod);
    }

    int minutes() {
        return Math.max(1, properties.security().walletStepUpMinutes());
    }

    /** Until when the signed-in person's last 2FA confirmation counts; null when they have none. */
    Instant until() {
        CurrentUser u = access.user();
        Instant tokenUntil = u.secondFactorUntil(properties.security().stepUpAcr(), Duration.ofMinutes(minutes()));
        Instant modalUntil = proof.until(minutes());
        return modalUntil != null && (tokenUntil == null || modalUntil.isAfter(tokenUntil)) ? modalUntil : tokenUntil;
    }

    boolean confirmed() {
        Instant until = until();
        if (until == null || !until.isAfter(clock.instant())) return false;
        // Removing the last second factor also invalidates otherwise unexpired wallet confirmation.
        try {
            StaffApi.SecondFactors factors = staff.distributorSecondFactors(access.user().id());
            return factors != null && factors.any();
        } catch (RuntimeException e) {
            return false;
        }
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
     * Golden Cement's side: who signs in to the portal for a distributor and whether they have 2FA. The sales manager
     * gives a distributor a sign-in, gives someone a new password, and resets 2FA after a lost or replaced phone.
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
        private final DistributorTeam team;

        StaffController(SalesAccess access, StaffApi staff, SalesNotices notices, AuditService audit, FinanceProperties properties,
                        DistributorTeam team) {
            this.access = access;
            this.staff = staff;
            this.notices = notices;
            this.audit = audit;
            this.properties = properties;
            this.team = team;
        }

        /** Like any change to someone's sign-in, it needs the manager's own fresh second factor where step-up is on. */
        private void requireFreshSecondFactor(String what) {
            CurrentUser me = access.user();
            if (properties.security().requireStepUp() && !me.isSystem() && me.acr().compareTo(properties.security().stepUpAcr()) < 0) {
                throw new BusinessRuleException("STEP_UP_REQUIRED", "Confirm it's you with your authenticator code before " + what + ".");
            }
        }

        @Operation(summary = "Give a distributor a portal sign-in (an owner's): with a password they change at first sign-in, or an emailed link (sales manager)")
        @PostMapping("/api/v1/sales/distributors/{id}/sign-ins")
        @PreAuthorize("hasAuthority('PERM_SALES_APPROVE')")
        @Transactional
        public Map<String, Object> create(@PathVariable UUID id, @RequestBody NewSignIn in) {
            access.requireCustomer(id);
            requireFreshSecondFactor("giving someone a portal sign-in");
            return team.addOwner(id, new DistributorTeam.TeamInput(in.firstName(), in.lastName(), in.email(), "OWNER", in.password()));
        }

        @Operation(summary = "Give someone who signs in for a distributor a new password, after a call from them: they change it at first sign-in (sales manager)")
        @PostMapping("/api/v1/sales/distributors/{id}/sign-ins/{userId}/password")
        @PreAuthorize("hasAuthority('PERM_SALES_APPROVE')")
        @Transactional
        public List<StaffApi.PortalSignIn> password(@PathVariable UUID id, @PathVariable String userId, @RequestBody NewPassword in) {
            access.requireCustomer(id);
            requireFreshSecondFactor("giving someone a new password");
            team.resetPassword(id, userId, in.password());
            return staff.distributorSignIns(id);
        }

        record NewSignIn(String firstName, String lastName, String email, String password) {
            @Override
            public String toString() {
                return "NewSignIn[" + email + ", password=" + (password == null || password.isEmpty() ? "none" : "***") + "]";
            }
        }

        record NewPassword(String password) {
            @Override
            public String toString() {
                return "NewPassword[***]";
            }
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
            requireFreshSecondFactor("resetting someone's 2FA");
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
