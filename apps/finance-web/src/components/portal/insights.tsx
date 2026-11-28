"use client";
import * as React from "react";
import Link from "next/link";
import { ArrowUpRight, BarChart3 } from "lucide-react";
import { Button, EmptyState, money, Sheet, Skeleton, toNumber } from "@pms/ui";
import { type Paged, useApi } from "@/lib/api";
import { type OrderView, shortDay } from "@/lib/sales";
import { OrderBadge } from "@/components/sales/bits";

type Month = { month:string; tonnes:string; value:string };
type Product = { sku:string; name:string; tonnes:string; value:string; orders:number };
export function PortalInsights({ monthly }: { monthly:Month[] }) {
  const insights=useApi<{products:Product[]}>('/api/v1/portal/insights');
  const [unit,setUnit]=React.useState<'value'|'tonnes'>('tonnes');
  const [selected,setSelected]=React.useState<{month?:string;sku?:string;name:string}|null>(null);
  const months=React.useMemo(()=>{
    // Build a six-month window in the plant timezone.
    const y=Number(new Intl.DateTimeFormat('en',{timeZone:'Africa/Accra',year:'numeric'}).format(new Date()));
    const m=Number(new Intl.DateTimeFormat('en',{timeZone:'Africa/Accra',month:'numeric'}).format(new Date()));
    return Array.from({length:6},(_,i)=>{const d=new Date(Date.UTC(y,m-6+i,1)); const key=d.toISOString().slice(0,7);return monthly.find(x=>x.month===key) ?? {month:key,tonnes:'0',value:'0'};});
  },[monthly]);
  const max=Math.max(...months.map(m=>toNumber(m[unit])),1);
  const latest=toNumber(months[5][unit]);const prior=toNumber(months[4][unit]);
  const end=selected?.month ? new Date(Date.UTC(Number(selected.month.slice(0,4)),Number(selected.month.slice(5)),0)).toISOString().slice(0,10) : undefined;
  const monthOrders=useApi<Paged<OrderView>>(selected?.month ? '/api/v1/portal/orders' : null,{status:'SOLD',from:selected?.month ? `${selected.month}-01` : undefined,to:end,size:50});
  const productOrders=useApi<OrderView[]>(selected?.sku ? '/api/v1/portal/insights/product' : null,{sku:selected?.sku});
  const rows=selected?.sku ? productOrders.data : monthOrders.data?.items;
  return <section className="portal-panel" aria-label="Purchase insights">
    <div className="portal-section-head"><div><p className="portal-eyebrow">A clearer picture</p><h2>Your business with Golden Cement</h2></div><div className="flex gap-1">{(['tonnes','value'] as const).map(v=><Button size="sm" key={v} variant={unit===v?'primary':'secondary'} onClick={()=>setUnit(v)}>{v==='tonnes'?'Tonnes':'Value'}</Button>)}</div></div>
    <div className="flex flex-wrap items-baseline gap-3"><strong className="text-[28px] font-semibold tracking-tight text-ink">{unit==='value'?money(latest):`${latest.toLocaleString('en-GH')} t`}</strong><span className="text-xs text-muted">This scheduled month{prior>0 ? ` · ${((latest-prior)/prior*100).toFixed(0)}% vs last month's total` : ''}</span></div>
    <div className="portal-chart" role="group" aria-label="Monthly purchases">{months.map(m=><button key={m.month} aria-label={`View orders for ${m.month}`} aria-pressed={selected?.month===m.month} onClick={()=>setSelected({month:m.month,name:new Date(`${m.month}-15T12:00:00Z`).toLocaleDateString('en-GB',{month:'long',year:'numeric'})})}><span className="text-fg">{unit==='value'?money(m.value,{decimals:false}):`${toNumber(m.tonnes).toLocaleString('en-GH')} t`}</span><span className="portal-chart-bar" style={{height:`${Math.max(3,toNumber(m[unit])/max*110)}px`}} /><span>{new Date(`${m.month}-15T12:00:00Z`).toLocaleDateString('en-GB',{month:'short'})}</span></button>)}</div>
    <p className="mt-3 text-[10px] text-faint">Confirmed through closed orders · scheduled/requested month · value includes tax · select a month to explore</p>
    <div className="mt-6 border-t border-border pt-5"><h3 className="text-sm font-semibold text-ink">Your product mix</h3><p className="mt-1 text-[11px] text-muted">Last six months · product value before tax and delivery</p>{insights.error ? <Button className="mt-3" onClick={()=>insights.refetch()}>Retry product insights</Button> : !insights.data ? <Skeleton className="mt-3 h-24" /> : !insights.data.products.length ? <p className="mt-3 text-xs text-muted">Your confirmed purchases will appear here.</p> : <div className="mt-4 grid gap-3">{insights.data.products.map(p=><button key={p.sku} className="group grid gap-2 text-left" onClick={()=>setSelected({sku:p.sku,name:p.name})}><span className="flex justify-between gap-3 text-xs"><span className="text-fg">{p.name}</span><span className="shrink-0 text-muted">{toNumber(p.tonnes).toLocaleString('en-GH')} t <ArrowUpRight className="inline size-3" /></span></span><span className="h-2 rounded-full bg-surface-3"><span className="block h-full rounded-full bg-accent transition-[width] group-hover:bg-[var(--gold-3)]" style={{width:`${Math.max(1,toNumber(p.value)/Math.max(...insights.data.products.map(x=>toNumber(x.value)),1)*100)}%`}} /></span></button>)}</div>}</div>
    <Sheet open={!!selected} onOpenChange={o=>{if(!o)setSelected(null);}} title="Purchase details" subtitle={selected?.name}>
      <p className="mb-4 text-xs text-muted">Showing up to 50 matching confirmed orders. Open an order for its products and invoices.</p>
      {monthOrders.error || productOrders.error ? <EmptyState title="Orders could not load" action={<Button onClick={()=>{monthOrders.refetch();productOrders.refetch();}}>Try again</Button>} /> : !rows ? <Skeleton className="h-48" /> : !rows.length ? <EmptyState icon={<BarChart3 />} title="No orders in this selection" /> : <div className="grid gap-3">{rows.map(o=><Link key={o.id} className="portal-truck" href={`/portal/orders/${o.id}`}><span className="flex flex-wrap justify-between gap-2"><strong className="font-mono text-sm text-ink">{o.orderNo}</strong><OrderBadge status={o.status} portal /></span><span className="text-xs text-muted">{shortDay(o.scheduledDate??o.requestedDate)} · {o.tonnes} t · {money(o.total)}</span></Link>)}</div>}
    </Sheet>
  </section>;
}
