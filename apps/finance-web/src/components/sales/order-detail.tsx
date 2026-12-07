"use client";

import { groupDigits } from "@/components/grouped-field";
import {
  Badge, Button, Card, cn, date, dateTime, Dialog, EmptyState, Field, Input, money, NativeSelect, relative, Skeleton, StatusBadge, Textarea, toNumber,
} from "@pms/ui";
import {
  ArrowLeft, Ban, CalendarClock, CheckCheck, CircleAlert, Copy, FileText, HandCoins, MessageSquareWarning, PackageCheck, Pencil, RefreshCw, Send,
  ShieldQuestion, Truck, Undo2, X, Factory, Clock3, Store, Wallet,
} from "lucide-react";
import Link from "next/link";
import * as React from "react";
import { HistoryFold } from "@/components/history-fold";
import { MiniTable, Section, today } from "@/components/toolbar";
import { api, useAction, useApi } from "@/lib/api";
import { useCan, useRetailer } from "@/lib/me";
import {
  type Decision, EVENT_LABEL, longDay, type OrderDetail as Detail, PAYMENT_LABEL, priced, qty, shortDay, SLIP_META, type SlipView, type Truck as TruckRow, truckCount,
  type WalletSummary,
} from "@/lib/sales";
import { ChangesSinceApproval, Checks, OrderBadge, Progress, SlipBadge } from "./bits";
import { kg, leftUnweighed, WeighbridgeSection, weighedFull } from "./weights";
import { OrderJourney, SaveOrder } from "@/components/portal/widgets";
import { ClaimMedia, FilePreviews, uploadEvidence } from "@/components/portal/claim-media";
import { type PortalPreferences } from "@/lib/portal";
import { PayFromWalletDialog, type WalletPayment } from "@/components/portal/wallet-pay";

type Mode = "portal" | "staff";

/** One order in full, with what the person looking may do with it now (the API's own "can" flags). */
export function OrderDetailView({ id, mode, backHref }: { id: string; mode: Mode; backHref: string }) {
  const base = mode === "portal" ? "/api/v1/portal" : "/api/v1/sales";
  const q = useApi<Detail>(`${base}/orders/${id}`, undefined, { refetchInterval: 30_000 });
  const canOrder = useCan();
  const portalHome = useApi<{access:string}>(mode === "portal" ? "/api/v1/portal/home" : null);
  const retailer = useRetailer() && mode === "portal";
  const portalMayOrder = ["OWNER","BUYER"].includes(portalHome.data?.access ?? "");
  const [receivedReview, setReceivedReview] = React.useState(false);
  const [dialog, setDialog] = React.useState<null | "approve" | "return" | "reject" | "cancel" | "reschedule" | "trucks" | "claim" | "pay" | "override" | "send" | "loaded">(null);
  const invalidate = [base, "/api/v1/sales", "/api/v1/portal"];
  const act = useAction((a: { path: string; body?: unknown; ok: string }) => api(`${base}/orders/${id}/${a.path}`, { method: "POST", body: a.body ?? {} }), {
    success: (_o, a) => a.ok, invalidate,
  });
  // The distributor's wallet, when it can pay toward this order now.
  const walletSummary = useApi<WalletSummary>(mode === "portal" && q.data?.can.payFromWallet ? "/api/v1/portal/wallet/summary" : null);
  const [walletPay, setWalletPay] = React.useState<WalletPayment | null>(null);

  if (q.error) return <EmptyState icon={<CircleAlert />} title="This order can't be shown" action={<Button asChild><Link href={backHref}>Back to orders</Link></Button>} />;
  if (!q.data) return <div className="grid gap-4"><Skeleton className="h-28" /><Skeleton className="h-64" /><Skeleton className="h-48" /></div>;
  const { order: o, lines, slips, events, checks, invoices, claims, notices, can } = q.data;
  const portal = mode === "portal";
  const products = lines.filter((l) => l.kind === "PRODUCT");
  const delivery = lines.find((l) => l.kind === "DELIVERY");
  const openSlips = slips.filter((s) => s.status !== "CANCELLED");
  const editHref = portal ? `/portal/order?edit=${o.id}` : `/sales/orders/new?edit=${o.id}`;
  const againHref = portal ? `/portal/order?from=${o.id}` : `/sales/orders/new?from=${o.id}`;
  // Retailers see prices only when their distributor shows them (the API leaves them out otherwise).
  const showMoney = !portal || priced(o);
  const toDistributor = retailer; // a retailer's order always goes to their distributor first

  return (
    <div className="grid gap-6">
      <div className="flex flex-wrap items-start justify-between gap-4">
        <div className="min-w-0">
          <Link href={backHref} className="mb-2 inline-flex items-center gap-1.5 text-[12.5px] font-medium text-muted hover:text-fg"><ArrowLeft className="size-3.5" />{backHref === "/portal/team/dashboard" ? "Dashboard" : backHref === "/portal/team/orders" ? "Retailer orders" : "Orders"}</Link>
          <div className="flex flex-wrap items-center gap-3">
            <h1 className="font-mono text-[24px] font-semibold tracking-tight text-ink">{o.orderNo}</h1>
            <OrderBadge status={o.status} review={o.reviewStatus} portal={portal} />
            {o.channel === "OFFICER" ? <Badge tone="neutral" dot={false}>Taken by {o.createdName}</Badge> : null}
            {portal && !retailer && o.reviewStatus ? <Badge tone="accent" dot={false}>Retailer · {o.createdName}</Badge> : null}
          </div>
          <p className="mt-1 text-[13.5px] text-muted">
            {!portal ? <><Link href={`/sales/distributors/${o.customerId}`} className="font-medium text-fg hover:text-accent">{o.customerName}</Link> · </> : null}
            {o.collection === "DELIVERY" ? "Delivery" : "Pickup"} {longDay(o.scheduledDate ?? o.requestedDate)}
            {o.scheduledDate && o.scheduledDate !== o.requestedDate ? <span className="text-faint"> (asked for {shortDay(o.requestedDate)})</span> : null}
          </p>
        </div>
        <div className="flex flex-wrap items-center gap-2">
          {portal && portalMayOrder ? <SaveOrder orderId={o.id} /> : null}
          {showMoney ? <a href={`/api/bff${base}/orders/${o.id}/pdf`} target="_blank" rel="noopener" className="inline-flex h-9 items-center gap-2 rounded-lg border border-border-strong bg-surface px-3.5 text-sm font-medium text-fg hover:bg-surface-3"><FileText className="size-4" />{["DRAFT", "CANCELLED"].includes(o.status) ? "Order PDF" : ["APPROVED", "CREDIT_HOLD", "CONFIRMED", "LOADING", "DISPATCHED", "DELIVERED", "CLOSED"].includes(o.status) ? "Payment invoice" : "Pro-forma invoice"}</a> : null}
          {["DELIVERED", "CLOSED", "DISPATCHED"].includes(o.status) && ((portal && portalMayOrder) || (!portal && canOrder("SALES_ORDERS"))) ? <Button asChild><Link href={againHref}><Copy />Order again</Link></Button> : null}
          {can.reschedule ? <Button variant="ghost" onClick={() => setDialog("reschedule")}><CalendarClock />Move day</Button> : null}
          {can.edit ? <Button asChild><Link href={editHref}><Pencil />Change</Link></Button> : null}
          {can.cancel ? <Button variant="ghost" onClick={() => setDialog("cancel")}><Ban />Cancel</Button> : null}
          {can.submit ? <Button variant="primary" loading={act.isPending} onClick={() => act.mutate({ path: "submit", ok: toDistributor ? `Sent to ${o.customerName} for approval` : "Sent for approval" })}><Send />{toDistributor ? `Send to ${o.customerName}` : "Send for approval"}</Button> : null}
          {can.sendForLoading ? <Button variant="primary" onClick={() => setDialog("send")}><Factory />Send for loading</Button> : null}
          {can.markLoaded ? <Button variant="primary" onClick={() => setDialog("loaded")}><PackageCheck />Mark as loaded</Button> : null}
          {can.approve ? (
            <>
              <Button onClick={() => setDialog("return")}><Undo2 />Return</Button>
              <Button variant="ghost" className="text-bad hover:text-bad" onClick={() => setDialog("reject")}><X />Reject</Button>
              <Button variant="primary" onClick={() => setDialog("approve")}><CheckCheck />{q.data.amendment ? "Approve again" : "Approve"}</Button>
            </>
          ) : null}
        </div>
      </div>

      {!slips.some(s=>s.status!=='CANCELLED') && !!q.data.plannedTrucks?.length ? <Card className="p-5"><h2 className="mb-3 text-sm font-semibold">Selected trucks</h2><div className="grid gap-3 sm:grid-cols-2">{q.data.plannedTrucks.map(t=><div key={`${t.sku}:${t.loadIndex}`} className="rounded-xl border border-border bg-surface-2 p-3"><p className="flex items-center gap-2 font-semibold"><Truck className="size-4 text-accent"/>{t.vehicleReg}</p><p className="mt-1 text-xs text-muted">{lines.find(l=>l.sku===t.sku)?.description??t.sku} · Load {t.loadIndex}</p><p className="mt-1 text-xs">{t.driverName??'Driver to be assigned'}{t.driverPhone?` · ${t.driverPhone}`:''}</p></div>)}</div></Card>:null}
      {q.data.amendment && !["APPROVED", "REJECTED", "CANCELLED"].includes(o.status) ? (
        <ChangesSinceApproval amendment={q.data.amendment}
          title={portal ? "Your changes are waiting for the sales manager" : can.approve ? "Changed after you approved it" : "Changed after approval"}
          note={portal ? "The order was approved before these changes. The sales manager checks them and approves the order again before it loads."
            : can.approve ? "Approve it again as it is now, return it to the distributor, or reject it." : "It is back with the sales manager to approve again."} />
      ) : null}
      {!portal ? <Card className="p-5"><Progress status={o.status} /></Card> : null}

      {portal && !retailer && o.paymentMethod !== "CREDIT" && o.status === "SUBMITTED" ? <div className="rounded-xl border border-accent/20 bg-accent/5 p-4"><p className="font-semibold">Waiting for sales manager approval</p><p className="text-sm text-muted">Please don’t pay yet. Once approved, your pro-forma becomes an invoice to pay. The cashier will verify your payment before loading slips are issued.</p></div> : null}
      {portal && can.payNotice && o.status !== "CREDIT_HOLD" ? <div className="flex flex-wrap items-center justify-between gap-3 rounded-xl border border-accent/20 bg-accent/5 p-4"><div><p className="font-semibold">Your approved order invoice</p><p className="text-sm text-muted">Need to report a payment? Send its transaction reference for cashier verification.</p></div><Button variant="primary" onClick={()=>setDialog("pay")}><HandCoins />I've paid</Button></div> : null}
      {portal && can.payFromWallet && walletSummary.data ? <WalletOffer detail={q.data} available={toNumber(walletSummary.data.available)} onPay={setWalletPay} /> : null}
      <Banners detail={q.data} portal={portal} retailer={retailer} onPay={() => setDialog("pay")} onRecheck={() => act.mutate({ path: "recheck", ok: "Checked again" })}
        onReceived={() => setReceivedReview(true)} onOverride={() => setDialog("override")}
        onTrucks={() => setDialog("trucks")} onClaim={() => setDialog("claim")} onSend={() => setDialog("send")} onLoaded={() => setDialog("loaded")} busy={act.isPending} />

      {portal ? <OrderJourney status={o.status} events={events} review={o.reviewStatus} /> : null}
      {o.pickupDeadline ? <div className="mb-5 rounded-xl border border-warn/25 bg-warn-soft p-4 text-sm text-warn"><strong>{o.pickupExpiredAt ? "Collection window expired" : "Collect within 48 hours of full payment"}</strong><p className="mt-1">Pickup deadline: {dateTime(o.pickupDeadline)}. Uncollected quantities will be cancelled; {portal ? "unused money goes back to your wallet for another order." : "unused money goes back to the distributor's wallet for another order."}{portal && !retailer ? <> <Link href="/portal/wallet" className="font-semibold underline underline-offset-2 hover:no-underline">Open wallet</Link></> : null}</p></div> : null}
      {portal && can.confirmReceipt ? <div className="portal-panel mb-6 flex flex-wrap items-center justify-between gap-4"><div><p className="text-lg font-semibold text-ink">Has your delivery arrived?</p><p className="mt-1 text-xs text-muted">Confirm receipt or tell us about missing or damaged bags.</p></div><div className="flex flex-wrap gap-2"><Button variant="primary" loading={act.isPending} onClick={() => setReceivedReview(true)}><PackageCheck />Confirm receipt</Button>{can.claim ? <Button onClick={() => setDialog('claim')}>Report an issue</Button> : null}</div></div> : null}
      <div className="grid items-start gap-6 xl:grid-cols-[minmax(0,1fr)_340px]">
        <div className="grid gap-6">
          <Section title="Products">
            <MiniTable rows={lines} cols={[
              { h: "Product", c: (l) => <div><p className="font-medium">{l.description}</p>{l.kind === "PRODUCT" && l.perTruck ? <p className="text-[11.5px] text-faint">{truckCount(Math.ceil(toNumber(l.quantity) / toNumber(l.perTruck)))}</p> : null}</div> },
              { h: "Quantity", right: true, c: (l) => l.kind === "DELIVERY" ? qty(l.quantity, "TONNE") : qty(l.quantity, l.uom) },
              ...(showMoney ? [
                { h: "Price", right: true, c: (l: Detail["lines"][number]) => <span>{money(l.unitPrice)}<span className="text-faint"> /{l.uom === "BAG" ? "bag" : "t"}</span></span> },
                { h: "Amount", right: true, c: (l: Detail["lines"][number]) => money(l.net) },
              ] : [{ h: "Weight", right: true, c: (l: Detail["lines"][number]) => l.kind === "PRODUCT" ? `${toNumber(l.tonnes).toLocaleString("en-GH")} t` : "" }]),
            ]} foot={showMoney ? ["Total with VAT and levies", "", money(o.tax) + " tax", money(o.total)] : undefined} />
            {showMoney && o.priceValidUntil && ["DRAFT", "SUBMITTED", "RETURNED"].includes(o.status) ? <p className="text-[12px] text-faint">Prices held until {date(o.priceValidUntil)}.</p> : null}
          </Section>

          <Section title={`Trucks · ${openSlips.length || o.trucks}`} actions={can.assignTrucks ? <Button size="sm" onClick={() => setDialog("trucks")}><Truck />Add trucks and drivers</Button> : null}>
            {!openSlips.length ? (
              <p className="rounded-xl border border-dashed border-border-strong p-4 text-[13px] text-muted">
                {["DRAFT", "SUBMITTED", "RETURNED", "APPROVED", "CREDIT_HOLD"].includes(o.status)
                  ? `${truckCount(o.trucks)}. Each gets a loading slip once the order is confirmed.` : "No trucks."}
              </p>
            ) : (
              <div className="grid gap-2.5 md:grid-cols-2">
                {openSlips.map((s) => <SlipCard key={s.id} s={s} base={base} canRelease={!portal && can.reschedule} />)}
              </div>
            )}
          </Section>

          <WeighbridgeSection slips={slips} />

          {invoices.length ? (
            <Section title="Invoices">
              <MiniTable rows={invoices} cols={[
                { h: "Invoice", c: (i) => portal ? <Link href={`/portal/account?tab=invoices`} className="font-mono text-[12.5px] hover:text-accent">{i.invoiceNo}</Link> : <Link href={`/finance/billing/invoices?open=${i.id}`} className="font-mono text-[12.5px] hover:text-accent">{i.invoiceNo}</Link> },
                { h: "Date", c: (i) => date(i.invoiceDate) },
                { h: "Due", c: (i) => date(i.dueDate) },
                { h: "Total", right: true, c: (i) => money(i.total) },
                { h: "", c: (i) => <StatusBadge status={i.status} /> },
              ]} />
            </Section>
          ) : null}

          {claims.length ? (
            <Section title="Problems reported">
              <div className="grid gap-2.5">
                {claims.map((c) => (
                  <div key={c.id} className="rounded-xl border border-border bg-surface p-4">
                    <div className="flex flex-wrap items-center justify-between gap-2">
                      <p className="font-medium text-fg"><span className="font-mono text-[12.5px]">{c.claimNo}</span> · {c.kind === "SHORT" ? "Short" : c.kind === "BROKEN" ? "Broken bags" : "Other"}{c.quantity ? ` · ${toNumber(c.quantity)}` : ""}</p>
                      <StatusBadge status={c.status} />
                    </div>
                    <div className="mt-4 flex gap-2" aria-label="Claim progress">{['Reported',c.status==='OPEN'?'Awaiting review':'Reviewed',c.status==='REJECTED'?'Not accepted':'Resolved'].map((label,i)=><span key={label} className={cn('flex-1 rounded-lg px-2 py-2 text-center text-[10px]',i<2 || c.status!=='OPEN'?'bg-accent-soft text-accent-ink':'bg-surface-2 text-faint')}>{label}</span>)}</div>
                    <p className="mt-1.5 text-[13px] text-fg">{c.description}</p>
                    {portal ? <ClaimMedia claimId={c.id} count={c.photos} /> : null}
                    {c.resolution ? <p className="mt-1.5 text-[12.5px] text-muted">{c.decidedName}: {c.resolution}</p> : null}
                    <p className="mt-1.5 text-[11.5px] text-faint">{c.raisedName} · {relative(c.createdAt)}{c.slipNo ? ` · ${c.slipNo}` : ""}</p>
                  </div>
                ))}
              </div>
            </Section>
          ) : null}
        </div>

        <div className="grid gap-6">
          {!portal && checks.length ? (
            <Card className="p-5">
              <p className="mb-3 text-[13px] font-semibold uppercase tracking-[0.08em] text-muted">Before you decide</p>
              <Checks checks={checks} />
            </Card>
          ) : null}
          <Card className="p-5">
            <dl className="grid gap-3.5 text-[13px]">
              {showMoney ? <Fact k="Total">{<span className="text-[18px] font-semibold tabular text-ink">{money(o.total)}</span>}</Fact> : null}
              <Fact k="Load">{toNumber(o.tonnes).toLocaleString("en-GH")} t · {truckCount(o.trucks)}</Fact>
              <Fact k={o.collection === "DELIVERY" ? "Deliver to" : "Collect from"}>{o.collection === "DELIVERY" ? <>{o.siteName}<span className="block text-[12px] text-muted">{o.siteAddress}</span></> : "Golden Cement plant, Tsopoli"}</Fact>
              {o.loadingPoint ? <Fact k="Loading point">{o.loadingPoint}</Fact> : null}
              {retailer ? <Fact k="Paid by">{o.customerName}</Fact> : <Fact k="Payment">{PAYMENT_LABEL[o.paymentMethod] ?? o.paymentMethod}</Fact>}
              {!portal && o.officerName ? <Fact k="Sales officer">{o.officerName}</Fact> : null}
              {o.notes ? <Fact k="Notes">{o.notes}</Fact> : null}
              {o.decisionNote ? <Fact k={o.status === "RETURNED" ? "What to change" : "Sales manager's note"}>{o.decisionNote}</Fact> : null}
              {showMoney && products.length && delivery ? <Fact k="Delivery charge">{money(delivery.net)}</Fact> : null}
              {portal && o.reviewStatus === "APPROVED" ? <Fact k="Approved by">{o.reviewedName}{o.reviewedAt ? <span className="block text-[12px] text-muted">{relative(o.reviewedAt)}</span> : null}</Fact> : null}
              {portal && o.reviewStatus && !retailer ? <Fact k="Ordered by">{o.createdName}<span className="block text-[12px] text-muted">One of your retailers</span></Fact> : null}
            </dl>
          </Card>
          {notices.length ? (
            <Card className="p-5">
              <p className="mb-3 text-[13px] font-semibold uppercase tracking-[0.08em] text-muted">Payments you told us about</p>
              <ul className="grid gap-2.5">
                {notices.map((n) => (
                  <li key={n.id} className="flex items-start justify-between gap-3 text-[13px]">
                    <span><span className="font-medium tabular text-fg">{money(n.amount)}</span><span className="block text-[12px] text-muted">{n.method === "MOMO" ? "Mobile money" : n.method === "BANK_DEPOSIT" ? "Bank deposit" : "Bank transfer"} · {n.reference}</span>{n.receiptNo?<span className="block text-xs text-accent">Receipt {n.receiptNo} · {money(n.verifiedAmount ?? n.amount)}</span>:null}{n.checkNote?<span className="block text-xs text-muted">{n.checkNote}</span>:null}</span>
                    <Badge tone={n.status === "CONFIRMED" ? "good" : ["NOT_FOUND","REVERSED"].includes(n.status) ? "bad" : "warn"}>{n.status === "NEW" ? "Awaiting verification" : n.status === "CONFIRMED" ? n.receiptId ? "Verified" : "Awaiting receipt" : n.status === "REVERSED" ? "Reversed" : "Not found"}</Badge>
                  </li>
                ))}
              </ul>
            </Card>
          ) : null}
          <HistoryFold title="What happened" count={events.length}
            latest={events.length ? { text: eventLabel(events[events.length - 1].kind), at: events[events.length - 1].at } : null}>
            <ol className="relative grid gap-4 border-l border-border pl-5">
              {[...events].reverse().map((e) => (
                <li key={e.id} className="relative">
                  <span className={cn("absolute -left-[25px] top-1 size-2.5 rounded-full ring-4 ring-surface",
                    ["REJECTED", "CANCELLED", "TRUCK_HELD", "CREDIT_HOLD"].includes(e.kind) ? "bg-bad" : ["RETURNED", "OVERRIDE_REQUESTED", "CLAIM_RAISED"].includes(e.kind) ? "bg-warn" : "bg-accent")} />
                  <p className="text-[13px] font-medium text-fg">{eventLabel(e.kind)}</p>
                  {e.note ? <p className="text-[12.5px] text-muted">{e.note}</p> : null}
                  <p className="text-[11.5px] text-faint">{e.actorName ? `${e.actorName} · ` : ""}{dateTime(e.at)}</p>
                </li>
              ))}
            </ol>
          </HistoryFold>
        </div>
      </div>

      <Dialog open={receivedReview} onOpenChange={setReceivedReview} title="Confirm your delivery" description="Confirm only when the delivery has arrived. You can report damaged or missing bags separately."
        footer={<><Button onClick={() => setReceivedReview(false)}>Back</Button><Button variant="primary" loading={act.isPending} onClick={() => act.mutate({path:'received',ok:'Delivery confirmed'}, {onSuccess:()=>setReceivedReview(false)})}>Confirm received</Button></>}><p className="text-sm text-muted">{o.orderNo} · {o.tonnes} t · {truckCount(o.trucks)}</p></Dialog>
      <ApproveDialog open={dialog === "approve"} onClose={() => setDialog(null)} base={base} detail={q.data} />
      <NoteDialog open={dialog === "return"} onClose={() => setDialog(null)} title="Send back for changes" label="What should change?" action="Send back"
        placeholder="For example: tomorrow is full, split it over two days" onSubmit={(note) => act.mutateAsync({ path: "return", body: { note }, ok: "Sent back to the distributor" })} />
      <NoteDialog open={dialog === "reject"} onClose={() => setDialog(null)} title="Reject this order" label="Why is it rejected?" action="Reject order" danger
        placeholder="The distributor sees this note" onSubmit={(note) => act.mutateAsync({ path: "reject", body: { note }, ok: "Order rejected" })} />
      <NoteDialog open={dialog === "cancel"} onClose={() => setDialog(null)} title="Cancel this order" label={portal ? "Reason (optional)" : "Why is it cancelled?"} action="Cancel order" danger optional={portal}
        onSubmit={(note) => act.mutateAsync({ path: "cancel", body: { note }, ok: "Order cancelled" })} />
      <NoteDialog open={dialog === "override"} onClose={() => setDialog(null)} title="Ask finance for a credit override" action="Send to finance"
        label="Why should this order load over the credit limit?" placeholder="For example: their cheque clears on Friday; a key project"
        description={o.creditMessage ?? undefined}
        onSubmit={(note) => act.mutateAsync({ path: "credit-override", body: { note }, ok: "Sent to finance: the order confirms itself when they approve" })} />
      <NoteDialog open={dialog === "send"} onClose={() => setDialog(null)} title={`Send ${o.orderNo} for loading`} optional
        description={`${o.customerName} · ${truckCount(openSlips.length)}. The gate lets these trucks in from now on, and the distributor is told.`}
        label="Note for the plant (optional)" action="Send for loading" placeholder="For example: both trucks are at the gate"
        onSubmit={(note) => act.mutateAsync({ path: "send-for-loading", body: { note: note || null }, ok: `${o.orderNo} sent for loading` })} />
      <LoadedDialog open={dialog === "loaded"} onClose={() => setDialog(null)} detail={q.data}
        onSubmit={(slipIds) => act.mutateAsync({ path: "mark-loaded", body: { slipIds }, ok: `${slipIds.length} truck(s) marked as loaded and dispatched` })} />
      <RescheduleDialog open={dialog === "reschedule"} onClose={() => setDialog(null)} base={base} detail={q.data} />
      <TrucksDialog open={dialog === "trucks"} onClose={() => setDialog(null)} base={base} detail={q.data} portal={portal} />
      <ClaimDialog open={dialog === "claim"} onClose={() => setDialog(null)} detail={q.data} />
      <PayDialog open={dialog === "pay"} onClose={() => setDialog(null)} detail={q.data} />
      <PayFromWalletDialog payment={walletPay} onClose={() => setWalletPay(null)} />
    </div>
  );
}

function Fact({ k, children }: { k: string; children: React.ReactNode }) {
  return <div className="grid gap-0.5"><dt className="text-[12px] text-muted">{k}</dt><dd className="font-medium text-fg">{children}</dd></div>;
}

/** The one thing that needs doing now, in plain words. */
function Banners({ detail, portal, retailer = false, onPay, onRecheck, onReceived, onOverride, onTrucks, onClaim, onSend, onLoaded, busy }: {
  detail: Detail; portal: boolean; retailer?: boolean; onPay: () => void; onRecheck: () => void; onReceived: () => void; onOverride: () => void; onTrucks: () => void;
  onClaim: () => void; onSend: () => void; onLoaded: () => void; busy: boolean;
}) {
  const { order: o, can, slips } = detail;
  const unassigned = slips.filter((s) => s.status === "ISSUED" && !s.vehicleReg).length;
  const held = slips.filter((s) => s.status === "HELD");
  const box = (tone: "warn" | "bad" | "accent" | "good" | "violet", icon: React.ReactNode, title: string, body: React.ReactNode, actions?: React.ReactNode) => (
    <div className={cn("flex flex-wrap items-center gap-4 rounded-xl border p-4",
      tone === "bad" ? "border-bad/30 bg-bad-soft" : tone === "warn" ? "border-warn/30 bg-warn-soft" : tone === "good" ? "border-good/30 bg-good-soft" : tone === "violet" ? "border-violet/30 bg-violet-soft" : "border-accent/30 bg-accent-soft")}>
      <span className="grid size-9 shrink-0 place-items-center rounded-lg bg-surface/70 [&_svg]:size-[18px]">{icon}</span>
      <div className="min-w-0 flex-1"><p className="font-semibold text-ink">{title}</p><div className="text-[13px] text-fg/80">{body}</div></div>
      {actions ? <div className="flex flex-wrap gap-2">{actions}</div> : null}
    </div>
  );
  const out: React.ReactNode[] = [];
  if (o.status === "CREDIT_HOLD" && retailer) {
    out.push(box("warn", <HandCoins />, `Approved: waiting for ${o.customerName}`, `Golden Cement loads it once ${o.customerName}'s account covers it. Nothing for you to do.`));
  } else if (o.status === "CREDIT_HOLD") {
    out.push(box("bad", <HandCoins />, portal ? "Approved: payment needed before loading" : "Approved, waiting for payment or credit",
      <>{o.creditMessage}{portal && ["BANK_TRANSFER", "MOMO", "WALLET"].includes(o.paymentMethod) ? " Pay any outstanding balance on your approved invoice and report the reference. Once the cashier verifies sufficient payment, we confirm the order and send your loading slips." : ""}</>,
      <>
        {can.payNotice ? <Button size="sm" variant="primary" onClick={onPay}><HandCoins />I've paid</Button> : null}
        {can.askOverride ? <Button size="sm" onClick={onOverride}><ShieldQuestion />Ask finance for an override</Button> : null}
        {can.recheck ? <Button size="sm" loading={busy} onClick={onRecheck}><RefreshCw />Check again</Button> : null}
      </>));
  }
  if (o.status === "RETURNED") {
    out.push(box("violet", <Undo2 />, portal ? "Please change this order" : "Returned to the distributor", o.decisionNote ?? "", can.edit ? <Button size="sm" variant="primary" asChild><Link href={portal ? `/portal/order?edit=${o.id}` : `/sales/orders/new?edit=${o.id}`}><Pencil />Change and send again</Link></Button> : null));
  }
  if (o.status === "SUBMITTED" && portal) {
    out.push(box("accent", <Send />, "With our sales manager", retailer
      ? `${o.reviewedName ? `${o.reviewedName} approved it. ` : ""}Golden Cement's sales team confirms it next.${can.edit ? " You can still change it." : ""}`
      : "We'll tell you by email as soon as it's approved. You can still change it."));
  }
  if (unassigned && can.assignTrucks) {
    out.push(box("accent", <Truck />, `Add ${unassigned === 1 ? "the truck" : `${unassigned} trucks`} and driver${unassigned === 1 ? "" : "s"}`,
      "Each driver gets their loading slip by text message. The gate checks the truck against the slip.", <Button size="sm" variant="primary" onClick={onTrucks}><Truck />Add trucks</Button>));
  }
  if (o.status === "CONFIRMED" && !unassigned && can.sendForLoading) {
    out.push(box("accent", <Factory />, "Ready to send for loading",
      "Every truck is named. Send it for loading and the gate lets these trucks in; the distributor is told.",
      <Button size="sm" variant="primary" onClick={onSend}><Factory />Send for loading</Button>));
  }
  if (unassigned && !portal && ["CONFIRMED", "LOADING"].includes(o.status)) {
    // Distributors run their own trucks: staff only see whether they have named them.
    out.push(box("accent", <Truck />, `Waiting for ${o.customerName}'s ${unassigned === 1 ? "truck" : `${unassigned} trucks`}`,
      `The distributor adds a truck and driver for ${unassigned === 1 ? "the loading slip" : `each of the ${unassigned} loading slips`} on the portal. Each driver gets their slip by text, and the gate checks the truck against it.`));
  }
  if (o.status === "CONFIRMED" && !portal && !unassigned && detail.weighbridgeDispatch) {
    out.push(box("accent", <Factory />, "Ready to load",
      "Paid and approved. Trucks come to the gate with their loading slips. Loading starts when the first truck is weighed empty, and each truck is dispatched and invoiced when it is weighed full."));
  }
  if (o.status === "CONFIRMED" && portal && !(unassigned && can.assignTrucks)) {
    out.push(box("good", <CheckCheck />, "Confirmed: ready to load", detail.weighbridgeDispatch
      ? "Send your trucks to the Tsopoli gate with their loading slips. Each truck is weighed empty, loaded, weighed full and then leaves. We text you as each one leaves."
      : "Your sales officer sends it for loading on the day. We'll tell you when it's on its way."));
  }
  if (o.status === "LOADING" && (detail.weighbridgeDispatch || portal)) {
    // Loading is automatic: each truck is marked loaded, dispatched and billed at its weigh-out.
    const trucks = slips.filter((s) => s.status !== "CANCELLED");
    const gone = trucks.filter((s) => s.status === "DISPATCHED").length;
    const now = trucks.filter((s) => s.status === "WEIGHED_IN" || s.status === "LOADED").length;
    out.push(box("accent", <Factory />, gone ? `${gone} of ${trucks.length} ${trucks.length === 1 ? "truck" : "trucks"} gone` : "Loading at the plant",
      <div className="grid gap-2">
        <span>{now ? `${now} loading now · ` : ""}{portal ? "Each truck leaves as soon as it is weighed out." : "Loaded, dispatched and billed at each weigh-out."}</span>
        <TruckTrack slips={trucks} />
      </div>));
  } else if (o.status === "LOADING" && !portal) {
    out.push(box("accent", <PackageCheck />, "Sent for loading",
      can.markLoaded ? "Mark it loaded once the trucks are loaded. They leave for delivery and are billed, and the distributor is asked to confirm receipt."
        : "The trucks are being loaded at the plant.",
      can.markLoaded ? <Button size="sm" variant="primary" onClick={onLoaded}><PackageCheck />Mark as loaded</Button> : undefined));
  }
  if (o.status === "DISPATCHED" && !portal) {
    out.push(box("good", <Truck />, "On the way", "Every truck has left the plant. The distributor confirms receipt when it arrives."));
  }
  if (held.length && !portal) {
    out.push(box("bad", <MessageSquareWarning />, `${held.length === 1 ? "A truck is" : `${held.length} trucks are`} held at the weighbridge`, held.map((h) => `${h.slipNo}: ${h.holdReason}`).join(" ")));
  }
  if (o.status === "DISPATCHED" && portal) {
    out.push(box("good", <PackageCheck />, "On its way", "Let us know when the cement arrives, or report short or broken bags.",
      <>{can.confirmReceipt ? <Button size="sm" variant="primary" loading={busy} onClick={onReceived}><PackageCheck />It arrived</Button> : null}
        {can.claim ? <Button size="sm" onClick={onClaim}><MessageSquareWarning />Report a problem</Button> : null}</>));
  }
  if (o.status === "DELIVERED" && portal && can.claim) {
    out.push(box("good", <PackageCheck />, "Delivered", "Something wrong with the delivery? Tell us within 14 days.", <Button size="sm" onClick={onClaim}><MessageSquareWarning />Report a problem</Button>));
  }
  // Each notice is built in order above; its position is a stable key for this render.
  return out.length ? <div className="grid gap-3">{out.map((n, i) => <React.Fragment key={i}>{n}</React.Fragment>)}</div> : null;
}

/** One segment per truck: gone, loading now, held, or still to come. */
function TruckTrack({ slips }: { slips: SlipView[] }) {
  const tone = (st: string) => st === "DISPATCHED" ? "bg-good" : st === "HELD" ? "bg-bad" : st === "WEIGHED_IN" || st === "LOADED" ? "bg-accent truck-track-live" : "bg-ink/15";
  return (
    <div className="flex flex-wrap gap-1.5" role="list" aria-label="Trucks">
      {slips.map((s) => (
        <span key={s.id} role="listitem" title={`${s.vehicleReg ?? s.slipNo}: ${SLIP_META[s.status]?.label ?? s.status}`}
          className="grid min-w-[92px] flex-1 gap-1 text-[11px]">
          <span className={cn("h-1.5 rounded-full", tone(s.status))} />
          <span className="truncate font-mono text-fg/80">{s.vehicleReg ?? s.slipNo}</span>
        </span>
      ))}
    </div>
  );
}

function SlipCard({ s, base, canRelease }: { s: SlipView; base: string; canRelease: boolean }) {
  const [open, setOpen] = React.useState<null | "release" | "reweigh">(null);
  const act = useAction((a: { path: string; note: string }) => api(`/api/v1/sales/slips/${s.id}/${a.path}`, { body: { note: a.note } }), {
    success: (_o, a) => a.path === "release" ? "Truck released" : "Truck sent back to reload", invalidate: ["/api/v1/sales"],
  });
  return (
    <div className={cn("grid gap-2 rounded-xl border bg-surface p-4", s.status === "HELD" ? "border-bad/40" : "border-border")}>
      <div className="flex items-start justify-between gap-2">
        <div><p className="font-mono text-[12.5px] text-faint">{s.slipNo} · truck {s.truckSeq}</p>
          <p className="font-mono text-[16px] font-semibold tracking-wide text-ink">{s.vehicleReg ?? <span className="font-sans text-[13px] font-normal text-muted">No truck yet</span>}</p></div>
        <SlipBadge status={s.status} />
      </div>
      <p className="text-[12.5px] text-muted">{qty(s.quantity, s.uom)}{s.loadingPoint ? ` · loading point ${s.loadingPoint}` : s.uom === "TONNE" ? " · bulk spouts" : ""}{s.driverName ? ` · ${s.driverName}` : ""}</p>
      {weighedFull(s) ? <p className="text-[12px] text-muted">Cement <span className="font-semibold text-fg tabular">{kg(s.netKg)}</span> on the weighbridge{s.weighbridgeTicket ? ` · ticket ${s.weighbridgeTicket}` : ""}{s.invoiceNo ? ` · ${s.invoiceNo}` : ""}</p>
        : leftUnweighed(s) ? <p className="text-[12px] text-warn">Not weighed: left at the planned {toNumber(s.tonnes).toLocaleString("en-GH")} t{s.invoiceNo ? ` · ${s.invoiceNo}` : ""}</p>
        : s.tareKg != null ? <p className="text-[12px] text-muted">Weighed empty at <span className="tabular">{kg(s.tareKg)}</span>: loading now</p> : null}
      {s.holdReason && s.status === "HELD" ? <p className="rounded-lg bg-bad-soft px-2.5 py-1.5 text-[12px] text-bad">{s.holdReason}</p> : null}
      <div className="flex flex-wrap gap-2">
        {s.status !== "CANCELLED" ? <a className="inline-flex items-center gap-1.5 text-[12.5px] font-medium text-accent hover:underline" href={`/api/bff${base}/slips/${s.id}/pdf`} target="_blank" rel="noopener"><FileText className="size-3.5" />View loading slip</a> : null}
        {s.status === "HELD" && canRelease ? (
          <>
            <Button size="sm" variant="primary" onClick={() => setOpen("release")}>Release</Button>
            <Button size="sm" onClick={() => setOpen("reweigh")}>Reload and reweigh</Button>
          </>
        ) : null}
      </div>
      <NoteDialog open={!!open} onClose={() => setOpen(null)} title={open === "release" ? `Release ${s.vehicleReg ?? s.slipNo}` : `Send ${s.vehicleReg ?? s.slipNo} back to reload`}
        label="Note" action={open === "release" ? "Release truck" : "Send back"} description={s.holdReason ?? undefined}
        onSubmit={(note) => act.mutateAsync({ path: open ?? "release", note })} />
    </div>
  );
}

/* ================================================================ dialogs */

export function NoteDialog({ open, onClose, title, label, action, onSubmit, danger, optional, placeholder, description }: {
  open: boolean; onClose: () => void; title: string; label: string; action: string; onSubmit: (note: string) => Promise<unknown>;
  danger?: boolean; optional?: boolean; placeholder?: string; description?: string;
}) {
  const [note, setNote] = React.useState("");
  const [busy, setBusy] = React.useState(false);
  React.useEffect(() => { if (open) setNote(""); }, [open]);
  const ok = optional || note.trim().length >= 3;
  return (
    <Dialog open={open} onOpenChange={(o) => !o && onClose()} title={title} description={description}
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button>
        <Button variant={danger ? "danger" : "primary"} disabled={!ok} loading={busy} onClick={async () => {
          setBusy(true);
          try { await onSubmit(note.trim()); onClose(); } catch { /* the toast says why */ } finally { setBusy(false); }
        }}>{action}</Button></>}>
      <Field label={label}><Textarea rows={3} autoFocus value={note} onChange={(e) => setNote(e.target.value)} placeholder={placeholder} maxLength={500} /></Field>
    </Dialog>
  );
}

function ApproveDialog({ open, onClose, base, detail }: { open: boolean; onClose: () => void; base: string; detail: Detail }) {
  const o = detail.order;
  const [day, setDay] = React.useState(o.requestedDate);
  const [point, setPoint] = React.useState("");
  const [note, setNote] = React.useState("");
  const [repriced, setRepriced] = React.useState<string | null>(null);
  React.useEffect(() => { if (open) { setDay(o.requestedDate < today() ? today() : o.requestedDate); setPoint(""); setNote(""); setRepriced(null); } }, [open, o.requestedDate]);
  const bagged = detail.lines.some((l) => l.kind === "PRODUCT" && l.uom === "BAG");
  const approve = useAction(() => api<Decision>(`${base}/orders/${o.id}/approve`, { body: { note: note || null, scheduledDate: day, loadingPoint: point ? Number(point) : null } }), {
    success: (d) => d.repriced ? "Prices changed: check the new total" : d.order.status === "CONFIRMED" ? `${d.order.orderNo} confirmed: loading slips issued` : `${d.order.orderNo} approved: waiting for payment or credit`,
    invalidate: ["/api/v1/sales"],
    onSuccess: (d) => { if (d.repriced) setRepriced(d.message); else onClose(); },
  });
  return (
    <Dialog open={open} onOpenChange={(v) => !v && onClose()} title={`${detail.amendment ? "Approve the changed" : "Approve"} ${o.orderNo}`} description={`${o.customerName} · ${money(o.total)} · ${truckCount(o.trucks)}`}
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" loading={approve.isPending} onClick={() => approve.mutate(undefined)}><CheckCheck />{repriced ? "Approve at the new price" : detail.amendment ? "Approve with these changes" : "Approve"}</Button></>}>
      <div className="grid gap-4">
        {repriced ? <p className="rounded-lg bg-warn-soft px-3 py-2 text-[13px] text-warn">{repriced}</p> : null}
        {detail.amendment ? <ChangesSinceApproval amendment={detail.amendment} compact title="What changed since you approved it" /> : null}
        <div className="grid gap-3 sm:grid-cols-2">
          <Field label={o.collection === "DELIVERY" ? "Delivery day" : "Pickup day"} hint={day !== o.requestedDate ? `They asked for ${shortDay(o.requestedDate)}` : "As asked"}>
            <Input type="date" value={day} min={today()} onChange={(e) => setDay(e.target.value)} />
          </Field>
          {bagged ? (
            <Field label="Loading point" hint="Left empty: the quietest point that day">
              <NativeSelect value={point} onChange={(e) => setPoint(e.target.value)}>
                <option value="">Quietest</option>
                {[1, 2, 3, 4].map((p) => <option key={p} value={p}>Point {p}</option>)}
              </NativeSelect>
            </Field>
          ) : null}
        </div>
        {detail.checks.length ? <Checks checks={detail.checks} compact /> : null}
        <Field label="Note to the distributor (optional)"><Textarea rows={2} value={note} onChange={(e) => setNote(e.target.value)} /></Field>
      </div>
    </Dialog>
  );
}

/** Before the weighbridge dispatches: confirms the trucks that are loaded, which leave for delivery and are billed. */
function LoadedDialog({ open, onClose, detail, onSubmit }: { open: boolean; onClose: () => void; detail: Detail; onSubmit: (slipIds: string[]) => Promise<unknown> }) {
  const [selected, setSelected] = React.useState<string[]>([]);
  React.useEffect(() => { if (open) setSelected([]); }, [open]);
  const [busy, setBusy] = React.useState(false);
  const trucks = detail.slips.filter((s) => ["ISSUED", "WEIGHED_IN", "LOADED"].includes(s.status));
  const eligible = trucks.filter(s => !!s.vehicleReg).map(s => s.id);
  const chosen = selected.filter(id => eligible.includes(id));
  return (
    <Dialog open={open} onOpenChange={(v) => !busy && !v && onClose()} title={`Mark ${detail.order.orderNo} as loaded`}
      description="Select all trucks that have loaded. Unselected trucks stay available for later pickup."
      footer={<><Button variant="ghost" disabled={busy} onClick={onClose}>Back</Button>
        <Button variant="primary" disabled={!chosen.length} loading={busy} onClick={async () => {
          setBusy(true);
          try { await onSubmit(chosen); onClose(); } catch { /* the toast says why */ } finally { setBusy(false); }
        }}><PackageCheck />Mark as loaded</Button></>}>
      <label className="mb-3 flex items-center gap-3 text-sm font-medium"><input type="checkbox" aria-label="Select all available trucks" checked={eligible.length > 0 && chosen.length === eligible.length} disabled={busy || !eligible.length} onChange={e => setSelected(e.target.checked ? eligible : [])} />Select all available trucks<span className="ml-auto text-muted">{chosen.length} selected</span></label>
      <ul className="grid gap-2">
        {trucks.map((s) => (
          <li key={s.id}>
            <label className="flex cursor-pointer items-center justify-between gap-3 rounded-xl border border-border bg-surface-2 px-3.5 py-2.5">
              <input type="checkbox" aria-label={s.vehicleReg ?? s.slipNo} checked={chosen.includes(s.id)} onChange={e => setSelected(ids => e.target.checked ? [...ids, s.id] : ids.filter(id => id !== s.id))} disabled={busy || !s.vehicleReg} />
              <span><span className="block font-mono text-[14px] font-semibold text-ink">{s.vehicleReg ?? "No truck"}</span><span className="text-[12px] text-muted">{s.driverName ?? "Driver not named"} · <span className="font-mono">{s.slipNo}</span></span></span>
              <span className="text-[13px] font-medium tabular text-fg">{qty(s.quantity, s.uom)}</span>
            </label>
          </li>
        ))}
      </ul>
    </Dialog>
  );
}

function RescheduleDialog({ open, onClose, base, detail }: { open: boolean; onClose: () => void; base: string; detail: Detail }) {
  const o = detail.order;
  const [day, setDay] = React.useState(o.scheduledDate ?? o.requestedDate);
  const [point, setPoint] = React.useState(o.loadingPoint ? String(o.loadingPoint) : "");
  const [note, setNote] = React.useState("");
  const go = useAction(() => api(`${base}/orders/${o.id}/reschedule`, { body: { scheduledDate: day, loadingPoint: point ? Number(point) : null, note: note || null } }), {
    success: "Moved: the distributor has been told", invalidate: ["/api/v1/sales"], onSuccess: onClose,
  });
  return (
    <Dialog open={open} onOpenChange={(v) => !v && onClose()} title={`Move ${o.orderNo}`}
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" loading={go.isPending} onClick={() => go.mutate(undefined)}>Move</Button></>}>
      <div className="grid gap-3 sm:grid-cols-2">
        <Field label="New day"><Input type="date" value={day} min={today()} onChange={(e) => setDay(e.target.value)} /></Field>
        <Field label="Loading point"><NativeSelect value={point} onChange={(e) => setPoint(e.target.value)}><option value="">Keep</option>{[1, 2, 3, 4].map((p) => <option key={p} value={p}>Point {p}</option>)}</NativeSelect></Field>
        <Field label="Why (optional)" className="sm:col-span-2"><Textarea rows={2} value={note} onChange={(e) => setNote(e.target.value)} /></Field>
      </div>
    </Dialog>
  );
}

function TrucksDialog({ open, onClose, base, detail, portal }: { open: boolean; onClose: () => void; base: string; detail: Detail; portal: boolean }) {
  const o = detail.order;
  const slips = detail.slips.filter((s) => s.status === "ISSUED");
  const preferences = useApi<PortalPreferences>(portal ? '/api/v1/portal/preferences' : null);
  const remember = useAction((ids:string[]) => api('/api/v1/portal/preferences/preferredTrucks',{method:'PUT',body:{value:ids}}),{invalidate:['/api/v1/portal/preferences']});
  const fleet = useApi<TruckRow[]>(open ? (portal ? "/api/v1/portal/trucks" : `/api/v1/sales/distributors/${o.customerId}/trucks`) : null);
  const [rows, setRows] = React.useState<Record<string, { truckId: string; reg: string; driver: string; phone: string; pickup: string }>>({});
  React.useEffect(() => {
    if (!open) return;
    setRows(Object.fromEntries(slips.map((s) => [s.id, { truckId: s.truckId ?? "", reg: s.vehicleReg ?? "", driver: s.driverName ?? "", phone: s.driverPhone ?? "", pickup:s.pickupAt?.slice(0,16) ?? "" }])));
  }, [open]); // eslint-disable-line react-hooks/exhaustive-deps
  const save = useAction(() => api(`${base}/orders/${o.id}/trucks`, {
    body: slips.map((s) => ({ slipId: s.id, truckId: rows[s.id]?.truckId || null, vehicleReg: rows[s.id]?.reg || null, driverName: rows[s.id]?.driver || null, driverPhone: rows[s.id]?.phone || null, pickupAt:rows[s.id]?.pickup ? new Date(`${rows[s.id].pickup}:00Z`).toISOString() : null }))
      .filter((r) => r.truckId || r.vehicleReg),
  }), { success: "Trucks saved: drivers get their slips by text", invalidate: [base, "/api/v1/sales", "/api/v1/portal"], onSuccess: onClose });
  const pick = (slip: string, truckId: string) => {
    const t = fleet.data?.find((x) => x.id === truckId);
    setRows((r) => ({ ...r, [slip]: { truckId, reg: t?.reg_no ?? "", driver: t?.driver_name ?? "", phone: t?.driver_phone ?? "", pickup:r[slip]?.pickup ?? "" } }));
  };
  return (
    <Dialog open={open} onOpenChange={(v) => !v && onClose()} title="Trucks and drivers" className="max-w-2xl"
      description="Set each truck’s pickup time and registration. Plates may be amended until gate entry; changed plates receive a new loading QR."
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" loading={save.isPending} onClick={() => save.mutate(undefined)}><Truck />Save trucks</Button></>}>
      <div className="grid gap-4">
        {slips.map((s) => {
          const r = rows[s.id] ?? { truckId: "", reg: "", driver: "", phone: "", pickup:"" };
          return (
            <div key={s.id} className="grid gap-2.5 rounded-xl border border-border p-3.5">
              {portal && r.truckId ? <button type="button" className="justify-self-start text-xs text-accent-ink" disabled={remember.isPending} onClick={()=>remember.mutate([...new Set([...(preferences.data?.preferredTrucks ?? []),r.truckId])].slice(-12))}>{preferences.data?.preferredTrucks?.includes(r.truckId) ? '★ Preferred truck' : '☆ Remember this truck'}</button>:null}
              <p className="text-[12.5px] font-medium text-muted">Truck {s.truckSeq} · {qty(s.quantity, s.uom)} · <span className="font-mono">{s.slipNo}</span></p>
              <div className="grid gap-2.5 sm:grid-cols-2">
                <Field label="From your trucks">
                  <NativeSelect value={r.truckId} onChange={(e) => pick(s.id, e.target.value)}>
                    <option value="">Another truck…</option>
                    {[...(fleet.data ?? [])].sort((a,b)=>Number(preferences.data?.preferredTrucks?.includes(b.id) ?? false)-Number(preferences.data?.preferredTrucks?.includes(a.id) ?? false)).map((t) => <option key={t.id} value={t.id}>{t.reg_no}{t.driver_name ? ` · ${t.driver_name}` : ""}</option>)}
                  </NativeSelect>
                </Field>
                <Field label="Pickup date & time (GMT)" hint="For this truck only"><Input type="datetime-local" value={r.pickup} onChange={e=>setRows(x=>({...x,[s.id]:{...r,pickup:e.target.value}}))}/></Field>
                <Field label="Registration"><Input value={r.reg} placeholder="GR 4521-22" onChange={(e) => setRows((x) => ({ ...x, [s.id]: { ...r, truckId: "", reg: e.target.value } }))} /></Field>
                <Field label="Driver"><Input value={r.driver} onChange={(e) => setRows((x) => ({ ...x, [s.id]: { ...r, driver: e.target.value } }))} /></Field>
                <Field label="Driver's phone"><Input value={r.phone} inputMode="tel" placeholder="+233 24 000 0000" onChange={(e) => setRows((x) => ({ ...x, [s.id]: { ...r, phone: e.target.value } }))} /></Field>
              </div>
            </div>
          );
        })}
      </div>
    </Dialog>
  );
}

function ClaimDialog({ open, onClose, detail }: { open: boolean; onClose: () => void; detail: Detail }) {
  const o = detail.order;
  const [kind, setKind] = React.useState("BROKEN");
  const [slip, setSlip] = React.useState("");
  const [count, setCount] = React.useState("");
  const [text, setText] = React.useState("");
  const [files, setFiles] = React.useState<File[]>([]);
  const [upload, setUpload] = React.useState({index:0,percent:0});
  const created = React.useRef<{id:string;claimNo:string}|null>(null);
  const uploaded = React.useRef(0);
  React.useEffect(() => { if (open) { created.current=null; uploaded.current=0; setFiles([]); setUpload({index:0,percent:0}); } },[open]);
  const [busy, setBusy] = React.useState(false);
  const save = useAction(async () => {
    const c = created.current ?? await api<{ id: string; claimNo: string }>(`/api/v1/portal/orders/${o.id}/claims`, { body: { kind, slipId: slip || null, quantity: count ? Number(count) : null, description: text } });
    created.current = c;
    for (let i=uploaded.current; i<files.length; i++) {
      const fd = new FormData(); fd.append('file',files[i]);
      setUpload({index:i+1,percent:0});
      await uploadEvidence(`/api/v1/portal/claims/${c.id}/photos`,fd,percent=>setUpload({index:i+1,percent}));
      uploaded.current=i+1;
    }
    return c;
  }, { success: (c) => `${c.claimNo} sent: we'll look into it`, invalidate: ["/api/v1/portal"], onSuccess: onClose });
  return (
    <Dialog open={open} onOpenChange={(v) => !v && onClose()} title="Report a problem with this delivery"
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" disabled={text.trim().length < 5} loading={save.isPending || busy} onClick={async () => { setBusy(true); try { await save.mutateAsync(undefined); } catch { /* toast */ } finally { setBusy(false); } }}>Send</Button></>}>
      <div className="grid gap-3 sm:grid-cols-2">
        <Field label="What happened"><NativeSelect value={kind} onChange={(e) => setKind(e.target.value)}><option value="BROKEN">Broken or burst bags</option><option value="SHORT">Fewer bags than the slip</option><option value="OTHER">Something else</option></NativeSelect></Field>
        <Field label="Which truck"><NativeSelect value={slip} onChange={(e) => setSlip(e.target.value)}><option value="">Not sure</option>{detail.slips.filter((s) => s.status === "DISPATCHED").map((s) => <option key={s.id} value={s.id}>{s.vehicleReg ?? s.slipNo}</option>)}</NativeSelect></Field>
        <Field label="How many bags (if known)"><Input inputMode="numeric" value={count} onChange={(e) => setCount(e.target.value.replace(/\D/g, ""))} /></Field>
        <Field label="Photos (up to 6)"><Input type="file" accept="image/jpeg,image/png,image/webp,image/heic,application/pdf" multiple disabled={busy || !!created.current} onChange={(e) => setFiles(Array.from(e.target.files ?? []).slice(0,6))} /></Field>
        <div className="sm:col-span-2"><FilePreviews files={files} />{upload.index>0 ? <div role="status" className="text-xs text-muted">{busy ? `Uploading attachment ${upload.index} of ${files.length} · ${upload.percent}%` : created.current ? 'Claim saved. Retry to finish any remaining attachments.' : ''}<progress aria-label="Attachment upload" className="mt-2 h-1.5 w-full" max={100} value={upload.percent} /></div>:null}</div>
        <Field label="Tell us more" className="sm:col-span-2"><Textarea rows={3} value={text} onChange={(e) => setText(e.target.value)} placeholder="What you found, and when" /></Field>
      </div>
    </Dialog>
  );
}

function PayDialog({ open, onClose, detail }: { open: boolean; onClose: () => void; detail: Detail }) {
  const o = detail.order;
  // Start from what is still owed: payments the cashier verified, or that are waiting for the cashier, already count.
  const reported = detail.notices.reduce((sum, n) => sum + (n.status === "CONFIRMED" && n.receiptId ? toNumber(n.verifiedAmount ?? n.amount) : n.status === "NEW" ? toNumber(n.amount) : 0), 0);
  const owed = detail.paymentAmount != null ? toNumber(detail.paymentAmount) : Math.max(0, toNumber(o.total) - reported);
  const amount = owed.toFixed(2);
  // An order paid partly from the wallet takes the rest by bank or mobile money: the distributor says which.
  const chooses = o.paymentMethod === "WALLET";
  const [picked, setPicked] = React.useState("BANK_TRANSFER");
  const method = chooses ? picked : o.paymentMethod;
  const [ref, setRef] = React.useState("");
  const [paidOn, setPaidOn] = React.useState(today());
  const [file, setFile] = React.useState<File | null>(null);
  const [paymentProgress,setPaymentProgress]=React.useState(0);
  const paymentFiles=React.useMemo(()=>file?[file]:[],[file]);
  React.useEffect(() => { if (open) { setRef(""); setFile(null); setPaidOn(today()); } }, [open, amount]);
  const save = useAction(() => {
    const fd = new FormData();
    fd.append("amount", String(toNumber(amount)));
    fd.append("method", method);
    fd.append("reference", ref);
    fd.append("paidOn", paidOn);
    if (file) fd.append("file", file);
    return uploadEvidence(`/api/v1/portal/orders/${o.id}/payment-notices`, fd, setPaymentProgress);
  }, { success: "Thank you: accounts will confirm it shortly", invalidate: ["/api/v1/portal"], onSuccess: onClose });
  return (
    <Dialog open={open} onOpenChange={(v) => !v && onClose()} title="Tell us about your payment" description="The cashier verifies your payment and records a receipt. Your order has sales approval. Loading slips follow sufficient verified payment."
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" disabled={!ref.trim() || !file || toNumber(amount) <= 0} loading={save.isPending} onClick={() => save.mutate(undefined)}><HandCoins />Send</Button></>}>
      <div className="grid gap-3 sm:grid-cols-2">
        <Field label="Amount paid (GH₵)" hint="Fixed to the outstanding order amount"><Input inputMode="decimal" value={groupDigits(amount)} readOnly aria-readonly="true" /></Field>
        {chooses
          ? <Field label="How" hint="The rest of a wallet order"><NativeSelect value={picked} onChange={(e) => setPicked(e.target.value)}><option value="BANK_TRANSFER">{PAYMENT_LABEL.BANK_TRANSFER}</option><option value="MOMO">{PAYMENT_LABEL.MOMO}</option></NativeSelect></Field>
          : <Field label="How" hint="Payment method selected on your order"><Input value={PAYMENT_LABEL[method] ?? method} readOnly aria-readonly="true" /></Field>}
        <Field label="Reference" hint="From the bank slip or the MoMo message"><Input value={ref} onChange={(e) => setRef(e.target.value)} /></Field>
        <Field label="Paid on"><Input type="date" value={paidOn} max={today()} onChange={(e) => setPaidOn(e.target.value)} /></Field>
        <Field label="Payment proof (required)" className="sm:col-span-2"><Input type="file" required disabled={save.isPending} accept="image/jpeg,image/png,image/webp,image/heic,application/pdf" onChange={(e) => setFile(e.target.files?.[0] ?? null)} /></Field>
        <div className="sm:col-span-2"><FilePreviews files={paymentFiles} />{save.isPending ? <p role="status" className="text-xs text-muted">Uploading payment notice · {paymentProgress}%<progress aria-label="Payment notice upload" className="mt-2 h-1.5 w-full" value={paymentProgress} max={100} /></p>:null}</div>
      </div>
    </Dialog>
  );
}

const eventLabel = (kind: string) => EVENT_LABEL[kind] ?? kind.replace(/_/g, " ").toLowerCase();

/** An order waiting for payment that the wallet can pay now: what it pays, and the button to do it. */
function WalletOffer({ detail, available, onPay }: { detail: Detail; available: number; onPay: (p: WalletPayment) => void }) {
  const o = detail.order;
  const onCredit = o.paymentMethod === "CREDIT";
  const total = toNumber(o.total);
  const due = onCredit ? total : detail.paymentAmount != null ? toNumber(detail.paymentAmount) : total;
  const pays = onCredit ? (available >= total ? total : 0) : Math.min(available, due);
  if (pays <= 0) return null;
  const all = pays >= due;
  return (
    <div className="order-wallet" role="region" aria-label="Pay from your wallet">
      <span className="order-wallet-icon" aria-hidden><Wallet /></span>
      <div className="min-w-0 flex-1">
        <p className="font-semibold text-ink">{all ? "Your wallet can pay this order" : `Your wallet can pay ${money(pays)} of it`}</p>
        <p><b>{money(available)}</b> in your wallet is ready to use.{" "}
          {all ? (onCredit ? "Paying from it takes this order off your credit and confirms it now." : "Paying from it confirms the order and issues its loading slips now.")
            : `Pay the other ${money(due - pays)} by bank or mobile money.`}</p>
      </div>
      <Button variant="primary" size="sm" onClick={() => onPay({ id: o.id, orderNo: o.orderNo, total: o.total, due, walletPays: pays, onCredit })}><Wallet />Pay {money(pays)} from wallet</Button>
    </div>
  );
}
