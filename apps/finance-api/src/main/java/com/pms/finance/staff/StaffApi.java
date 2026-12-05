package com.pms.finance.staff;

import java.util.List;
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

    /** Gives a distributor sign-in (never a staff one) a new password, to change at next sign-in, and ends their sessions. */
    void setDistributorPassword(String id, String password);

    /** Suspends or restores a distributor sign-in (never a staff one). */
    void setDistributorLoginEnabled(String id, boolean enabled);

    void deleteDistributorLogin(String id);

    record Member(String id, String username, String name, String email, boolean enabled) {
    }

    record PortalLogin(String id, String username, String temporaryPassword, boolean invitationSent) {
    }
}
