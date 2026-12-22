package com.pms.finance.ledger;

/**
 * Roles accounts play in posting rules. Modules post to a purpose; the chart of accounts says which
 * account code carries it, so finance can renumber accounts without code changes.
 */
public final class AccountPurpose {

    // assets
    public static final String CASH = "cash";
    public static final String BANK = "bank";
    public static final String BANK_USD = "bank_usd";
    public static final String MOMO_MTN = "momo_mtn";
    public static final String MOMO_TELECEL = "momo_telecel";
    public static final String MOMO_AT = "momo_at";
    public static final String CARD_CLEARING = "card_clearing";
    public static final String CHEQUES_IN_HAND = "cheques_in_hand";
    public static final String RECEIVABLES = "receivables";
    public static final String WHT_RECEIVABLE = "wht_receivable";
    public static final String VAT_WITHHELD_RECEIVABLE = "vat_withheld_receivable";
    public static final String VAT_INPUT = "vat_input";
    public static final String NHIL_INPUT = "nhil_input";
    public static final String GETFUND_INPUT = "getfund_input";
    public static final String INVENTORY_RAW = "inventory_raw";
    public static final String INVENTORY_PACKAGING = "inventory_packaging";
    public static final String INVENTORY_FINISHED = "inventory_finished";
    public static final String SUPPLIER_ADVANCES = "supplier_advances";

    // liabilities
    public static final String PAYABLES = "payables";
    public static final String GRNI = "grni";
    public static final String CUSTOMER_DEPOSITS = "customer_deposits";
    public static final String REFUNDS_PAYABLE = "refunds_payable";
    public static final String VAT_OUTPUT = "vat_output";
    public static final String NHIL_OUTPUT = "nhil_output";
    public static final String GETFUND_OUTPUT = "getfund_output";
    public static final String COVID_OUTPUT = "covid_output";
    public static final String WHT_PAYABLE = "wht_payable";

    // equity
    public static final String RETAINED_EARNINGS = "retained_earnings";

    // income
    public static final String SALES_BAGGED = "sales_bagged";
    public static final String SALES_BULK = "sales_bulk";
    public static final String HAULAGE_INCOME = "haulage_income";
    public static final String OTHER_INCOME = "other_income";
    public static final String SALES_RETURNS = "sales_returns";
    /** Rebates earned on tonnage (contra revenue), kept apart from returns so they don't distort profit per bag. */
    public static final String VOLUME_REBATES = "volume_rebates";
    public static final String FX_GAIN = "fx_gain";

    // expenses
    public static final String COST_OF_SALES = "cost_of_sales";
    public static final String BAD_DEBT = "bad_debt";
    public static final String FX_LOSS = "fx_loss";
    public static final String BANK_CHARGES = "bank_charges";
    public static final String GENERAL_EXPENSE = "general_expense";
    /** Purchase price variance: bill price against the received cost. */
    public static final String PPV = "ppv";
    /** Demurrage and other abnormal import costs, kept out of the cost of stock. */
    public static final String DEMURRAGE = "demurrage";

    private AccountPurpose() {
    }
}
