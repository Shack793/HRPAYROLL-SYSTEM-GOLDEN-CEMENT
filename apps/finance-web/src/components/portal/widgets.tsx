"use client";
import * as React from "react";
import Link from "next/link";
import { ArrowRight, Bookmark, Check, CircleAlert, Copy, FileText, PackageCheck, RefreshCw, Trash2, Truck } from "lucide-react";
import { Button, compactMoney, Dialog, EmptyState, Field, Input, money, relative, Skeleton, toNumber, dateTime } from "@pms/ui";
import { useApi } from "@/lib/api";
import { usePortalPreferences } from "@/lib/portal";
import { EVENT_LABEL, type EventView, type OrderStatus, type Position, type SlipView, STEPS, stepOf, shortDay, qty } from "@/lib/sales";
import { OrderBadge, SlipBadge } from "@/components/sales/bits";
import { kg, tonnesOfKg, weighedFull } from "@/components/sales/weights";

export function TruckArt({ bulk = false }: { bulk?: boolean }) {
  return <svg viewBox="0 0 240 100" aria-hidden="true"><ellipse cx="124" cy="84" rx="100" ry="5" fill="currentColor" opacity=".09" />
    <path d="M19 62h168v13H19z" fill="#6c7971" /><path d="M187 38h22l15 21v17h-39V42z" fill={bulk ? '#4d6b87' : '#28543e'} /><path d="M195 43h12l11 16h-23z" fill="#b5d2d5" /><path d="M217 67h7v5h-7z" fill="#e6ce80" />
    {bulk ? <><rect x="26" y="31" width="150" height="33" rx="16" fill="#b6bfc0" /><path d="M40 35h121" stroke="#e1e6df" strokeWidth="3" /><path d="M54 64l9 10 10-10m60 0 9 10 10-10" fill="#879390" /></> : <><path d="M23 44h156v20H23z" fill="#45664a" />{[0,1,2,3,4,5].map(i => <g key={i}><rect x={27+i*24} y="32" width="22" height="13" rx="2" fill="#d7c99e" stroke="#a79d7e" /><rect x={27+i*24} y="19" width="22" height="12" rx="2" fill="#e4d8b7" stroke="#b3a686" /></g>)}<path d="M35 18v45m65-45v45m65-45v45" stroke="#7d765e" strokeWidth="2" /></>}
    <text x="78" y={bulk ? 52 : 59} fill={bulk ? '#31483e' : '#e5d59e'} fontSize="8" fontWeight="700" letterSpacing="1">GOLDEN CEMENT</text>
    {[40,66,155,205].map(x => <g key={x}><circle cx={x} cy="76" r="10" fill="#242b2a" /><circle cx={x} cy="76" r="5" fill="#a7aeaa" /><circle cx={x} cy="76" r="2" fill="#66716b" /></g>)}</svg>;
}

export function CreditPanel({ position, overdue = 0 }: { position: Position; overdue?: number }) {
  const account = position.accountType === 'ACCOUNT';
  const available = Math.max(0, toNumber(position.available));
  const reserved = Math.max(0, toNumber(position.reserved));
  const used = account ? Math.max(0, toNumber(position.exposure) - reserved) : 0;
  const scale = Math.max(available + reserved + used, toNumber(position.limit), 1);
  const [amount, setAmount] = React.useState('');
  const preview = Math.max(0, Number(amount) || 0);
  return <section className="portal-panel" aria-label="Credit and wallet">
    <div className="portal-section-head"><div><p className="portal-eyebrow">Your buying power</p><h2>{account ? 'Credit, clearly' : 'Your prepaid wallet'}</h2></div><Link href="/portal/account" aria-label="Open account" className="portal-icon-button"><ArrowRight /></Link></div>
    <p className="text-[30px] font-semibold tracking-tight text-ink tabular">{money(available)}</p><p className="text-xs text-muted mt-1">Available for your next order</p>
    <div className="portal-credit-bar" aria-hidden="true"><span style={{ width: `${available/scale*100}%`, background:'var(--accent)' }} /><span style={{ width:`${reserved/scale*100}%`, background:'var(--gold-2)' }} /><span style={{ width:`${used/scale*100}%`, background:'var(--muted)' }} /></div>
    <div className="portal-credit-legend"><span><i style={{ background:'var(--accent)' }} />Available</span><span><i style={{ background:'var(--gold-2)' }} />Reserved {money(reserved)}</span>{account ? <span><i style={{ background:'var(--muted)' }} />Used {money(used)}</span> : null}</div>
    {overdue > 0 ? <Link href="/portal/account" className="mt-4 flex items-start gap-2 rounded-xl bg-bad-soft p-3 text-xs text-bad"><CircleAlert className="size-4 shrink-0" />{money(overdue)} overdue · Review invoices</Link> : null}
    {position.onHold ? <p className="mt-4 rounded-xl bg-warn-soft p-3 text-xs text-warn">Your account has a credit hold. Contact your sales officer before arranging another load.</p> : null}
    <div className="mt-5 border-t border-border pt-4"><Field label="Plan your next order (GH₵)"><Input type="number" min="0" inputMode="decimal" placeholder="Enter an order value" value={amount} onChange={e => setAmount(e.target.value)} /></Field><p className={`mt-2 text-xs ${preview > available ? 'text-warn' : 'text-muted'}`} aria-live="polite">{preview > available ? `${money(preview-available)} additional cover would be needed.` : `${money(available-preview)} would remain available.`}</p><p className="mt-1 text-[10px] text-faint">Preview only · approval and account checks still apply</p></div>
  </section>;
}

export function TruckBoard({ compact = false }: { compact?: boolean }) {
  const q = useApi<SlipView[]>('/api/v1/portal/tracking', undefined, { refetchInterval:15000 });
  const [search, setSearch] = React.useState('');
  const [filter, setFilter] = React.useState('ALL');
  const all = q.data ?? [];
  const filtered = all.filter(s => (filter === 'ALL' || (filter === 'PLANT' ? ['ISSUED','WEIGHED_IN','LOADED','HELD'].includes(s.status) : s.status === 'DISPATCHED')) && [s.vehicleReg,s.driverName,s.orderNo,s.slipNo].join(' ').toLowerCase().includes(search.toLowerCase()));
  const rows = compact ? filtered.slice(0,3) : filtered;
  return <section className={compact ? 'portal-panel' : ''} aria-label="Truck operations">
    <div className="portal-section-head"><div><h2>{compact ? 'Your trucks, in focus' : 'Your truck board'}</h2><p>Recorded plant stages · refreshed every 15 seconds{!compact ? ' · latest 40 active/recent trucks' : ''}</p></div>{compact ? <Link href="/portal/tracking" className="text-xs font-semibold text-accent-ink">View all trucks →</Link> : <Button size="sm" loading={q.isFetching} onClick={() => q.refetch()}><RefreshCw />Refresh</Button>}</div>
    {!compact ? <Input className="mb-4 max-w-md" aria-label="Find a truck" placeholder="Registration, driver, order or slip" value={search} onChange={e=>setSearch(e.target.value)} /> : null}
    {!compact ? <div className="mb-5 flex flex-wrap gap-2">{[['ALL','All trucks'],['PLANT','At the plant'],['ROAD','Dispatched']].map(([value,label]) => <Button key={value} size="sm" variant={filter===value ? 'primary' : 'secondary'} onClick={() => setFilter(value)}>{label}</Button>)}</div> : null}
    {q.error ? <EmptyState title="Truck updates are unavailable" action={<Button onClick={() => q.refetch()}>Try again</Button>} /> : !q.data ? <Skeleton className="h-52" /> : !rows.length ? <EmptyState icon={<Truck />} title="No trucks in this view" /> : <div className="portal-truck-grid">{rows.map(s => {
      const stage = s.status === 'HELD' ? 2 : ['ISSUED','WEIGHED_IN','LOADED','DISPATCHED'].indexOf(s.status);
      const gone = s.status === 'DISPATCHED';
      return <article className="portal-truck" key={s.id}>
        <div className="flex flex-wrap justify-between items-center gap-2"><strong className="text-sm text-ink">{s.vehicleReg || 'Truck not assigned'}</strong><SlipBadge status={s.status} /></div>
        <div className={`portal-truck-scene ${['WEIGHED_IN','LOADED','DISPATCHED'].includes(s.status) ? 'is-moving' : ''}`}><TruckArt bulk={s.uom === 'TONNE'} /></div>
        <div className="portal-truck-stage" aria-hidden="true">{[0,1,2,3].map(i => <span key={i} className={i <= stage ? 'is-done' : ''} />)}</div>
        <dl className="portal-facts"><div><dt>Driver</dt><dd>{s.driverName || 'Awaiting assignment'}</dd></div><div><dt>Load</dt><dd>{qty(gone && s.bagsLoaded && s.uom === 'BAG' ? s.bagsLoaded : s.quantity,s.uom)}</dd></div>{gone ? <><div><dt>Cement weighed</dt><dd className="tabular">{weighedFull(s) ? <><strong className="text-ink">{kg(s.netKg)}</strong> <span className="text-faint">({tonnesOfKg(s.netKg)})</span></> : <span className="text-warn">Not weighed</span>}</dd></div><div><dt>Invoice</dt><dd className="font-mono">{s.invoiceNo ?? 'Being issued'}</dd></div></>
          : s.tareKg != null ? <><div><dt>Empty weight</dt><dd className="tabular">{kg(s.tareKg)}</dd></div><div><dt>Full weight</dt><dd className="tabular">{s.grossKg != null ? kg(s.grossKg) : 'Loading now'}</dd></div></> : <><div><dt>Loading point</dt><dd>{s.loadingPoint || 'Not assigned'}</dd></div><div><dt>Scheduled</dt><dd>{shortDay(s.scheduledDate)}</dd></div></>}</dl>
        {s.holdReason ? <p className="rounded-lg bg-warn-soft p-3 text-xs text-warn">{s.holdReason}</p> : null}
        <div className="flex flex-wrap items-center justify-between gap-2 border-t border-border pt-3"><Link className="text-xs font-medium text-accent-ink" href={`/portal/orders/${s.orderId}`}>{s.orderNo} →</Link><a className="text-xs text-muted hover:text-ink" href={`/api/bff/api/v1/portal/slips/${s.id}/pdf`} target="_blank" rel="noopener"><FileText className="inline size-3 mr-1" />Loading slip</a></div>
        <p className="text-[10px] text-faint">{s.dispatchedAt ? `Left the plant ${dateTime(s.dispatchedAt)}${s.weighbridgeTicket ? ` · ticket ${s.weighbridgeTicket}` : ''}` : s.weighedInAt ? `Loading since ${dateTime(s.weighedInAt)}` : 'Awaiting weigh-in'}</p>
      </article>;
    })}</div>}
  </section>;
}

export function OrderJourney({ status, events, review }: { status: OrderStatus; events: EventView[]; review?: string | null }) {
  const at = stepOf(status);
  const [selected, setSelected] = React.useState<number | null>(null);
  const active = selected ?? Math.max(0,at ?? 0);
  const step = STEPS[active];
  const matching = events.filter(e => step.status.includes(e.toStatus as OrderStatus));
  return <section className="portal-journey" aria-label="Interactive order journey">
    <div className="portal-section-head"><div><p className="portal-eyebrow">From our plant to your business</p><h2>Your order journey</h2></div><OrderBadge status={status} review={review} portal /></div>
    <div className="portal-journey-steps">{STEPS.map((s,i) => <button type="button" key={s.label} aria-pressed={i===active} onClick={() => setSelected(i)}><span className={`portal-journey-node ${at !== null && i < at ? 'is-done' : i === at ? 'is-current' : ''}`}>{at !== null && i < at ? <Check className="size-4" /> : i+1}</span><span>{s.label}</span></button>)}</div>
    <div className="mt-4 rounded-xl border border-border bg-surface-2 p-4" aria-live="polite"><p className="text-sm font-semibold text-ink">{step.label}</p>{matching.length ? matching.map(e => <div key={e.id} className="mt-2 text-xs text-muted"><p>{EVENT_LABEL[e.kind] ?? step.label} · {dateTime(e.at)}</p>{e.note ? <p className="mt-1">{e.note}</p> : null}</div>) : <p className="mt-1 text-xs text-muted">{at === null ? 'This order left the delivery journey. See its history below.' : active > at ? 'This stage has not been recorded yet.' : 'See the order history for recorded updates.'}</p>}</div>
  </section>;
}

export function SaveOrder({ orderId }: { orderId: string }) {
  const prefs = usePortalPreferences();
  const [open,setOpen]=React.useState(false);
  const [name,setName]=React.useState('');
  const templates=prefs.data?.templates ?? [];
  const existing=templates.some(t=>t.orderId===orderId);
  return <><Button size="sm" disabled={!prefs.data || existing} onClick={()=>setOpen(true)}><Bookmark />{existing ? 'Saved to favourites' : 'Save as favourite'}</Button><Dialog open={open} onOpenChange={setOpen} title="Save this order" description="Reuse its products, delivery site and payment method. Prices and availability are checked again."
    footer={<Button variant="primary" disabled={!name.trim() || templates.length >=12 || prefs.save.isPending} onClick={()=>prefs.save.mutate({key:'templates',value:[...templates,{name:name.trim(),orderId}]},{onSuccess:()=>setOpen(false)})}>Save favourite</Button>}><Field label="Name"><Input maxLength={80} placeholder="Weekly site delivery" value={name} onChange={e=>setName(e.target.value)} /></Field>{templates.length>=12 ? <p className="mt-3 text-xs text-warn">Remove a favourite before saving another.</p> : null}</Dialog></>;
}

export function SavedOrders() {
  const prefs=usePortalPreferences();
  const home=useApi<{access:string}>('/api/v1/portal/home');
  if(!home.data || !prefs.data) return <Skeleton className="h-56" />;
  if(!['OWNER','BUYER'].includes(home.data.access)) return <EmptyState title="Ordering is managed by your buying team" />;
  const rows=prefs.data.templates ?? [];
  return <section className="portal-panel"><div className="portal-section-head"><div><h2>Your favourite orders</h2><p>Saved across devices · always repriced before sending</p></div><Link href="/portal/orders" className="text-xs font-medium text-accent-ink">Choose an order to save →</Link></div>{!rows.length ? <EmptyState icon={<Bookmark />} title="Make your next order quicker" /> : <div className="portal-saved-grid">{rows.map((t,i)=><article className="portal-truck" key={`${t.orderId}-${i}`}><SavedOrderPreview orderId={t.orderId} /><h3 className="text-lg font-semibold text-ink break-words">{t.name}</h3><p className="text-xs text-muted">Products, site and payment method from your saved order.</p><div className="flex items-center justify-between gap-3"><Button variant="primary" asChild><Link href={`/portal/order?from=${t.orderId}`}><Copy />Use this order</Link></Button><Button size="icon-sm" aria-label={`Remove ${t.name}`} disabled={prefs.save.isPending} onClick={()=>prefs.save.mutate({key:'templates',value:rows.filter((_,index)=>i!==index)})}><Trash2 /></Button></div></article>)}</div>}</section>;
}

export function AnimatedValue({ value, kind = 'money' }: { value:number; kind?:'money'|'tonnes'|'number' }) {
  const [display,setDisplay]=React.useState(value);
  const previous=React.useRef<number | null>(null);
  const preferences=useApi<{motion?:boolean}>('/api/v1/portal/preferences');
  React.useEffect(()=>{
    const start=previous.current ?? 0; previous.current=value;
    if(window.matchMedia('(prefers-reduced-motion: reduce)').matches || preferences.data?.motion===false){setDisplay(value);return;}
    let frame=0;const began=performance.now();
    const tick=(time:number)=>{const t=Math.min(1,(time-began)/550);setDisplay(start+(value-start)*(1-Math.pow(1-t,3)));if(t<1)frame=requestAnimationFrame(tick);};
    frame=requestAnimationFrame(tick);return()=>cancelAnimationFrame(frame);
  },[value,preferences.data?.motion]);
  const format=(n:number)=>kind==='money'?(Math.abs(n)>=1e6?compactMoney(n):money(n)):`${Math.round(n).toLocaleString('en-GH')}${kind==='tonnes'?' t':''}`;
  return <span aria-label={kind==='money'?money(value):format(value)} title={kind==='money'?money(value):format(value)}><span aria-hidden="true">{format(display)}</span></span>;
}

function SavedOrderPreview({orderId}:{orderId:string}) {
 const q=useApi<import('@/lib/sales').OrderDetail>(`/api/v1/portal/orders/${orderId}`);
 if(q.error)return <p className="text-xs text-warn">Original order unavailable. Remove this favourite or choose another order.</p>;
 if(!q.data)return <Skeleton className="h-28" />;
 const o=q.data.order;
 return <><div className="portal-truck-scene"><TruckArt bulk={q.data.lines.some(l=>l.kind==='PRODUCT'&&l.uom==='TONNE')} /></div><p className="font-mono text-xs text-faint">{o.orderNo}</p><ul className="grid gap-1 text-xs text-muted">{q.data.lines.filter(l=>l.kind==='PRODUCT').map(l=><li key={l.id}>{qty(l.quantity,l.uom)} · {l.description}</li>)}</ul><p className="text-xs text-muted">{o.collection==='DELIVERY'?o.siteName??'Delivery':'Pickup at Tsopoli'} · {o.trucks} trucks</p></>;
}
