// General manager's plant overview: what waits for a decision and one card per area, each linking to its page.
"use client";

import { Button, date, money, PageHeader, Skeleton, toNumber } from "@pms/ui";
import Link from "next/link";
import * as React from "react";
import { invalidate } from "@/app/(app)/procurement/parts";
import { ConfirmDialog, Tile } from "@/components/operations/bits";
import { DUMP_REASON, type Dumping } from "@/components/operations/dumping";
import { MillTests } from "@/components/operations/mill-tests";
import { MiniTable, Section } from "@/components/toolbar";
import { api, useAction, useApi } from "@/lib/api";
import { useCan } from "@/lib/me";
import { type Budget, label, type Order, type Overview as PurchasingOverview, PROC, type Requisition, URGENCY } from "@/lib/procurement";
import { type Adjustment, type Count, type FleetSummary, LOCATION, OPS, type ProductionSummary, REASON, signedQty, tonnesOf, type WeighbridgeSummary } from "@/lib/operations";
import type { PlanSummary } from "@/lib/planning";
import type { Overview as HseOverview } from "@/lib/hse";
import type { Overview as LabOverview, Summary as LabSummary } from "@/lib/lab";

type Decision = { kind: "requisition" | "order"; id: string; no: string; title: string; mode: "approve" | "return" | "reject"; budget?: Budget | null };

const GRID = "grid grid-cols-2 gap-3 md:grid-cols-3";

function Failed({ what }: { what: string }) {
  return <p className="rounded-xl border border-border bg-surface p-4 text-[13px] text-muted">{what} could not be loaded just now.</p>;
}

function Area({ title, href, link, loading, failed, tiles, children }: { title: string; href: string; link: string; loading: boolean; failed: boolean; tiles: number; children: React.ReactNode }) {
  return (
    <Section title={title} actions={<Link href={href} className="text-[12.5px] text-accent hover:underline">{link}</Link>}>
      {failed ? <Failed what={title} /> : loading ? <div className={`${GRID}${tiles === 4 ? " xl:grid-cols-4" : ""}`}>{Array.from({ length: tiles }, (_, i) => <Skeleton key={i} className="h-24" />)}</div> : children}
    </Section>
  );
}

type StockRow = { kind: "dumping" | "adjustment"; id: string; no: string; what: string; why: string; who: string; at: string; href: string };

function Approvals() {
  const can = useCan();
  const stock = can("STOCK_APPROVE");
  const reqs = useApi<Requisition[]>(`${PROC}/requisitions`, { view: "TO_APPROVE" }, { refetchInterval: 60_000 });
  const orders = useApi<Order[]>(`${PROC}/orders`, { view: "TO_APPROVE" }, { refetchInterval: 60_000 });
  const dumping = useApi<Dumping[]>(stock ? `${OPS}/inventory/disposals` : null, { status: "PENDING" }, { refetchInterval: 60_000 });
  const adjustments = useApi<Adjustment[]>(stock ? `${OPS}/inventory/adjustments` : null, { status: "PENDING" }, { refetchInterval: 60_000 });
  const counts = useApi<Count[]>(stock ? `${OPS}/inventory/counts` : null, { status: "SUBMITTED" }, { refetchInterval: 60_000 });
  const [pick, setPick] = React.useState<Decision | null>(null);
  const [sign, setSign] = React.useState<(StockRow & { approve: boolean }) | null>(null);
  const decide = useAction(({ d, note }: { d: Decision; note: string }) =>
    api(`${PROC}/${d.kind === "order" ? "orders" : "requisitions"}/${d.id}/${d.mode}`, { method: "POST", body: { note: note || null } }),
    { success: (_, { d }) => `${d.no} ${d.mode === "approve" ? "approved" : d.mode === "return" ? "returned" : "rejected"}`, invalidate });
  const signStock = useAction(({ r, note }: { r: StockRow & { approve: boolean }; note: string }) =>
    api(`${OPS}/inventory/${r.kind === "dumping" ? "disposals" : "adjustments"}/${r.id}/decide`, { method: "POST", body: { approve: r.approve, note: note || null } }),
    { success: (o, { r }) => !r.approve ? `${r.no} rejected` : (o as { status: string }).status === "PENDING" ? `${r.no} signed: finance signs next`
      : r.kind === "dumping" ? `${r.no} signed: the appointments office can book a truck` : `${r.no} approved: stock updated`,
      invalidate: [OPS, "/api/v1/approvals"] });
  const open = (d: Decision) => {
    if (d.kind === "requisition" && d.mode === "approve") {
      api<Requisition>(`${PROC}/requisitions/${d.id}`).then((r) => setPick({ ...d, budget: r.budget })).catch(() => setPick(d));
    } else setPick(d);
  };
  const buttons = (kind: Decision["kind"], id: string, no: string, title: string) => (
    <div className="flex flex-wrap justify-end gap-2">
      <Button size="sm" variant="primary" onClick={() => open({ kind, id, no, title, mode: "approve" })}>Approve</Button>
      {kind === "requisition" ? <Button size="sm" onClick={() => open({ kind, id, no, title, mode: "return" })}>Return</Button> : null}
      <Button size="sm" variant="ghost" className="text-bad hover:text-bad" onClick={() => open({ kind, id, no, title, mode: "reject" })}>Reject</Button>
    </div>
  );
  const over = !!pick?.budget?.overBudget;
  const approving = pick?.mode === "approve";
  const failed = reqs.isError && orders.isError;
  const rows: StockRow[] = [
    ...(dumping.data ?? []).filter((d) => !d.signedByMe).map((d) => ({ kind: "dumping" as const, id: d.id, no: d.disposalNo, what: `${d.itemName}, ${tonnesOf(d.quantity)} to dump`,
      why: DUMP_REASON[d.reason] ?? d.reason, who: d.requestedName, at: d.requestedAt, href: "/operations/warehouse?tab=dumping" })),
    ...(adjustments.data ?? []).filter((a) => !a.signedByMe).map((a) => ({ kind: "adjustment" as const, id: a.id, no: a.adjNo, what: `${a.itemName} ${signedQty(a.quantity, a.uom)}`,
      why: REASON[a.reason] ?? a.reason, who: a.requestedName, at: a.requestedAt, href: "/operations/warehouse?tab=adjustments" })),
  ];
  const toReview = (counts.data ?? []).filter((c) => !c.signedByMe);
  const waiting = [...(dumping.data ?? []).filter((d) => d.signedByMe).map((d) => d.disposalNo), ...(adjustments.data ?? []).filter((a) => a.signedByMe).map((a) => a.adjNo),
    ...(counts.data ?? []).filter((c) => c.signedByMe).map((c) => c.countNo)];
  const none = !reqs.data?.length && !orders.data?.length && !rows.length && !toReview.length;
  const loading = reqs.isLoading || orders.isLoading || dumping.isLoading || adjustments.isLoading || counts.isLoading;
  return (
    <Section title="Approvals waiting" actions={<span className="flex gap-4 text-[12.5px]"><Link href="/procurement/requisitions?tab=approve" className="text-accent hover:underline">All requisitions</Link><Link href="/procurement/orders?tab=approve" className="text-accent hover:underline">All orders</Link>{stock ? <Link href="/operations/warehouse?tab=dumping" className="text-accent hover:underline">Stock and dumping</Link> : null}</span>}>
      {failed ? <Failed what="Approvals" /> : loading ? <Skeleton className="h-24" /> : (
        <div className="grid gap-4">
          {reqs.isError || orders.isError || dumping.isError || adjustments.isError || counts.isError ? <Failed what="Part of the approvals list" /> : null}
          {none ? <p className="rounded-xl border border-border bg-surface p-4 text-[13px] text-muted">Nothing is waiting for you.</p> : null}
          {reqs.data?.length ? (
            <MiniTable rows={reqs.data} cols={[
              { h: "Requisition", c: (r) => <span><Link className="font-mono text-accent hover:underline" href={`/procurement/requisitions?open=${r.id}`}>{r.reqNo}</Link><span className="block text-[11.5px] text-faint">{r.title}</span></span> },
              { h: "From", c: (r) => <span>{r.requesterName}<span className="block text-[11.5px] text-faint">{r.departmentName}{r.urgency === "URGENT" ? `, ${label(URGENCY, r.urgency)[0].toLowerCase()}` : ""}</span></span> },
              { h: "Estimate", right: true, c: (r) => money(r.estimatedTotal) },
              { h: "", right: true, c: (r) => buttons("requisition", r.id, r.reqNo, r.title) },
            ]} />
          ) : null}
          {orders.data?.length ? (
            <MiniTable rows={orders.data} cols={[
              { h: "Purchase order", c: (o) => <span><Link className="font-mono text-accent hover:underline" href={`/procurement/orders?open=${o.id}`}>{o.poNo}</Link><span className="block text-[11.5px] text-faint">{o.title}</span></span> },
              { h: "Supplier", c: (o) => o.supplierName },
              { h: "Total", right: true, c: (o) => money(o.totalGhs) },
              { h: "", right: true, c: (o) => buttons("order", o.id, o.poNo, o.title) },
            ]} />
          ) : null}
          {rows.length ? (
            <MiniTable rows={rows} cols={[
              { h: "Stock to sign", c: (r) => <span><Link className="font-mono text-accent hover:underline" href={r.href}>{r.no}</Link><span className="block text-[11.5px] text-faint">{r.what}</span></span> },
              { h: "Why", c: (r) => r.why },
              { h: "Asked by", c: (r) => <span>{r.who}<span className="block text-[11.5px] text-faint">{date(r.at)}</span></span> },
              { h: "", right: true, c: (r) => (
                <div className="flex flex-wrap justify-end gap-2">
                  <Button size="sm" variant="primary" onClick={() => setSign({ ...r, approve: true })}>Sign</Button>
                  <Button size="sm" variant="ghost" className="text-bad hover:text-bad" onClick={() => setSign({ ...r, approve: false })}>Reject</Button>
                </div>) },
            ]} />
          ) : null}
          {toReview.length ? (
            <MiniTable rows={toReview} cols={[
              { h: "Stock count to sign", c: (c) => <span><span className="font-mono text-ink">{c.countNo}</span><span className="block text-[11.5px] text-faint">{LOCATION[c.location] ?? c.location}</span></span> },
              { h: "Lines that differ", right: true, c: (c) => c.lines.filter((l) => toNumber(l.variance) !== 0).length },
              { h: "Counted by", c: (c) => <span>{c.countedName}<span className="block text-[11.5px] text-faint">{date(c.countedAt)}</span></span> },
              { h: "", right: true, c: () => <Link href="/operations/warehouse?tab=counts" className="text-[13px] font-medium text-accent hover:underline">Review and sign</Link> },
            ]} />
          ) : null}
          {waiting.length ? <p className="text-[12.5px] text-muted">Signed by you, waiting for finance: {waiting.join(", ")}</p> : null}
        </div>
      )}
      <ConfirmDialog open={!!pick} onClose={() => setPick(null)} title={pick ? `${pick.mode === "approve" ? "Approve" : pick.mode === "return" ? "Return" : "Reject"} ${pick.no}` : ""}
        description={pick?.mode === "return" ? "It goes back to the person who raised it to change and send again." : pick?.mode === "reject" ? "The person who asked sees your reason." : undefined}
        action={pick?.mode === "approve" ? "Approve" : pick?.mode === "return" ? "Return" : "Reject"} danger={pick?.mode === "reject"}
        figures={approving && pick?.budget && toNumber(pick.budget.budget) > 0 ? [["Budget before VAT", money(pick.budget.budget)], ["Already committed", money(pick.budget.committed)], ["This request", money(pick.budget.thisRequest)], ["Left after it", money(pick.budget.remaining)]] : undefined}
        note={approving && !over ? "optional" : "required"} noteLabel={approving ? (over ? "Why it goes over budget" : "Note") : "Reason"}
        noteMin={approving ? 1 : 3} noteMax={approving ? (pick?.kind === "order" ? 500 : 1000) : 500}
        onConfirm={(note) => decide.mutateAsync({ d: pick!, note })} />
      <ConfirmDialog open={!!sign} onClose={() => setSign(null)} title={sign ? `${sign.approve ? "Sign" : "Reject"} ${sign.no}` : ""}
        description={sign ? (sign.approve ? `${sign.what}. Finance signs too; nothing changes until both have signed.` : "The person who asked sees your reason.") : undefined}
        action={sign?.approve ? "Sign" : "Reject"} danger={!sign?.approve}
        note={sign?.approve ? "optional" : "required"} noteLabel={sign?.approve ? "Note" : "Reason"} noteMin={sign?.approve ? 1 : 3} noteMax={500}
        onConfirm={(note) => signStock.mutateAsync({ r: sign!, note })} />
    </Section>
  );
}

export default function Overview() {
  const can = useCan();
  const oversee = can("OPERATIONS_OVERSIGHT");
  const production = useApi<ProductionSummary>(oversee ? `${OPS}/production/summary` : null, undefined, { refetchInterval: 60_000 });
  const bridge = useApi<WeighbridgeSummary>(oversee ? `${OPS}/weighbridge/summary` : null, undefined, { refetchInterval: 60_000 });
  const onSite = useApi<unknown[]>(oversee ? `${OPS}/gate/on-site` : null, undefined, { refetchInterval: 60_000 });
  const planning = useApi<PlanSummary>(oversee ? `${OPS}/inventory/forecast/summary` : null, undefined, { refetchInterval: 60_000 });
  const fleet = useApi<FleetSummary>(oversee ? `${OPS}/fleet/summary` : null, undefined, { refetchInterval: 60_000 });
  const safety = useApi<HseOverview>(can("HSE_VIEW") ? "/api/v1/hse/overview" : null, undefined, { refetchInterval: 60_000 });
  const quality = useApi<LabOverview>(can("QUALITY_VIEW") ? "/api/v1/quality/overview" : null, undefined, { refetchInterval: 60_000 });
  const due = useApi<LabSummary>(can("QUALITY_VIEW") ? "/api/v1/quality/summary" : null, undefined, { refetchInterval: 60_000 });
  const buying = useApi<PurchasingOverview>(can("PROCUREMENT_VIEW") ? `${PROC}/overview` : null, undefined, { refetchInterval: 60_000 });
  const made = production.data?.madeToday.reduce((sum, m) => sum + toNumber(m.tonnes), 0) ?? 0;
  const held = React.useMemo(() => {
    const latest = new Map<string, { decision: string; at: string }>();
    for (const s of quality.data?.silos ?? []) {
      const seen = latest.get(s.silo);
      if (!seen || s.decidedAt > seen.at) latest.set(s.silo, { decision: s.decision, at: s.decidedAt });
    }
    return [...latest.values()].filter((s) => s.decision === "HELD").length;
  }, [quality.data]);
  const worst = [...(buying.data?.budgets ?? [])].sort((a, b) => toNumber(b.usedPct) - toNumber(a.usedPct))[0];
  const s = safety.data;
  return (
    <>
      <PageHeader eyebrow="General manager" title="Plant overview" description="What is waiting for you and how each part of the plant stands today." />
      <div className="grid gap-6">
        {can("PROCUREMENT_APPROVE") ? <Approvals /> : null}
        {oversee ? (
          <>
            <Area title="Production and dispatch today" tiles={4} href="/operations/production" link="Production" loading={production.isLoading || bridge.isLoading} failed={production.isError || bridge.isError}>
              <div className={`${GRID} xl:grid-cols-4`}>
                <Tile label="Cement made today" value={tonnesOf(made)} />
                <Tile label="Runs in progress" value={production.data?.in_progress ?? "—"} sub={`${production.data?.planned ?? 0} planned`} />
                <Tile label="Dispatched today" value={bridge.data ? tonnesOf(toNumber(bridge.data.today.dispatched_kg) / 1000) : "—"} sub={`${bridge.data?.today.dispatched_trucks ?? 0} trucks`} />
                <Tile label="Material received today" value={bridge.data ? tonnesOf(toNumber(bridge.data.today.received_kg) / 1000) : "—"} sub={`${bridge.data?.today.received_trucks ?? 0} trucks`} />
              </div>
            </Area>
            <Area title="Stock and what to order" tiles={3} href="/operations/planning" link="Stock planning" loading={planning.isLoading} failed={planning.isError}>
              <div className={GRID}>
                <Tile label="Order now" value={planning.data?.orderNow ?? "—"} tone={planning.data?.orderNow ? "bad" : undefined} />
                <Tile label="Order soon" value={planning.data?.orderSoon ?? "—"} tone={planning.data?.orderSoon ? "warn" : undefined} />
                <Tile label="Will run out" value={planning.data?.runsOut ?? "—"} tone={planning.data?.runsOut ? "warn" : undefined} />
              </div>
            </Area>
            <Area title="Weighbridge and gate" tiles={4} href="/operations/weighbridge" link="Weighbridge" loading={bridge.isLoading || onSite.isLoading} failed={bridge.isError || onSite.isError}>
              <div className={`${GRID} xl:grid-cols-4`}>
                <Tile label="Weighings today" value={bridge.data?.today.tickets ?? "—"} />
                <Tile label="Waiting for review" value={bridge.data?.waiting.review ?? "—"} tone={bridge.data?.waiting.review ? "warn" : undefined} />
                <Tile label="Held by sales" value={bridge.data?.waiting.sales_hold ?? "—"} tone={bridge.data?.waiting.sales_hold ? "warn" : undefined} />
                <Tile label="Trucks on site" value={onSite.data?.length ?? "—"} />
              </div>
            </Area>
            <Area title="Fleet" tiles={4} href="/operations/tracking" link="Live tracking" loading={fleet.isLoading} failed={fleet.isError}>
              <div className={`${GRID} xl:grid-cols-4`}>
                <Tile label="Trucks out on trips" value={fleet.data?.onTrip ?? "—"} />
                <Tile label="Broken down" value={fleet.data?.brokenDown ?? "—"} tone={fleet.data?.brokenDown ? "bad" : undefined} />
                <Tile label="In maintenance" value={fleet.data?.maintenance ?? "—"} />
                <Tile label="Available" value={fleet.data?.available ?? "—"} />
              </div>
            </Area>
          </>
        ) : null}
        {can("HSE_VIEW") ? (
          <Area title="Safety" tiles={4} href="/operations/hse" link="Safety dashboard" loading={safety.isLoading} failed={safety.isError}>
            <div className={`${GRID} xl:grid-cols-4`}>
              <Tile label="Work stopped" value={s?.workStopped.length ?? "—"} tone={s?.workStopped.length ? "bad" : undefined} />
              <Tile label="Open incidents" value={s?.incidents.open ?? "—"} />
              <Tile label="Overdue actions" value={s?.actions.overdue ?? "—"} tone={s?.actions.overdue ? "bad" : undefined} />
              <Tile label="Days without a lost-time injury" value={s ? (s.daysWithoutLti ?? "None recorded") : "—"} sub={s?.lastLtiAt ? `Last one ${date(s.lastLtiAt)}` : undefined} />
            </div>
          </Area>
        ) : null}
        {can("QUALITY_VIEW") ? (
          <Area title="Quality" tiles={3} href="/operations/lab" link="Lab dashboard" loading={quality.isLoading || due.isLoading} failed={quality.isError || due.isError}>
            <div className={GRID}>
              <Tile label="Tests due" value={due.data?.testsDue ?? "—"} tone={due.data?.testsDue ? "warn" : undefined} />
              <Tile label="Out of spec (7 days)" value={quality.data?.counts.out_of_spec_7 ?? "—"} tone={quality.data?.counts.out_of_spec_7 ? "bad" : undefined} />
              <Tile label="Silos on hold" value={quality.data ? held : "—"} tone={held ? "warn" : undefined} />
            </div>
          </Area>
        ) : null}
        <MillTests />
        {can("PROCUREMENT_VIEW") ? (
          <Area title="Procurement" tiles={3} href="/procurement" link="Procurement dashboard" loading={buying.isLoading} failed={buying.isError}>
            <div className={GRID}>
              <Tile label="Spend this month" value={buying.data ? money(buying.data.spentThisMonth.totalGhs) : "—"} />
              <Tile label="Late deliveries" value={buying.data?.tiles.late ?? "—"} tone={buying.data?.tiles.late ? "bad" : undefined} />
              <Tile label="Most used budget" value={worst ? `${worst.usedPct}%` : "No budgets set"} sub={worst ? `${worst.departmentName}, before VAT` : undefined} tone={worst && toNumber(worst.usedPct) >= 90 ? "warn" : undefined} />
            </div>
          </Area>
        ) : null}
      </div>
    </>
  );
}
