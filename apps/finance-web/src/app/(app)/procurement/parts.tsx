// Pieces the purchasing screens share: status badges, files, the supplier chooser and the order terms form.
"use client";

import { Badge, Button, cn, date, Field, Input, NativeSelect, Textarea, toNumber } from "@pms/ui";
import { Download } from "lucide-react";
import * as React from "react";
import { FileDrop } from "@/components/file-drop";
import { matchesQuery, SearchBox, today } from "@/components/toolbar";
import { api, download, useAction, useApi } from "@/lib/api";
import { EVIDENCE_RULES, fileSize } from "@/lib/files";
import { addYears, decimalInput, tooShort } from "@/lib/operations";
import {
  DOCUMENT_KIND, expiryWords, type FileView, label, MOST_FILES, type Options, ORDER_STATUS, type OrderStatus, PROC, quantityText, quantityWithUnit, type OrderLine, type Receipt, type Requisition, REQUISITION_STATUS,
  type RequisitionStatus, type RequisitionLine, SUPPLIER_CATEGORY, type Supplier, UNIT,
} from "@/lib/procurement";

export const invalidate = [PROC];

export function useOptions(enabled = true) {
  return useApi<Options>(enabled ? `${PROC}/options` : null);
}

export function useSuppliers(enabled: boolean) {
  return useApi<Supplier[]>(enabled ? `${PROC}/suppliers` : null, { status: "ACTIVE", limit: 200 });
}

export function Muted({ children }: { children: React.ReactNode }) {
  return <p className="text-[13px] text-muted">{children}</p>;
}

export function Block({ title, children, actions, className }: { title: string; children: React.ReactNode; actions?: React.ReactNode; className?: string }) {
  return (
    <section className={cn("mt-6 grid min-w-0 grid-cols-[minmax(0,1fr)] gap-2.5", className)}>
      <div className="flex items-center justify-between gap-3">
        <h4 className="text-[13px] font-semibold uppercase tracking-[0.08em] text-muted">{title}</h4>
        {actions}
      </div>
      {children}
    </section>
  );
}

export function Text({ label: name, value }: { label: string; value: string | null | undefined }) {
  return (
    <div className="grid gap-0.5">
      <p className="text-[12px] text-muted">{name}</p>
      <p className="whitespace-pre-line break-words text-[14px] text-ink">{value || "—"}</p>
    </div>
  );
}

export function RequisitionBadge({ status }: { status: RequisitionStatus }) {
  const [text, tone] = label(REQUISITION_STATUS, status);
  return <Badge tone={tone}>{text}</Badge>;
}

export function OrderBadge({ status, late }: { status: OrderStatus; late?: boolean }) {
  const [text, tone] = label(ORDER_STATUS, status);
  return (
    <div className="flex flex-col items-start gap-1">
      <Badge tone={tone}>{text}</Badge>
      {late ? <Badge tone="bad">Late</Badge> : null}
    </div>
  );
}

export async function uploadFiles(subjectType: string, subjectId: string, files: File[], extra: { kind?: string; expiresOn?: string } = {}) {
  for (const f of files) {
    const body = new FormData();
    body.append("subjectType", subjectType);
    body.append("subjectId", subjectId);
    if (extra.kind) body.append("kind", extra.kind);
    if (extra.expiresOn) body.append("expiresOn", extra.expiresOn);
    body.append("file", f);
    await api(`${PROC}/files`, { method: "POST", body });
  }
}

export function FilesBlock({ subjectType, subjectId, files: given, manage, documents, title, className }: {
  title?: string; subjectType: string; subjectId: string; files: FileView[] | null | undefined; manage: boolean; documents?: boolean; className?: string;
}) {
  const fetched = useApi<FileView[]>(given === undefined ? `${PROC}/files` : null, { subjectId });
  const files = given ?? fetched.data;
  const room = MOST_FILES - (files?.length ?? 0);
  const [picked, setPicked] = React.useState<File[]>([]);
  const [kind, setKind] = React.useState("REGISTRATION");
  const [expiresOn, setExpiresOn] = React.useState("");
  const send = useAction(() => uploadFiles(subjectType, subjectId, picked, documents ? { kind, expiresOn: expiresOn || undefined } : {}),
    { success: "Files added", invalidate, onSuccess: () => { setPicked([]); setExpiresOn(""); } });
  const day = today();
  return (
    <Block title={title ?? (documents ? "Documents" : "Files")} className={className}>
      {files?.length ? (
        <ul className="grid gap-1.5">
          {files.map((f) => {
            const expiry = documents ? expiryWords(f.expiresOn, day) : null;
            return (
              <li key={f.id} className="flex flex-wrap items-center justify-between gap-2 rounded-lg border border-border bg-surface px-3 py-2 text-[13px]">
                <span className="min-w-0 flex-1 truncate text-ink">
                  {documents && f.kind ? <span className="mr-2 font-medium">{DOCUMENT_KIND[f.kind] ?? f.kind}</span> : null}{f.fileName}
                  <span className="ml-2 text-faint">{fileSize(f.sizeBytes)}</span>
                  {documents && f.expiresOn ? <span className="ml-2 text-faint">expires {date(f.expiresOn)}</span> : null}
                </span>
                {expiry ? <Badge tone={expiry[1]}>{expiry[0]}</Badge> : null}
                <Button size="sm" variant="ghost" onClick={() => download(`${PROC}/files/${f.id}`)} aria-label={`Download ${f.fileName}`}><Download />Open</Button>
              </li>
            );
          })}
        </ul>
      ) : <Muted>No files yet.</Muted>}
      {manage && room > 0 ? (
        <div className="grid gap-2">
          {documents ? (
            <div className="grid gap-3 sm:grid-cols-2">
              <Field label="What the document is">
                <NativeSelect value={kind} onChange={(e) => setKind(e.target.value)}>
                  {Object.keys(DOCUMENT_KIND).map((k) => <option key={k} value={k}>{DOCUMENT_KIND[k]}</option>)}
                </NativeSelect>
              </Field>
              <Field label="Expires on (optional)"><Input type="date" value={expiresOn} min={day} max={addYears(day, 20)} onChange={(e) => setExpiresOn(e.target.value)} /></Field>
            </div>
          ) : null}
          <FileDrop label="Add a scan, photo or PDF" files={picked} onChange={setPicked} rules={{ ...EVIDENCE_RULES, max: Math.min(EVIDENCE_RULES.max, room) }} compact busy={send.isPending} />
          {picked.length ? <div><Button variant="primary" size="sm" loading={send.isPending} onClick={() => send.mutate(undefined)}>Upload</Button></div> : null}
        </div>
      ) : manage ? <Muted>A record can have up to {MOST_FILES} files.</Muted> : null}
    </Block>
  );
}

export function SupplierPicker({ suppliers, selected, onChange, exclude = [] }: { suppliers: Supplier[] | undefined; selected: string[]; onChange: (ids: string[]) => void; exclude?: string[] }) {
  const [q, setQ] = React.useState("");
  const rows = (suppliers ?? []).filter((s) => !exclude.includes(s.id) && matchesQuery(q, s.name, s.code, SUPPLIER_CATEGORY[s.category]));
  const toggle = (id: string) => onChange(selected.includes(id) ? selected.filter((x) => x !== id) : [...selected, id]);
  return (
    <div className="grid gap-2">
      <SearchBox value={q} onChange={setQ} placeholder="Search suppliers…" label="Search suppliers" className="sm:w-full" />
      <ul className="grid max-h-64 gap-1 overflow-y-auto rounded-lg border border-border bg-surface p-1.5">
        {!suppliers ? <li className="px-2 py-3 text-[13px] text-muted">Loading…</li> : !rows.length ? <li className="px-2 py-3 text-[13px] text-muted">No active suppliers found.</li> : rows.map((s) => (
          <li key={s.id}>
            <label className="flex cursor-pointer items-start gap-2.5 rounded-md px-2 py-1.5 text-[13px] text-ink hover:bg-surface-2">
              <input type="checkbox" className="mt-0.5" checked={selected.includes(s.id)} onChange={() => toggle(s.id)} />
              <span className="min-w-0">
                <span className="block break-words">{s.name}</span>
                <span className="block text-[11.5px] text-faint">{SUPPLIER_CATEGORY[s.category] ?? s.category}</span>
              </span>
            </label>
          </li>
        ))}
      </ul>
      <p className="text-[12px] text-muted">{selected.length ? `${selected.length} chosen` : "Choose at least one supplier."}</p>
    </div>
  );
}

export type TermsLine = { id: string; description: string; unit: string; quantity: string; price: string; method: string };
export type Terms = {
  supplierId: string; currency: string; fxRate: string; site: string; deliverBy: string; incoterm: string; days: string; advance: string; terms: string; reason: string;
  lines: TermsLine[];
};

export function initialTerms(lines: RequisitionLine[], site: string, prices?: Record<string, number>, currency = "GHS"): Terms {
  return {
    supplierId: "", currency, fxRate: "", site, deliverBy: "", incoterm: "", days: "", advance: "", terms: "", reason: "",
    lines: lines.map((l) => ({ id: l.id, description: l.description, unit: l.unit, quantity: String(toNumber(l.quantity)), price: prices?.[l.id] !== undefined ? String(prices[l.id]) : String(toNumber(l.estUnitPrice)), method: "" })),
  };
}

export function termsProblem(t: Terms, priceEditable: boolean): string | undefined {
  const first = today();
  if (!t.deliverBy || t.deliverBy < first || t.deliverBy > addYears(first, 1)) return "Deliver by: from today to a year ahead.";
  if (t.site.trim().length < 2) return "Say where it is delivered.";
  for (const l of t.lines) {
    if (!(Number(l.quantity) > 0) || !/^\d+(\.\d{1,3})?$/.test(l.quantity)) return `"${l.description}": enter a quantity above zero.`;
    if (priceEditable && !(Number(l.price) > 0)) return `"${l.description}": enter the price.`;
  }
  if (t.currency !== "GHS" && t.fxRate && !(Number(t.fxRate) > 0)) return "Enter the exchange rate as a number.";
  if (t.advance && Number(t.advance) > 100) return "The advance is 0 to 100 percent.";
  if (t.days && Number(t.days) > 365) return "Payment terms are 0 to 365 days.";
  return undefined;
}

export function termsBody(t: Terms, priceEditable: boolean) {
  return {
    currency: t.currency, fxRate: t.currency !== "GHS" && t.fxRate ? Number(t.fxRate) : undefined, deliverySite: t.site.trim(), deliverBy: t.deliverBy,
    incoterm: t.incoterm || undefined, paymentTermsDays: t.days ? Number(t.days) : undefined, advancePct: t.advance ? Number(t.advance) : undefined,
    terms: t.terms.trim() || undefined,
    lines: t.lines.map((l) => ({ requisitionLineId: l.id, quantity: Number(l.quantity), unitPrice: priceEditable ? Number(l.price) : undefined, receiveMethod: l.method || undefined })),
  };
}

export function TermsFields({ t, setT, options, priceEditable, methods }: { t: Terms; setT: (t: Terms) => void; options: Options | undefined; priceEditable: boolean; methods: string[] }) {
  const first = today();
  const set = (k: keyof Terms) => (e: React.ChangeEvent<HTMLInputElement | HTMLSelectElement | HTMLTextAreaElement>) => setT({ ...t, [k]: e.target.value });
  const digits = (k: keyof Terms, max: number) => (e: React.ChangeEvent<HTMLInputElement>) => setT({ ...t, [k]: decimalInput(e.target.value).slice(0, max) });
  const setLine = (i: number, patch: Partial<TermsLine>) => setT({ ...t, lines: t.lines.map((l, j) => (j === i ? { ...l, ...patch } : l)) });
  return (
    <div className="grid gap-4 sm:grid-cols-2">
      <div className="grid gap-2 sm:col-span-2">
        <p className="text-[13px] font-medium text-fg">What is ordered</p>
        {t.lines.map((l, i) => (
          <div key={l.id} className="grid gap-2 rounded-lg border border-border bg-surface p-3 sm:grid-cols-[1fr_110px_130px]">
            <p className="break-words text-[13px] text-ink sm:col-span-3">{l.description}<span className="ml-2 text-faint">{UNIT[l.unit] ?? l.unit}</span></p>
            <Field label="Quantity" error={l.quantity !== "" && !/^\d+(\.\d{1,3})?$/.test(l.quantity) ? "Up to 3 decimals." : l.quantity !== "" && !(Number(l.quantity) > 0) ? "Above zero." : undefined}><Input inputMode="decimal" value={l.quantity} className="text-right tabular" onChange={(e) => setLine(i, { quantity: decimalInput(e.target.value).slice(0, 12) })} /></Field>
            <Field label={priceEditable ? `Price each (${t.currency})` : "Price each"}>
              <Input inputMode="decimal" value={l.price} readOnly={!priceEditable} className="text-right tabular" onChange={(e) => setLine(i, { price: decimalInput(e.target.value).slice(0, 14) })} />
            </Field>
            {methods.length > 1 ? (
              <Field label="Received by">
                <NativeSelect value={l.method} onChange={(e) => setLine(i, { method: e.target.value })}>
                  <option value="">Usual way</option>
                  {methods.map((m) => <option key={m} value={m}>{m === "WEIGHBRIDGE" ? "Weighbridge" : m === "STORE" ? "Store count" : "Confirmed work"}</option>)}
                </NativeSelect>
              </Field>
            ) : null}
          </div>
        ))}
      </div>
      {priceEditable ? (
        <Field label="Currency"><NativeSelect value={t.currency} onChange={set("currency")}>{(options?.currencies ?? ["GHS", "USD", "EUR"]).map((c) => <option key={c} value={c}>{c}</option>)}</NativeSelect></Field>
      ) : null}
      {t.currency !== "GHS" ? (
        <Field label={`Cedis per ${t.currency} (optional)`} hint="Empty: today's rate." error={t.fxRate && !(Number(t.fxRate) > 0) ? "Enter the rate as a number." : undefined}><Input inputMode="decimal" value={t.fxRate} className="text-right tabular" onChange={digits("fxRate", 12)} /></Field>
      ) : null}
      <Field label="Deliver by" error={t.deliverBy && (t.deliverBy < first || t.deliverBy > addYears(first, 1)) ? "From today to a year ahead." : undefined}>
        <Input type="date" value={t.deliverBy} min={first} max={addYears(first, 1)} onChange={set("deliverBy")} />
      </Field>
      <Field label="Delivery site" className="sm:col-span-2" error={tooShort(t.site, 2)}><Input value={t.site} maxLength={160} onChange={set("site")} /></Field>
      <Field label="Incoterm (optional)" hint="Who pays for transport and insurance.">
        <NativeSelect value={t.incoterm} onChange={set("incoterm")}><option value="">None</option>{(options?.incoterms ?? []).map((c) => <option key={c} value={c}>{c}</option>)}</NativeSelect>
      </Field>
      <Field label="Payment terms, days (optional)" hint="Empty: the supplier's usual terms." error={Number(t.days) > 365 ? "0 to 365 days." : undefined}><Input inputMode="numeric" value={t.days} className="text-right tabular" onChange={(e) => setT({ ...t, days: e.target.value.replace(/\D/g, "").slice(0, 3) })} /></Field>
      <Field label="Advance, percent (optional)" error={Number(t.advance) > 100 ? "0 to 100 percent." : undefined} hint="Printed on the order only: advances are not paid through the system."><Input inputMode="decimal" value={t.advance} className="text-right tabular" onChange={digits("advance", 6)} /></Field>
      <Field label="Other terms (optional)" className="sm:col-span-2"><Textarea rows={2} value={t.terms} maxLength={2000} onChange={set("terms")} /></Field>
    </div>
  );
}

export function SendBack({ requisition }: { requisition: Pick<Requisition, "decisionNote" | "status"> }) {
  return requisition.status === "RETURNED" && requisition.decisionNote ? (
    <p className="mt-4 break-words rounded-xl border border-border bg-surface-2 p-3 text-[13px] text-ink"><span className="font-medium text-bad">Returned for changes: </span>{requisition.decisionNote}</p>
  ) : null;
}

export function ReceiptList({ receipts, lines }: { receipts: Receipt[]; lines: OrderLine[] | null }) {
  if (!receipts.length) return <Muted>Nothing has been delivered yet.</Muted>;
  const unit = (id: string) => lines?.find((l) => l.id === id)?.unit ?? "PIECE";
  return (
    <ul className="grid gap-2">
      {receipts.map((r) => (
        <li key={r.id} className="rounded-xl border border-border bg-surface p-3 text-[13px]">
          <p className="flex flex-wrap items-center gap-x-3 gap-y-1"><span className="font-medium text-ink">{date(r.receivedOn)}</span>
            {r.kind === "WEIGHBRIDGE" ? <span className="text-faint">Weighbridge ticket {r.ticketNo ?? ""}</span> : r.deliveryNote ? <span className="text-faint">Delivery note {r.deliveryNote}</span> : null}</p>
          <ul className="mt-1.5 grid gap-1">
            {r.lines.map((l) => (
              <li key={l.id} className="flex flex-wrap items-center gap-x-2 gap-y-1 text-ink">
                <span className="break-words">{l.description}: {quantityWithUnit(l.accepted, unit(l.orderLineId))} {r.kind === "SERVICE" ? "done" : "delivered"}</span>
                {l.labRejected ? <Badge tone="bad">Not accepted by the lab</Badge> : toNumber(l.rejected) > 0 ? <Badge tone="warn">{quantityText(l.rejected)} not accepted</Badge> : null}
                {l.invoiceId ? <Badge tone="neutral">Invoiced</Badge> : null}
                {l.rejectReason ? <span className="text-[12px] text-muted">{l.rejectReason}</span> : null}
              </li>
            ))}
          </ul>
          {r.note ? <p className="mt-1 break-words text-[12px] text-muted">{r.note}</p> : null}
        </li>
      ))}
    </ul>
  );
}
