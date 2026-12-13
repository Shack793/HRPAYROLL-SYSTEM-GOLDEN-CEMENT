/**
 * Customer portal: what a distributor or contractor sees of their own account (balance, invoices,
 * receipts, statement, documents), for portal users signed in through Keycloak (the
 * {@code customer_id} claim) and through read-only links finance sends to customers without a login.
 * A customer only ever sees its own records.
 */
@ApplicationModule(displayName = "Customer portal")
package com.pms.finance.portal;

import org.springframework.modulith.ApplicationModule;
