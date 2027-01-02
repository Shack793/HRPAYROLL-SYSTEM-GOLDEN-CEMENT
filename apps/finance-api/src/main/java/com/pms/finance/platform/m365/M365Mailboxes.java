package com.pms.finance.platform.m365;

import com.pms.finance.platform.security.Roles;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * The company's shared Microsoft 365 mailboxes and what the PMS sends from each: Accounts (invoices, receipts,
 * statements, reminders, supplier payment advice), Sales (order e-mails), HR (HR notices) and PMS notices (to staff).
 */
@Component
public class M365Mailboxes {

    /** A shared mailbox: its key in the PMS, its address, the name people see, and who may open it in My MailBox. */
    public record Shared(String key, String address, String name, Set<String> roles) {
    }

    /** Sent from Sales: everything about an order, a registration or a truck. */
    static final Set<String> SALES_TYPES = Set.of("order", "retailer_order", "registration", "application", "sales",
            "weighbridge_ticket", "fleet_vehicle", "fleet_driver");
    /** Sent from Accounts: money. */
    static final Set<String> ACCOUNTS_TYPES = Set.of("invoice", "receipt", "payment_notice", "customer", "retailer_billing",
            "allocation_batch", "credit_note", "statement", "wallet", "remittance", "collection");

    private final Shared accounts;
    private final Shared sales;
    private final Shared hr;
    private final String notices;

    public M365Mailboxes(@Value("${m365.mailboxes.accounts:accounts@goldencementghana.com}") String accounts,
            @Value("${m365.mailboxes.sales:sales@goldencementghana.com}") String sales,
            @Value("${m365.mailboxes.hr:hr@goldencementghana.com}") String hr,
            @Value("${m365.mailboxes.notices:no-reply@goldencementghana.com}") String notices) {
        this.accounts = new Shared("accounts", lower(accounts), "Accounts",
                Set.of(Roles.FINANCE_MANAGER, Roles.FINANCE_OFFICER, Roles.CASHIER, Roles.CREDIT_CONTROLLER, Roles.FINANCE_SUPERVISOR));
        this.sales = new Shared("sales", lower(sales), "Sales", Set.of(Roles.SALES_MANAGER, Roles.SALES_OFFICER));
        this.hr = new Shared("hr", lower(hr), "HR", Set.of(Roles.HR_MANAGER, Roles.HR_OFFICER, Roles.HR_ADMIN));
        this.notices = lower(notices);
    }

    private static String lower(String s) {
        return s == null ? "" : s.trim().toLowerCase(Locale.ROOT);
    }

    public Shared accounts() {
        return accounts;
    }

    public Shared sales() {
        return sales;
    }

    public Shared hr() {
        return hr;
    }

    /** Where notices to staff come from (approvals waiting, eMeet invitations). */
    public String notices() {
        return notices;
    }

    public List<Shared> shared() {
        return List.of(accounts, sales, hr);
    }

    /**
     * Which mailbox a system e-mail goes out from. Staff (an address on the company's 365 domain) get notices from the
     * PMS notices mailbox; customers and suppliers get money from Accounts and orders from Sales, so their replies land
     * with the right team.
     */
    public String senderFor(String recipient, String relatedType, String template, String companyDomain) {
        String to = lower(recipient);
        String type = lower(relatedType);
        if ("proforma".equals(lower(template)) || ACCOUNTS_TYPES.contains(type)) {
            return internal(to, companyDomain) && !ACCOUNTS_TYPES.contains(type) ? notices : accounts.address();
        }
        if (internal(to, companyDomain)) {
            return notices;
        }
        if (SALES_TYPES.contains(type)) {
            return sales.address();
        }
        return accounts.address();
    }

    private static boolean internal(String to, String domain) {
        String d = lower(domain);
        return !d.isBlank() && (to.endsWith("@" + d) || to.endsWith("." + d));
    }
}
