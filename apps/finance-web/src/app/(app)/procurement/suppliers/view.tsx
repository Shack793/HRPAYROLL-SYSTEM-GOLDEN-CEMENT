// Suppliers: who the plant buys from, their score and documents, and adding, changing and blocking them.
"use client";

import { Badge, Button, Dialog, Field, Input, NativeSelect, PageHeader, Segmented, Sheet, Textarea } from "@pms/ui";
import Link from "next/link";
import { parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import { ConfirmDialog } from "@/components/operations/bits";
import { Facts, MiniTable, SearchBox, Toolbar } from "@/components/toolbar";
import { api, useAction, useApi } from "@/lib/api";
import { useCan } from "@/lib/me";
import { tooShort } from "@/lib/operations";
import { PROC, SCORE_BAND, SUPPLIER_CATEGORY, type Supplier, type SupplierInput, type SupplierScore } from "@/lib/procurement";
import { Block, FilesBlock, invalidate, Muted, Text, useOptions } from "../parts";

const TABS = { active: ["Active", "ACTIVE"], blocked: ["Blocked", "BLOCKED"], all: ["All", ""] } as const;
type Tab = keyof typeof TABS;

const STATE: Record<string, [string, "good" | "bad" | "neutral"]> = { ACTIVE: ["Active", "good"], BLOCKED: ["Blocked", "bad"], CLOSED: ["Closed", "neutral"] };

function ScoreBadge({ s }: { s: SupplierScore | null }) {
  return s?.enough && s.band ? <Badge tone={SCORE_BAND[s.band][1]}>{SCORE_BAND[s.band][0]} {s.score}</Badge> : <span className="text-[12px] text-faint">Not enough history</span>;
}

export default function Suppliers() {
  const can = useCan();
  const manage = can("PROCUREMENT_MANAGE");
  const [tab, setTab] = useQueryState("tab", parseAsString.withDefault("active"));
  const [openId, setOpenId] = useQueryState("open", parseAsString);
  const [create, setCreate] = useQueryState("new", parseAsString);
  const [q, setQ] = React.useState("");
  const current = (tab in TABS ? tab : "active") as Tab;
  const list = useApi<Supplier[]>(`${PROC}/suppliers`, { status: TABS[current][1] || undefined, q: q.trim() || undefined, limit: 200 }, { keepPrevious: true });
  return (
    <>
      <PageHeader eyebrow="Procurement" title="Suppliers" description="Who the plant buys from: contacts, how well they deliver, and the documents they must keep up to date."
        actions={manage ? <Button variant="primary" onClick={() => setCreate("1")}>Add supplier</Button> : null} />
      <Segmented className="mb-4 flex-wrap" value={current} onChange={(v) => setTab(v === "active" ? null : v)} options={(Object.keys(TABS) as Tab[]).map((k) => ({ value: k, label: TABS[k][0] }))} />
      <Toolbar><SearchBox value={q} onChange={setQ} placeholder="Search name, code or TIN…" label="Search suppliers" /></Toolbar>
      <MiniTable rows={list.data} empty={list.isLoading ? "Loading…" : "No suppliers here."} pageSize={25} cols={[
        { h: "Supplier", sort: (s) => s.name, c: (s) => (
          <button type="button" className="text-left" onClick={() => setOpenId(s.id)}>
            <span className="block min-w-36 text-accent hover:underline">{s.name}</span><span className="font-mono text-[11.5px] text-faint">{s.code}</span>
          </button>) },
        { h: "Category", sort: (s) => s.category, c: (s) => SUPPLIER_CATEGORY[s.category] ?? s.category },
        { h: "Contact", c: (s) => s.phone || s.email ? <span className="block break-words">{s.phone ?? ""}<span className="block text-[11.5px] text-faint">{s.email ?? ""}</span></span> : <span className="text-faint">—</span> },
        { h: "Score", sort: (s) => s.score?.score, c: (s) => <ScoreBadge s={s.score} /> },
        { h: "Documents", sort: (s) => s.expiringDocuments, c: (s) => s.expiringDocuments > 0 ? <Badge tone="warn">{s.expiringDocuments} expiring</Badge> : <span className="text-faint">—</span> },
        { h: "Open orders", right: true, sort: (s) => s.openOrders, c: (s) => s.openOrders || "—" },
        { h: "Status", sort: (s) => s.status, c: (s) => <Badge tone={(STATE[s.status] ?? [s.status, "neutral"])[1]}>{(STATE[s.status] ?? [s.status])[0]}</Badge> },
      ]} />
      <Detail id={openId} onClose={() => setOpenId(null)} />
      <SupplierDialog open={create === "1"} onClose={() => setCreate(null)} />
    </>
  );
}

function Detail({ id, onClose }: { id: string | null; onClose: () => void }) {
  const can = useCan();
  const manage = can("PROCUREMENT_MANAGE");
  const q = useApi<Supplier>(id ? `${PROC}/suppliers/${id}` : null);
  const s = q.data;
  const [mode, setMode] = React.useState<"edit" | "contact" | "block" | null>(null);
  const status = useAction(({ status: to }: { status: string }) => api(`${PROC}/suppliers/${id}/status`, { method: "POST", body: { status: to } }),
    { success: (_, x) => (x.status === "BLOCKED" ? "Supplier blocked" : "Supplier unblocked"), invalidate });
  const [state, tone] = s ? STATE[s.status] ?? [s.status, "neutral" as const] : ["", "neutral" as const];
  return (
    <Sheet open={!!id} onOpenChange={(o) => !o && onClose()} title={s ? s.name : "Supplier"} actions={s ? <Badge tone={tone}>{state}</Badge> : undefined}>
      {!s ? <p className="text-[13px] text-muted">{q.isLoading ? "Loading…" : "Not found."}</p> : (
        <div>
          {manage && s.status !== "CLOSED" ? (
            <div className="mb-5 flex flex-wrap items-center gap-2">
              <Button variant="ghost" onClick={() => setMode("edit")}>Edit details</Button>
              <Button variant="ghost" onClick={() => setMode("contact")}>Contact and notes</Button>
              {s.status === "ACTIVE" ? <Button variant="ghost" className="text-bad hover:text-bad" onClick={() => setMode("block")}>Block</Button>
                : <Button variant="primary" loading={status.isPending} onClick={() => status.mutate({ status: "ACTIVE" })}>Unblock</Button>}
            </div>
          ) : null}
          <Facts cols={2} items={[
            ["Code", s.code], ["Category", SUPPLIER_CATEGORY[s.category] ?? s.category], ["TIN", s.tin ?? "—"], ["VAT registered", s.vatRegistered ? "Yes" : "No"],
            ["Phone", s.phone ?? "—"], ["Email", s.email ?? "—"], ["Contact person", s.contactPerson ?? "—"], ["Payment terms", `${s.termsDays} days`],
            ["Address", s.address ?? "—"], ["Open orders", s.openOrders],
          ]} />
          <div className="mt-5 grid gap-4">
            <Text label="Notes" value={s.notes} />
            <Text label="Bank details" value="Kept by Finance, in Payables. Procurement does not see or change them." />
          </div>
          <Block title="How they deliver (last 12 months)">
            {s.score?.enough ? (
              <Facts cols={4} items={[["Score", <ScoreBadge key="s" s={s.score} />], ["On time", `${s.score.onTimePct ?? "—"}%`], ["Quality", `${s.score.qualityPct ?? "—"}%`], ["Price", `${s.score.pricePct ?? "—"}%`]]} />
            ) : <Muted>Not enough history: a score needs at least 3 deliveries ({s.score?.receipts ?? 0} so far).</Muted>}
          </Block>
          <FilesBlock subjectType="SUPPLIER" subjectId={s.id} files={s.documents ?? []} manage={manage} documents />
          <Block title="Recent orders">
            {s.recentOrders?.length ? (
              <ul className="grid gap-1 text-[13px]">
                {s.recentOrders.map((o) => <li key={o.id}><Link className="font-mono text-accent hover:underline" href={`/procurement/orders?open=${o.id}`}>{o.poNo}</Link> <span className="text-faint">{o.statusWords}</span></li>)}
              </ul>
            ) : <Muted>No orders yet.</Muted>}
          </Block>
          <SupplierDialog open={mode === "edit"} onClose={() => setMode(null)} initial={s} />
          {mode === "contact" ? <ContactDialog s={s} onClose={() => setMode(null)} /> : null}
          <ConfirmDialog open={mode === "block"} onClose={() => setMode(null)} title="Block supplier" description={`${s.name} cannot be asked for quotes or ordered from until unblocked. Not possible while orders are open.`}
            action="Block" danger onConfirm={() => status.mutateAsync({ status: "BLOCKED" })} />
        </div>
      )}
    </Sheet>
  );
}

const BLANK = { name: "", category: "", tin: "", phone: "", email: "", address: "" };

function SupplierDialog({ open, onClose, initial }: { open: boolean; onClose: () => void; initial?: Supplier }) {
  const options = useOptions(open);
  const [f, setF] = React.useState(BLANK);
  React.useEffect(() => {
    if (open) setF(initial ? { name: initial.name, category: initial.category, tin: initial.tin ?? "", phone: initial.phone ?? "", email: initial.email ?? "", address: initial.address ?? "" } : BLANK);
  }, [open, initial]);
  const body = (): SupplierInput => ({ name: f.name.trim(), category: f.category, tin: f.tin.trim() || undefined, phone: f.phone.trim() || undefined, email: f.email.trim() || undefined, address: f.address.trim() || undefined });
  const save = useAction(() => initial ? api(`${PROC}/suppliers/${initial.id}`, { method: "PATCH", body: body() }) : api(`${PROC}/suppliers`, { method: "POST", body: body() }),
    { success: initial ? "Supplier updated" : "Supplier added", invalidate, onSuccess: onClose });
  const set = (k: keyof typeof BLANK) => (e: React.ChangeEvent<HTMLInputElement | HTMLSelectElement | HTMLTextAreaElement>) => setF({ ...f, [k]: e.target.value });
  const emailOk = !f.email.trim() || /^\S+@\S+\.\S+$/.test(f.email.trim());
  const ok = f.name.trim().length >= 2 && !!f.category && emailOk;
  return (
    <Dialog open={open} onOpenChange={(o) => !o && onClose()} title={initial ? `Edit ${initial.name}` : "Add a supplier"} className="max-w-xl"
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" disabled={!ok} loading={save.isPending} onClick={() => save.mutate(undefined)}>{initial ? "Save" : "Add"}</Button></>}>
      <div className="grid gap-4 sm:grid-cols-2">
        <Field label="Name" className="sm:col-span-2" error={tooShort(f.name, 2)}><Input value={f.name} maxLength={200} onChange={set("name")} /></Field>
        <Field label="What they supply"><NativeSelect value={f.category} onChange={set("category")}><option value="">Choose…</option>
          {(options.data?.supplierCategories ?? Object.keys(SUPPLIER_CATEGORY)).map((k) => <option key={k} value={k}>{SUPPLIER_CATEGORY[k] ?? k}</option>)}</NativeSelect></Field>
        <Field label="TIN (optional)"><Input value={f.tin} maxLength={40} onChange={set("tin")} /></Field>
        <Field label="Phone (optional)"><Input type="tel" value={f.phone} maxLength={40} onChange={set("phone")} /></Field>
        <Field label="Email (optional)" error={emailOk ? undefined : "Enter a valid email address."}><Input type="email" value={f.email} maxLength={160} onChange={set("email")} /></Field>
        <Field label="Address (optional)" className="sm:col-span-2"><Textarea rows={2} value={f.address} maxLength={300} onChange={set("address")} /></Field>
      </div>
    </Dialog>
  );
}

function ContactDialog({ s, onClose }: { s: Supplier; onClose: () => void }) {
  const [person, setPerson] = React.useState(s.contactPerson ?? "");
  const [notes, setNotes] = React.useState(s.notes ?? "");
  const save = useAction(() => api(`${PROC}/suppliers/${s.id}/profile`, { method: "PUT", body: { contactPerson: person.trim() || undefined, notes: notes.trim() || undefined } }),
    { success: "Contact and notes saved", invalidate, onSuccess: onClose });
  return (
    <Dialog open onOpenChange={(o) => !o && onClose()} title="Contact and notes" description={s.name}
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" loading={save.isPending} onClick={() => save.mutate(undefined)}>Save</Button></>}>
      <div className="grid gap-4">
        <Field label="Contact person (optional)"><Input value={person} maxLength={120} onChange={(e) => setPerson(e.target.value)} /></Field>
        <Field label="Notes (optional)"><Textarea rows={4} value={notes} maxLength={1000} onChange={(e) => setNotes(e.target.value)} /></Field>
      </div>
    </Dialog>
  );
}
