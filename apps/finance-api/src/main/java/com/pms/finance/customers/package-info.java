/**
 * Customers: billing accounts (TIN, segment, account type, terms, credit limit, tax status, billing
 * policy) and their contacts. The Sales module may own the customer record itself; it is linked
 * here by {@code externalRef}.
 */
@ApplicationModule(displayName = "Customers")
package com.pms.finance.customers;

import org.springframework.modulith.ApplicationModule;
