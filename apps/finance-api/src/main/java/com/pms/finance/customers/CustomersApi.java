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

    record CustomerView(UUID id, String code, String name, String tin, String segment, String accountType,
                        int termsDays, BigDecimal creditLimit, String currency, String status, String billingPolicy,
                        UUID priceListId, boolean vatRegistered, boolean whtAgent, boolean vatWithholdingAgent,
                        String email, String phone, String address, String region, String externalRef,
                        BigDecimal walletLowThreshold) {

        public boolean prepaid() {
            return "PREPAID".equals(accountType);
        }

        public boolean cash() {
            return "CASH".equals(accountType);
        }

        public boolean active() {
            return "ACTIVE".equals(status);
        }
    }
}
