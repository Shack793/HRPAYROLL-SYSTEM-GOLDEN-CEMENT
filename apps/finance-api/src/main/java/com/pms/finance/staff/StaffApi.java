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
    PortalLogin createDistributorLogin(UUID customerId, String firstName, String lastName, String email);

    /** Suspends or restores a distributor sign-in (never a staff one). */
    void setDistributorLoginEnabled(String id, boolean enabled);

    void deleteDistributorLogin(String id);

    record Member(String id, String username, String name, String email, boolean enabled) {
    }

    record PortalLogin(String id, String username, String temporaryPassword, boolean invitationSent) {
    }
}
