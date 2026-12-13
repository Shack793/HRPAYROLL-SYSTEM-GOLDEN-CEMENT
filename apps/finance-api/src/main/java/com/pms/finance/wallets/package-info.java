/**
 * Prepaid wallets. A prepaid customer pays in first (a receipt held as customer credit). Each
 * delivery is invoiced at once and settled from that credit; credit control lets a truck load only
 * when the wallet covers it. Low balances send one alert a day.
 */
@ApplicationModule(displayName = "Prepaid wallets")
package com.pms.finance.wallets;

import org.springframework.modulith.ApplicationModule;
