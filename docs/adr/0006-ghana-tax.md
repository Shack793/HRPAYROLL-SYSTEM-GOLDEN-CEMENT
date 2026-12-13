# 6. Ghana VAT, levies and withholding

Status: accepted · 2026-11

## Decision
Tax codes are data (each a list of components with a rate and whether it compounds), worked out by `TaxCalculator`:
- `STD` (from 1 January 2026, VAT Act 2025, Act 1151): VAT 15%, NHIL 2.5%, GETFund 2.5%, all on the same base, 20% in total; the COVID-19 levy no longer applies.
- `STD_2025`: the earlier cascaded rule (levies first, VAT on top, 21.9%), kept inactive for reference and for any pre-2026 balances brought over.
- `ZERO` and `EXEMPT`.
Withholding tax deducted by customers (goods 3%, services 7.5%, works 5%, non-resident 20%) and VAT withheld by appointed agents (7%) are captured on receipts with their certificate numbers, and settle the invoice in full. Withholding rates are settings, so a Budget statement change needs no release.
Invoices are signed through the GRA E-VAT interface when `evat.enabled` is on; until real credentials are issued the gateway runs in sandbox mode.

## Consequences
A VAT or levy change is a new tax code (a migration or an admin insert) and a switch of the `tax.default.code` setting and product tax codes, not a code change. Issued documents keep the tax they were issued with. The VAT, NHIL and GETFund return is produced from posted documents (`/reports/vat-return`).
