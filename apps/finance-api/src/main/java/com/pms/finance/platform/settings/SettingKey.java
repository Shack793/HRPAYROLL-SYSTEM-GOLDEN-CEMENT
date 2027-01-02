package com.pms.finance.platform.settings;

import java.util.List;

/**
 * Business settings finance can change at runtime (Settings screen). Each has a type, a default and
 * a group. Every change is written to the audit trail.
 */
public enum SettingKey {
    COMPANY_NAME("company", "Company name", Type.TEXT, "Golden Cement Ghana Ltd.", "Printed on every document, under the logo."),
    COMPANY_TIN("company", "Company TIN", Type.TEXT, "", "GRA taxpayer identification number."),
    COMPANY_VAT_NUMBER("company", "VAT registration number", Type.TEXT, "", "Printed on tax invoices."),
    COMPANY_ADDRESS("company", "Address", Type.TEXT, "Accra, Ghana", "Printed on every document."),
    COMPANY_PHONE("company", "Phone", Type.TEXT, "", ""),
    COMPANY_EMAIL("company", "E-mail", Type.TEXT, "", "Reply-to address for statements and reminders."),
    COMPANY_BANK_DETAILS("company", "Bank details for payment", Type.TEXT, "", "Printed at the foot of invoices, and shown to distributors when they top up their wallet by bank."),
    COMPANY_MOMO_DETAILS("company", "Mobile money number for payment", Type.TEXT, "", "The MoMo number or merchant ID and name distributors pay into. Shown when they top up their wallet by mobile money."),

    BILLING_START_DATE("billing", "Billing start date", Type.DATE, "", "Billable items before this date are never invoiced."),
    BILLING_DEFAULT_POLICY("billing", "Default billing policy", Type.CHOICE, "ORDER_ELSE_DAILY",
            "For new account customers.", List.of("PER_DELIVERY", "PER_ORDER", "ORDER_ELSE_DAILY", "DAILY", "WEEKLY", "MONTHLY")),
    BILLING_DEFAULT_TERMS_DAYS("billing", "Default payment terms (days)", Type.INTEGER, "30", ""),
    BILLING_AUTO_ISSUE_CASH_PREPAID("billing", "Invoice cash and prepaid deliveries at once", Type.BOOLEAN, "true",
            "Cash and prepaid customers are invoiced the moment a delivery is reported."),

    CREDIT_AUTO_HOLD_OVERDUE_DAYS("credit", "Hold accounts overdue by more than (days)", Type.INTEGER, "45",
            "0 turns automatic holds off."),
    CREDIT_RESERVATION_TTL_HOURS("credit", "Credit reservation lifetime (hours)", Type.INTEGER, "24", ""),
    WALLET_LOW_BALANCE("credit", "Prepaid low-balance alert (GHS)", Type.DECIMAL, "20000.00", ""),
    ALLOCATION_DIFFERENCE_TOLERANCE("credit", "Small differences the allocation desk offers to write off (GHS)", Type.DECIMAL, "5.00",
            "A balance this small left on an invoice after applying credit can be written off (still approved in Approvals)."),
    ALLOCATION_NOTIFY_DISTRIBUTOR("credit", "Send the distributor a remittance advice when credit is applied", Type.BOOLEAN, "true",
            "By e-mail and SMS, with the PDF in their portal."),

    TAX_WHT_GOODS_RATE("tax", "Withholding tax on goods (%)", Type.DECIMAL, "3.00", "Deducted by customers who are withholding agents."),
    TAX_WHT_SERVICES_RATE("tax", "Withholding tax on services (%)", Type.DECIMAL, "7.50", ""),
    TAX_WHT_WORKS_RATE("tax", "Withholding tax on works (%)", Type.DECIMAL, "5.00", ""),
    TAX_WHT_NON_RESIDENT_RATE("tax", "Withholding tax on non-resident services (%)", Type.DECIMAL, "20.00",
            "Imported goods from non-resident suppliers bear none."),
    TAX_VAT_WITHHOLDING_RATE("tax", "VAT withholding rate (%)", Type.DECIMAL, "7.00",
            "Applied to the taxable value by GRA-appointed VAT withholding agents."),
    TAX_DEFAULT_CODE("tax", "Default tax code", Type.TEXT, "STD", "Standard rate under the VAT Act 2025 (Act 1151)."),

    PAYABLES_PRICE_TOLERANCE("payables", "Bill price may differ from the received cost by (%)", Type.DECIMAL, "1.00",
            "A bill outside this, or billing more than was received, is held until it is resolved."),

    COLLECTIONS_REMINDERS_ENABLED("collections", "Send payment reminders", Type.BOOLEAN, "true", ""),
    COLLECTIONS_STATEMENTS_ENABLED("collections", "E-mail customer statements", Type.BOOLEAN, "true",
            "Daily, weekly or monthly, as each customer's statement setting says."),
    NOTIFY_EMAIL_ENABLED("notifications", "Send e-mail", Type.BOOLEAN, "false", "Off: messages are kept in the outbox."),
    NOTIFY_SMS_ENABLED("notifications", "Send SMS", Type.BOOLEAN, "false", "Off: messages are kept in the outbox."),
    NOTIFY_SMS_SENDER_ID("notifications", "SMS sender ID", Type.TEXT, "CEMENTCO", ""),

    COSTING_POST_COGS("costing", "Post cost of sales when invoicing", Type.BOOLEAN, "true",
            "Uses the period's standard cost per tonne."),
    EVAT_ENABLED("tax", "Sign invoices through GRA E-VAT", Type.BOOLEAN, "false", "Needs GRA E-VAT credentials."),

    SALES_PRICE_HOLD_DAYS("sales", "An order's price holds for (days)", Type.INTEGER, "7",
            "After this the order is repriced and the sales manager approves it again."),
    SALES_AUTO_APPROVE_OWN_ORDERS("sales", "Approve a distributor's own orders automatically", Type.BOOLEAN, "false",
            "Off: every order waits for the sales manager. On: a distributor's own order at list prices, within the credit limit and with nothing overdue or on hold is approved by the system."),
    SALES_APPROVAL_HOURS("sales", "Approve orders within (hours)", Type.INTEGER, "2",
            "Orders waiting longer are marked late in the approval queue."),
    SALES_DELIVERY_AUTO_INVOICE_HOURS("sales", "Invoice an unconfirmed company delivery after (hours)", Type.INTEGER, "48",
            "A Golden Cement truck's load is invoiced when the distributor confirms the delivery, or this many hours after the driver records it."),
    SALES_TRUCK_DAY_SPREAD("sales", "Trucks on one order come within (days)", Type.INTEGER, "7",
            "Each truck can have its own collection day, up to this many days after the first truck's."),
    SALES_TRUCK_MIN_BAGS("sales", "Fewest bags on a truck", Type.INTEGER, "800", "Smaller orders are refused."),
    SALES_TRUCK_MAX_BAGS("sales", "Most bags on a truck", Type.INTEGER, "1000", "Bigger orders are shared evenly over two or more trucks."),
    SALES_TANKER_SMALL_TONNES("sales", "Small bulk tanker (t)", Type.DECIMAL, "30.000", ""),
    SALES_TANKER_LARGE_TONNES("sales", "Large bulk tanker (t)", Type.DECIMAL, "50.000", ""),
    SALES_LOADING_POINTS("sales", "Truck loading points", Type.INTEGER, "4", "Bagged loading points in the tunnel."),
    SALES_TRUCKS_PER_POINT("sales", "Trucks per loading point a day", Type.INTEGER, "14", "Used to warn when a day is full."),
    SALES_WEIGHT_TOLERANCE("sales", "Weight tolerance at dispatch (%)", Type.DECIMAL, "0.50",
            "A truck whose net weight differs more from the bags loaded is held for a supervisor."),
    SALES_AUTO_DELIVERED_DAYS("sales", "Mark delivered after (days)", Type.INTEGER, "3",
            "When the distributor hasn't confirmed receipt."),
    SALES_WEIGHBRIDGE_DISPATCH("sales", "Trucks leave and are billed at the weighbridge", Type.BOOLEAN, "true",
            "On: loading is automatic. Each truck is marked loaded, dispatched and billed when the weighbridge weighs it out. "
                    + "Off: the sales officer marks orders loaded, and trucks leave at the slip's weight (before the weighbridge is in use)."),

    OPS_TARE_TOLERANCE_KG("operations", "Company truck empty-weight tolerance (kg)", Type.DECIMAL, "100",
            "A company truck whose empty weight differs from its stored one by more than this is flagged: material may still be on board."),
    OPS_GROSS_TOLERANCE_KG("operations", "Typed loaded weight may differ from the expected by (kg)", Type.DECIMAL, "100",
            "Manual entry at the exit bridge. Further from the empty weight plus the load needs a reason, and the supervisor reviews it. The truck still leaves."),
    OPS_TARE_CHECK_KG("operations", "Flag an empty weight off the truck's usual by more than (kg)", Type.DECIMAL, "500",
            "Compared with the middle of the truck's recent empty weights. Shown at the weighbridge and the gate; it never stops the truck."),
    OPS_ENTRY_SCALES("operations", "Entry weighbridge (scale names)", Type.TEXT, "",
            "As the weighbridge software names the scale, separated by commas. Empty: a scale named with ENTRY or IN."),
    OPS_EXIT_SCALES("operations", "Exit weighbridge (scale names)", Type.TEXT, "",
            "As the weighbridge software names the scale, separated by commas. Empty: a scale named with EXIT or OUT."),
    OPS_WAYBILL_TOLERANCE("operations", "Report waybill differences above (%)", Type.DECIMAL, "0.50",
            "Stock always follows the weighbridge net weight; larger differences from the supplier's waybill are reported."),
    OPS_SUPPLIER_APPOINTMENTS_REQUIRED("operations", "Supplier deliveries require a PO-linked appointment", Type.BOOLEAN, "true",
            "Gate entry and external supplier stock receipts require a scheduled inbound appointment. Company collection trips keep their existing appointments."),
    OPS_SUPPLIER_TICKET_HOURS("operations", "Alert when a supplier truck stays on site over (hours)", Type.INTEGER, "4",
            "Counted from its first weighing."),
    OPS_TRIP_TICKET_HOURS("operations", "Alert when a company truck trip stays open over (hours)", Type.INTEGER, "24",
            "Counted from its departure weighing."),
    OPS_DOCUMENT_WARNING_DAYS("operations", "Warn before truck papers and driving licences expire (days)", Type.INTEGER, "30", ""),

    FLEET_ROUTE_APPROVAL("fleet", "Trucks leave only on an approved route", Type.BOOLEAN, "true",
            "On: a pickup or errand can't be let out until its route is approved. Deliveries that leave on their loading slip "
                    + "are flagged instead. Off: routes are still proposed and approved, but trucks may leave without one."),
    FLEET_OFF_ROUTE_METRES("fleet", "Alert when a truck strays from its route by more than (m)", Type.INTEGER, "800",
            "Measured from the approved route to the truck's last reported position."),
    FLEET_SIGNAL_MINUTES("fleet", "Alert when a truck on a trip sends no location for (minutes)", Type.INTEGER, "10",
            "The driver's phone sends the truck's position while the trip page is open."),

    SUPPLY_TOLERANCE("supply", "Accept a bulk discharge within (% of the expected tonnes)", Type.DECIMAL, "0.50",
            "A bigger difference between what arrived and what was expected needs the operations supervisor's sign-off."),

    CORRESPONDENCE_CATEGORIES("correspondence", "Letter categories", Type.TEXT, "Administrative, Financial, Operational, Legal",
            "Comma-separated categories offered when a letter is recorded."),
    CORRESPONDENCE_OUTGOING_REQUIRES_APPROVAL("correspondence", "Outgoing letters need the general manager's approval", Type.BOOLEAN, "true",
            "On: the secretary submits each outgoing letter for approval before it can be dispatched. Off: the secretary dispatches it directly."),
    CORRESPONDENCE_OVERDUE_DAYS("correspondence", "Remind about letters overdue by (days)", Type.INTEGER, "1",
            "Routed letters past their due date are reminded to the recipient and the secretary."),

    SECURITY_DORMANT_DAYS("security", "Suspend staff who haven't signed in for (days)", Type.INTEGER, "60",
            "0 turns this off. Counted from the first check; customer logins are not affected."),
    SECURITY_ALERT_EMAIL("security", "Send security alerts to", Type.TEXT, "",
            "Empty: every system administrator with an e-mail address.");

    public enum Type { TEXT, INTEGER, DECIMAL, BOOLEAN, DATE, CHOICE }

    private final String group;
    private final String label;
    private final Type type;
    private final String defaultValue;
    private final String description;
    private final List<String> choices;

    SettingKey(String group, String label, Type type, String defaultValue, String description) {
        this(group, label, type, defaultValue, description, List.of());
    }

    SettingKey(String group, String label, Type type, String defaultValue, String description, List<String> choices) {
        this.group = group;
        this.label = label;
        this.type = type;
        this.defaultValue = defaultValue;
        this.description = description;
        this.choices = choices;
    }

    public String key() {
        return name().toLowerCase().replace('_', '.');
    }

    public String group() {
        return group;
    }

    public String label() {
        return label;
    }

    public Type type() {
        return type;
    }

    public String defaultValue() {
        return defaultValue;
    }

    public String description() {
        return description;
    }

    public List<String> choices() {
        return choices;
    }
}
