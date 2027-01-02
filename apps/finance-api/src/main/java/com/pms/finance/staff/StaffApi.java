package com.pms.finance.staff;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * What other modules may ask of staff management: who holds a role (to notify or assign them), and
 * sign-ins for the people at a distributor, which the distributor's owner manages from the portal.
 */
public interface StaffApi {

    /** Active people holding {@code role}, by name. */
    List<Member> withRole(String role);

    /** Every active member of staff (never a distributor or retailer sign-in), by name. */
    List<Member> staff();

    Optional<Member> member(String id);

    /**
     * An enabled member of staff (anyone but a distributor or retailer sign-in), by their sign-in id or their e-mail.
     * Empty when there is no such person, they are switched off, or they only use the distributor portal.
     */
    Optional<Member> colleague(String idOrEmail);

    /** Every enabled sign-in with its e-mail, staff and portal alike: callers pick whom they need (My MailBox's address book). */
    List<Member> everyone();

    /**
     * A distributor-portal sign-in for someone at a distributor. Keycloak e-mails them a link to choose
     * their password; if that e-mail can't be sent, a temporary password is returned once instead.
     */
    default PortalLogin createDistributorLogin(UUID customerId, String firstName, String lastName, String email) {
        return createDistributorLogin(customerId, firstName, lastName, email, null);
    }

    /**
     * As above, but when {@code password} is given the sign-in starts with that password (no e-mail is sent),
     * and they choose their own the first time they sign in.
     */
    PortalLogin createDistributorLogin(UUID customerId, String firstName, String lastName, String email, String password);

    /**
     * A retailer's sign-in, made by a distributor owner: the portal for ordering through that distributor's account,
     * without its invoices, statement or credit. With {@code password} they start with it; without, they get an e-mail link.
     */
    PortalLogin createRetailerLogin(UUID customerId, String firstName, String lastName, String email, String password);

    /**
     * Makes an existing distributor sign-in a retailer one (the role a team member should have) and ends their
     * sessions so the change takes effect. Returns false when it already was, or the sign-in no longer exists.
     */
    boolean makeRetailer(String id);

    /** Gives a distributor sign-in (never a staff one) a new password, to change at next sign-in, and ends their sessions. */
    void setDistributorPassword(String id, String password);

    /** Suspends or restores a distributor sign-in (never a staff one). */
    void setDistributorLoginEnabled(String id, boolean enabled);

    void deleteDistributorLogin(String id);

    /** Corrects the name on a distributor sign-in. */
    void renameDistributorLogin(String id, String firstName, String lastName);

    /** Ends every session of a distributor sign-in (a lost phone, a shared computer). */
    void signOutDistributor(String id);

    /**
     * What the sign-in service knows about these distributor sign-ins: whether they may sign in, whether they
     * still have to choose their first password, and their live sessions. Ids it can't read are left out.
     */
    Map<String, LoginState> distributorLoginStates(Collection<String> ids);

    /**
     * The second factors a distributor sign-in (never a staff one) has set up: an authenticator app, passkeys.
     * Throws when the sign-in service can't be asked.
     */
    SecondFactors distributorSecondFactors(String id);

    /** Everyone who signs in to the portal for this distributor (the owner and their retailers), with their second factors. */
    List<PortalSignIn> distributorSignIns(UUID customerId);

    /**
     * Removes a distributor sign-in's authenticator apps and passkeys, after a lost or replaced phone: the next time they
     * are asked for a code they set up a new one. Never a staff sign-in. Returns the kinds removed.
     */
    List<String> resetDistributorSecondFactor(String id);

    record LoginState(boolean enabled, boolean waitingForFirstSignIn, int sessions, Instant lastAccess) {
    }

    record SecondFactors(boolean authenticator, int passkeys) {
        public boolean any() {
            return authenticator || passkeys > 0;
        }
    }

    record PortalSignIn(String id, String username, String name, String email, boolean enabled, boolean retailer,
                        SecondFactors secondFactors) {
    }

    record Member(String id, String username, String name, String email, boolean enabled) {
    }

    record PortalLogin(String id, String username, String temporaryPassword, boolean invitationSent) {
    }
}
