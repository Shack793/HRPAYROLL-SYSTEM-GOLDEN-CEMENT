"use client";

import { Badge, Button, EmptyState, money, Skeleton, StatCard, StatGrid, toNumber, number } from "@pms/ui";
import { PackagePlus, Store } from "lucide-react";
import Link from "next/link";
import { useRouter } from "next/navigation";
import * as React from "react";
import { DashboardHero, HeroLink } from "@/components/dashboard-hero";
import { limitWords, OrderCard } from "@/components/portal/retailers/orders";
import { TradeIdentity } from "@/components/portal/billing/identity";
import { BILLING, type BillingOverview } from "@/lib/retailer-billing";
import { useApi } from "@/lib/api";
import { useMe, useRetailer } from "@/lib/me";
import { perUnit, qty, type RetailerOrder, type ShopProduct, type Standing } from "@/lib/stock";

type Home = {
  name: string; distributor: { name: string; phone: string | null; email: string | null };
  standing: Standing; products: ShopProduct[];
  counts: { waiting: number; approved: number; delivered_month: number; declined_recent: number };
  open: RetailerOrder[]; declined: RetailerOrder[]; recent: RetailerOrder[];
  lastOrder: { id: string; order_no: string } | null; earlier: number;
};

export default function RetailerHome() {
  const me = useMe();
  const retailer = useRetailer();
  const router = useRouter();
  React.useEffect(() => { if (!retailer) router.replace("/portal"); }, [retailer, router]);
  const q = useApi<Home>(retailer ? "/api/v1/portal/retailer/home" : null, undefined, { refetchInterval: 20_000 });
  const billing = useApi<BillingOverview>(retailer ? BILLING : null, undefined, { refetchInterval: 30_000 });
  if (q.error) return <EmptyState title="Your home couldn't be loaded" description={q.error.message} action={<Button onClick={() => void q.refetch()}>Try again</Button>} />;
  if (!q.data || !retailer) return <Skeleton className="h-80 rounded-3xl" />;
  const h = q.data;
  const hour = Number(new Intl.DateTimeFormat("en-GB", { hour: "numeric", hourCycle: "h23", timeZone: "Africa/Accra" }).format(new Date()));
  const greeting = hour < 12 ? "Good morning" : hour < 18 ? "Good afternoon" : "Good evening";
  return <div className="portal-lounge">
    <DashboardHero title={`${greeting}, ${(me.name ?? h.name).split(" ")[0]}`} description={`Your cement, supplied by ${h.distributor.name}`}>
      <HeroLink href="/portal/retailer-billing">My account</HeroLink>
      <HeroLink href="/portal/retailer-orders">My orders</HeroLink>
      {h.lastOrder ? <HeroLink href={`/portal/order?again=${h.lastOrder.id}`}>Order again</HeroLink> : null}
      <Button variant="primary" asChild><Link href="/portal/order"><PackagePlus />Order cement</Link></Button>
    </DashboardHero>
    <p className="rounded-2xl border border-accent/20 bg-accent-soft p-4 text-sm text-muted">You buy directly from <strong className="text-ink">{h.distributor.name}</strong>'s stock. They approve and arrange collection or delivery with you.</p>
    {billing.data?.buyer && billing.data.account ? <TradeIdentity seller={billing.data.seller} buyer={billing.data.buyer} account={billing.data.account} /> : null}
    <StatGrid className="grid-cols-2">
      <StatCard label="Waiting for approval" value={h.counts.waiting} tone={h.counts.waiting ? "warn" : undefined} href="/portal/retailer-orders?view=OPEN" onNavigate={router.push} />
      <StatCard label="Approved" value={h.counts.approved} sub="Ready for collection or delivery" href="/portal/retailer-orders?view=OPEN" onNavigate={router.push} />
      <StatCard label="Ordered this month" value={toNumber(h.standing.tonnes)} suffix=" t" decimals={1} meter={h.standing.percent} sub={limitWords(h.standing) ?? `${number(h.standing.orders)} orders`} />
      <StatCard label="Received this month" value={h.counts.delivered_month} tone="good" href="/portal/retailer-orders?view=DELIVERED" onNavigate={router.push} />
    </StatGrid>
    <section className="portal-panel">
      <div className="portal-section-head"><div><p className="portal-eyebrow">From your distributor</p><h2>Available to order</h2></div><Link href="/portal/order" className="text-sm text-accent-ink">Visit the shop →</Link></div>
      <div className="portal-truck-grid">{h.products.map(p => <Link href="/portal/order" key={p.sku} className="portal-truck"><Store className="size-5 text-accent" /><h3 className="font-semibold text-ink">{p.name}</h3><Badge tone={p.state === "OUT" ? "neutral" : p.state === "LOW" ? "warn" : "good"}>{qty(p.available, p.uom)} available</Badge><p className="text-sm text-muted">{p.price == null ? "Ask your distributor for a price" : `${money(p.price)} ${perUnit(p.uom)}`}</p></Link>)}</div>
    </section>
    <section><div className="portal-section-head"><div><h2>Your orders in progress</h2></div><Link href="/portal/retailer-orders" className="text-sm text-accent-ink">All orders →</Link></div>
      {h.open.length ? <div className="portal-truck-grid">{h.open.map((o,i) => <OrderCard key={o.id} o={o} owner={false} distributor={h.distributor.name} i={i} />)}</div> : <EmptyState title="You're all caught up" description="Your next order starts in your distributor's shop." />}
    </section>
    {h.declined.length ? <section className="portal-panel"><h2 className="mb-3 font-semibold">Recently declined</h2><div className="portal-truck-grid">{h.declined.map(o => <OrderCard key={o.id} o={o} owner={false} distributor={h.distributor.name} />)}</div></section> : null}
    <p className="text-sm text-muted">Questions? {h.distributor.phone ? <a className="text-accent-ink" href={`tel:${h.distributor.phone}`}>Call {h.distributor.name}</a> : h.distributor.name}{h.distributor.email ? <> · <a className="text-accent-ink" href={`mailto:${h.distributor.email}`}>Email</a></> : null}{h.earlier ? <> · <Link href="/portal/orders?earlier=1" className="text-accent-ink">Earlier orders ({h.earlier})</Link></> : null}</p>
  </div>;
}
