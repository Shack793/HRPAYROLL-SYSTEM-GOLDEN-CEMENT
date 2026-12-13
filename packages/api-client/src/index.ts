/**
 * Typed client for the Finance & Billing API. Types are generated from contracts/openapi.json
 * (`npm run api:generate`), so a backend change that breaks a screen fails the type check.
 *
 * In the browser the client talks to the web app's BFF at /api/bff, which adds the user's token;
 * other modules' services can point baseUrl at the API itself and pass their own bearer token.
 */
import createClient from "openapi-fetch";
import type { components, paths } from "./schema";

export type { components, paths };
export type Schemas = components["schemas"];

export function createFinanceClient(baseUrl = "/api/bff", headers?: Record<string, string>) {
  return createClient<paths>({ baseUrl, headers });
}

/** An RFC 9457 problem as the API returns it. */
export type Problem = {
  type?: string;
  title?: string;
  status?: number;
  detail?: string;
  code?: string;
  fields?: Record<string, string>;
  details?: Record<string, unknown>;
};

export type Page<T> = { items: T[]; page: number; size: number; total: number };

export type Me = Schemas["Me"];
export type CustomerView = Schemas["CustomerView"];
export type InvoiceRow = Schemas["InvoiceRow"];
export type InvoiceList = Schemas["InvoiceList"];
export type InvoiceDetail = Schemas["InvoiceDetail"];
export type Receipt = Schemas["Receipt"];
export type ReceiptList = Schemas["ReceiptList"];
export type ItemView = Schemas["ItemView"];
export type RunPreview = Schemas["RunPreview"];
export type RunResult = Schemas["RunResult"];
export type RunSummary = Schemas["RunSummary"];
export type RequestView = Schemas["RequestView"];
export type PolicyView = Schemas["PolicyView"];
export type Account = Schemas["Account"];
export type Period = Schemas["Period"];
export type Checklist = Schemas["Checklist"];
export type TrialBalance = Schemas["TrialBalance"];
export type EntrySummary = Schemas["EntrySummary"];
export type EntryDetail = Schemas["EntryDetail"];
export type AccountActivity = Schemas["AccountActivity"];
export type ManualJournal = Schemas["ManualJournal"];
export type FxRate = Schemas["FxRate"];
export type Product = Schemas["Product"];
export type PriceList = Schemas["PriceList"];
export type PriceListDetail = Schemas["PriceListDetail"];
export type TaxCode = Schemas["TaxCode"];
export type SettingView = Schemas["SettingView"];
export type AuditEntry = Schemas["AuditEntry"];
export type Statement = Schemas["Statement"];
export type CreditDecision = Schemas["CreditDecision"];
export type Report = Schemas["Report"];
export type Definition = Schemas["Definition"];
export type Ticket = Schemas["Ticket"];
