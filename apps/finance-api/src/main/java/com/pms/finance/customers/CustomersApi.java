package com.pms.finance.customers;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Read access to billing accounts for other modules. */
public interface CustomersApi {

    CustomerView get(UUID id);

    Optional<CustomerView> find(UUID id);

    /** By the Sales module's customer id, the finance code (CUS-00012) or the TIN. */
    Optional<CustomerView> findByReference(String reference);

    List<CustomerView> byIds(Collection<UUID> ids);

    List<CustomerView> byAccountType(String accountType);

    /**
     * Opens a new distributor account (for example after Sales approves an application). Starts on the
     * default billing policy with no credit: credit limits are set through finance's own approval.
     */
    CustomerView create(NewDistributor distributor);

    record NewDistributor(String name, String tin, String segment, String accountType, String email, String phone,
                          String address, String region, String gpsAddress, String category, String tradeName, String taxClass) {

        public NewDistributor(String name, String tin, String segment, String accountType, String email, String phone,
                              String address, String region, String gpsAddress) {
            this(name, tin, segment, accountType, email, phone, address, region, gpsAddress, null, null, null);
        }

        public NewDistributor(String name, String tin, String segment, String accountType, String email, String phone,
                              String address, String region) {
            this(name, tin, segment, accountType, email, phone, address, region, null);
        }
    }

    record CustomerView(UUID id, String code, String name, String tin, String segment, String accountType,
                        int termsDays, BigDecimal creditLimit, String currency, String status, String billingPolicy,
                        UUID priceListId, boolean vatRegistered, boolean whtAgent, boolean vatWithholdingAgent,
                        String email, String phone, String address, String region, String externalRef,
                        BigDecimal walletLowThreshold, String category, String tradeName, String gpsAddress,
                        String taxClass, UUID approvalRequestId) {

        public boolean prepaid() {
            return "PREPAID".equals(accountType);
        }

        public boolean cash() {
            return "CASH".equals(accountType);
        }

        public boolean active() {
            return "ACTIVE".equals(status);
        }

        /** Opened but not approved yet: can't order or be invoiced. */
        public boolean pending() {
            return "PENDING".equals(status);
        }

        /** The tax code that replaces a product's own for this customer: EXEMPT or ZERO, or null for the product's. */
        public String taxCodeOverride() {
            return switch (taxClass == null ? "STANDARD" : taxClass) {
                case "EXEMPT" -> "EXEMPT";
                case "ZERO_RATED" -> "ZERO";
                default -> null;
            };
        }

        /** The tax code for a product on this customer's invoice. */
        public String taxCodeFor(String productTaxCode) {
            String override = taxCodeOverride();
            return override != null ? override : productTaxCode;
        }
    }
}
