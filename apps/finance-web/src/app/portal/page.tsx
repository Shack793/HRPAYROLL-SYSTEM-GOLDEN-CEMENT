"use client";
import * as React from "react";
import Link from "next/link";
import { useRouter } from "next/navigation";
import { ArrowRight, Bookmark, CalendarDays, Copy, HandCoins, PackageCheck, PackagePlus, Pencil, Truck, UserRound } from "lucide-react";
import { Button, EmptyState, money, Skeleton, toNumber } from "@pms/ui";
import type { AccountSummary } from "@/components/account-view";
import { CommandClock } from "@/components/command-clock";
import { OrderBadge, Progress } from "@/components/sales/bits";
import { AnimatedValue, CreditPanel, TruckBoard } from "@/components/portal/widgets";
import { PortalInsights } from "@/components/portal/insights";
import { useApi } from "@/lib/api";
import { useMe } from "@/lib/me";
import { type OrderView, type Position, shortDay, truckCount } from "@/lib/sales";
type Home = {
  teamMember?: boolean;
  position: Position;
  access: "OWNER" | "BUYER" | "ACCOUNTS" | "VIEWER";
  counts: { waiting: number; returned: number; payment_needed: number; confirmed: number; on_the_way: number; drafts: number };
  needsYou: OrderView[];
  upcoming: OrderView[];
  recent: OrderView[];
  month: { tonnes: string; value: string; orders: number };
  monthly: { month: string; tonnes: string; value: string }[];
  lastOrder: { id: string; order_no: string; lines: { sku: string; description: string; quantity: string; uom: string }[] } | null;
  officer: { officer_id: string; officer_name: string; territory: string | null } | null;
};

export default function PortalHome() {
  const me=useMe();
  const router=useRouter();
  const home=useApi<Home>('/api/v1/portal/home',undefined,{refetchInterval:15000});
  const isMember=!!home.data && (home.data.teamMember === true || ["BUYER","ACCOUNTS","VIEWER"].includes(home.data.access));
  React.useEffect(()=>{if(isMember) router.replace("/portal/team/dashboard");},[isMember,router]);
  const summary=useApi<AccountSummary>('/api/v1/portal/summary',undefined,{refetchInterval:30000});
  const [greeting,setGreeting]=React.useState('Welcome back');
  React.useEffect(()=>{const update=()=>{const h=Number(new Intl.DateTimeFormat('en-GB',{timeZone:'Africa/Accra',hour:'numeric',hourCycle:'h23'}).format(new Date()));setGreeting(h<12?'Good morning':h<17?'Good afternoon':'Good evening');};update();const id=setInterval(update,60000);return()=>clearInterval(id);},[]);
  if(isMember) return <Skeleton className="h-72 rounded-2xl"/>;
  if(home.error || summary.error) return <EmptyState title="Your dashboard is temporarily unavailable" action={<Button onClick={()=>{home.refetch();summary.refetch();}}>Try again</Button>} />;
  if(!home.data || !summary.data) return <div className="portal-lounge"><Skeleton className="h-56 rounded-3xl" /><div className="portal-metrics">{[1,2,3,4].map(i=><Skeleton key={i} className="h-36 rounded-2xl" />)}</div><Skeleton className="h-80" /></div>;
  const h=home.data,s=summary.data;
  const canOrder=['OWNER','BUYER'].includes(h.access);
  const active=h.counts.waiting+h.counts.confirmed+h.counts.on_the_way+h.counts.payment_needed+h.counts.returned;
  const today=new Intl.DateTimeFormat('en-CA',{timeZone:'Africa/Accra',year:'numeric',month:'2-digit',day:'2-digit'}).format(new Date());
  const pickups=h.upcoming.filter(o=>o.collection==='PICKUP'&&(o.scheduledDate??o.requestedDate)===today).length;
  return <div className="portal-lounge">
    <section className="portal-hero portal-enter"><div className="portal-hero-top"><div><p className="portal-eyebrow">Golden Cement · Business lounge</p><h1>{greeting}, {(me.name??'').split(' ')[0] || 'partner'}.</h1><p className="text-sm">{s.customer.name} <span className="opacity-60">/ {s.customer.code}</span></p><p className="mt-3 text-xs">{pickups ? `${pickups} pickup order${pickups===1?'':'s'} scheduled today` : `${h.counts.confirmed} orders preparing at the plant`} · {h.counts.on_the_way} dispatched</p></div><CommandClock /></div>
      <div className="portal-hero-actions">{canOrder?<><Link className="portal-gold-button" href="/portal/order"><PackagePlus />Place an order</Link>{h.lastOrder?<Link className="portal-hero-link" href={`/portal/order?from=${h.lastOrder.id}`}><Copy className="size-4" />Order again</Link>:null}</>:null}<Link className="portal-hero-link" href="/portal/tracking"><Truck className="size-4" />Track your trucks</Link><span className="ml-auto text-[10px] text-[#bccdbd]">Updated {new Date(home.dataUpdatedAt).toLocaleTimeString('en-GB',{timeZone:'Africa/Accra',hour:'2-digit',minute:'2-digit'})} · Accra</span></div>
    </section>
    <section className="portal-metrics portal-enter" aria-label="Business summary">{[
      {label:h.position.accountType==='ACCOUNT'?'Credit available':'Ready to spend',value:Math.max(0,toNumber(h.position.available)),kind:'money' as const,sub:`${money(h.position.reserved)} reserved`,href:'/portal/account'},
      {label:'Outstanding balance',value:toNumber(s.balances.owed),kind:'money' as const,sub:toNumber(s.balances.overdue)>0?`${money(s.balances.overdue)} overdue`:'Your payment position',href:'/portal/account'},
      {label:'This month',value:toNumber(h.month.tonnes),kind:'tonnes' as const,sub:`${h.month.orders} orders · ${money(h.month.value,{decimals:false})}`,href:'#purchase-insights'},
      {label:'Orders in progress',value:active,kind:'number' as const,sub:`${h.counts.drafts} drafts ready to resume`,href:'/portal/orders'},
    ].map(m=><Link key={m.label} className="portal-metric" href={m.href}><span className="flex justify-between">{m.label}<ArrowRight className="size-3" /></span><strong><AnimatedValue value={m.value} kind={m.kind} /></strong><small>{m.sub}</small></Link>)}</section>
    {h.needsYou.length ? <section className="portal-enter"><div className="portal-section-head"><div><h2>Your next move</h2><p>Keep your orders moving</p></div></div><div className="portal-attention">{h.needsYou.map(o=><Link key={o.id} href={`/portal/orders/${o.id}`}>{o.status==='CREDIT_HOLD'?<HandCoins />:o.status==='RETURNED'?<Pencil />:o.status==='DISPATCHED'?<PackageCheck />:<Truck />}<span><strong>{o.status==='CREDIT_HOLD'?'Payment needed':o.status==='RETURNED'?'Changes requested':o.status==='DISPATCHED'?'Confirm your delivery':'Assign your trucks'}</strong><small>{o.orderNo} · {money(o.total)}</small></span><ArrowRight className="ml-auto" /></Link>)}</div></section>:null}
    <div className="portal-enter"><TruckBoard compact /></div>
    <div className="portal-two-column portal-enter"><section className="portal-panel"><div className="portal-section-head"><div><p className="portal-eyebrow">Plan ahead</p><h2>Your next collections & deliveries</h2></div><Link href="/portal/orders" className="text-xs text-accent-ink">All orders →</Link></div>{!h.upcoming.length?<EmptyState icon={<CalendarDays />} title="Your next load starts here" action={canOrder?<Button asChild><Link href="/portal/order">Place an order</Link></Button>:undefined} />:h.upcoming.map(o=><Link className="portal-order-card" key={o.id} href={`/portal/orders/${o.id}`}><div className="flex flex-wrap items-center justify-between gap-2"><strong className="text-sm text-ink">{shortDay(o.scheduledDate??o.requestedDate)}</strong><OrderBadge status={o.status} portal /></div><p className="mt-2 text-xs text-muted">{o.orderNo} · {truckCount(o.trucks)} · {o.collection==='DELIVERY'?o.siteName:'Collect at Tsopoli'}</p><div className="mt-4"><Progress status={o.status} /></div></Link>)}</section><CreditPanel position={h.position} overdue={toNumber(s.balances.overdue)} /></div>
    <div id="purchase-insights" className="portal-two-column portal-enter"><PortalInsights monthly={h.monthly} /><section className="portal-panel"><div className="portal-section-head"><div><h2>Your shortcuts</h2><p>Less admin, more business</p></div></div><div className="portal-attention">{canOrder?<Link href="/portal/saved"><Bookmark /><span><strong>Your favourite orders</strong><small>Reuse a regular order in a few taps</small></span></Link>:null}<Link href="/portal/account?tab=statement"><HandCoins /><span><strong>Account statement</strong><small>Review and download your statement</small></span></Link><Link href="/portal/trucks"><Truck /><span><strong>Trucks and delivery sites</strong><small>Keep your collection details ready</small></span></Link>{h.officer?<div className="flex gap-3 p-4"><UserRound className="size-5 text-accent-ink" /><div><strong className="block text-sm text-ink">{h.officer.officer_name}</strong><p className="text-xs text-muted">Your sales officer{h.officer.territory?` · ${h.officer.territory}`:''}</p></div></div>:null}</div></section></div>
  </div>;
}
