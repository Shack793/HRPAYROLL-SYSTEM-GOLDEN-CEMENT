package com.pms.finance;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.modulith.Modulithic;

/**
 * Finance &amp; Billing service of the cement production management system.
 *
 * <p>One Spring Modulith application with a module per feature area (ledger, customers, pricing,
 * billing, receivables, credit control, wallets, approvals, banking, collections, documents,
 * notifications, portal, reporting, payables, costing, budgets, integration). {@code platform} is
 * the shared kernel every module may use.
 */
@Modulithic(systemName = "Finance & Billing", sharedModules = "platform")
@SpringBootApplication
@ConfigurationPropertiesScan
public class FinanceApplication {

    public static void main(String[] args) {
        SpringApplication.run(FinanceApplication.class, args);
    }
}
