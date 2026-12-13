package com.pms.finance.sales;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Who and what other modules may name from sales (Messages uses it): an order, a distributor account, and the people
 * signing in for it. Read only.
 */
public interface SalesDirectory {

    Optional<OrderRef> order(UUID orderId);

    Optional<Distributor> distributor(UUID customerId);

    /** Distributors whose name or code contains {@code text}, by name; the first {@code limit}. */
    List<Distributor> distributors(String text, int limit);

    /**
     * What a portal sign-in may do on its distributor's account: OWNER (the account's own team), BUYER (a retailer the
     * distributor added), ACCOUNTS or VIEWER; NONE once suspended or removed. Someone with no entry is the owner, unless
     * their sign-in is a retailer's.
     */
    String portalAccess(String userId, UUID customerId, boolean retailerSignIn);

    /** The retailers a distributor added who may still sign in, by name. */
    List<Person> retailers(UUID customerId);

    Optional<Person> retailer(UUID customerId, String userId);

    record OrderRef(UUID id, String orderNo, UUID customerId, String customerName, String status, String createdBy,
                    String createdName) {
    }

    record Distributor(UUID id, String code, String name, String phone) {
    }

    record Person(String userId, String name, String email) {
    }
}
