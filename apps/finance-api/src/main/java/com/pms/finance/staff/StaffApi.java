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

    Optional<Member> member(String id);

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

    record LoginState(boolean enabled, boolean waitingForFirstSignIn, int sessions, Instant lastAccess) {
    }

    record Member(String id, String username, String name, String email, boolean enabled) {
    }

    record PortalLogin(String id, String username, String temporaryPassword, boolean invitationSent) {
    }
}
