"use client";

import { isTin, TIN_HINT, tinError } from "@/lib/tin";
import type { CustomerView, PriceList } from "@pms/api-client";
import { Button, Dialog, Field, humanize, Input, NativeSelect, toNumber } from "@pms/ui";
import { useRouter } from "next/navigation";
import * as React from "react";
import { api, useAction, useApi } from "@/lib/api";
import { MoneyInput } from "./toolbar";

export const SEGMENTS = ["DISTRIBUTOR", "RETAILER", "CONTRACTOR", "INSTITUTION", "WALK_IN"];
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
  name: string; tin: string; segment: string; accountType: string; termsDays: string; creditLimit: string; billingPolicy: string;
  priceListId: string; vatRegistered: boolean; whtAgent: boolean; vatWithholdingAgent: boolean; email: string; phone: string;
  address: string; region: string; externalRef: string; walletLowThreshold: string; status: string;
};

const blank: Form = {
  name: "", tin: "", segment: "DISTRIBUTOR", accountType: "ACCOUNT", termsDays: "30", creditLimit: "", billingPolicy: "MONTHLY",
  priceListId: "", vatRegistered: true, whtAgent: false, vatWithholdingAgent: false, email: "", phone: "+233 ", address: "", region: "Greater Accra",
  externalRef: "", walletLowThreshold: "20000.00", status: "ACTIVE",
};

/** Opens a customer account, or edits one. A credit limit is set here only when the account is opened; later changes go through approval. */
export function CustomerForm({ open, onClose, customer }: { open: boolean; onClose: () => void; customer?: CustomerView | null }) {
  const router = useRouter();
  const [f, setF] = React.useState<Form>(blank);
  const lists = useApi<PriceList[]>(open ? "/api/v1/pricing/price-lists" : null);
  const editing = !!customer;

  React.useEffect(() => {
    if (!open) return;
    if (customer) {
      setF({
        name: customer.name ?? "", tin: customer.tin ?? "", segment: customer.segment ?? "DISTRIBUTOR", accountType: customer.accountType ?? "ACCOUNT",
        termsDays: String(customer.termsDays ?? 30), creditLimit: String(customer.creditLimit ?? ""), billingPolicy: statementOf(customer.billingPolicy),
        priceListId: customer.priceListId ?? "", vatRegistered: !!customer.vatRegistered, whtAgent: !!customer.whtAgent,
        vatWithholdingAgent: !!customer.vatWithholdingAgent, email: customer.email ?? "", phone: customer.phone ?? "", address: customer.address ?? "",
        region: customer.region ?? "", externalRef: customer.externalRef ?? "", walletLowThreshold: String(customer.walletLowThreshold ?? ""), status: customer.status ?? "ACTIVE",
      });
    } else setF(blank);
  }, [open, customer]);

  const set = <K extends keyof Form>(k: K) => (v: Form[K]) => setF((s) => ({ ...s, [k]: v }));
  const body = () => ({
    name: f.name.trim(), tin: f.tin.trim() || null, segment: f.segment, accountType: f.accountType, termsDays: f.accountType === "ACCOUNT" ? Number(f.termsDays) : 0,
    creditLimit: editing ? undefined : f.accountType === "ACCOUNT" ? toNumber(f.creditLimit).toFixed(2) : "0.00", billingPolicy: f.billingPolicy,
    priceListId: f.priceListId || null, vatRegistered: f.vatRegistered, whtAgent: f.whtAgent, vatWithholdingAgent: f.vatWithholdingAgent,
    email: f.email.trim() || null, phone: f.phone.trim() === "+233" ? null : f.phone.trim() || null, address: f.address.trim() || null,
    region: f.region || null, externalRef: f.externalRef.trim() || null, walletLowThreshold: f.accountType === "PREPAID" ? toNumber(f.walletLowThreshold).toFixed(2) : null,
    status: editing ? f.status : undefined,
  });
  const save = useAction(() => editing
    ? api<CustomerView>(`/api/v1/customers/${customer!.id}`, { method: "PATCH", body: body() })
    : api<CustomerView>("/api/v1/customers", { body: body() }), {
    success: (c) => editing ? "Distributor saved" : `${c.code} opened for ${c.name}`,
    invalidate: ["/api/v1/customers", "/api/v1/credit"],
    onSuccess: (c) => { onClose(); if (!editing) router.push(`/finance/customers/${c.id}`); },
  });

  const valid = f.name.trim().length >= 2 && (f.accountType !== "ACCOUNT" || editing || toNumber(f.creditLimit) >= 0) && (editing && !f.tin ? true : isTin(f.tin));

  return (
    <Dialog open={open} onOpenChange={(o) => !o && onClose()} className="max-w-2xl"
      title={editing ? `Edit ${customer?.name}` : "Open a distributor account"}
      footer={<><Button onClick={onClose}>Cancel</Button><Button variant="primary" disabled={!valid} loading={save.isPending} onClick={() => save.mutate(undefined)}>{editing ? "Save" : "Open account"}</Button></>}>
      <div className="grid gap-4 sm:grid-cols-2">
        <Field label="Name" className="sm:col-span-2"><Input autoFocus value={f.name} onChange={(e) => set("name")(e.target.value)} placeholder="Registered business name" /></Field>
        <Field label="TIN" hint={f.tin ? undefined : TIN_HINT} error={tinError(f.tin)}>
          <Input placeholder="C0012345678" value={f.tin} onChange={(e) => set("tin")(e.target.value.toUpperCase())} className="font-mono" />
        </Field>
        <Field label="Segment"><NativeSelect value={f.segment} onChange={(e) => set("segment")(e.target.value)}>{SEGMENTS.map((s) => <option key={s} value={s}>{humanize(s)}</option>)}</NativeSelect></Field>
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
            <option value="">Segment default</option>
            {(lists.data ?? []).filter((l) => l.status === "ACTIVE").map((l) => <option key={l.id} value={l.id}>{l.name}</option>)}
          </NativeSelect>
        </Field>
        <Field label="Phone"><Input value={f.phone} onChange={(e) => set("phone")(e.target.value)} inputMode="tel" /></Field>
        <Field label="Email for invoices"><Input type="email" value={f.email} onChange={(e) => set("email")(e.target.value)} /></Field>
        <Field label="Region"><NativeSelect value={f.region} onChange={(e) => set("region")(e.target.value)}><option value="">—</option>{REGIONS.map((r) => <option key={r}>{r}</option>)}</NativeSelect></Field>
        <Field label="Address"><Input value={f.address} onChange={(e) => set("address")(e.target.value)} /></Field>
        <Field label="Sales system reference"><Input value={f.externalRef} onChange={(e) => set("externalRef")(e.target.value)} className="font-mono" /></Field>
        {editing ? (
          <Field label="Status"><NativeSelect value={f.status} onChange={(e) => set("status")(e.target.value)}>
            <option value="ACTIVE">Active</option><option value="BLOCKED">Blocked (no new loads)</option><option value="CLOSED">Closed</option>
          </NativeSelect></Field>
        ) : null}
        <fieldset className="grid gap-2.5 rounded-xl border border-border bg-surface-2 p-4 sm:col-span-2">
          <legend className="px-1 text-[12.5px] font-medium text-muted">Tax</legend>
          <Check label="VAT registered" checked={f.vatRegistered} onChange={set("vatRegistered")} />
          <Check label="Withholding tax agent" checked={f.whtAgent} onChange={set("whtAgent")} />
          <Check label="VAT withholding agent" checked={f.vatWithholdingAgent} onChange={set("vatWithholdingAgent")} />
        </fieldset>
      </div>
    </Dialog>
  );
}

function Check({ label, checked, onChange }: { label: string; checked: boolean; onChange: (v: boolean) => void }) {
  return (
    <label className="flex items-start gap-3 text-[13.5px]">
      <input type="checkbox" checked={checked} onChange={(e) => onChange(e.target.checked)} className="mt-0.5 size-4 accent-[var(--accent)]" />
      <span className="font-medium text-fg">{label}</span>
    </label>
  );
}
