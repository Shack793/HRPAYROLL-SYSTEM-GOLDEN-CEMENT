package com.pms.finance.approvals;

import java.util.List;

/** The actions that go through approval. */
public final class ActionTypes {

    public static final String CREDIT_NOTE = "CREDIT_NOTE";
    public static final String WRITE_OFF = "WRITE_OFF";
    public static final String REFUND = "REFUND";
    public static final String RECEIPT_REVERSAL = "RECEIPT_REVERSAL";
    public static final String MANUAL_JOURNAL = "MANUAL_JOURNAL";
    public static final String PERIOD_REOPEN = "PERIOD_REOPEN";
    public static final String CREDIT_OVERRIDE = "CREDIT_OVERRIDE";
    public static final String CREDIT_LIMIT_CHANGE = "CREDIT_LIMIT_CHANGE";
    /** Taking back credit that was applied to invoices on an earlier day (the same day, the desk undoes it directly). */
    public static final String CREDIT_UNAPPLY = "CREDIT_UNAPPLY";
    public static final String PRICE_LIST = "PRICE_LIST";
    public static final String SUPPLIER_BILL = "SUPPLIER_BILL";
    public static final String PAYMENT_RUN = "PAYMENT_RUN";
    /** Paying a supplier before their bill. */
    public static final String SUPPLIER_ADVANCE = "SUPPLIER_ADVANCE";
    /** A supplier's credit note against a posted bill. */
    public static final String SUPPLIER_DEBIT_NOTE = "SUPPLIER_DEBIT_NOTE";
    public static final String BUDGET = "BUDGET";
    /** Giving someone the finance manager or system administrator role (staff module). */
    public static final String STAFF_ROLE_GRANT = "STAFF_ROLE_GRANT";
    /** A customer opened in finance: the sales manager reviews, the finance manager approves. */
    public static final String CUSTOMER_ACTIVATION = "CUSTOMER_ACTIVATION";
    /** A distributor account opened from an application the sales manager approved: the finance manager approves. */
    public static final String DISTRIBUTOR_ACTIVATION = "DISTRIBUTOR_ACTIVATION";
    /** A special price or discount on an order: the sales manager reviews, the finance manager approves. */
    public static final String SPECIAL_PRICE = "SPECIAL_PRICE";
    /** A special price the sales manager asked for themselves: the finance manager approves. */
    public static final String SPECIAL_PRICE_BY_MANAGER = "SPECIAL_PRICE_BY_MANAGER";
    public static final String STOCK_ADJUSTMENT = "STOCK_ADJUSTMENT";
    public static final String STOCK_COUNT = "STOCK_COUNT";
    public static final String RAW_MATERIAL_DUMPING = "RAW_MATERIAL_DUMPING";

    /** Releasing a credit or overdue hold: asked with a reason, the finance manager or general manager approves. */
    public static final String CREDIT_HOLD_RELEASE = "CREDIT_HOLD_RELEASE";
    /** A reconciled bank statement, for the finance manager's review. */
    public static final String BANK_RECONCILIATION = "BANK_RECONCILIATION";
    /** A change to a supplier's bank account or mobile money number: approved by someone other than who made it. */
    public static final String SUPPLIER_BANK_CHANGE = "SUPPLIER_BANK_CHANGE";

    public static final List<String> ALL = List.of(CREDIT_NOTE, WRITE_OFF, REFUND, RECEIPT_REVERSAL, MANUAL_JOURNAL,
            PERIOD_REOPEN, CREDIT_OVERRIDE, CREDIT_LIMIT_CHANGE, CREDIT_UNAPPLY, PRICE_LIST, SUPPLIER_BILL, PAYMENT_RUN, SUPPLIER_ADVANCE, SUPPLIER_DEBIT_NOTE, BUDGET, STAFF_ROLE_GRANT,
            CUSTOMER_ACTIVATION, DISTRIBUTOR_ACTIVATION, SPECIAL_PRICE, SPECIAL_PRICE_BY_MANAGER, CREDIT_HOLD_RELEASE, BANK_RECONCILIATION, SUPPLIER_BANK_CHANGE,
            STOCK_ADJUSTMENT, STOCK_COUNT, RAW_MATERIAL_DUMPING);

    private ActionTypes() {
    }
}
