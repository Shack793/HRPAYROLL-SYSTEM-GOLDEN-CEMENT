/**
 * Sales and orders: the distributor portal's ordering, the sales manager's approval, sales officers'
 * portfolios, loading slips for each truck and the link to the weighbridge. Orders are priced from
 * pricing, approved by sales, reserved against credit or prepaid funds by credit control, and each
 * dispatched truck is handed to billing as a delivery. Sales decides who to sell to; credit limits and
 * prices stay with finance.
 */
@ApplicationModule(displayName = "Sales and orders")
package com.pms.finance.sales;

import org.springframework.modulith.ApplicationModule;
