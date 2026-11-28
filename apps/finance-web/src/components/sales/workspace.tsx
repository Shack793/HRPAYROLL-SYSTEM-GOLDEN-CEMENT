"use client";
import * as React from "react";
import Link from "next/link";
import { usePathname } from "next/navigation";
import { ClipboardCheck, PackagePlus, Pause, Play, RefreshCw, Sun, Truck, Users } from "lucide-react";
import { useQueryClient } from "@tanstack/react-query";
import { CommandClock } from "@/components/command-clock";
import { useMe } from "@/lib/me";

export function SalesWorkspace({children}:{children:React.ReactNode}) {
 const me=useMe();const path=usePathname();const qc=useQueryClient();
 const manager=me.permissions?.includes('SALES_APPROVE');const ordering=me.permissions?.includes('SALES_ORDERS');
 const [motion,setMotion]=React.useState(true);const [refreshing,setRefreshing]=React.useState(false);
 React.useEffect(()=>{try{setMotion(localStorage.getItem(`sales-motion:${me.id}`)!=='off');}catch{}},[me.id]);
 const toggle=()=>{setMotion(!motion);try{localStorage.setItem(`sales-motion:${me.id}`,motion?'off':'on');}catch{}};
 const links=[...(ordering?[{href:'/sales/intelligence',label:'Sales intelligence',Icon:Sun},{href:'/sales/intelligence?tab=Alerts',label:'Alerts',Icon:ClipboardCheck}]:[]),...(manager?[{href:'/sales/approvals',label:'Approvals',Icon:ClipboardCheck}]:ordering?[{href:'/sales/day',label:'My day',Icon:Sun}]:[]),{href:'/sales/orders',label:'Orders',Icon:PackagePlus},{href:'/sales/plan',label:'Loading plan',Icon:Truck},{href:'/sales/distributors',label:'Distributors',Icon:Users}];
 return <div className="sales-workspace" data-motion={motion?'on':'off'}>
  <section className="portal-hero sales-hero"><div className="portal-hero-top"><div><p className="portal-eyebrow">Golden Cement · Sales workspace</p><h2 className="sales-welcome">{manager?'Lead the day. Move the business.':ordering?'Your territory. Your next opportunity.':'Sales, from order to delivery.'}</h2><p className="text-sm">{me.name} · {manager?'Sales manager':ordering?'Sales officer':'Business overview'}</p></div><CommandClock /></div>
  <div className="portal-hero-actions">{ordering?<Link className="portal-gold-button" href="/sales/orders/new"><PackagePlus />Take an order</Link>:null}<button className="portal-hero-link" disabled={refreshing} onClick={async()=>{setRefreshing(true);try{await qc.invalidateQueries({predicate:q=>typeof q.queryKey[0]==='string'&&q.queryKey[0].startsWith('/api/v1/sales')});}finally{setRefreshing(false);}}}><RefreshCw className={`size-4 ${refreshing?'animate-spin':''}`} />{refreshing?'Refreshing…':'Refresh sales data'}</button><button className="portal-hero-link" aria-pressed={!motion} onClick={toggle}>{motion?<Pause className="size-4"/>:<Play className="size-4"/>}{motion?'Pause motion':'Enable motion'}</button></div></section>
  <nav className="sales-quick-nav" aria-label="Sales shortcuts">{links.map(({href,label,Icon})=><Link key={href} href={href} aria-current={path===href?'page':undefined}><Icon /><span>{label}</span></Link>)}</nav>
  <div className="sales-content">{children}</div>
 </div>;
}
