# Finance & Billing: Presentation Brief and Q&A

Brief presenter pack for the Golden Cement 3-in-1 system. Finance is one of three modules sharing one sign-in: HR & Payroll, **Finance & Billing**, and Plant Operations.

## One-line pitch

**"Finance bills every delivery that crosses the weighbridge, collects and allocates the money, controls credit before dispatch, pays suppliers, and keeps a trustworthy ledger."**

---

## 1. What the finance module does

It turns a physical delivery into cash and records:

1. **Order** - distributor or sales officer places an order; a pro-forma is issued.
2. **Payment notice** - the distributor reports a bank/MoMo payment.
3. **Cashier verification** - the cashier checks the statement and posts a real receipt.
4. **Approval** - the sales manager approves the order.
5. **Loading and dispatch** - loading slips are issued; trucks are weighed and dispatched.
6. **Invoice** - dispatch creates billable facts and the final invoice.
7. **Receipt and ledger** - payments are allocated to invoices and posted to the ledger.
8. **Reports** - management and statutory reports are produced.

**Core value:** one connected path from weighbridge to invoice to cash to ledger, with controls at every money-moving step.

---

## 2. Main modules

| Module | What it does / problem it solves |
|---|---|
| **Overview / Command Centre** | Live view of billed, collected, owed, and dispatched. Updates in real time. |
| **Sales** | Orders, distributors, sales team, daily sales, claims, applications, approvals, sales plan, intelligence. |
| **Billing** | Unbilled deliveries, billing run wizard (scope, preview, drafts, issue), invoices, credit notes, write-offs, refunds, corrections. |
| **Receivables** | Receipts (all Ghana payment methods), cash allocation, customer 360, payment notices, statements and reminders. |
| **Credit Control** | Credit desk, account holds, overrides, limit checks, and reservations before dispatch. |
| **Prepaid Wallets** | Customer prepaid balances with low-balance alerts. |
| **Collections** | Worklist and reminders for overdue accounts. |
| **Banking** | Bank and mobile-money reconciliation. |
| **Payables** | Suppliers (including foreign currency), bills with three-way match against goods received, payment runs with WHT. |
| **Accounting / Ledger** | Chart of accounts, journals, manual journals, trial balance, month close, exchange rates. |
| **Costing** | Production cost per tonne and margins. |
| **Budgets** | Budget against actual. |
| **Plant / Weighbridge** | Appointments, weighbridge tickets, warehouse, production, fleet, approvals. |
| **Reporting / Executive** | 14 reports with Excel/CSV export, PMS ledger export, executive cockpit, board view and PDF packs. |
| **Administration** | Price lists with approval, tax codes, settings, messages sent, role matrix, hash-chained audit trail. |
| **Customer Portal** | Distributors place orders, report payments, view invoices and confirm delivery - only their own account. |

---

## 3. Roles at a glance

| Role | Main job |
|---|---|
| **Finance officer** | Billing runs, receipts, banking, payables, manual journals, correction requests |
| **Cashier** | Records receipts and allocates cash after checking the statement |
| **Credit controller** | Credit desk, holds, overrides, collections, small limit changes |
| **Finance supervisor** | Approves credit notes, refunds, journals; closes months |
| **Finance manager** | Everything above, approval rules, budgets, write-offs, period reopen |
| **Auditor** | Read-only, audit trail and exports |
| **Executive** | Chairman cockpit, insights, cash scenarios, board view and PDF packs |
| **System administrator** | Settings, chart of accounts, approval rules |
| **Sales manager / officer** | Approves orders / follows assigned distributors |
| **Distributor (portal)** | Own orders, payments, invoices only |
| **Plant roles** | Weighbridge, warehouse, production, fleet, appointments, operations approval |

---

## 4. Controls that make it trustworthy

- **Maker-checker approvals** for every money-moving change: credit notes, write-offs, refunds, limit increases, overrides, manual journals, supplier bills, payment runs, price changes, budgets, receipt reversals, period reopen. Amount bands depend on role.
- **No double billing** - each delivery note is unique; repeated calls return the original result.
- **Idempotency** - every external write uses an idempotency key, so a timeout and retry does not post twice.
- **Ledger integrity in the database** - the database refuses an unbalanced or edited entry.
- **Hash-chained audit trail** - every action is recorded; auditors get read-only access.
- **Role-based access + Keycloak SSO** - permissions come from `/me`; tokens stay server-side behind a BFF.
- **Customer isolation** - a portal distributor sees only their own orders, invoices, and payments.

---

## 5. Possible questions and answers

**Q: What is the finance module in one sentence?**
A: It bills every cement delivery, collects and allocates payments, controls credit, pays suppliers, and keeps the general ledger and management reports.

**Q: How does a delivery become an invoice?**
A: The weighbridge/dispatch sends a billable event. Finance prices it, checks the customer type, and either invoices immediately (cash/prepaid) or queues it for the next billing run (account customers).

**Q: How do you prevent billing the same delivery twice?**
A: The delivery source reference is unique and the billing run is transactional, so a repeated or concurrent run cannot bill the same delivery twice.

**Q: What happens when a distributor says they have paid?**
A: That creates a **payment notice only**. A cashier must check the bank/MoMo statement, then "Verify & post receipt". No receipt or funds are posted before that check.

**Q: Can a distributor verify their own payment?**
A: No. Distributor and sales accounts cannot verify money; only a cashier with the receipt permission can.

**Q: What if the payment is not found on the statement?**
A: The cashier marks it Not Found with a reason, the notice is preserved, and the distributor is notified. No money is credited. It can be rechecked later.

**Q: How does credit control stop over-selling?**
A: Before releasing a load on credit, the system checks the customer's limit, overdue status, and holds. It can reserve the amount so two trucks cannot both use the last of the limit.

**Q: Can the credit limit be overridden?**
A: Yes, by an authorised credit controller, and the override is recorded. A credit override cannot replace required prepayment.

**Q: How is ledger accuracy guaranteed?**
A: The database enforces double-entry rules and refuses unbalanced or edited entries. Period close and audit controls add a second layer.

**Q: How are approvals controlled?**
A: Every sensitive action goes through maker-checker approval with amount bands per role. The approver cannot be the maker where separation is required.

**Q: Who can see salaries, payments, or customer data?**
A: Only the role granted that task permission. Auditors are read-only; distributors see only their own account; a customer cannot see another customer's data.

**Q: Does it handle Ghana-specific requirements?**
A: Yes - Ghana cedi amounts, VAT and withholding tax (WHT/VAT withholding certificates), and Ghana payment methods: cash, bank transfer, cheque, MTN MoMo, Telecel Cash, AT Money, and card.

**Q: Does it connect to the weighbridge and plant?**
A: Yes. Cement tickets are matched by an explicit loading-slip reference, and raw-material receipts do not enter sales billing. Plant roles record weighbridge, warehouse, production, and fleet activity.

**Q: Is it one big system or separate modules?**
A: Finance is a modular monolith: one deployable with clear module boundaries and one schema per module. It integrates with HR and Plant through documented APIs and events, not by sharing databases.

**Q: What reports are available?**
A: 14 management and statutory reports, trial balance, budgets vs actual, costing and margins, executive cockpit, plus Excel/CSV and PMS ledger export.

**Q: What is not connected yet?**
A: Live bank/MoMo statement feeds, the weighbridge vendor/scale connection, GRA E-VAT credentials, and SMS/SMTP sending depend on commissioning. Invoices are clearly marked sandbox until E-VAT is configured.

**Q: How do you know the numbers can be trusted?**
A: Unique delivery references, idempotent writes, database-enforced balanced entries, maker-checker approvals, and a hash-chained audit trail. Every money-moving action is attributable.

**Q: Can it run offline or on-premises?**
A: It runs as a Docker stack on the server, behind Keycloak and nginx. The test environment is isolated from production.

**Q: What is the biggest benefit for management?**
A: Fewer billing and payment errors, controlled credit, faster collection, and a single auditable record from dispatch to ledger.

---

## 6. Suggested demo path (5-7 minutes)

1. **Overview** - show billed, collected, owed, dispatched.
2. **Billing -> Unbilled / Billing Runs** - show a draft run and preview.
3. **Invoices** - open one invoice.
4. **Payment Notices** - show a notice and the cashier verify/post step.
5. **Receipts / Allocation** - show money allocated to an invoice.
6. **Credit** - show a limit check or hold.
7. **Reports** - open one report and export.
8. **Audit** - show one recorded action.

**Do not:** process a real payroll or live invoice as a shortcut; use synthetic demo data. Do not claim a live bank, scale, or E-VAT connection unless it has been commissioned.
