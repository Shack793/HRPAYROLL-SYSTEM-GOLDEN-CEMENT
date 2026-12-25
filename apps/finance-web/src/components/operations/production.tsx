"use client";

import { Button, date, dateTime, Dialog, Field, Input, NativeSelect, Sheet, Skeleton, Textarea, toNumber } from "@pms/ui";
import { Plus, Trash2 } from "lucide-react";
import * as React from "react";
import { ConfirmDialog, DecideDialog, Figures, OpsBadge } from "@/components/operations/bits";
import { HistoryFold } from "@/components/history-fold";
import { Facts, today } from "@/components/toolbar";
import { api, useAction, useApi } from "@/lib/api";
import { useCan } from "@/lib/me";
import {
  type Boq, type Demand, decimalInput, type Item, type Material, MOVEMENT_KIND, OPS, type ProductionDetail, type ProductionOrder, qty, tonnesOf, UNIT,
} from "@/lib/operations";

const invalidate = ["/api/v1/operations"];

/** What a quantity made uses of one material, at the bill-of-quantities rate. */
function use(m: Pick<Material, "uom" | "qtyPerTonne">, tonnes: number): number {
  const v = tonnes * toNumber(m.qtyPerTonne);
  return m.uom === "TONNE" ? Math.round(v * 1000) / 1000 : Math.round(v);
}

/** What to issue for a plan: the rate plus its handling allowance, rounded up. */
export function required(uom: string, planned: number, perTonne: number, allowancePct: number): number {
  const v = planned * perTonne * (1 + allowancePct / 100);
  return uom === "TONNE" ? Math.ceil(v * 1000 - 1e-6) / 1000 : Math.ceil(v - 1e-9);
}

function outputTonnes(o: ProductionOrder, quantity: number): number {
  return o.uom === "BAG" ? Math.round(quantity * toNumber(o.kgPerUnit)) / 1000 : quantity;
}

type Step = null | "issue" | "output" | "complete" | "return" | "close" | "cancel" | "approve" | "decline";

/** A production order: its materials (issued, used, returned, lost), the orders it serves, and the next step for each role. */
export function OrderSheet({ id, onClose }: { id: string | null; onClose: () => void }) {
  const can = useCan();
  const detail = useApi<ProductionDetail>(id ? `${OPS}/production/orders/${id}` : null);
  const [pick, setPick] = React.useState<Step>(null);
  const d = detail.data;
  const o = d?.order;
  const base = `${OPS}/production/orders/${id}`;
  const complete = useAction(() => api(`${base}/complete`, { body: {} }), { success: "Production finished", invalidate });
  const close = useAction((note: string) => api<ProductionOrder>(`${base}/close`, { body: { note: note || null } }), {
    success: (r: ProductionOrder) => r.status === "CLOSING" ? "Sent to the supervisor with the loss" : "Order closed", invalidate });
  const cancel = useAction((note: string) => api(`${base}/cancel`, { body: { note } }), { success: "Order cancelled", invalidate });
  const decide = useAction((x: { approve: boolean; note: string }) => api(`${base}/loss/decide`, { body: { approve: x.approve, note: x.note || null } }),
    { success: (_o, x) => x.approve ? "Loss approved: order closed" : "Loss declined", invalidate });
  const left = d?.materials.filter((m) => toNumber(m.remaining) > 0) ?? [];

  return (
    <Sheet open={!!id} onOpenChange={(v) => !v && onClose()} width="max-w-4xl"
      title={o ? <span className="font-mono">{o.prodNo}</span> : "Production order"}
      subtitle={o ? `${o.productName} · ${tonnesOf(o.plannedTonnes)} planned for ${date(o.plannedFor)}` : undefined}
      actions={o ? <OpsBadge status={o.status} /> : null}>
      {!d || !o ? <Skeleton className="h-64" /> : (
        <div className="grid gap-5">
          <Facts cols={4} items={[
            ["Made", o.uom === "BAG" ? `${qty(o.outputQty, "BAG")} (${tonnesOf(o.outputTonnes)})` : tonnesOf(o.outputTonnes)],
            ["Bill of quantities", `Version ${o.boqVersion}`],
            ["Planned by", `${o.createdName}, ${date(o.createdAt)}`],
            [o.closedAt ? "Closed" : o.completedAt ? "Finished" : "Note", o.closedAt ? dateTime(o.closedAt) : o.completedAt ? dateTime(o.completedAt) : o.note],
          ]} />
          {o.status === "CLOSING" && o.lossNote ? <p className="rounded-lg border border-warn/30 bg-warn-soft px-3 py-2 text-[13px] text-warn">Loss to approve: {o.lossNote}</p> : null}
          {o.lossDecidedAt ? <p className="text-[12.5px] text-muted">Loss decided by {o.lossDecidedName}, {dateTime(o.lossDecidedAt)}{o.lossNote ? `: ${o.lossNote}` : ""}</p> : null}
          {o.cancelReason ? <p className="text-[12.5px] text-muted">Cancelled: {o.cancelReason}</p> : null}

          <section className="grid gap-2">
            <h3 className="text-[13px] font-semibold text-ink">Materials</h3>
            <div className="overflow-x-auto rounded-xl border border-border">
              <table className="w-full text-[13px]">
                <thead className="bg-surface-2 text-left text-[12px] text-muted">
                  <tr>{["Material", "Per tonne", "Required", "Issued", "Used", "Returned", "Lost", "Left"].map((h, i) => <th key={h} className={`px-3 py-2 font-medium ${i ? "text-right" : ""}`}>{h}</th>)}</tr>
                </thead>
                <tbody className="divide-y divide-border">
                  {d.materials.map((m) => (
                    <tr key={m.itemId}>
                      <td className="px-3 py-2"><p className="text-fg">{m.itemName}</p><p className="text-[11.5px] text-faint">+{toNumber(m.allowancePct)}% allowance</p></td>
                      <td className="px-3 py-2 text-right tabular text-muted">{toNumber(m.qtyPerTonne)} {UNIT[m.uom]}</td>
                      <td className="px-3 py-2 text-right tabular">{qty(m.required, m.uom)}</td>
                      <td className="px-3 py-2 text-right tabular">{qty(m.issued, m.uom)}</td>
                      <td className="px-3 py-2 text-right tabular">{qty(m.consumed, m.uom)}</td>
                      <td className="px-3 py-2 text-right tabular text-muted">{qty(m.returned, m.uom)}</td>
                      <td className="px-3 py-2 text-right tabular text-muted">{qty(m.lost, m.uom)}</td>
                      <td className={`px-3 py-2 text-right font-semibold tabular ${toNumber(m.remaining) > 0 ? "text-ink" : "text-faint"}`}>{qty(m.remaining, m.uom)}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          </section>

          {d.demands.length ? (
            <section className="grid gap-2">
              <h3 className="text-[13px] font-semibold text-ink">For confirmed orders</h3>
              <ul className="grid gap-1 text-[13px]">{d.demands.map((x) => <li key={x.sales_order_id} className="flex justify-between gap-3"><span><span className="font-mono">{x.sales_order_no}</span> · {x.customer_name}</span><span className="tabular">{tonnesOf(x.tonnes)}</span></li>)}</ul>
            </section>
          ) : null}

          {d.transactions.length ? (
            <HistoryFold title="History" count={d.transactions.length} noun="entry"
              latest={(() => { const t = d.transactions.reduce((m, x) => (!m || x.occurred_at > m.occurred_at ? x : m)); return { text: MOVEMENT_KIND[t.kind] ?? t.kind, at: t.occurred_at }; })()}>
              <ul className="grid gap-2">
                {d.transactions.map((x) => (
                  <li key={x.id} className="rounded-lg border border-border bg-surface px-3 py-2 text-[13px]">
                    <p className="font-medium text-fg">{MOVEMENT_KIND[x.kind] ?? x.kind}{x.quantity ? ` · ${qty(x.quantity, o.uom)}` : ""}{x.tonnes && o.uom === "BAG" ? ` (${tonnesOf(x.tonnes)})` : ""}</p>
                    {x.lines?.length ? <p className="text-[12px] text-muted">{x.lines.map((l) => `${l.name} ${qty(l.quantity, l.uom)}`).join(" · ")}</p> : null}
                    <p className="text-[12px] text-faint">{x.actor_name}, {dateTime(x.occurred_at)}{x.note ? ` · ${x.note}` : ""}</p>
                  </li>
                ))}
              </ul>
            </HistoryFold>
          ) : null}

          <div className="flex flex-wrap gap-2 border-t border-border pt-4">
            {can("RAW_MATERIALS_MANAGE") && ["PLANNED", "IN_PROGRESS"].includes(o.status) ? <Button variant="primary" onClick={() => setPick("issue")}>Issue material</Button> : null}
            {can("FINISHED_GOODS_MANAGE") && o.status === "IN_PROGRESS" ? <Button variant="primary" onClick={() => setPick("output")}>Record output</Button> : null}
            {can("FINISHED_GOODS_MANAGE") && o.status === "IN_PROGRESS" && toNumber(o.outputQty) > 0 ? <Button onClick={() => setPick("complete")}>Finish production</Button> : null}
            {can("RAW_MATERIALS_MANAGE") && ["IN_PROGRESS", "COMPLETED"].includes(o.status) && left.length ? <Button onClick={() => setPick("return")}>Return unused material</Button> : null}
            {can("RAW_MATERIALS_MANAGE") && o.status === "COMPLETED" ? <Button variant="primary" onClick={() => setPick("close")}>Close the order</Button> : null}
            {can("OPERATIONS_APPROVE") && o.status === "CLOSING" ? <><Button variant="primary" onClick={() => setPick("approve")}>Approve the loss</Button><Button variant="ghost" className="text-bad hover:text-bad" onClick={() => setPick("decline")}>Decline</Button></> : null}
            {can("FINISHED_GOODS_MANAGE") && ["PLANNED", "IN_PROGRESS"].includes(o.status) && toNumber(o.outputQty) === 0 ? <Button variant="ghost" className="text-bad hover:text-bad" onClick={() => setPick("cancel")}>Cancel</Button> : null}
          </div>
        </div>
      )}
      {o && d ? <>
        <MaterialsDialog mode="issue" order={o} materials={d.materials} open={pick === "issue"} onClose={() => setPick(null)} />
        <MaterialsDialog mode="return" order={o} materials={d.materials} open={pick === "return"} onClose={() => setPick(null)} />
        <OutputDialog order={o} materials={d.materials} open={pick === "output"} onClose={() => setPick(null)} />
        <ConfirmDialog open={pick === "complete"} onClose={() => setPick(null)} title={`Finish ${o.prodNo}`} description="No more output is recorded on it. Unused material then goes back to the store."
          figures={[["Planned", tonnesOf(o.plannedTonnes)], ["Made", o.uom === "BAG" ? `${qty(o.outputQty, "BAG")} (${tonnesOf(o.outputTonnes)})` : tonnesOf(o.outputTonnes)]]}
          action="Finish production" onConfirm={() => complete.mutateAsync(undefined)} />
        <ConfirmDialog open={pick === "close"} onClose={() => setPick(null)} title={`Close ${o.prodNo}`}
          description={left.length ? "Material is still in production. Return it first, or explain the loss: the operations supervisor decides." : "Everything issued is used or back in the store."}
          figures={left.length ? left.map((m) => [`${m.itemName} left`, qty(m.remaining, m.uom)] as [string, string]) : [["Left in production", "Nothing"]]}
          action={left.length ? "Send the loss for approval" : "Close order"} note={left.length ? "required" : undefined} noteLabel="What happened to it"
          onConfirm={(note) => close.mutateAsync(note)} />
        <ConfirmDialog open={pick === "cancel"} onClose={() => setPick(null)} title={`Cancel ${o.prodNo}`} description="Return any issued material before cancelling."
          action="Cancel order" danger note="required" noteLabel="Reason" onConfirm={(note) => cancel.mutateAsync(note)} />
        <DecideDialog value={pick === "approve" ? "approve" : pick === "decline" ? "decline" : null} onClose={() => setPick(null)} what={`the loss on ${o.prodNo}`}
          figures={left.map((m) => [m.itemName, qty(m.remaining, m.uom)] as [string, string])} onDecide={(approve, note) => decide.mutateAsync({ approve, note })}>
          {o.lossNote ? <p className="text-[13px] text-fg">{o.lossNote}</p> : null}
        </DecideDialog>
      </> : null}
    </Sheet>
  );
}

function MaterialsDialog({ mode, order, materials, open, onClose }: { mode: "issue" | "return"; order: ProductionOrder; materials: Material[]; open: boolean; onClose: () => void }) {
  const [lines, setLines] = React.useState<Record<string, string>>({});
  const [note, setNote] = React.useState("");
  React.useEffect(() => {
    if (!open) return;
    setNote("");
    setLines(Object.fromEntries(materials.map((m) => {
      const v = mode === "issue" ? Math.max(0, toNumber(m.required) - toNumber(m.issued)) : toNumber(m.remaining);
      return [m.itemId, v > 0 ? String(m.uom === "TONNE" ? Math.round(v * 1000) / 1000 : Math.round(v)) : ""];
    })));
  }, [open, materials, mode]);
  const chosen = materials.filter((m) => toNumber(lines[m.itemId]) > 0);
  const save = useAction(() => api(`${OPS}/production/orders/${order.id}/${mode}`, { body: { note: note || null, lines: chosen.map((m) => ({ itemId: m.itemId, quantity: lines[m.itemId] })) } }),
    { success: mode === "issue" ? "Material issued to production" : "Material returned to the store", invalidate });
  return (
    <ConfirmDialog open={open} onClose={onClose} wide title={mode === "issue" ? `Issue material to ${order.prodNo}` : `Return unused material from ${order.prodNo}`}
      description={mode === "issue" ? "From the raw-material store to production. The required quantity includes the handling allowance." : "From production back to the raw-material store."}
      figures={chosen.map((m) => [m.itemName, qty(lines[m.itemId], m.uom)] as [string, string])}
      action={mode === "issue" ? "Issue" : "Return"} disabled={!chosen.length} onConfirm={() => save.mutateAsync(undefined)}>
      <div className="overflow-hidden rounded-xl border border-border">
        <table className="w-full text-[13px]">
          <thead className="bg-surface-2 text-left text-[12px] text-muted"><tr><th className="px-3 py-2 font-medium">Material</th><th className="px-3 py-2 text-right font-medium">{mode === "issue" ? "Required" : "Issued"}</th><th className="px-3 py-2 text-right font-medium">{mode === "issue" ? "Issued so far" : "Left"}</th><th className="w-40 px-3 py-2 text-right font-medium">{mode === "issue" ? "Issue now" : "Return"}</th></tr></thead>
          <tbody className="divide-y divide-border">
            {materials.map((m) => (
              <tr key={m.itemId}><td className="px-3 py-2">{m.itemName}</td>
                <td className="px-3 py-2 text-right tabular text-muted">{qty(mode === "issue" ? m.required : m.issued, m.uom)}</td>
                <td className="px-3 py-2 text-right tabular text-muted">{qty(mode === "issue" ? m.issued : m.remaining, m.uom)}</td>
                <td className="px-3 py-1.5"><Input inputMode="decimal" aria-label={`${m.itemName} quantity`} value={lines[m.itemId] ?? ""} onChange={(e) => setLines({ ...lines, [m.itemId]: decimalInput(e.target.value) })} className="h-8 text-right tabular" /></td></tr>
            ))}
          </tbody>
        </table>
      </div>
      <Field label="Note (optional)"><Textarea rows={2} value={note} onChange={(e) => setNote(e.target.value)} maxLength={500} /></Field>
    </ConfirmDialog>
  );
}

function OutputDialog({ order, materials, open, onClose }: { order: ProductionOrder; materials: Material[]; open: boolean; onClose: () => void }) {
  const [quantity, setQuantity] = React.useState("");
  const [note, setNote] = React.useState("");
  React.useEffect(() => { if (open) { setQuantity(""); setNote(""); } }, [open]);
  const n = toNumber(quantity);
  const t = n ? outputTonnes(order, n) : 0;
  const short = materials.filter((m) => use(m, t) > toNumber(m.remaining));
  const save = useAction(() => api(`${OPS}/production/orders/${order.id}/output`, { body: { quantity, note: note || null } }),
    { success: "Output recorded: in the finished-goods store", invalidate });
  return (
    <ConfirmDialog open={open} onClose={onClose} title={`Record output on ${order.prodNo}`}
      description="It goes into the finished-goods store, and the materials it used come off what was issued."
      figures={[["Made", n ? (order.uom === "BAG" ? `${qty(n, "BAG")} = ${tonnesOf(t)}` : tonnesOf(t)) : "—"],
        ...materials.map((m) => [`${m.itemName} used`, n ? qty(use(m, t), m.uom) : "—"] as [string, string])]}
      action="Record output" disabled={!n || short.length > 0} onConfirm={() => save.mutateAsync(undefined)}>
      <Field label={order.uom === "BAG" ? "Bags made" : "Tonnes made"}>
        <Input inputMode="decimal" autoFocus value={quantity} onChange={(e) => setQuantity(order.uom === "BAG" ? e.target.value.replace(/\D/g, "") : decimalInput(e.target.value))} className="text-right tabular" />
      </Field>
      {short.length ? <p className="text-[12.5px] text-bad">Not enough issued: {short.map((m) => `${m.itemName} needs ${qty(use(m, t), m.uom)}, ${qty(m.remaining, m.uom)} left`).join("; ")}. Issue more first.</p> : null}
      <Field label="Note (optional)"><Input value={note} onChange={(e) => setNote(e.target.value)} maxLength={500} placeholder="Shift, line" /></Field>
    </ConfirmDialog>
  );
}

/* ------------------------------------------------------------------ bills of quantities */

export function BoqSheet({ boq, onClose, onEdit }: { boq: Boq | null; onClose: () => void; onEdit: (b: Boq, asNew: boolean) => void }) {
  const can = useCan();
  const [pick, setPick] = React.useState<null | "submit" | "discard" | "approve" | "decline">(null);
  const base = `${OPS}/production/boqs/${boq?.id}`;
  const submit = useAction(() => api(`${base}/submit`, { body: {} }), { success: "Sent to the supervisor", invalidate, onSuccess: onClose });
  const discard = useAction(() => api(base, { method: "DELETE" }), { success: "Draft discarded", invalidate, onSuccess: onClose });
  const decide = useAction((x: { approve: boolean; note: string }) => api(`${base}/decide`, { body: { approve: x.approve, note: x.note || null } }),
    { success: (_o, x) => x.approve ? "Approved: now used for new production orders" : "Declined", invalidate, onSuccess: onClose });
  const mass = boq?.lines.filter((l) => l.uom === "TONNE").reduce((s, l) => s + toNumber(l.qtyPerTonne), 0) ?? 0;
  return (
    <Sheet open={!!boq} onOpenChange={(v) => !v && onClose()} width="max-w-3xl" title={boq ? `${boq.productName}` : "Bill of quantities"}
      subtitle={boq ? `Version ${boq.version} · by ${boq.createdName}, ${date(boq.createdAt)}` : undefined} actions={boq ? <OpsBadge status={boq.status} /> : null}>
      {boq ? (
        <div className="grid gap-4">
          {boq.note ? <p className="text-[13px] text-fg">{boq.note}</p> : null}
          <div className="overflow-hidden rounded-xl border border-border">
            <table className="w-full text-[13px]">
              <thead className="bg-surface-2 text-left text-[12px] text-muted"><tr><th className="px-3 py-2 font-medium">Material</th><th className="px-3 py-2 text-right font-medium">Per tonne of cement</th><th className="px-3 py-2 text-right font-medium">Handling allowance</th></tr></thead>
              <tbody className="divide-y divide-border">
                {boq.lines.map((l) => <tr key={l.itemId}><td className="px-3 py-2">{l.itemName}</td><td className="px-3 py-2 text-right tabular">{toNumber(l.qtyPerTonne)} {UNIT[l.uom]}</td><td className="px-3 py-2 text-right tabular text-muted">{toNumber(l.allowancePct)}%</td></tr>)}
              </tbody>
            </table>
          </div>
          <p className="text-[12.5px] text-muted">Raw materials: {mass.toFixed(3)} t per tonne of cement.</p>
          {boq.decidedAt ? <p className="text-[12.5px] text-muted">{boq.decidedName}, {dateTime(boq.decidedAt)}{boq.decisionNote ? `: ${boq.decisionNote}` : ""}</p> : null}
          <div className="flex flex-wrap gap-2 border-t border-border pt-4">
            {can("BOQ_EDIT") && boq.status === "DRAFT" ? <>
              <Button variant="primary" onClick={() => setPick("submit")}>Send for approval</Button>
              <Button onClick={() => onEdit(boq, false)}>Edit</Button>
              <Button variant="ghost" className="text-bad hover:text-bad" onClick={() => setPick("discard")}>Discard</Button>
            </> : null}
            {can("BOQ_EDIT") && ["ACTIVE", "REJECTED", "RETIRED"].includes(boq.status) ? <Button onClick={() => onEdit(boq, true)}>Start a new version from this</Button> : null}
            {can("OPERATIONS_APPROVE") && boq.status === "SUBMITTED" ? <>
              <Button variant="primary" onClick={() => setPick("approve")}>Approve</Button>
              <Button variant="ghost" className="text-bad hover:text-bad" onClick={() => setPick("decline")}>Decline</Button>
            </> : null}
          </div>
        </div>
      ) : null}
      <ConfirmDialog open={pick === "submit"} onClose={() => setPick(null)} title="Send for approval" description="The operations supervisor approves it; it then replaces the version in use."
        action="Send" onConfirm={() => submit.mutateAsync(undefined)} />
      <ConfirmDialog open={pick === "discard"} onClose={() => setPick(null)} title="Discard this draft" action="Discard" danger onConfirm={() => discard.mutateAsync(undefined)} />
      <DecideDialog value={pick === "approve" ? "approve" : pick === "decline" ? "decline" : null} onClose={() => setPick(null)} what={boq ? `${boq.productName}, version ${boq.version}` : ""}
        figures={boq?.lines.map((l) => [l.itemName, `${toNumber(l.qtyPerTonne)} ${UNIT[l.uom]} per t, +${toNumber(l.allowancePct)}%`] as [string, string])}
        onDecide={(approve, note) => decide.mutateAsync({ approve, note })} />
    </Sheet>
  );
}

type Line = { itemId: string; qtyPerTonne: string; allowancePct: string };

/** A new bill of quantities or a draft being changed. */
export function BoqEditor({ value, onClose, items }: { value: { boq: Boq | null; asNew: boolean } | null; onClose: () => void; items: Item[] }) {
  const products = items.filter((i) => i.kind === "FINISHED_GOOD" && i.active);
  const materials = items.filter((i) => i.kind !== "FINISHED_GOOD" && i.active);
  const [sku, setSku] = React.useState("");
  const [note, setNote] = React.useState("");
  const [lines, setLines] = React.useState<Line[]>([]);
  React.useEffect(() => {
    if (!value) return;
    const b = value.boq;
    setSku(b?.productSku ?? products[0]?.sku ?? "");
    setNote(value.asNew ? "" : b?.note ?? "");
    setLines(b ? b.lines.map((l) => ({ itemId: l.itemId, qtyPerTonne: String(toNumber(l.qtyPerTonne)), allowancePct: String(toNumber(l.allowancePct)) })) : [{ itemId: "", qtyPerTonne: "", allowancePct: "1" }]);
  }, [value]); // eslint-disable-line react-hooks/exhaustive-deps
  const editing = value?.boq && !value.asNew ? value.boq : null;
  const product = products.find((p) => p.sku === sku);
  const mass = lines.reduce((s, l) => s + (materials.find((m) => m.id === l.itemId)?.uom === "TONNE" ? toNumber(l.qtyPerTonne) : 0), 0);
  const save = useAction(() => api(editing ? `${OPS}/production/boqs/${editing.id}` : `${OPS}/production/boqs`, {
    method: editing ? "PUT" : "POST", body: { productSku: sku, note: note || null, lines: lines.filter((l) => l.itemId).map((l) => ({ itemId: l.itemId, qtyPerTonne: l.qtyPerTonne, allowancePct: l.allowancePct || "0" })) },
  }), { success: editing ? "Draft saved" : "Draft created: send it for approval when ready", invalidate, onSuccess: onClose });
  const ok = !!sku && lines.some((l) => l.itemId && toNumber(l.qtyPerTonne) > 0);
  const set = (i: number, patch: Partial<Line>) => setLines(lines.map((l, j) => j === i ? { ...l, ...patch } : l));
  return (
    <Dialog open={!!value} onOpenChange={(v) => !v && onClose()} className="max-w-2xl" title={editing ? `Edit draft, version ${editing.version}` : "New bill of quantities"}
      description="Material per tonne of cement made. It is used for new production orders once the operations supervisor approves it."
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" disabled={!ok} loading={save.isPending} onClick={() => save.mutate(undefined)}>Save draft</Button></>}>
      <div className="grid gap-4">
        <Field label="Product">
          <NativeSelect value={sku} onChange={(e) => setSku(e.target.value)} disabled={!!editing}>{products.map((p) => <option key={p.id} value={p.sku ?? ""}>{p.name}</option>)}</NativeSelect>
        </Field>
        <div className="grid gap-2">
          {lines.map((l, i) => (
            <div key={i} className="grid grid-cols-[1fr_120px_110px_36px] items-end gap-2">
              <Field label={i ? "" : "Material"}><NativeSelect value={l.itemId} onChange={(e) => set(i, { itemId: e.target.value })}><option value="">Choose…</option>{materials.map((m) => <option key={m.id} value={m.id}>{m.name}</option>)}</NativeSelect></Field>
              <Field label={i ? "" : "Per tonne"}><Input inputMode="decimal" value={l.qtyPerTonne} onChange={(e) => set(i, { qtyPerTonne: decimalInput(e.target.value) })} className="text-right tabular" aria-label="Per tonne" /></Field>
              <Field label={i ? "" : "Allowance %"}><Input inputMode="decimal" value={l.allowancePct} onChange={(e) => set(i, { allowancePct: decimalInput(e.target.value) })} className="text-right tabular" aria-label="Allowance" /></Field>
              <Button size="icon" variant="ghost" aria-label="Remove line" onClick={() => setLines(lines.filter((_, j) => j !== i))} disabled={lines.length === 1}><Trash2 /></Button>
            </div>
          ))}
          <Button size="sm" variant="ghost" className="justify-self-start" onClick={() => setLines([...lines, { itemId: "", qtyPerTonne: "", allowancePct: "1" }])}><Plus />Add a material</Button>
        </div>
        <Figures rows={[["Raw materials per tonne", `${mass.toFixed(3)} t (0.900 to 1.100 expected)`],
          ...(product?.uom === "BAG" && product.kgPerUnit ? [["Paper bags per tonne, at least", String(Math.ceil(1000 / toNumber(product.kgPerUnit)))] as [string, string]] : [])]} />
        <Field label="Note (optional)"><Textarea rows={2} value={note} onChange={(e) => setNote(e.target.value)} maxLength={500} placeholder="Where the ratios come from" /></Field>
      </div>
    </Dialog>
  );
}

/* ------------------------------------------------------------------ planning */

export function PlanDialog({ value, onClose, onPlanned }: { value: { sku?: string } | null; onClose: () => void; onPlanned: (o: ProductionOrder) => void }) {
  const items = useApi<Item[]>(value ? `${OPS}/inventory/items` : null);
  const boqs = useApi<Boq[]>(value ? `${OPS}/production/boqs` : null);
  const demand = useApi<Demand[]>(value ? `${OPS}/production/demand` : null);
  const active = (boqs.data ?? []).filter((b) => b.status === "ACTIVE");
  const [sku, setSku] = React.useState("");
  const [tonnes, setTonnes] = React.useState("");
  const [day, setDay] = React.useState(today());
  const [note, setNote] = React.useState("");
  const [take, setTake] = React.useState<Record<string, string>>({});
  React.useEffect(() => { if (value) { setSku(value.sku ?? ""); setTonnes(""); setDay(today()); setNote(""); setTake({}); } }, [value]);
  React.useEffect(() => { if (value && !sku && active[0]) setSku(active[0].productSku); }, [value, sku, active]);
  const boq = active.find((b) => b.productSku === sku);
  const orders = (demand.data ?? []).filter((x) => x.sku === sku && toNumber(x.remaining) > 0);
  const planned = toNumber(tonnes);
  const allocated = Object.values(take).reduce((s, v) => s + toNumber(v), 0);
  const stock = new Map((items.data ?? []).map((i) => [i.id, i]));
  const needs = boq?.lines.map((l) => ({ l, need: required(l.uom, planned, toNumber(l.qtyPerTonne), toNumber(l.allowancePct)), have: toNumber(stock.get(l.itemId)?.inWarehouse) })) ?? [];
  const save = useAction(() => api<ProductionOrder>(`${OPS}/production/orders`, { body: {
    productSku: sku, plannedTonnes: tonnes, plannedFor: day, note: note || null,
    demands: orders.filter((x) => toNumber(take[x.salesOrderId]) > 0).map((x) => ({ salesOrderId: x.salesOrderId, tonnes: take[x.salesOrderId] })),
  } }), { success: (o) => `${o.prodNo} planned`, invalidate, onSuccess: (o) => { onClose(); onPlanned(o); } });
  const ok = !!boq && planned > 0 && allocated <= planned + 1e-9;
  return (
    <Dialog open={!!value} onOpenChange={(v) => !v && onClose()} className="max-w-2xl" title="Plan production"
      description="From the approved bill of quantities. Set it against the confirmed orders it is made for."
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" disabled={!ok} loading={save.isPending} onClick={() => save.mutate(undefined)}>Plan</Button></>}>
      <div className="grid gap-4">
        <div className="grid gap-4 sm:grid-cols-3">
          <Field label="Product" className="sm:col-span-3">
            <NativeSelect value={sku} onChange={(e) => { setSku(e.target.value); setTake({}); }}>
              {active.length ? null : <option value="">No approved bill of quantities</option>}
              {active.map((b) => <option key={b.id} value={b.productSku}>{b.productName} (version {b.version})</option>)}
            </NativeSelect>
          </Field>
          <Field label="Tonnes to make"><Input inputMode="decimal" autoFocus value={tonnes} onChange={(e) => setTonnes(decimalInput(e.target.value))} className="text-right tabular" /></Field>
          <Field label="For"><Input type="date" value={day} onChange={(e) => setDay(e.target.value)} /></Field>
          <Field label="Note (optional)"><Input value={note} onChange={(e) => setNote(e.target.value)} maxLength={500} placeholder="Shift, mill" /></Field>
        </div>
        {orders.length ? (
          <div className="grid gap-2">
            <p className="text-[13px] font-medium text-fg">Confirmed orders waiting for it</p>
            {orders.map((x) => (
              <div key={x.salesOrderId} className="grid grid-cols-[1fr_120px] items-center gap-3 rounded-lg border border-border px-3 py-2 text-[13px]">
                <span><span className="font-mono">{x.orderNo}</span> · {x.customerName} · {tonnesOf(x.remaining)} to plan{x.scheduledDate ? ` · ${date(x.scheduledDate)}` : ""}</span>
                <Input inputMode="decimal" aria-label={`Tonnes for ${x.orderNo}`} placeholder="0" value={take[x.salesOrderId] ?? ""} onChange={(e) => setTake({ ...take, [x.salesOrderId]: decimalInput(e.target.value) })} className="h-8 text-right tabular" />
              </div>
            ))}
            {allocated > planned ? <p className="text-[12.5px] text-bad">More is set against orders than planned.</p> : null}
          </div>
        ) : <p className="text-[12.5px] text-muted">No confirmed orders are waiting for this product.</p>}
        {needs.length && planned > 0 ? (
          <Figures rows={needs.map(({ l, need, have }) => [l.itemName, <span key={l.itemId} className={need > have ? "text-bad" : undefined}>{qty(need, l.uom)} needed · {qty(have, l.uom)} in the store</span>] as [React.ReactNode, React.ReactNode])} />
        ) : null}
      </div>
    </Dialog>
  );
}
