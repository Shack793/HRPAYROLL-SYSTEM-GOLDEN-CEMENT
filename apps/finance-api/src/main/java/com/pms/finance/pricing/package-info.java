/**
 * Pricing and tax: the product reference (synced from the Products module), versioned price lists
 * by product, unit and customer segment, volume tiers, and Ghana tax codes built from components
 * (VAT, NHIL, GETFund) so both the VAT Act 2025 rules and the earlier cascaded rules can be
 * expressed. Price changes take effect only after approval.
 */
@ApplicationModule(displayName = "Pricing & tax")
package com.pms.finance.pricing;

import org.springframework.modulith.ApplicationModule;
