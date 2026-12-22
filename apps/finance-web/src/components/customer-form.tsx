"use client";

import { isTin, TIN_HINT, tinError } from "@/lib/tin";
import type { CustomerView, PriceList } from "@pms/api-client";
import { Button, Dialog, Field, humanize, Input, NativeSelect, toNumber } from "@pms/ui";
import { useRouter } from "next/navigation";
import * as React from "react";
import { api, useAction, useApi } from "@/lib/api";
import { useCan } from "@/lib/me";
import { MoneyInput } from "./toolbar";

export const SEGMENTS = ["DISTRIBUTOR", "RETAILER", "CONTRACTOR", "INSTITUTION", "WALK_IN"];
/** Who the customer is, for tax. The price-list segment follows from it. */
export const CATEGORIES: { value: string; label: string }[] = [
  { value: "DISTRIBUTOR", label: "Distributor" }, { value: "WHOLESALER", label: "Wholesaler" }, { value: "RETAILER", label: "Retailer" },
  { value: "CONSTRUCTION", label: "Construction firm" }, { value: "REAL_ESTATE", label: "Real-estate developer" },
  { value: "FACTORY", label: "Factory" }, { value: "NGO", label: "NGO" }, { value: "GOVERNMENT", label: "Government agency" },
  { value: "INDIVIDUAL", label: "Individual" },
];
export const categoryLabel = (c?: string | null) => CATEGORIES.find((x) => x.value === c)?.label ?? humanize(c ?? "");
/** Only these withhold tax from Golden Cement. */
export const WHT_CATEGORIES = new Set(["CONSTRUCTION", "REAL_ESTATE", "FACTORY", "NGO", "GOVERNMENT"]);
export const TAX_CLASSES: { value: string; label: string }[] = [
  { value: "STANDARD", label: "Standard (VAT and levies)" }, { value: "EXEMPT", label: "Exempt" }, { value: "ZERO_RATED", label: "Zero-rated" },
];
const GPS = /^[A-Z]{2}-\d{3,4}-\d{4}$/;
export const REGIONS = [
  "Greater Accra", "Ashanti", "Western", "Western North", "Central", "Eastern", "Volta", "Oti", "Northern", "Savannah",
  "North East", "Upper East", "Upper West", "Bono", "Bono East", "Ahafo",
];
/**
 * Every cement truck is invoiced as it leaves, so this no longer says when a customer is invoiced: it says how often their
 * statement is e-mailed. The older per-order settings read as "Never".
 */
const STATEMENTS: { value: string; label: string }[] = [
  { value: "PER_DELIVERY", label: "Never" }, { value: "DAILY", label: "Daily" },
  { value: "WEEKLY", label: "Weekly, on Mondays" }, { value: "MONTHLY", label: "Monthly, on the 1st" },
];
const statementOf = (p?: string | null) => (p === "DAILY" || p === "WEEKLY" || p === "MONTHLY" ? p : "PER_DELIVERY");

type Form = {
  name: string; tin: string; category: string; tradeName: string; gpsAddress: string; taxClass: string; accountType: string; termsDays: string; creditLimit: string; billingPolicy: string;
  priceListId: string; vatRegistered: boolean; whtAgent: boolean; vatWithholdingAgent: boolean; email: string; phone: string;
  address: string; region: string; externalRef: string; walletLowThreshold: string; status: string;
};

const blank: Form = {
  name: "", tin: "", category: "DISTRIBUTOR", tradeName: "", gpsAddress: "", taxClass: "STANDARD", accountType: "ACCOUNT", termsDays: "30", creditLimit: "", billingPolicy: "MONTHLY",
  priceListId: "", vatRegistered: true, whtAgent: false, vatWithholdingAgent: false, email: "", phone: "+233 ", address: "", region: "Greater Accra",
  externalRef: "", walletLowThreshold: "20000.00", status: "ACTIVE",
};

/** Opens a customer account, or edits one. A credit limit is set here only when the account is opened; later changes go through approval. */
export function CustomerForm({ open, onClose, customer }: { open: boolean; onClose: () => void; customer?: CustomerView | null }) {
  const router = useRouter();
  const [f, setF] = React.useState<Form>(blank);
  const lists = useApi<PriceList[]>(open ? "/api/v1/pricing/price-lists" : null);
  const editing = !!customer;
  const pending = customer?.status === "PENDING";
  const can = useCan();
  // On an approved account, only the finance manager changes who withholds tax and the tax class.
  const taxLocked = editing && !pending && !can("TAX_EXEMPTION_MANAGE");

  React.useEffect(() => {
    if (!open) return;
    if (customer) {
      setF({
        name: customer.name ?? "", tin: customer.tin ?? "", category: customer.category ?? "DISTRIBUTOR", tradeName: customer.tradeName ?? "",
        gpsAddress: customer.gpsAddress ?? "", taxClass: customer.taxClass ?? "STANDARD", accountType: customer.accountType ?? "ACCOUNT",
        termsDays: String(customer.termsDays ?? 30), creditLimit: String(customer.creditLimit ?? ""), billingPolicy: statementOf(customer.billingPolicy),
        priceListId: customer.priceListId ?? "", vatRegistered: !!customer.vatRegistered, whtAgent: !!customer.whtAgent,
        vatWithholdingAgent: !!customer.vatWithholdingAgent, email: customer.email ?? "", phone: customer.phone ?? "", address: customer.address ?? "",
        region: customer.region ?? "", externalRef: customer.externalRef ?? "", walletLowThreshold: String(customer.walletLowThreshold ?? ""), status: customer.status ?? "ACTIVE",
      });
    } else setF(blank);
  }, [open, customer]);

  const set = <K extends keyof Form>(k: K) => (v: Form[K]) => setF((s) => ({ ...s, [k]: v }));
  const whtAllowed = WHT_CATEGORIES.has(f.category);
  const gpsError = f.gpsAddress.trim() && !GPS.test(f.gpsAddress.trim().toUpperCase()) ? "Like GA-123-4567" : undefined;
  const body = () => ({
    name: f.name.trim(), tin: f.tin.trim() || null, category: f.category, tradeName: f.tradeName.trim(), gpsAddress: f.gpsAddress.trim(),
    taxClass: f.taxClass, accountType: f.accountType, termsDays: f.accountType === "ACCOUNT" ? Number(f.termsDays) : 0,
    creditLimit: editing ? undefined : f.accountType === "ACCOUNT" ? toNumber(f.creditLimit).toFixed(2) : "0.00", billingPolicy: f.billingPolicy,
    priceListId: f.priceListId || null, vatRegistered: f.vatRegistered, whtAgent: whtAllowed && f.whtAgent, vatWithholdingAgent: f.vatWithholdingAgent,
    email: f.email.trim() || null, phone: f.phone.trim() === "+233" ? null : f.phone.trim() || null, address: f.address.trim() || null,
    region: f.region || null, externalRef: f.externalRef.trim() || null, walletLowThreshold: f.accountType === "PREPAID" ? toNumber(f.walletLowThreshold).toFixed(2) : null,
    status: editing && !pending ? f.status : undefined,
  });
  const save = useAction(() => editing
    ? api<CustomerView>(`/api/v1/customers/${customer!.id}`, { method: "PATCH", body: body() })
    : api<CustomerView>("/api/v1/customers", { body: body() }), {
    success: (c) => editing ? "Customer saved" : `${c.code} sent for approval: the sales manager and finance manager approve it`,
    invalidate: ["/api/v1/customers", "/api/v1/credit"],
    onSuccess: (c) => { onClose(); if (!editing) router.push(`/finance/customers/${c.id}`); },
  });

  const valid = f.name.trim().length >= 2 && (f.accountType !== "ACCOUNT" || editing || toNumber(f.creditLimit) >= 0) && (editing && !f.tin ? true : isTin(f.tin)) && !gpsError;

  return (
    <Dialog open={open} onOpenChange={(o) => !o && onClose()} className="max-w-2xl"
      title={editing ? `Edit ${customer?.name}` : "Open a customer account"}
      footer={<><Button onClick={onClose}>Cancel</Button><Button variant="primary" disabled={!valid} loading={save.isPending} onClick={() => save.mutate(undefined)}>{editing ? "Save" : "Send for approval"}</Button></>}>
      <div className="grid gap-4 sm:grid-cols-2">
        <Field label="Name" className="sm:col-span-2"><Input autoFocus value={f.name} onChange={(e) => set("name")(e.target.value)} placeholder="Registered business name" /></Field>
        <Field label="TIN" hint={f.tin ? undefined : TIN_HINT} error={tinError(f.tin)}>
          <Input placeholder="C0012345678" value={f.tin} onChange={(e) => set("tin")(e.target.value.toUpperCase())} className="font-mono" />
        </Field>
        <Field label="Category">
          <NativeSelect value={f.category} disabled={taxLocked && f.whtAgent} onChange={(e) => { const c = e.target.value; setF((s) => ({ ...s, category: c, whtAgent: WHT_CATEGORIES.has(c) ? s.whtAgent : false })); }}>
            {CATEGORIES.map((c) => <option key={c.value} value={c.value}>{c.label}</option>)}
          </NativeSelect>
        </Field>
        <Field label="Trading name" hint="If different from the registered name"><Input value={f.tradeName} onChange={(e) => set("tradeName")(e.target.value)} /></Field>
        <Field label="Account type">
          <NativeSelect value={f.accountType} onChange={(e) => set("accountType")(e.target.value)} disabled={editing}>
            <option value="ACCOUNT">On credit (account)</option><option value="PREPAID">Prepaid wallet</option><option value="CASH">Cash</option>
          </NativeSelect>
        </Field>
        {f.accountType === "ACCOUNT" ? (
          <>
            <Field label="Payment terms (days)"><Input type="number" min={0} max={365} value={f.termsDays} onChange={(e) => set("termsDays")(e.target.value)} /></Field>
            {!editing ? <Field label="Credit limit"><MoneyInput id="cf-limit" value={f.creditLimit} onChange={set("creditLimit")} /></Field> : null}
          </>
        ) : null}
        {f.accountType === "PREPAID" ? <Field label="Warn when the wallet falls below"><MoneyInput id="cf-low" value={f.walletLowThreshold} onChange={set("walletLowThreshold")} /></Field> : null}
        <Field label="Statement e-mailed" hint="Cement is invoiced as each truck leaves.">
          <NativeSelect value={f.billingPolicy} onChange={(e) => set("billingPolicy")(e.target.value)}>{STATEMENTS.map((p) => <option key={p.value} value={p.value}>{p.label}</option>)}</NativeSelect>
        </Field>
        <Field label="Price list">
          <NativeSelect value={f.priceListId} onChange={(e) => set("priceListId")(e.target.value)}>
            <option value="">Default for the category</option>
            {(lists.data ?? []).filter((l) => l.status === "ACTIVE").map((l) => <option key={l.id} value={l.id}>{l.name}</option>)}
          </NativeSelect>
        </Field>
        <Field label="Phone"><Input value={f.phone} onChange={(e) => set("phone")(e.target.value)} inputMode="tel" /></Field>
        <Field label="Email for invoices"><Input type="email" value={f.email} onChange={(e) => set("email")(e.target.value)} /></Field>
        <Field label="Region"><NativeSelect value={f.region} onChange={(e) => set("region")(e.target.value)}><option value="">—</option>{REGIONS.map((r) => <option key={r}>{r}</option>)}</NativeSelect></Field>
        <Field label="Address"><Input value={f.address} onChange={(e) => set("address")(e.target.value)} /></Field>
        <Field label="GhanaPost GPS" error={gpsError}><Input value={f.gpsAddress} placeholder="GA-123-4567" onChange={(e) => set("gpsAddress")(e.target.value.toUpperCase())} className="font-mono" /></Field>
        <Field label="Sales system reference"><Input value={f.externalRef} onChange={(e) => set("externalRef")(e.target.value)} className="font-mono" /></Field>
        {editing && !pending ? (
          <Field label="Status"><NativeSelect value={f.status} onChange={(e) => set("status")(e.target.value)}>
            <option value="ACTIVE">Active</option><option value="BLOCKED">Blocked (no new loads)</option><option value="CLOSED">Closed</option>
          </NativeSelect></Field>
        ) : null}
        <fieldset className="grid gap-2.5 rounded-xl border border-border bg-surface-2 p-4 sm:col-span-2">
          <legend className="px-1 text-[12.5px] font-medium text-muted">Tax</legend>
          <Field label="Tax class" hint={taxLocked ? "Finance manager only" : undefined}>
            <NativeSelect value={f.taxClass} disabled={taxLocked} onChange={(e) => set("taxClass")(e.target.value)}>
              {TAX_CLASSES.map((t) => <option key={t.value} value={t.value}>{t.label}</option>)}
            </NativeSelect>
          </Field>
          <Check label="VAT registered" checked={f.vatRegistered} onChange={set("vatRegistered")} />
          <Check label="Withholds tax from us" checked={whtAllowed && f.whtAgent} disabled={!whtAllowed || taxLocked} onChange={set("whtAgent")}
            hint={!whtAllowed ? `A ${categoryLabel(f.category).toLowerCase()} doesn't withhold tax` : taxLocked ? "Finance manager only" : undefined} />
          <Check label="VAT withholding agent" checked={f.vatWithholdingAgent} onChange={set("vatWithholdingAgent")} />
        </fieldset>
      </div>
    </Dialog>
  );
}

function Check({ label, checked, onChange, disabled, hint }: { label: string; checked: boolean; onChange: (v: boolean) => void; disabled?: boolean; hint?: string }) {
  return (
    <label className={`flex items-start gap-3 text-[13.5px] ${disabled ? "opacity-60" : ""}`}>
      <input type="checkbox" checked={checked} disabled={disabled} onChange={(e) => onChange(e.target.checked)} className="mt-0.5 size-4 accent-[var(--accent)]" />
      <span><span className="font-medium text-fg">{label}</span>{hint ? <span className="block text-[12px] text-muted">{hint}</span> : null}</span>
    </label>
  );
}
