# Data protection and records

What Golden Cement Ghana Ltd. must do, outside the code, before and after go-live. Have the company's legal adviser
confirm each point; the system supports them but can't do them.

## Data Protection Act, 2012 (Act 843)

| | Step | Notes |
|---|---|---|
| ☐ | Register Golden Cement Ghana Ltd. as a data controller with the Data Protection Commission | Renew as the Commission requires. Keep the certificate with the system's records. |
| ☐ | Name a data protection supervisor | Answers requests from customers and staff about their data; signs off this page. |
| ☐ | Review the privacy notice | The app serves it at `/privacy` (linked from the portal, account links, document checks and sign-in). Source: `apps/finance-web/src/app/privacy/page.tsx`. Confirm the wording and the retention periods below. |
| ☐ | Agreements with processors | Hosting, e-mail and SMS providers, mobile money and banks: written terms that they protect the data and use it only for us. |
| ☐ | Requests from people | Process for "what do you hold about me" and corrections: the supervisor collects it from the system (customer record, portal users in Manage Staff, audit trail). |

## What the system keeps, and for how long

| Data | Where | Kept | Removal |
|---|---|---|---|
| Invoices, receipts, credit notes, statements (PDF and records) | finance database, documents store | As long as tax and company law require financial records to be kept (confirm with the tax adviser; the Revenue Administration Act, 2016 (Act 915) sets the period for tax records) | After the period, with the finance manager's sign-off |
| Ledger and audit trail | finance database | Same as above | Same |
| Customer contacts | finance database | While the customer is active, then the record retention period | Correct or remove on request when no longer needed for the accounts |
| Sign-in events | Keycloak | 90 days | Automatic |
| Staff and portal accounts | Keycloak | While employed or while the customer uses the portal | Manage Staff → Delete (the audit trail keeps who did what) |
| Backups | backup storage | 35 days locally; off-site per the retention above | Automatic expiry with object lock |

Set the off-site bucket's object-lock retention to match the financial-records period once it is confirmed.

## Cybersecurity Act, 2020 (Act 1038)

- Ask the Cyber Security Authority whether the plant's systems are, or will be, designated critical
  information infrastructure. If they are, the Act brings duties such as registering, meeting the
  Authority's directives, audits and reporting incidents within set times; add those times to
  [runbook.md](runbook.md).

## Reviews

- **Quarterly access review:** Manage Staff → *Access review* (CSV). The finance manager checks that
  everyone listed still needs their roles, and the system administrator removes what isn't needed. File
  the signed CSV.
- **Yearly:** review this page, the privacy notice and the processor agreements.
