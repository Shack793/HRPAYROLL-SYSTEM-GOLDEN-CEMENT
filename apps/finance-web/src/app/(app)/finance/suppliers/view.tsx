// The suppliers list with add, edit, block and unblock.
"use client";

import { Badge, Button, Dialog, Field, Input, NativeSelect, PageHeader, Segmented } from "@pms/ui";
import * as React from "react";
import { ConfirmDialog } from "@/components/operations/bits";
import { MiniTable, SearchBox, Toolbar } from "@/components/toolbar";
import { api, useAction, useApi } from "@/lib/api";
import {
  CATEGORY, type Category, EMPTY_FORM, filterSuppliers, formOf, STATUS, supplierBody, type SupplierForm, type SupplierView, tabCounts, type Tab, usage, validateSupplier,
} from "@/lib/suppliers";

const PATH = "/api/v1/suppliers";
const INVALIDATE = [PATH, "/api/v1/supply", "/api/v1/operations"];

export default function Suppliers() {
  const list = useApi<SupplierView[]>(PATH);
  const [tab, setTab] = React.useState<Tab>("ACTIVE");
  const [search, setSearch] = React.useState("");
  const [category, setCategory] = React.useState<Category | "">("");
  const [form, setForm] = React.useState<{ supplier?: SupplierView } | null>(null);
  const [toggle, setToggle] = React.useState<SupplierView | null>(null);
  const all = list.data ?? [];
  const counts = tabCounts(all);
  const rows = filterSuppliers(all, tab, search, category);
  const status = useAction(({ id, next }: { id: string; next: "ACTIVE" | "BLOCKED" }) => api(`${PATH}/${id}/status`, { method: "POST", body: { status: next } }),
    { success: "Supplier updated", invalidate: INVALIDATE });
  const blocking = toggle?.status === "ACTIVE";
  return (
    <>
      <PageHeader eyebrow="Administration" title="Suppliers"
        description="Suppliers here are the ones offered when booking trucks, opening discharges and weighing deliveries. Payment details stay with Finance."
        actions={<Button variant="primary" onClick={() => setForm({})}>Add supplier</Button>} />
      <Toolbar>
        <Segmented value={tab} onChange={(v) => setTab(v as Tab)}
          options={[{ value: "ACTIVE", label: `Active (${counts.ACTIVE})` }, { value: "BLOCKED", label: `Blocked (${counts.BLOCKED})` }, { value: "ALL", label: `All (${counts.ALL})` }]} />
        <SearchBox value={search} onChange={setSearch} placeholder="Search name, code, TIN or phone" />
        <NativeSelect value={category} onChange={(e) => setCategory(e.target.value as Category | "")} className="h-9 w-44" aria-label="Category">
          <option value="">All categories</option>
          {(Object.keys(CATEGORY) as Category[]).map((k) => <option key={k} value={k}>{CATEGORY[k]}</option>)}
        </NativeSelect>
      </Toolbar>
      <MiniTable rows={list.data ? rows : undefined} empty={list.isLoading ? "Loading…" : "No suppliers match."} pageSize={25} cols={[
        { h: "Supplier", sort: (s) => s.name, c: (s) => <span>{s.name}<span className="block font-mono text-[11.5px] text-faint">{s.code}</span></span> },
        { h: "Category", sort: (s) => CATEGORY[s.category], c: (s) => CATEGORY[s.category] },
        { h: "TIN", sort: (s) => s.tin ?? "", c: (s) => s.tin ?? "—" },
        { h: "Contact", c: (s) => s.phone || s.email ? <span>{s.phone ?? ""}{s.email ? <span className="block text-[11.5px] text-faint">{s.email}</span> : null}</span> : "—" },
        { h: "Used", c: (s) => usage(s) },
        { h: "Status", sort: (s) => STATUS[s.status][0], c: (s) => <Badge tone={STATUS[s.status][1]}>{STATUS[s.status][0]}</Badge> },
        { h: "", c: (s) => (
          <span className="flex justify-end gap-1.5 whitespace-nowrap">
            <Button size="sm" variant="ghost" onClick={() => setForm({ supplier: s })}>Edit</Button>
            {s.status === "CLOSED" ? null : <Button size="sm" variant="ghost" onClick={() => setToggle(s)}>{s.status === "ACTIVE" ? "Block" : "Unblock"}</Button>}
          </span>
        ) },
      ]} />
      <SupplierDialog open={!!form} supplier={form?.supplier} onClose={() => setForm(null)}
        taken={all.filter((s) => s.id !== form?.supplier?.id).map((s) => s.name.toLowerCase())} />
      <ConfirmDialog open={!!toggle} onClose={() => setToggle(null)} danger={blocking} action={blocking ? "Block" : "Unblock"}
        title={toggle ? `${blocking ? "Block" : "Unblock"} ${toggle.name}?` : "Supplier"}
        description={blocking ? "They will no longer be offered in bookings, discharges or at the weighbridge." : "They will be offered again in bookings, discharges and at the weighbridge."}
        onConfirm={() => status.mutateAsync({ id: toggle!.id, next: blocking ? "BLOCKED" : "ACTIVE" })} />
    </>
  );
}

function SupplierDialog({ open, supplier, onClose, taken }: { open: boolean; supplier?: SupplierView; onClose: () => void; taken: string[] }) {
  const [f, setF] = React.useState<SupplierForm>(EMPTY_FORM);
  const [tried, setTried] = React.useState(false);
  React.useEffect(() => { if (open) { setF(supplier ? formOf(supplier) : EMPTY_FORM); setTried(false); } }, [open, supplier]);
  const save = useAction(() => api(supplier ? `${PATH}/${supplier.id}` : PATH, { method: supplier ? "PATCH" : "POST", body: supplierBody(f) }),
    { success: supplier ? "Supplier saved" : "Supplier added", invalidate: INVALIDATE, onSuccess: onClose });
  const errors = validateSupplier(f, taken);
  const shown = (k: keyof SupplierForm) => (tried ? errors[k] : undefined);
  const set = (k: keyof SupplierForm) => (e: React.ChangeEvent<HTMLInputElement | HTMLSelectElement>) => setF({ ...f, [k]: e.target.value });
  const submit = () => {
    setTried(true);
    if (!Object.keys(errors).length) save.mutate(undefined);
  };
  return (
    <Dialog open={open} onOpenChange={(o) => !o && onClose()} title={supplier ? `Edit ${supplier.name}` : "Add supplier"}
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" loading={save.isPending} onClick={submit}>{supplier ? "Save" : "Add"}</Button></>}>
      <div className="grid gap-4">
        <Field label="Name" error={shown("name")}><Input value={f.name} maxLength={160} onChange={set("name")} /></Field>
        <Field label="Category"><NativeSelect value={f.category} onChange={set("category")}>
          {(Object.keys(CATEGORY) as Category[]).map((k) => <option key={k} value={k}>{CATEGORY[k]}</option>)}</NativeSelect></Field>
        <div className="grid gap-4 sm:grid-cols-2">
          <Field label="TIN (optional)" error={shown("tin")}><Input value={f.tin} maxLength={20} onChange={set("tin")} /></Field>
          <Field label="Phone (optional)" error={shown("phone")}><Input value={f.phone} maxLength={20} onChange={set("phone")} /></Field>
        </div>
        <Field label="Email (optional)" error={shown("email")}><Input type="email" value={f.email} maxLength={254} onChange={set("email")} /></Field>
        <Field label="Address (optional)" error={shown("address")}><Input value={f.address} maxLength={300} onChange={set("address")} /></Field>
      </div>
    </Dialog>
  );
}
