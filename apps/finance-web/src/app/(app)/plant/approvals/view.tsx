"use client";

import { Button, Card, CardHeader, PageHeader, relative, Skeleton, toNumber } from "@pms/ui";
import { ChevronRight } from "lucide-react";
import * as React from "react";
import { DecideButtons, DecideDialog, OpsBadge, Tile } from "@/components/operations/bits";
import { BoqSheet, BoqEditor, OrderSheet } from "@/components/operations/production";
import { AdjustmentCard, CountSheet } from "@/components/operations/stock";
import { TicketSheet } from "@/components/operations/ticket-sheet";
import { today } from "@/components/toolbar";
import { api, useAction, useApi } from "@/lib/api";
import {
  type Adjustment, type Boq, type Count, type Item, kg, LOCATION, OPS, type ProductionOrder, REASON, signedQty, type Ticket, tonnesOf,
} from "@/lib/operations";

const invalidate = ["/api/v1/operations"];

/** Everything waiting for the operations supervisor, in one place. Each decision goes to the person who asked. */
export default function OperationsApprovals() {
  const held = useApi<Ticket[]>(`${OPS}/weighbridge/tickets`, { source: "MANUAL", review: "PENDING", from: today(-60), to: today() }, { refetchInterval: 30_000 });
  const adjustments = useApi<Adjustment[]>(`${OPS}/inventory/adjustments`, { status: "PENDING" }, { refetchInterval: 30_000 });
  const counts = useApi<Count[]>(`${OPS}/inventory/counts`, { status: "SUBMITTED" }, { refetchInterval: 30_000 });
  const losses = useApi<ProductionOrder[]>(`${OPS}/production/orders`, { status: "CLOSING" }, { refetchInterval: 30_000 });
  const boqs = useApi<Boq[]>(`${OPS}/production/boqs`, undefined, { refetchInterval: 60_000 });
  const items = useApi<Item[]>(`${OPS}/inventory/items`);
  const submitted = (boqs.data ?? []).filter((b) => b.status === "SUBMITTED");
  const [ticket, setTicket] = React.useState<string | null>(null);
  const [order, setOrder] = React.useState<string | null>(null);
  const [count, setCount] = React.useState<Count | null>(null);
  const [boq, setBoq] = React.useState<Boq | null>(null);
  const [edit, setEdit] = React.useState<{ boq: Boq | null; asNew: boolean } | null>(null);
  const [adj, setAdj] = React.useState<{ a: Adjustment; v: "approve" | "decline" } | null>(null);
  const decideAdj = useAction((x: { id: string; approve: boolean; note: string }) => api(`${OPS}/inventory/adjustments/${x.id}/decide`, { body: { approve: x.approve, note: x.note || null } }),
    { success: (_o, x) => x.approve ? "Adjustment approved: stock updated" : "Adjustment declined", invalidate });
  const manual = (held.data ?? []).filter((t) => !t.voidedAt);
  const loading = [held, adjustments, counts, losses, boqs].some((q) => !q.data);
  const total = manual.length + (adjustments.data?.length ?? 0) + (counts.data?.length ?? 0) + (losses.data?.length ?? 0) + submitted.length;

  return (
    <>
      <PageHeader eyebrow="Plant operations" title="Operations approvals" />
      <div className="mb-5 grid grid-cols-2 gap-3 md:grid-cols-5">
        <Tile label="Manual entries" value={held.data ? manual.length : "—"} tone={manual.length ? "warn" : undefined} />
        <Tile label="Adjustments" value={adjustments.data?.length ?? "—"} />
        <Tile label="Stock counts" value={counts.data?.length ?? "—"} />
        <Tile label="Production losses" value={losses.data?.length ?? "—"} />
        <Tile label="Bills of quantities" value={submitted.length} />
      </div>
      {loading ? <Skeleton className="h-64" /> : !total ? (
        <Card className="px-6 py-14 text-center"><p className="text-[15px] font-semibold text-ink">Nothing is waiting for you</p><p className="mt-1 text-[13px] text-muted">New requests appear here as they come in.</p></Card>
      ) : (
        <div className="grid gap-5 xl:grid-cols-2">
          {manual.length ? (
            <Queue title="Manual weighbridge entries">
              {manual.slice(0, 12).map((t) => (
                <Row key={t.id} onClick={() => setTicket(t.id)} title={<><span className="font-mono">{t.ticketNo}</span> · {t.vehicleReg} · {t.operation === "DISPATCH" ? t.customerName : t.supplierName ?? t.material}</>}
                  sub={`${t.reason}${t.supervisor ? `, authorised by ${t.supervisor}` : ""} · net ${kg(t.netKg)} · ${t.operatorName} · ${relative(t.createdAt)}`} />
              ))}
            </Queue>
          ) : null}
          {adjustments.data?.length ? (
            <Queue title="Stock adjustments">
              <li className="grid gap-3 p-4">{adjustments.data.map((a) => <AdjustmentCard key={a.id} a={a} onDecide={(v) => setAdj({ a, v })} />)}</li>
            </Queue>
          ) : null}
          {counts.data?.length ? (
            <Queue title="Stock counts">
              {counts.data.map((c) => (
                <Row key={c.id} onClick={() => setCount(c)} title={<><span className="font-mono">{c.countNo}</span> · {LOCATION[c.location]}</>}
                  sub={`${c.lines.length} items, ${c.lines.filter((l) => toNumber(l.variance) !== 0).length} different · ${c.countedName}, ${relative(c.countedAt)}`} />
              ))}
            </Queue>
          ) : null}
          {losses.data?.length ? (
            <Queue title="Production losses">
              {losses.data.map((o) => (
                <Row key={o.id} onClick={() => setOrder(o.id)} title={<><span className="font-mono">{o.prodNo}</span> · {o.productName}</>}
                  sub={`${o.lossNote ?? ""} · ${tonnesOf(o.outputTonnes)} made of ${tonnesOf(o.plannedTonnes)}`} />
              ))}
            </Queue>
          ) : null}
          {submitted.length ? (
            <Queue title="Bills of quantities">
              {submitted.map((b) => (
                <Row key={b.id} onClick={() => setBoq(b)} title={<>{b.productName} · version {b.version}</>}
                  sub={`${b.lines.map((l) => `${l.itemName} ${toNumber(l.qtyPerTonne)}`).join(" · ")} · by ${b.createdName}`} badge={<OpsBadge status={b.status} />} />
              ))}
            </Queue>
          ) : null}
        </div>
      )}
      <TicketSheet id={ticket} onClose={() => setTicket(null)} />
      <OrderSheet id={order} onClose={() => setOrder(null)} />
      <CountSheet count={count} onClose={() => setCount(null)} />
      <BoqSheet boq={boq} onClose={() => setBoq(null)} onEdit={(b, asNew) => { setBoq(null); setEdit({ boq: b, asNew }); }} />
      <BoqEditor value={edit} onClose={() => setEdit(null)} items={items.data ?? []} />
      <DecideDialog value={adj?.v ?? null} onClose={() => setAdj(null)} what={adj?.a.adjNo ?? ""}
        figures={adj ? [["Material", adj.a.itemName], ["Where", LOCATION[adj.a.location]], ["Change", signedQty(adj.a.quantity, adj.a.uom)], ["Reason", REASON[adj.a.reason] ?? adj.a.reason]] : undefined}
        onDecide={(approve, note) => decideAdj.mutateAsync({ id: adj!.a.id, approve, note })}>
        {adj ? <p className="text-[13px] text-fg">{adj.a.note}</p> : null}
      </DecideDialog>
    </>
  );
}

function Queue({ title, description, children }: { title: string; description?: string; children: React.ReactNode }) {
  return (
    <Card>
      <CardHeader title={title} />
      <ul className="divide-y divide-border border-t border-border">{children}</ul>
    </Card>
  );
}

function Row({ title, sub, onClick, badge }: { title: React.ReactNode; sub: string; onClick: () => void; badge?: React.ReactNode }) {
  return (
    <li>
      <Button variant="ghost" onClick={onClick} className="h-auto w-full justify-between gap-3 rounded-none px-5 py-3 text-left font-normal">
        <span className="grid min-w-0 gap-0.5">
          <span className="truncate text-[13.5px] font-medium text-ink">{title}</span>
          <span className="truncate text-[12px] text-muted">{sub}</span>
        </span>
        <span className="flex shrink-0 items-center gap-2">{badge}<ChevronRight className="size-4 text-faint" /></span>
      </Button>
    </li>
  );
}
