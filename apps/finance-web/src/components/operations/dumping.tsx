// Raw material dumping in the warehouse: ask to dump with the material, tonnes, reason and site; finance and the general manager sign; a truck takes it out.
"use client";

import { Badge, Button, Card, date, dateTime, Dialog, EmptyState, Field, Input, NativeSelect, relative, Segmented, Skeleton, Textarea, type Tone } from "@pms/ui";
import { Download, Trash2 } from "lucide-react";
import { parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import { ConfirmDialog, DecideDialog } from "@/components/operations/bits";
import { DateRange, Toolbar, today } from "@/components/toolbar";
import { api, download, useAction, useApi } from "@/lib/api";
import { useCan } from "@/lib/me";
import { decimalInput, decimalOk, type Item, OPS, tonnesOf } from "@/lib/operations";

export type Dumping = {
  id: string; disposalNo: string; itemId: string; itemCode: string; itemName: string; quantity: string; reason: string; note: string; dumpSite: string;
  wantedOn: string; status: "PENDING" | "APPROVED" | "BOOKED" | "DUMPED" | "REJECTED" | "CANCELLED"; approvalId: string | null; appointmentId: string | null;
  appointmentNo: string | null; requestedBy: string; requestedName: string; requestedAt: string; decidedName: string | null; decidedAt: string | null;
  decisionNote: string | null; dumpedAt: string | null; cancelledName: string | null; cancelledAt: string | null; cancelReason: string | null; signedBy: string | null; signedByMe: boolean;
};

export const DUMP_REASON: Record<string, string> = {
  CONTAMINATED: "Contaminated", WET: "Wet or caked", OFF_SPEC: "Off specification", SWEEPINGS: "Spillage and sweepings", OTHER: "Other",
};

const STATUS: Record<Dumping["status"], [string, Tone]> = {
  PENDING: ["Waiting for finance and the GM", "warn"], APPROVED: ["Signed, waiting for a truck", "accent"], BOOKED: ["Truck booked", "violet"],
  DUMPED: ["Taken out", "good"], REJECTED: ["Rejected", "bad"], CANCELLED: ["Cancelled", "neutral"],
};

const BASE = `${OPS}/inventory/disposals`;
const invalidate = ["/api/v1/operations"];

export function DumpingTab({ items }: { items: Item[] }) {
  const can = useCan();
  const [status, setStatus] = useQueryState("dstatus", parseAsString.withDefault("OPEN"));
  const [from, setFrom] = useQueryState("dfrom", parseAsString.withDefault(today(-89)));
  const [to, setTo] = useQueryState("dto", parseAsString.withDefault(today()));
  const [asking, setAsking] = React.useState(false);
  const [decide, setDecide] = React.useState<{ d: Dumping; v: "approve" | "decline" } | null>(null);
  const [cancel, setCancel] = React.useState<Dumping | null>(null);
  const list = useApi<Dumping[]>(BASE, { from, to, status: status === "OPEN" || status === "ALL" ? undefined : status }, { keepPrevious: true });
  const rows = (list.data ?? []).filter((d) => status !== "OPEN" || ["PENDING", "APPROVED", "BOOKED"].includes(d.status));
  const act = useAction((x: { id: string; approve: boolean; note: string }) => api<Dumping>(`${BASE}/${x.id}/decide`, { body: { approve: x.approve, note: x.note || null } }),
    { success: (d, x) => !x.approve ? "Dumping rejected" : d.status === "PENDING" ? "Signed: finance signs next" : "Signed: the appointments office can book a truck", invalidate });
  const drop = useAction((x: { id: string; reason: string }) => api(`${BASE}/${x.id}/cancel`, { body: { reason: x.reason } }), { success: "Dumping cancelled", invalidate });
  return (
    <>
      <Toolbar>
        <Segmented value={status} onChange={(v) => setStatus(v === "OPEN" ? null : v)} options={[
          { value: "OPEN", label: "Open" }, { value: "DUMPED", label: "Taken out" }, { value: "REJECTED", label: "Rejected" }, { value: "ALL", label: "All" },
        ]} />
        <DateRange from={from} to={to} onChange={(f, t) => { setFrom(f === today(-89) ? null : f || null); setTo(t === today() ? null : t || null); }} />
        <div className="ml-auto flex gap-2">
          <Button onClick={() => download(`${BASE}/export`, { from, to, status: status === "OPEN" || status === "ALL" ? undefined : status })}><Download />Excel</Button>
          {can("RAW_MATERIALS_MANAGE") ? <Button variant="primary" onClick={() => setAsking(true)}><Trash2 />Ask to dump material</Button> : null}
        </div>
      </Toolbar>
      {!list.data ? <Skeleton className="h-40" /> : !rows.length ? <Card><EmptyState icon={<Trash2 />} title="No dumping here" description="Material thrown away is asked for here, signed by finance and the general manager, then taken out on a booked truck." /></Card> : (
        <div className="grid gap-3 lg:grid-cols-2">
          {rows.map((d) => (
            <article key={d.id} className="grid gap-2 rounded-xl border border-border bg-surface p-4 shadow-card">
              <div className="flex flex-wrap items-start justify-between gap-2">
                <div><p className="font-semibold text-ink">{d.itemName} · <span className="text-bad">{tonnesOf(d.quantity)}</span></p>
                  <p className="text-[12px] text-faint"><span className="font-mono">{d.disposalNo}</span> · {DUMP_REASON[d.reason] ?? d.reason} · to {d.dumpSite}</p></div>
                <Badge tone={STATUS[d.status][1]}>{STATUS[d.status][0]}</Badge>
              </div>
              <p className="text-[13px] text-fg">{d.note}</p>
              <p className="text-[12px] text-muted">Asked by {d.requestedName}, {relative(d.requestedAt)} · wanted {date(d.wantedOn)}
                {d.signedBy ? ` · signed by ${d.signedBy}` : ""}{d.appointmentNo ? ` · truck ${d.appointmentNo}` : ""}{d.dumpedAt ? `, left ${dateTime(d.dumpedAt)}` : ""}</p>
              {d.decisionNote && d.status === "REJECTED" ? <p className="text-[12px] text-bad">{d.decidedName}: {d.decisionNote}</p> : null}
              {d.cancelReason ? <p className="text-[12px] text-muted">Cancelled by {d.cancelledName}: {d.cancelReason}</p> : null}
              <div className="flex flex-wrap gap-2">
                {can("STOCK_APPROVE") && d.status === "PENDING" && !d.signedByMe ? <>
                  <Button size="sm" variant="primary" onClick={() => setDecide({ d, v: "approve" })}>Sign</Button>
                  <Button size="sm" variant="danger" onClick={() => setDecide({ d, v: "decline" })}>Reject</Button>
                </> : null}
                {(can("RAW_MATERIALS_MANAGE") || can("OPERATIONS_OVERSIGHT")) && (d.status === "PENDING" || d.status === "APPROVED")
                  ? <Button size="sm" variant="ghost" onClick={() => setCancel(d)}>Cancel</Button> : null}
              </div>
            </article>
          ))}
        </div>
      )}
      <AskDialog open={asking} items={items} onClose={() => setAsking(false)} />
      <DecideDialog value={decide?.v ?? null} onClose={() => setDecide(null)} what={decide?.d.disposalNo ?? ""}
        figures={decide ? [["Material", decide.d.itemName], ["Tonnes", tonnesOf(decide.d.quantity)], ["Why", DUMP_REASON[decide.d.reason] ?? decide.d.reason], ["Dump site", decide.d.dumpSite]] : undefined}
        onDecide={(approve, note) => act.mutateAsync({ id: decide!.d.id, approve, note })}>
        {decide ? <p className="text-[13px] text-fg">{decide.d.note}</p> : null}
      </DecideDialog>
      <ConfirmDialog open={!!cancel} onClose={() => setCancel(null)} title={`Cancel ${cancel?.disposalNo ?? ""}`} action="Cancel the dumping" danger
        note="required" noteLabel="Why" onConfirm={(note) => drop.mutateAsync({ id: cancel!.id, reason: note })} />
    </>
  );
}

function AskDialog({ open, items, onClose }: { open: boolean; items: Item[]; onClose: () => void }) {
  const raw = items.filter((i) => i.kind === "RAW_MATERIAL" && i.active);
  const [f, setF] = React.useState({ itemId: "", quantity: "", reason: "", note: "", dumpSite: "", wantedOn: today() });
  React.useEffect(() => { if (open) setF({ itemId: "", quantity: "", reason: "", note: "", dumpSite: "", wantedOn: today() }); }, [open]);
  const item = raw.find((i) => i.id === f.itemId);
  const onHand = item ? Number(item.inWarehouse ?? 0) : 0;
  const qtyOk = decimalOk(f.quantity, 0.001, Math.max(onHand, 0.001), 3) && Number(f.quantity) <= onHand;
  const ok = !!item && qtyOk && !!f.reason && f.note.trim().length >= 3 && f.dumpSite.trim().length >= 2 && !!f.wantedOn;
  const save = useAction(() => api(BASE, { body: { ...f, note: f.note.trim(), dumpSite: f.dumpSite.trim() } }),
    { success: "Sent to finance and the general manager to sign", invalidate, onSuccess: onClose });
  return (
    <Dialog open={open} onOpenChange={(o) => !o && onClose()} title="Ask to dump raw material"
      description="Finance and the general manager both sign it. Then the appointments office books a truck, and the tonnes come off stock when it leaves."
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" disabled={!ok} loading={save.isPending} onClick={() => save.mutate(undefined)}>Send to sign</Button></>}>
      <div className="grid gap-4 sm:grid-cols-2">
        <Field label="Raw material" className="sm:col-span-2" hint={item ? `${tonnesOf(item.inWarehouse ?? 0)} in the raw materials store` : undefined}>
          <NativeSelect value={f.itemId} onChange={(e) => setF({ ...f, itemId: e.target.value })}>
            <option value="">Choose the material</option>{raw.map((i) => <option key={i.id} value={i.id}>{i.name}</option>)}
          </NativeSelect>
        </Field>
        <Field label="Tonnes" error={f.quantity && !qtyOk ? (Number(f.quantity) > onHand ? "More than is in the store." : "Up to three decimals.") : undefined}>
          <Input inputMode="decimal" className="text-right tabular" value={f.quantity} onChange={(e) => setF({ ...f, quantity: decimalInput(e.target.value) })} />
        </Field>
        <Field label="Why">
          <NativeSelect value={f.reason} onChange={(e) => setF({ ...f, reason: e.target.value })}>
            <option value="">Choose why</option>{Object.entries(DUMP_REASON).map(([k, v]) => <option key={k} value={k}>{v}</option>)}
          </NativeSelect>
        </Field>
        <Field label="Where it is dumped"><Input value={f.dumpSite} onChange={(e) => setF({ ...f, dumpSite: e.target.value })} maxLength={200} placeholder="Approved dump site" /></Field>
        <Field label="Wanted on"><Input type="date" value={f.wantedOn} min={today()} max={today(60)} onChange={(e) => setF({ ...f, wantedOn: e.target.value })} /></Field>
        <Field label="What is wrong with it" className="sm:col-span-2"><Textarea rows={3} value={f.note} onChange={(e) => setF({ ...f, note: e.target.value })} maxLength={500} /></Field>
      </div>
    </Dialog>
  );
}
