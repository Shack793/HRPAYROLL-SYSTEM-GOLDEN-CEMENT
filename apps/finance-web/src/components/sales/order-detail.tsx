"use client";

import { groupDigits } from "@/components/grouped-field";
import {
  Badge, Button, Card, cn, date, dateTime, Dialog, EmptyState, Field, Input, money, NativeSelect, relative, Skeleton, StatusBadge, Textarea, toNumber,
} from "@pms/ui";
import {
  ArrowLeft, Ban, CalendarClock, CheckCheck, CircleAlert, Copy, FileText, HandCoins, MessageSquareWarning, PackageCheck, Pencil, RefreshCw, Send,
  ShieldQuestion, Truck, Undo2, X, Factory, Clock3, Store, Wallet, MapPin, Package,
} from "lucide-react";
import Link from "next/link";
import * as React from "react";
import { HistoryFold } from "@/components/history-fold";
import { MiniTable, Section, today } from "@/components/toolbar";
import { api, useAction, useApi } from "@/lib/api";
import { useCan, useMe, useRetailer } from "@/lib/me";
import { MessageButton, MessageMenu } from "@/components/chat/drawer";
import { SpecialPricePanel } from "@/components/sales/special-price";
import { desksOf, truckChats } from "@/lib/chat";
import {
  changeNote, type Decision, eventNote, eventTitle, longDay, type OrderDetail as Detail, PAYMENT_LABEL, priced, qty, shortDay, SLIP_META, type SlipView, type Truck as TruckRow, truckCount,
  type OrderInvoice, paidButHeld, type WalletSummary,
} from "@/lib/sales";
import { ChangeRows, ChangesSinceApproval, Checks, OrderBadge, Progress, SlipBadge } from "./bits";
import { kg, leftUnweighed, WeighbridgeSection, weighedFull } from "./weights";
import { OrderJourney, SaveOrder } from "@/components/portal/widgets";
import { ISSUED_INVOICE, OrderDocument, orderInvoicePdf } from "./order-document";
import { SoldSoFar } from "./sold-so-far";
import { PickupWindow, whose } from "./pickup-window";
import { ClaimMedia, uploadEvidence } from "@/components/portal/claim-media";
import { FileDrop } from "@/components/file-drop";
import { PAYMENT_PROOF_RULES, PROOF_RULES } from "@/lib/files";

/** A claim's photos: up to six. */
const CLAIM_FILES = { ...PROOF_RULES, max: 6 };
import { type PortalPreferences } from "@/lib/portal";
import { PayFromWalletDialog, type WalletPayment } from "@/components/portal/wallet-pay";
import { WeighbridgeTickets } from "@/components/portal/weighbridge-ticket";
import { BreakdownNote, RoadBreakdownButton } from "@/components/sales/breakdown";
import { addDays, DayModeSwitch, DEFAULT_TRUCK_DAY_SPREAD, dayMap, dayProblem, daysBetween, daysRange, type DaySlot, nextDays, slotKey, spreadOut, TruckDayRows } from "@/components/sales/truck-days";

type Mode = "portal" | "staff";

/** One order in full, with what the person looking may do with it now (the API's own "can" flags). */
export function OrderDetailView({ id, mode, backHref }: { id: string; mode: Mode; backHref: string }) {
  const base = mode === "portal" ? "/api/v1/portal" : "/api/v1/sales";
  const q = useApi<Detail>(`${base}/orders/${id}`, undefined, { refetchInterval: 30_000 });
  const canOrder = useCan();
  const portalHome = useApi<{access:string}>(mode === "portal" ? "/api/v1/portal/home" : null);
  const retailer = useRetailer() && mode === "portal";
  const chatDesks = desksOf(useMe().roles);
  const portalMayOrder = ["OWNER","BUYER"].includes(portalHome.data?.access ?? "");
  const [receivedReview, setReceivedReview] = React.useState(false);
  const [dialog, setDialog] = React.useState<null | "approve" | "return" | "reject" | "cancel" | "reschedule" | "trucks" | "claim" | "pay" | "override">(null);
  const invalidate = [base, "/api/v1/sales", "/api/v1/portal"];
  const act = useAction((a: { path: string; body?: unknown; ok: string }) => api(`${base}/orders/${id}/${a.path}`, { method: "POST", body: a.body ?? {} }), {
    success: (_o, a) => a.ok, invalidate,
  });
  // The distributor's wallet, when it can pay toward this order now.
  const walletSummary = useApi<WalletSummary>(mode === "portal" && q.data?.can.payFromWallet ? "/api/v1/portal/wallet/summary" : null);
  const [walletPay, setWalletPay] = React.useState<WalletPayment | null>(null);

  // Opened from a truck card: bring that truck into view once the order is on screen.
  const loaded = !!q.data;
  React.useEffect(() => {
    const el = loaded && window.location.hash.startsWith("#slip-") ? document.getElementById(window.location.hash.slice(1)) : null;
    if (!el) return;
    el.scrollIntoView({ behavior: "smooth", block: "center" });
    el.classList.add("slip-focus");
    const t = window.setTimeout(() => el.classList.remove("slip-focus"), 3200);
    return () => window.clearTimeout(t);
  }, [loaded]);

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
  /** Tax invoices already issued: once there is one, the order's document is the invoice, not the pro-forma. */
  const issued = invoices.filter((i) => i.kind === "INVOICE" && ISSUED_INVOICE.includes(i.status));
  const documentApproved = ["APPROVED", "CREDIT_HOLD", "CONFIRMED", "LOADING", "DISPATCHED", "DELIVERED", "CLOSED"].includes(o.status)
    || (o.status === "CANCELLED" && events.some((e) => e.kind === "APPROVED"));
  const toDistributor = retailer; // a retailer's order always goes to their distributor first
  const backLabel = backHref === "/portal/team/dashboard" ? "Dashboard" : backHref === "/portal/team/orders" ? "Retailer orders" : "Orders";
  // A distributor with money to pay sees one panel: what is due, and every way to pay it.
  const showDue = portal && !retailer && !paidButHeld(o) && (o.status === "CREDIT_HOLD" || can.payNotice);
  const walletAvailable = portal && can.payFromWallet && walletSummary.data ? toNumber(walletSummary.data.available) : null;
  const actions = (
    <>
          {portal && !retailer && o.status !== "DRAFT" ? <MessageButton portal label="Message Sales" target={{ toType: "DESK", toKey: "SALES", topicType: "ORDER", topicId: o.id }} /> : null}
          {!portal && o.status !== "DRAFT" && (chatDesks.includes("SALES") || chatDesks.includes("ACCOUNTS")) ? (
            <MessageButton label="Message distributor" target={{ toType: "CUSTOMER", toKey: o.customerId, asDesk: chatDesks.includes("SALES") ? "SALES" : "ACCOUNTS", topicType: "ORDER", topicId: o.id }} />
          ) : null}
          {portal && portalMayOrder ? <SaveOrder orderId={o.id} /> : null}
          {showMoney && (!portal || documentApproved) ? <OrderDocument base={base} orderId={o.id} invoices={issued}
            proforma={{ href: `/api/bff${base}/orders/${o.id}/pdf`, label: ["DRAFT", "CANCELLED"].includes(o.status) ? "Order PDF" : "Pro-forma invoice" }} /> : null}
          {["DELIVERED", "CLOSED", "DISPATCHED"].includes(o.status) && ((portal && portalMayOrder) || (!portal && canOrder("SALES_ORDERS"))) ? <Button asChild><Link href={againHref}><Copy />Order again</Link></Button> : null}
          {can.reschedule ? <Button variant="ghost" onClick={() => setDialog("reschedule")}><CalendarClock />Move day</Button> : null}
          {can.edit ? <Button asChild><Link href={editHref}><Pencil />Change</Link></Button> : null}
          {can.cancel ? <Button variant="ghost" onClick={() => setDialog("cancel")}><Ban />Cancel</Button> : null}
          {can.submit ? <Button variant="primary" loading={act.isPending} onClick={() => act.mutate({ path: "submit", ok: toDistributor ? `Sent to ${o.customerName} for approval` : "Sent for approval" })}><Send />{toDistributor ? `Send to ${o.customerName}` : "Send for approval"}</Button> : null}
          {can.approve ? (
            <>
              <Button onClick={() => setDialog("return")}><Undo2 />Return</Button>
              <Button variant="ghost" className="text-bad hover:text-bad" onClick={() => setDialog("reject")}><X />Reject</Button>
              <Button variant="primary" onClick={() => setDialog("approve")}><CheckCheck />{q.data.amendment ? "Approve again" : "Approve"}</Button>
            </>
          ) : null}
    </>
  );

  return (
    <div className="grid gap-6">
      {portal ? <OrderHero detail={q.data} backHref={backHref} backLabel={backLabel} showMoney={showMoney} retailer={retailer} actions={actions} /> : (
        <div className="flex flex-wrap items-start justify-between gap-4">
          <div className="min-w-0">
            <Link href={backHref} className="mb-2 inline-flex items-center gap-1.5 text-[12.5px] font-medium text-muted hover:text-fg"><ArrowLeft className="size-3.5" />{backLabel}</Link>
            <div className="flex flex-wrap items-center gap-3">
              <h1 className="font-mono text-[24px] font-semibold tracking-tight text-ink">{o.orderNo}</h1>
              <OrderBadge status={o.status} review={o.reviewStatus} portal={portal} paidHeld={paidButHeld(o)} />
              {o.channel === "OFFICER" ? <Badge tone="neutral" dot={false}>Taken by {o.createdName}</Badge> : null}
              {portal && !retailer && o.reviewStatus ? <Badge tone="accent" dot={false}>Retailer · {o.createdName}</Badge> : null}
            </div>
            <p className="mt-1 text-[13.5px] text-muted">
              {!portal ? <><Link href={`/sales/distributors/${o.customerId}`} className="font-medium text-fg hover:text-accent">{o.customerName}</Link> <span className="font-mono text-[12px] text-faint">{o.customerCode}</span> · </> : null}
              {o.collection === "DELIVERY" ? "Delivery" : "Pickup"} {spreadOut(q.data.loadDays) ? daysRange((q.data.loadDays ?? []).map((d) => d.day)) : longDay(o.scheduledDate ?? o.requestedDate)}
              {o.scheduledDate && o.scheduledDate !== o.requestedDate ? <span className="text-faint"> (asked for {shortDay(o.requestedDate)})</span> : null}
            </p>
          </div>
          <div className="flex flex-wrap items-center gap-2">
            {actions}
          </div>
        </div>
      )}

      {q.data.amendment && !["APPROVED", "REJECTED", "CANCELLED"].includes(o.status) ? (
        <ChangesSinceApproval amendment={q.data.amendment}
          title={portal ? "Your changes are waiting for the sales manager" : can.approve ? "Changed after you approved it" : "Changed after approval"}
          note={portal ? "The sales manager approves it again before loading."
            : can.approve ? "Approve again, return or reject." : "Back with the sales manager."} />
      ) : null}
      {!portal ? <Card className="p-5"><Progress status={o.status} /></Card> : null}

      {portal && !retailer && o.paymentMethod !== "CREDIT" && o.status === "SUBMITTED" ? <div className="rounded-xl border border-accent/20 bg-accent/5 p-4"><p className="font-semibold">Waiting for sales manager approval</p><p className="text-sm text-muted">Don’t pay yet. Once approved, pay against your pro-forma.</p></div> : null}
      {showDue ? <PaymentDue detail={q.data} wallet={walletAvailable} onWallet={setWalletPay} onPaid={() => setDialog("pay")}
        onRecheck={() => act.mutate({ path: "recheck", ok: "Checked again" })} busy={act.isPending} /> : null}
      {!showDue && portal && can.payNotice && o.status !== "CREDIT_HOLD" ? <div className="flex flex-wrap items-center justify-between gap-3 rounded-xl border border-accent/20 bg-accent/5 p-4"><div><p className="font-semibold">Your order is approved</p><p className="text-sm text-muted">Paid against your pro-forma? Send the transaction reference.</p></div><Button variant="primary" onClick={()=>setDialog("pay")}><HandCoins />I've paid</Button></div> : null}
      {!showDue && portal && can.payFromWallet && walletSummary.data ? <WalletOffer detail={q.data} available={toNumber(walletSummary.data.available)} onPay={setWalletPay} /> : null}
      <Banners detail={q.data} portal={portal} retailer={retailer} hidePayment={showDue} onPay={() => setDialog("pay")} onRecheck={() => act.mutate({ path: "recheck", ok: "Checked again" })}
        onReceived={() => setReceivedReview(true)} onOverride={() => setDialog("override")}
        onTrucks={() => setDialog("trucks")} onClaim={() => setDialog("claim")} busy={act.isPending} />

      {portal ? <OrderJourney status={o.status} events={events} review={o.reviewStatus} paidHeld={paidButHeld(o)} /> : null}
      <PickupWindow order={o} slips={slips} portal={portal} retailer={retailer} />
      {portal && can.confirmReceipt ? <div className="portal-panel mb-6 flex flex-wrap items-center justify-between gap-4"><div><p className="text-lg font-semibold text-ink">Has your delivery arrived?</p><p className="mt-1 text-xs text-muted">Confirm, or report missing or damaged bags.</p></div><div className="flex flex-wrap gap-2"><Button variant="primary" loading={act.isPending} onClick={() => setReceivedReview(true)}><PackageCheck />Confirm receipt</Button>{can.claim ? <Button onClick={() => setDialog('claim')}>Report an issue</Button> : null}</div></div> : null}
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
            {!portal && canOrder("SALES_ORDERS") ? <SpecialPricePanel orderId={o.id} lines={lines} /> : null}
          </Section>

          <Section title={`Trucks · ${openSlips.length || o.trucks}`} actions={can.assignTrucks ? <Button size="sm" onClick={() => setDialog("trucks")}><Truck />{openSlips.some((s) => s.status === "ISSUED" && !s.vehicleReg) ? "Add trucks and drivers" : "Change trucks and days"}</Button> : null}>
            {!openSlips.length && q.data.plannedTrucks?.length ? (
              <div className="grid gap-2.5 md:grid-cols-2">
                {q.data.plannedTrucks.map((t, i) => (
                  <div key={`${t.sku}:${t.loadIndex}`} className="order-planned-truck">
                    <span className="order-planned-truck-icon" aria-hidden><Truck /></span>
                    <div className="min-w-0">
                      <p className="font-mono text-[14px] font-semibold tracking-wide text-ink">{t.vehicleReg}</p>
                      <p className="truncate text-[12px] text-muted">Truck {i + 1} · {lines.find((l) => l.sku === t.sku)?.description ?? t.sku}</p>
                      <p className="text-[12px] text-fg/80">{t.driverName ?? "Driver to be assigned"}{t.driverPhone ? ` · ${t.driverPhone}` : ""}</p>
                    </div>
                  </div>
                ))}
              </div>
            ) : !openSlips.length ? (
              <p className="rounded-xl border border-dashed border-border-strong p-4 text-[13px] text-muted">
                {["DRAFT", "SUBMITTED", "RETURNED", "APPROVED", "CREDIT_HOLD"].includes(o.status)
                  ? `${truckCount(o.trucks)}. Each gets a loading slip once the order is confirmed.` : "No trucks."}
              </p>
            ) : (
              <div className="grid gap-2.5 md:grid-cols-2">
                {openSlips.map((s) => <SlipCard key={s.id} s={s} base={base} canRelease={!portal && can.reschedule} chat={portal && !retailer} portal={portal}
                  orderId={o.id} canConfirm={portal} autoHours={q.data.deliveryAutoInvoiceHours ?? 48} />)}
              </div>
            )}
          </Section>

          <WeighbridgeSection slips={slips} />
          {portal ? <WeighbridgeTickets slips={slips} /> : null}

          {showMoney && q.data.sold && ["CONFIRMED", "LOADING", "DISPATCHED", "DELIVERED", "CLOSED"].includes(o.status)
            ? <SoldSoFar sold={q.data.sold} slips={slips} /> : null}

          {invoices.length ? (
            <Section title="Invoices">
              <MiniTable rows={invoices} cols={[
                { h: "Invoice", c: (i) => portal ? <Link href={`/portal/account?tab=invoices`} className="font-mono text-[12.5px] hover:text-accent">{i.invoiceNo}</Link> : <Link href={`/finance/billing/invoices?open=${i.id}`} className="font-mono text-[12.5px] hover:text-accent">{i.invoiceNo}</Link> },
                { h: "Date", c: (i) => date(i.invoiceDate) },
                { h: "Due", c: (i) => date(i.dueDate) },
                { h: "Total", right: true, c: (i) => money(i.total) },
                { h: "", c: (i) => <StatusBadge status={i.status} /> },
                ...(showMoney ? [{ h: "", c: (i: OrderInvoice) => ISSUED_INVOICE.includes(i.status) ? <a href={orderInvoicePdf(base, o.id, i.id)} target="_blank" rel="noopener" className="inline-flex items-center gap-1 whitespace-nowrap text-xs font-medium text-accent hover:underline"><FileText className="size-3.5" />PDF</a> : null }] : []),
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
            {portal ? <p className="mb-3 text-[13px] font-semibold uppercase tracking-[0.08em] text-muted">Details</p> : null}
            <dl className="grid gap-3.5 text-[13px]">
              {/* The portal's header already shows the total and the load. */}
              {showMoney && !portal ? <Fact k="Total">{<span className="text-[18px] font-semibold tabular text-ink">{money(o.total)}</span>}</Fact> : null}
              {!portal ? <Fact k="Load">{toNumber(o.tonnes).toLocaleString("en-GH")} t · {truckCount(o.trucks)}</Fact> : null}
              <Fact k={o.collection === "DELIVERY" ? "Deliver to" : "Collect from"}>{o.collection === "DELIVERY" ? (
                truckSiteNames(q.data).length > 1
                  ? <>{new Set(truckSiteNames(q.data)).size} sites<span className="block text-[12px] text-muted">{truckSiteNames(q.data).map((n, i) => `Truck ${i + 1} ${n}`).join(" · ")}</span></>
                  : <>{o.siteName}<span className="block text-[12px] text-muted">{o.siteAddress}</span></>
              ) : "Golden Cement plant, Tsopoli"}</Fact>
              {o.loadingPoint ? <Fact k="Loading point">{o.loadingPoint}</Fact> : null}
              {retailer ? <Fact k="Paid by">{o.customerName}</Fact> : <Fact k="Payment">{PAYMENT_LABEL[o.paymentMethod] ?? o.paymentMethod}</Fact>}
              {!portal && o.officerName ? <Fact k="Sales officer">{o.officerName}</Fact> : null}
              <Fact k="Transport">{o.transportSource === "COMPANY" ? "Company vehicles requested · dispatch to confirm" : "Distributor vehicles"}</Fact>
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
            latest={events.length ? { text: eventTitle(events[events.length - 1]), at: events[events.length - 1].at } : null}>
            <ol className="relative grid gap-4 border-l border-border pl-5">
              {[...events].reverse().map((e) => (
                <li key={e.id} className="relative">
                  <span className={cn("absolute -left-[25px] top-1 size-2.5 rounded-full ring-4 ring-surface",
                    ["REJECTED", "CANCELLED", "TRUCK_HELD", "CREDIT_HOLD"].includes(e.kind) ? "bg-bad" : ["RETURNED", "OVERRIDE_REQUESTED", "CLAIM_RAISED"].includes(e.kind) ? "bg-warn" : "bg-accent")} />
                  <p className="text-[13px] font-medium text-fg">{eventTitle(e)}</p>
                  <EventNote e={e} />
                  <p className="text-[11.5px] text-faint">{e.actorName ? `${e.actorName} · ` : ""}{dateTime(e.at)}</p>
                </li>
              ))}
            </ol>
          </HistoryFold>
        </div>
      </div>

      <Dialog open={receivedReview} onOpenChange={setReceivedReview} title="Confirm your delivery" description="Only once it has arrived."
        footer={<><Button onClick={() => setReceivedReview(false)}>Back</Button><Button variant="primary" loading={act.isPending} onClick={() => act.mutate({path:'received',ok:'Delivery confirmed'}, {onSuccess:()=>setReceivedReview(false)})}>Confirm received</Button></>}><p className="text-sm text-muted">{o.orderNo} · {o.tonnes} t · {truckCount(o.trucks)}</p>
        {slips.some((s) => s.companyTruck && s.status === "DISPATCHED" && !s.deliveryConfirmedAt) ? <p className="mt-2 text-[12.5px] text-faint">This also confirms the Golden Cement {slips.filter((s) => s.companyTruck && s.status === "DISPATCHED" && !s.deliveryConfirmedAt).length === 1 ? "delivery" : "deliveries"} still waiting, and issues their invoices.</p> : null}</Dialog>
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
function Banners({ detail, portal, retailer = false, hidePayment = false, onPay, onRecheck, onReceived, onOverride, onTrucks, onClaim, busy }: {
  detail: Detail; portal: boolean; retailer?: boolean; hidePayment?: boolean; onPay: () => void; onRecheck: () => void; onReceived: () => void; onOverride: () => void; onTrucks: () => void;
  onClaim: () => void; busy: boolean;
}) {
  const { order: o, can, slips } = detail;
  const unassigned = slips.filter((s) => s.status === "ISSUED" && !s.vehicleReg).length;
  const held = slips.filter((s) => s.status === "HELD");
  const box = (tone: "warn" | "bad" | "accent" | "good" | "violet", icon: React.ReactNode, title: string, body: React.ReactNode, actions?: React.ReactNode) => (
    <div className={cn("flex flex-wrap items-center gap-4 rounded-xl border p-4",
      tone === "bad" ? "border-bad/30 bg-bad-soft" : tone === "warn" ? "border-warn/30 bg-warn-soft" : tone === "good" ? "border-good/30 bg-good-soft" : tone === "violet" ? "border-violet/30 bg-violet-soft" : "border-accent/30 bg-accent-soft")}>
      <span className="grid size-9 shrink-0 place-items-center rounded-lg bg-surface/70 [&_svg]:size-[18px]">{icon}</span>
      <div className="min-w-0 flex-1"><p className="font-semibold text-ink">{title}</p>{body ? <div className="text-[13px] text-fg/80">{body}</div> : null}</div>
      {actions ? <div className="flex flex-wrap gap-2">{actions}</div> : null}
    </div>
  );
  const out: React.ReactNode[] = [];
  if (o.status === "CREDIT_HOLD" && retailer) {
    out.push(box("warn", <HandCoins />, `Approved: waiting for ${o.customerName}`, `Golden Cement loads it once ${o.customerName}'s account covers it. Nothing for you to do.`));
  } else if (paidButHeld(o)) {
    // Paid in full: the only thing left is Accounts releasing the account hold.
    out.push(box("warn", <HandCoins />, portal ? "Paid: waiting for Accounts" : "Paid, but the account is on hold", o.creditMessage ?? "",
      can.recheck ? <Button size="sm" loading={busy} onClick={onRecheck}><RefreshCw />Check again</Button> : null));
  } else if (o.status === "CREDIT_HOLD" && !hidePayment) {
    out.push(box("bad", <HandCoins />, portal ? "Approved: payment needed before loading" : "Approved, waiting for payment or credit",
      null,
      <>
        {can.payNotice ? <Button size="sm" variant="primary" onClick={onPay}><HandCoins />I've paid</Button> : null}
        {can.askOverride ? <Button size="sm" onClick={onOverride}><ShieldQuestion />Ask finance for an override</Button> : null}
        {can.recheck ? <Button size="sm" loading={busy} onClick={onRecheck}><RefreshCw />Check again</Button> : null}
      </>));
  }
  if (o.status === "RETURNED") {
    out.push(box("violet", <Undo2 />, portal ? "Please change this order" : "Returned to the distributor", o.decisionNote ?? "", can.edit ? <Button size="sm" variant="primary" asChild><Link href={portal ? `/portal/order?edit=${o.id}` : `/sales/orders/new?edit=${o.id}`}><Pencil />Change and send again</Link></Button> : null));
  }
  // A distributor paying up front already sees "Waiting for sales manager approval" above: no second card.
  if (o.status === "SUBMITTED" && portal && (retailer || o.paymentMethod === "CREDIT")) {
    out.push(box("accent", <Send />, "With our sales manager", retailer
      ? `${o.reviewedName ? `${o.reviewedName} approved it. ` : ""}Golden Cement confirms it next.`
      : "We'll email you once it's approved."));
  }
  if (unassigned && can.assignTrucks) {
    out.push(box("accent", <Truck />, `Add ${unassigned === 1 ? "the truck" : `${unassigned} trucks`} and driver${unassigned === 1 ? "" : "s"}`,
      "Each driver gets their loading slip by text.", <Button size="sm" variant="primary" onClick={onTrucks}><Truck />Add trucks</Button>));
  }
  if (unassigned && !portal && ["CONFIRMED", "LOADING"].includes(o.status)) {
    // Distributors run their own trucks: staff only see whether they have named them.
    out.push(box("accent", <Truck />, `Waiting for ${whose(o.customerName)} ${unassigned === 1 ? "truck" : `${unassigned} trucks`}`,
      `They add ${unassigned === 1 ? "a truck and driver" : "trucks and drivers"} on the portal.`));
  }
  if (o.status === "CONFIRMED" && !portal && !unassigned) {
    out.push(box("accent", <Factory />, "Ready to load",
      "Paid and approved. Trucks come with their loading slips."));
  }
  if (o.status === "CONFIRMED" && portal && !(unassigned && can.assignTrucks)) {
    out.push(box("good", <CheckCheck />, "Confirmed: ready to load", "Send your trucks to the Tsopoli gate with their loading slips. We text you as each leaves."));
  }
  if (o.status === "LOADING") {
    // Nobody marks the order loaded: the warehouse loads each truck, and it is invoiced as the gate lets it out.
    const trucks = slips.filter((s) => s.status !== "CANCELLED");
    const gone = trucks.filter((s) => s.status === "DISPATCHED").length;
    const now = trucks.filter((s) => s.status === "WEIGHED_IN" || s.status === "LOADED").length;
    const leaves = detail.weighbridgeDispatch ? "at its weigh-out" : "as it leaves the gate";
    out.push(box("accent", <Factory />, gone ? `${gone} of ${trucks.length} ${trucks.length === 1 ? "truck" : "trucks"} gone` : "Loading at the plant",
      <div className="grid gap-2">
        <span>{now ? `${now} loading now · ` : ""}{portal ? (detail.weighbridgeDispatch ? "Each truck leaves as soon as it is weighed out." : "Each truck leaves once it's loaded.") : `The warehouse loads each truck. It's billed ${leaves}.`}</span>
        <TruckTrack slips={trucks} />
      </div>));
  }
  if (o.status === "DISPATCHED" && !portal) {
    out.push(box("good", <Truck />, "On the way", "Every truck has left the plant."));
  }
  if (held.length && !portal) {
    out.push(box("bad", <MessageSquareWarning />, `${held.length === 1 ? "A truck is" : `${held.length} trucks are`} held at the weighbridge`, held.map((h) => `${h.slipNo}: ${h.holdReason}`).join(" ")));
  }
  if (o.status === "DISPATCHED" && portal) {
    out.push(box("good", <PackageCheck />, "On its way", "Tell us when it arrives.",
      <>{can.confirmReceipt ? <Button size="sm" variant="primary" loading={busy} onClick={onReceived}><PackageCheck />It arrived</Button> : null}
        {can.claim ? <Button size="sm" onClick={onClaim}><MessageSquareWarning />Report a problem</Button> : null}</>));
  }
  if (o.status === "DELIVERED" && portal && can.claim) {
    out.push(box("good", <PackageCheck />, "Delivered", "Report a problem within 14 days.", <Button size="sm" onClick={onClaim}><MessageSquareWarning />Report a problem</Button>));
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

function SlipCard({ s, base, canRelease, chat = false, portal = false, orderId, canConfirm = false, autoHours = 48 }: {
  s: SlipView; base: string; canRelease: boolean; chat?: boolean; portal?: boolean; orderId?: string; canConfirm?: boolean; autoHours?: number;
}) {
  const [open, setOpen] = React.useState<null | "release" | "reweigh">(null);
  const [confirming, setConfirming] = React.useState(false);
  const act = useAction((a: { path: string; note: string }) => api(`/api/v1/sales/slips/${s.id}/${a.path}`, { body: { note: a.note } }), {
    success: (_o, a) => a.path === "release" ? "Truck released" : "Truck sent back to reload", invalidate: ["/api/v1/sales"],
  });
  return (
    <div id={`slip-${s.id}`} className={cn("grid scroll-mt-24 gap-2 rounded-xl border bg-surface p-4", s.status === "HELD" ? "border-bad/40" : "border-border")}>
      <div className="flex items-start justify-between gap-2">
        <div><p className="font-mono text-[12.5px] text-faint">{s.slipNo} · truck {s.truckSeq}</p>
          <p className="font-mono text-[16px] font-semibold tracking-wide text-ink">{s.vehicleReg ?? <span className="font-sans text-[13px] font-normal text-muted">No truck yet</span>}</p></div>
        <SlipBadge status={s.status} left={s.leftAt} />
      </div>
      <p className="text-[12.5px] text-muted">{qty(s.quantity, s.uom)}{s.loadingPoint ? ` · loading point ${s.loadingPoint}` : s.uom === "TONNE" ? " · bulk spouts" : ""}{s.driverName ? ` · ${s.driverName}` : ""}</p>
      {s.siteName ? <p className="flex items-center gap-1.5 text-[12px] text-muted"><MapPin className="size-3.5 shrink-0" />To {s.siteName}{s.siteAddress ? <span className="truncate text-faint"> · {s.siteAddress}</span> : null}</p> : null}
      {s.status === "ISSUED" && (s.collectOn ?? s.scheduledDate) ? (
        <p className="flex items-center gap-1.5 text-[12px] text-muted"><CalendarClock className="size-3.5 shrink-0" />Comes {shortDay(s.collectOn ?? s.scheduledDate)}{s.collectBy ? <span> · by {dateTime(s.collectBy)}</span> : null}</p>
      ) : null}
      {weighedFull(s) ? <p className="text-[12px] text-muted">Cement <span className="font-semibold text-fg tabular">{kg(s.netKg)}</span> on the weighbridge{s.weighbridgeTicket ? ` · weighing ${s.weighbridgeTicket}` : ""}{s.invoiceNo ? ` · ${s.invoiceNo}` : ""}</p>
        : leftUnweighed(s) ? <p className="text-[12px] text-warn">Not weighed: left at the planned {toNumber(s.tonnes).toLocaleString("en-GH")} t{s.invoiceNo ? ` · ${s.invoiceNo}` : ""}</p>
        : s.tareKg != null ? <p className="text-[12px] text-muted">Weighed empty at <span className="tabular">{kg(s.tareKg)}</span>: loading now</p> : null}
      {s.holdReason && s.status === "HELD" ? <p className="rounded-lg bg-bad-soft px-2.5 py-1.5 text-[12px] text-bad">{s.holdReason}</p> : null}
      <BreakdownNote s={s} />
      <CompanyDelivery s={s} portal={portal} autoHours={autoHours} />
      <div className="flex flex-wrap gap-2">
        {portal && canConfirm && orderId && awaitingConfirmation(s) ? <Button size="sm" variant="primary" onClick={() => setConfirming(true)}><PackageCheck />Confirm delivery</Button> : null}
        {s.status !== "CANCELLED" ? <a className="inline-flex items-center gap-1.5 text-[12.5px] font-medium text-accent hover:underline" href={`/api/bff${base}/slips/${s.id}/pdf`} target="_blank" rel="noopener"><FileText className="size-3.5" />View loading slip</a> : null}
        {portal ? <RoadBreakdownButton s={s} className="h-7 px-2" /> : null}
        {chat && s.vehicleReg && s.status !== "CANCELLED" ? <MessageMenu portal options={truckChats(s.id)} className="ml-auto" /> : null}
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
      {orderId ? <ConfirmDeliveryDialog open={confirming} onClose={() => setConfirming(false)} s={s} orderId={orderId} /> : null}
    </div>
  );
}

/** A delivery order with trucks to different sites: each truck's site name, numbered across the order; empty when all go to one site. */
function truckSiteNames(detail: Detail): string[] {
  const names = daySlots(detail).map((slot) => detail.slips.find((x) => x.sku === slot.sku && x.loadIndex === slot.index && x.status !== "CANCELLED")?.siteName
    ?? detail.loadSites?.find((x) => x.sku === slot.sku && x.loadIndex === slot.index)?.siteName ?? "");
  return new Set(detail.loadSites?.map((x) => x.siteId) ?? []).size > 1 ? names : [];
}

/** A Golden Cement truck out of the plant whose delivery isn't confirmed yet. */
function awaitingConfirmation(s: SlipView) {
  return !!s.companyTruck && s.status === "DISPATCHED" && !s.deliveryConfirmedAt;
}

/** Where a Golden Cement delivery stands: on the road, delivered and waiting for the distributor, or confirmed and invoiced. */
function CompanyDelivery({ s, portal, autoHours }: { s: SlipView; portal: boolean; autoHours: number }) {
  if (!s.companyTruck || s.status !== "DISPATCHED") return null;
  if (s.deliveryConfirmedAt) {
    return <p className="flex items-center gap-1.5 text-[12px] text-good"><CheckCheck className="size-3.5 shrink-0" />
      {s.deliveryAutoConfirmed ? "Invoiced without confirmation" : `Delivery confirmed${s.deliveryConfirmedBy ? ` by ${s.deliveryConfirmedBy}` : ""}`} · {dateTime(s.deliveryConfirmedAt)}{s.invoiceNo ? ` · ${s.invoiceNo}` : ""}</p>;
  }
  if (s.driverDeliveredAt) {
    const auto = new Date(new Date(s.driverDeliveredAt).getTime() + autoHours * 3_600_000).toISOString();
    return <p className="rounded-lg bg-accent-soft px-2.5 py-1.5 text-[12px] text-fg">
      Delivered by Golden Cement truck{s.driverReceivedBy ? `, received by ${s.driverReceivedBy}` : ""} · {dateTime(s.driverDeliveredAt)}.{" "}
      {portal ? "Confirm it to get the invoice" : "Waiting for the distributor to confirm"}; invoiced by itself {dateTime(auto)}.</p>;
  }
  return <p className="flex items-center gap-1.5 text-[12px] text-muted"><Truck className="size-3.5 shrink-0" />
    Golden Cement delivery on the way · {portal ? "invoiced once you confirm it arrived" : "invoiced once the distributor confirms it"}</p>;
}

function ConfirmDeliveryDialog({ open, onClose, s, orderId }: { open: boolean; onClose: () => void; s: SlipView; orderId: string }) {
  const act = useAction(() => api(`/api/v1/portal/orders/${orderId}/slips/${s.id}/confirm-delivery`, { body: {} }), {
    success: "Delivery confirmed", invalidate: ["/api/v1/portal", "/api/v1/sales"],
  });
  return (
    <Dialog open={open} onOpenChange={(o) => !o && onClose()} title={`Confirm ${s.vehicleReg ?? s.slipNo}'s delivery`}
      description="Only once the cement has arrived. Its invoice is issued now."
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button>
        <Button variant="primary" loading={act.isPending} onClick={() => act.mutate(undefined, { onSuccess: onClose })}><PackageCheck />Confirm delivery</Button></>}>
      <p className="text-sm text-muted">{qty(s.bagsLoaded != null && s.uom === "BAG" ? s.bagsLoaded : s.quantity, s.uom)}{s.netKg ? ` · ${kg(s.netKg)} net` : ""}</p>
      <p className="mt-2 text-[12.5px] text-faint">Short or broken bags? Confirm, then report a problem on the order.</p>
    </Dialog>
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

/** The order's trucks, each with the day it comes; a truck already at the plant, or gone, keeps its day. */
function daySlots(detail: Detail): DaySlot[] {
  const names = Object.fromEntries(detail.lines.map((l) => [l.sku, l.description]));
  const slips = new Map(detail.slips.filter((s) => s.loadIndex != null && s.status !== "CANCELLED").map((s) => [slotKey(s.sku, s.loadIndex!), s]));
  // Numbered across the whole order, in the order's product order: Truck 1, Truck 2, …
  const line = (sku: string) => { const i = detail.lines.findIndex((l) => l.sku === sku); return i < 0 ? 999 : i; };
  return [...(detail.loadDays ?? [])].sort((a, b) => a.sku === b.sku ? a.loadIndex - b.loadIndex : line(a.sku) - line(b.sku) || a.sku.localeCompare(b.sku)).map((d, i) => {
    const key = slotKey(d.sku, d.loadIndex);
    const slip = slips.get(key);
    const fixed = slip && slip.status !== "ISSUED" ? (slip.status === "DISPATCHED" ? "left the plant" : "at the plant") : null;
    return { key, sku: d.sku, index: d.loadIndex, label: `Truck ${i + 1}`, fixed,
      detail: [names[d.sku], slip ? qty(slip.quantity, slip.uom) : null, slip?.vehicleReg].filter(Boolean).join(" · ") };
  });
}

/** The days the trucks asked for, all moved forward together if the first has already passed. */
function startingDays(detail: Detail): Record<string, string> {
  const asked = dayMap(detail.loadDays);
  const first = Object.values(asked).sort()[0];
  const by = first && first < today() ? daysBetween(first, today()) : 0;
  return by ? Object.fromEntries(Object.entries(asked).map(([k, v]) => [k, addDays(v, by)])) : asked;
}

function ApproveDialog({ open, onClose, base, detail }: { open: boolean; onClose: () => void; base: string; detail: Detail }) {
  const o = detail.order;
  const slots = daySlots(detail);
  const multi = slots.length > 1;
  const spread = detail.truckDaySpread ?? DEFAULT_TRUCK_DAY_SPREAD;
  const askedSpread = spreadOut(detail.loadDays);
  const [day, setDay] = React.useState(o.requestedDate);
  const [each, setEach] = React.useState(false);
  const [days, setDays] = React.useState<Record<string, string>>({});
  const [note, setNote] = React.useState("");
  const [repriced, setRepriced] = React.useState<string | null>(null);
  React.useEffect(() => {
    if (!open) return;
    setDay(o.requestedDate < today() ? today() : o.requestedDate); setNote(""); setRepriced(null);
    setEach(askedSpread); setDays(startingDays(detail));
  }, [open, o.requestedDate]); // eslint-disable-line react-hooks/exhaustive-deps
  const chosen = slots.map((s) => ({ sku: s.sku, loadIndex: s.index, day: each && multi ? days[s.key] || day : day }));
  const first = chosen.map((d) => d.day).sort()[0] ?? day;
  const problem = each && multi ? dayProblem(chosen.map((d) => d.day), spread, today()) : null;
  const approve = useAction(() => api<Decision>(`${base}/orders/${o.id}/approve`, { body: { note: note || null, scheduledDate: first, loadDays: chosen.length ? chosen : undefined } }), {
    success: (d) => d.repriced ? "Prices changed: check the new total" : d.order.status === "CONFIRMED" ? `${d.order.orderNo} confirmed: loading slips issued` : `${d.order.orderNo} approved: waiting for payment or credit`,
    invalidate: ["/api/v1/sales"],
    onSuccess: (d) => { if (d.repriced) setRepriced(d.message); else onClose(); },
  });
  const asked = askedSpread ? `They asked for ${daysRange((detail.loadDays ?? []).map((d) => d.day))}` : day !== o.requestedDate ? `They asked for ${shortDay(o.requestedDate)}` : "As asked";
  return (
    <Dialog open={open} onOpenChange={(v) => !v && onClose()} title={`${detail.amendment ? "Approve the changed" : "Approve"} ${o.orderNo}`} description={`${o.customerName} · ${money(o.total)} · ${truckCount(o.trucks)}`}
      className={each && multi ? "max-w-2xl" : undefined}
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" disabled={!!problem} loading={approve.isPending} onClick={() => approve.mutate(undefined)}><CheckCheck />{repriced ? "Approve at the new price" : detail.amendment ? "Approve with these changes" : "Approve"}</Button></>}>
      <div className="grid gap-4">
        {repriced ? <p className="rounded-lg bg-warn-soft px-3 py-2 text-[13px] text-warn">{repriced}</p> : null}
        {detail.amendment ? <ChangesSinceApproval amendment={detail.amendment} compact title="What changed since you approved it" /> : null}
        {multi ? <DayModeSwitch className="justify-self-start" perTruck={each} onChange={(v) => { if (v) setDays((old) => Object.fromEntries(slots.map((s) => [s.key, old[s.key] || day]))); setEach(v); }} /> : null}
        {each && multi ? (
          <div className="grid gap-1.5">
            <p className="text-[12px] text-muted">{asked}</p>
            <TruckDayRows slots={slots} values={Object.fromEntries(slots.map((s) => [s.key, days[s.key] || day]))} onChange={(k, d) => setDays((old) => ({ ...old, [k]: d }))}
              options={nextDays(today(), 21)} spread={spread} from={today()} problem={problem} />
          </div>
        ) : (
          <div className="grid gap-3 sm:grid-cols-2">
            <Field label={o.collection === "DELIVERY" ? "Delivery day" : "Pickup day"} hint={multi ? `${asked}. Every truck comes this day.` : asked}>
              <Input type="date" value={day} min={today()} onChange={(e) => setDay(e.target.value)} />
            </Field>
          </div>
        )}
        {detail.checks.length ? <Checks checks={detail.checks} compact /> : null}
        <Field label="Note to the distributor (optional)"><Textarea rows={2} value={note} onChange={(e) => setNote(e.target.value)} /></Field>
      </div>
    </Dialog>
  );
}

function RescheduleDialog({ open, onClose, base, detail }: { open: boolean; onClose: () => void; base: string; detail: Detail }) {
  const o = detail.order;
  const slots = daySlots(detail);
  const movable = slots.filter((s) => !s.fixed);
  const spread = detail.truckDaySpread ?? DEFAULT_TRUCK_DAY_SPREAD;
  const current = dayMap(detail.loadDays);
  const [day, setDay] = React.useState(o.scheduledDate ?? o.requestedDate);
  const [each, setEach] = React.useState(false);
  const [days, setDays] = React.useState<Record<string, string>>({});
  const [note, setNote] = React.useState("");
  React.useEffect(() => {
    if (!open) return;
    const now = o.scheduledDate ?? o.requestedDate;
    setDay(now < today() ? today() : now); setNote("");
    setEach(spreadOut(detail.loadDays)); setDays(dayMap(detail.loadDays));
  }, [open]); // eslint-disable-line react-hooks/exhaustive-deps
  const chosen = movable.map((s) => ({ sku: s.sku, loadIndex: s.index, day: each && slots.length > 1 ? days[s.key] || day : day }));
  const all = [...slots.filter((s) => s.fixed).map((s) => current[s.key]), ...chosen.map((d) => d.day)];
  const problem = slots.length ? dayProblem(all, spread, today(), chosen.filter((d) => d.day !== current[slotKey(d.sku, d.loadIndex)]).map((d) => d.day)) : null;
  const first = chosen.map((d) => d.day).sort()[0] ?? day;
  const go = useAction(() => api(`${base}/orders/${o.id}/reschedule`, { body: { scheduledDate: first, loadDays: chosen.length ? chosen : undefined, note: note || null } }), {
    success: "Moved: the distributor has been told", invalidate: ["/api/v1/sales"], onSuccess: onClose,
  });
  const someFixed = slots.some((s) => s.fixed);
  return (
    <Dialog open={open} onOpenChange={(v) => !v && onClose()} title={`Move ${o.orderNo}`} className={each && slots.length > 1 ? "max-w-2xl" : undefined}
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" disabled={!!problem || (slots.length > 0 && !movable.length)} loading={go.isPending} onClick={() => go.mutate(undefined)}>Move</Button></>}>
      <div className="grid gap-3">
        {slots.length > 1 ? <DayModeSwitch className="justify-self-start" perTruck={each} onChange={(v) => { if (v) setDays((old) => Object.fromEntries(slots.map((s) => [s.key, old[s.key] || day]))); setEach(v); }} /> : null}
        {each && slots.length > 1 ? (
          <TruckDayRows slots={slots} values={Object.fromEntries(slots.map((s) => [s.key, s.fixed ? current[s.key] : days[s.key] || day]))}
            onChange={(k, d) => setDays((old) => ({ ...old, [k]: d }))} options={nextDays(today(), 21)} spread={spread} from={today()} problem={problem} />
        ) : (
          <div className="grid gap-3 sm:grid-cols-2">
            <Field label={someFixed ? "New day for the trucks still to come" : "New day"}><Input type="date" value={day} min={today()} onChange={(e) => setDay(e.target.value)} /></Field>
            {problem ? <p role="alert" className="text-[12.5px] text-bad sm:col-span-2">{problem}</p> : null}
          </div>
        )}
        <Field label="Why (optional)"><Textarea rows={2} value={note} onChange={(e) => setNote(e.target.value)} /></Field>
      </div>
    </Dialog>
  );
}

function TrucksDialog({ open, onClose, base, detail, portal }: { open: boolean; onClose: () => void; base: string; detail: Detail; portal: boolean }) {
  const o = detail.order;
  const company = o.transportSource === "COMPANY"; // Golden Cement's trucks: a delivery day, no 48 hours
  const slips = detail.slips.filter((s) => s.status === "ISSUED");
  const preferences = useApi<PortalPreferences>(portal ? '/api/v1/portal/preferences' : null);
  const remember = useAction((ids:string[]) => api('/api/v1/portal/preferences/preferredTrucks',{method:'PUT',body:{value:ids}}),{invalidate:['/api/v1/portal/preferences']});
  const fleet = useApi<TruckRow[]>(open ? (portal ? "/api/v1/portal/trucks" : `/api/v1/sales/distributors/${o.customerId}/trucks`) : null);
  type Row = { truckId: string; reg: string; driver: string; phone: string; day: string; time: string };
  const dayOfSlip = (s: SlipView) => s.collectOn ?? s.scheduledDate ?? o.scheduledDate ?? o.requestedDate;
  const original = (s: SlipView): Row => {
    const day = dayOfSlip(s);
    // A pickup time is kept only while it is on the truck's day (GMT, which is Ghana's time).
    const time = s.pickupAt && s.pickupAt.slice(0, 10) === day ? s.pickupAt.slice(11, 16) : "";
    return { truckId: s.truckId ?? "", reg: s.vehicleReg ?? "", driver: s.driverName ?? "", phone: s.driverPhone ?? "", day, time };
  };
  const [rows, setRows] = React.useState<Record<string, Row>>({});
  React.useEffect(() => {
    if (!open) return;
    setRows(Object.fromEntries(slips.map((s) => [s.id, original(s)])));
  }, [open]); // eslint-disable-line react-hooks/exhaustive-deps
  const spread = detail.truckDaySpread ?? DEFAULT_TRUCK_DAY_SPREAD;
  const names = Object.fromEntries(daySlots(detail).map((d) => [d.key, d.label]));
  const truckName = (s: SlipView) => (s.loadIndex != null ? names[slotKey(s.sku, s.loadIndex)] : null) ?? `Truck ${s.truckSeq}`;
  // Trucks already at the plant or gone keep their days; the others may move within the spread of the first.
  const fixedDays = detail.slips.filter((s) => !["ISSUED", "CANCELLED"].includes(s.status)).map(dayOfSlip).filter(Boolean) as string[];
  const rowDays = slips.map((s) => rows[s.id]?.day || dayOfSlip(s)).filter(Boolean) as string[];
  const moved = slips.filter((s) => rows[s.id] && rows[s.id].day !== dayOfSlip(s)).map((s) => rows[s.id].day);
  const problem = dayProblem([...fixedDays, ...rowDays], spread, today(), moved);
  const options = nextDays(today(), 21);
  const body = slips.flatMap((s) => {
    const r = rows[s.id]; if (!r) return [];
    const was = original(s);
    const dayChanged = r.day !== was.day;
    const truckChanged = r.truckId !== was.truckId || r.reg !== was.reg || r.driver !== was.driver || r.phone !== was.phone || r.time !== was.time;
    if (!dayChanged && !(truckChanged && (r.truckId || r.reg))) return [];
    return [{
      slipId: s.id,
      ...(truckChanged && (r.truckId || r.reg) ? { truckId: r.truckId || null, vehicleReg: r.reg || null, driverName: r.driver || null, driverPhone: r.phone || null,
        pickupAt: r.time ? `${r.day}T${r.time}:00Z` : null } : {}),
      collectOn: dayChanged ? r.day : null,
    }];
  });
  const save = useAction(() => api(`${base}/orders/${o.id}/trucks`, { body }),
    { success: () => body.some((b) => "vehicleReg" in b) ? "Saved: drivers get their slips by text" : "Days saved", invalidate: [base, "/api/v1/sales", "/api/v1/portal"], onSuccess: onClose });
  const pick = (slip: string, truckId: string) => {
    const t = fleet.data?.find((x) => x.id === truckId);
    setRows((r) => ({ ...r, [slip]: { ...r[slip], truckId, reg: t?.reg_no ?? "", driver: t?.driver_name ?? "", phone: t?.driver_phone ?? "" } }));
  };
  return (
    <Dialog open={open} onOpenChange={(v) => !v && onClose()} title="Trucks, drivers and days" className="max-w-2xl"
      description={`Plates can change until gate entry; a new plate gets a new QR. Trucks come within ${spread} days of the first.`}
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" disabled={!!problem || !body.length} loading={save.isPending} onClick={() => save.mutate(undefined)}><Truck />Save</Button></>}>
      <div className="grid gap-4">
        {slips.map((s) => {
          const r = rows[s.id] ?? original(s);
          const set = (patch: Partial<Row>) => setRows((x) => ({ ...x, [s.id]: { ...r, ...patch } }));
          return (
            <div key={s.id} className="grid gap-2.5 rounded-xl border border-border p-3.5">
              {portal && r.truckId ? <button type="button" className="justify-self-start text-xs text-accent-ink" disabled={remember.isPending} onClick={()=>remember.mutate([...new Set([...(preferences.data?.preferredTrucks ?? []),r.truckId])].slice(-12))}>{preferences.data?.preferredTrucks?.includes(r.truckId) ? '★ Preferred truck' : '☆ Remember this truck'}</button>:null}
              <p className="text-[12.5px] font-medium text-muted">{truckName(s)} · {qty(s.quantity, s.uom)} · <span className="font-mono">{s.slipNo}</span></p>
              <div className="grid gap-2.5 sm:grid-cols-2">
                <Field label={company ? "Delivery day" : "Collection day"} hint={company ? undefined : s.collectBy && r.day === dayOfSlip(s) ? `Collect by ${dateTime(s.collectBy)}` : "48 hours from this day"}>
                  <NativeSelect aria-label={`Collection day for ${truckName(s)}`} value={r.day} onChange={(e) => set({ day: e.target.value, time: "" })}>
                    {r.day && !options.some((d) => d.date === r.day) ? <option value={r.day}>{shortDay(r.day)}</option> : null}
                    {options.map((d) => <option key={d.date} value={d.date}>{shortDay(d.date)}</option>)}
                  </NativeSelect>
                </Field>
                <Field label="Arrival time (optional)" hint="Ghana time"><Input type="time" value={r.time} onChange={(e) => set({ time: e.target.value })} /></Field>
                <Field label="From your trucks">
                  <NativeSelect value={r.truckId} onChange={(e) => pick(s.id, e.target.value)}>
                    <option value="">Another truck…</option>
                    {[...(fleet.data ?? [])].sort((a,b)=>Number(preferences.data?.preferredTrucks?.includes(b.id) ?? false)-Number(preferences.data?.preferredTrucks?.includes(a.id) ?? false)).map((t) => <option key={t.id} value={t.id}>{t.reg_no}{t.driver_name ? ` · ${t.driver_name}` : ""}</option>)}
                  </NativeSelect>
                </Field>
                <Field label="Registration"><Input value={r.reg} placeholder="GR 4521-22" onChange={(e) => set({ truckId: "", reg: e.target.value })} /></Field>
                <Field label="Driver"><Input value={r.driver} onChange={(e) => set({ driver: e.target.value })} /></Field>
                <Field label="Driver's phone"><Input value={r.phone} inputMode="tel" placeholder="+233 24 000 0000" onChange={(e) => set({ phone: e.target.value })} /></Field>
              </div>
            </div>
          );
        })}
        {problem ? <p role="alert" className="text-[12.5px] text-bad">{problem}</p> : null}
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
        <div className="sm:col-span-2"><FileDrop label="Photos (up to 6)" files={files} onChange={setFiles} rules={CLAIM_FILES} busy={busy} disabled={!!created.current}
          title="Add photos of the bags or the slip" progress={busy && upload.index > 0 ? Math.round(((upload.index - 1) * 100 + upload.percent) / Math.max(1, files.length)) : null} />{upload.index>0 ? <p role="status" className="mt-1.5 text-xs text-muted">{busy ? `Sending photo ${upload.index} of ${files.length}` : created.current ? "Claim saved. Press Send again to finish sending the photos." : ""}</p> : null}</div>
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
  const [files, setFiles] = React.useState<File[]>([]);
  const [paymentProgress,setPaymentProgress]=React.useState(0);
  React.useEffect(() => { if (open) { setRef(""); setFiles([]); setPaidOn(today()); setPaymentProgress(0); } }, [open, amount]);
  const save = useAction(() => {
    const fd = new FormData();
    fd.append("amount", String(toNumber(amount)));
    fd.append("method", method);
    fd.append("reference", ref);
    fd.append("paidOn", paidOn);
    for (const f of files) fd.append("files", f, f.name);
    return uploadEvidence(`/api/v1/portal/orders/${o.id}/payment-notices`, fd, setPaymentProgress);
  }, { success: "Thank you: accounts will confirm it shortly", invalidate: ["/api/v1/portal"], onSuccess: onClose });
  return (
    <Dialog open={open} onOpenChange={(v) => !v && onClose()} title="Tell us about your payment" description="The cashier verifies it. Loading slips follow."
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" disabled={!ref.trim() || !files.length || toNumber(amount) <= 0} loading={save.isPending} onClick={() => save.mutate(undefined)}><HandCoins />Send</Button></>}>
      <div className="grid gap-3 sm:grid-cols-2">
        <Field label="Amount paid (GH₵)"><Input inputMode="decimal" value={groupDigits(amount)} readOnly aria-readonly="true" /></Field>
        {chooses
          ? <Field label="How" hint="The rest of a wallet order"><NativeSelect value={picked} onChange={(e) => setPicked(e.target.value)}><option value="BANK_TRANSFER">{PAYMENT_LABEL.BANK_TRANSFER}</option><option value="MOMO">{PAYMENT_LABEL.MOMO}</option></NativeSelect></Field>
          : <Field label="How"><Input value={PAYMENT_LABEL[method] ?? method} readOnly aria-readonly="true" /></Field>}
        <Field label="Payment reference number"><Input value={ref} onChange={(e) => setRef(e.target.value)} /></Field>
        <Field label="Paid on"><Input type="date" value={paidOn} max={today()} onChange={(e) => setPaidOn(e.target.value)} /></Field>
        <div className="sm:col-span-2">
          <FileDrop label="Payment proof (required)" files={files} onChange={setFiles} rules={PAYMENT_PROOF_RULES} busy={save.isPending} progress={paymentProgress}
            title={`Add photos or PDFs of ${method === "MOMO" ? "the MoMo message" : "the bank slip or transfer"}`} />
        </div>
      </div>
    </Dialog>
  );
}

/** An event's note: an order's changes as before and after, anything else as written. */
function EventNote({ e }: { e: Detail["events"][number] }) {
  const note = e.kind === "CREDIT_HOLD" ? null : eventNote(e);
  const change = e.kind === "CHANGED" ? changeNote(note) : null;
  if (change) return <>{change.lead ? <p className="text-[12.5px] text-muted">{change.lead}</p> : null}<ChangeRows changes={change.changes} compact stacked className="my-1.5 gap-2" /></>;
  return note ? <p className="text-[12.5px] text-muted">{note}</p> : null;
}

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
        <p><b>{money(available)}</b> ready in your wallet.{" "}
          {all ? (onCredit ? "Paying moves it off credit and confirms it." : "Paying confirms it at once.")
            : `Pay the other ${money(due - pays)} by bank or mobile money.`}</p>
      </div>
      <Button variant="primary" size="sm" onClick={() => onPay({ id: o.id, orderNo: o.orderNo, total: o.total, due, walletPays: pays, onCredit, delivered: o.transportSource === "COMPANY" })}><Wallet />Pay {money(pays)} from wallet</Button>
    </div>
  );
}

/** The portal's order header: number and status, where and when, then the four figures a distributor looks for. */
function OrderHero({ detail, backHref, backLabel, showMoney, retailer, actions }: {
  detail: Detail; backHref: string; backLabel: string; showMoney: boolean; retailer: boolean; actions: React.ReactNode;
}) {
  const o = detail.order;
  const products = detail.lines.filter((l) => l.kind === "PRODUCT");
  const bags = products.filter((l) => l.uom === "BAG").reduce((n, l) => n + toNumber(l.quantity), 0);
  const bulk = products.filter((l) => l.uom !== "BAG").reduce((n, l) => n + toNumber(l.tonnes), 0);
  const cement = [bags ? qty(String(bags), "BAG") : null, bulk ? `${bulk.toLocaleString("en-GH")} t bulk` : null].filter(Boolean).join(" · ") || "None";
  const open = detail.slips.filter((s) => s.status !== "CANCELLED");
  const regs = (open.length ? open.map((s) => s.vehicleReg) : (detail.plannedTrucks ?? []).map((t) => t.vehicleReg)).filter(Boolean) as string[];
  const sites = truckSiteNames(detail);
  const place = o.collection === "DELIVERY" ? (sites.length > 1 ? `${new Set(sites).size} sites` : o.siteName) : null;
  const when = spreadOut(detail.loadDays) ? daysRange((detail.loadDays ?? []).map((d) => d.day)) : longDay(o.scheduledDate ?? o.requestedDate);
  return (
    <header className="order-hero">
      <div className="order-hero-top">
        <div className="min-w-0">
          <Link href={backHref} className="order-hero-back"><ArrowLeft className="size-3.5" />{backLabel}</Link>
          <div className="order-hero-title">
            <h1>{o.orderNo}</h1>
            <OrderBadge status={o.status} review={o.reviewStatus} portal paidHeld={paidButHeld(o)} />
            {o.channel === "OFFICER" ? <Badge tone="neutral" dot={false}>Taken by {o.createdName}</Badge> : null}
            {!retailer && o.reviewStatus ? <Badge tone="accent" dot={false}>Retailer · {o.createdName}</Badge> : null}
          </div>
          <p className="order-hero-sub">
            {o.collection === "DELIVERY" ? <Truck /> : <Factory />}
            <span>{o.collection === "DELIVERY" ? "Delivery" : "Pickup"} {when}</span>
            {o.scheduledDate && o.scheduledDate !== o.requestedDate ? <span className="text-faint">(asked for {shortDay(o.requestedDate)})</span> : null}
            {place ? <><span aria-hidden className="text-faint">·</span><MapPin /><span>{place}</span></> : null}
          </p>
        </div>
        <div className="order-hero-actions">{actions}</div>
      </div>
      <dl className="order-hero-stats">
        {showMoney ? <HeroStat icon={<Wallet />} k="Total" v={money(o.total)} sub={`${money(o.tax)} VAT and levies`} /> : null}
        <HeroStat icon={<Package />} k="Cement" v={cement} sub={`${toNumber(o.tonnes).toLocaleString("en-GH")} t`} />
        <HeroStat icon={<Truck />} k="Trucks" v={truckCount(open.length || o.trucks)}
          sub={regs.length ? regs.join(", ") : o.transportSource === "COMPANY" ? "Golden Cement vehicles" : "Assign later"} />
        <HeroStat icon={<HandCoins />} k={retailer ? "Paid by" : "Payment"} v={retailer ? o.customerName : PAYMENT_LABEL[o.paymentMethod] ?? o.paymentMethod} />
      </dl>
    </header>
  );
}

function HeroStat({ icon, k, v, sub }: { icon: React.ReactNode; k: string; v: React.ReactNode; sub?: React.ReactNode }) {
  return (
    <div className="order-hero-stat">
      <span className="order-hero-stat-icon" aria-hidden>{icon}</span>
      <div className="min-w-0"><dt>{k}</dt><dd>{v}</dd>{sub ? <dd className="order-hero-stat-sub">{sub}</dd> : null}</div>
    </div>
  );
}

/** What the distributor still has to pay for this order, and every way to pay it: wallet, bank or mobile money. */
function PaymentDue({ detail, wallet, onWallet, onPaid, onRecheck, busy }: {
  detail: Detail; wallet: number | null; onWallet: (p: WalletPayment) => void; onPaid: () => void; onRecheck: () => void; busy: boolean;
}) {
  const o = detail.order;
  const onCredit = o.paymentMethod === "CREDIT";
  const total = toNumber(o.total);
  const due = !onCredit && detail.paymentAmount != null ? toNumber(detail.paymentAmount) : total;
  const pays = wallet == null ? 0 : onCredit ? (wallet >= total ? total : 0) : Math.min(wallet, due);
  return (
    <section className="order-due" aria-label="Payment needed">
      <span className="order-due-icon" aria-hidden><HandCoins /></span>
      <div className="min-w-0 flex-1">
        <p className="order-due-label">Payment needed</p>
        <p className="order-due-amount">{money(due)}</p>
        {wallet != null ? <p className="order-due-wallet"><Wallet />{money(wallet)} in your wallet
          {pays > 0 && pays < due ? <span> · pay the other {money(due - pays)} by bank or mobile money</span> : null}</p> : null}
      </div>
      <div className="order-due-actions">
        {pays > 0 ? <Button variant="primary" onClick={() => onWallet({ id: o.id, orderNo: o.orderNo, total: o.total, due, walletPays: pays, onCredit, delivered: o.transportSource === "COMPANY" })}>
          <Wallet />Pay {money(pays)} from wallet</Button> : null}
        {detail.can.payNotice ? <Button variant={pays > 0 ? "secondary" : "primary"} onClick={onPaid}><HandCoins />I've paid</Button> : null}
        {detail.can.recheck ? <Button variant="ghost" loading={busy} onClick={onRecheck}><RefreshCw />Check again</Button> : null}
      </div>
    </section>
  );
}
