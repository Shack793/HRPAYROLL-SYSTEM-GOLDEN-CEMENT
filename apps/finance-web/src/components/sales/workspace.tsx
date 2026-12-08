"use client";
import * as React from "react";
import Link from "next/link";
import { usePathname } from "next/navigation";
import { Boxes, ClipboardCheck, PackagePlus, Sun, Truck, Users } from "lucide-react";
import { useMe } from "@/lib/me";

/** The sales dashboards: they open with the hero (DashboardHero), then the shortcut row; work pages open with the row. */
const DASHBOARDS=['/sales','/sales/day','/sales/intelligence'];

export function SalesWorkspace({children}:{children:React.ReactNode}) {
 const path=usePathname();
 return <div className="sales-workspace">
  {DASHBOARDS.includes(path)?null:<SalesShortcuts />}
  <div className="sales-content">{children}</div>
 </div>;
}

/** Shortcuts to the sales pages this person works in. */
export function SalesShortcuts() {
 const me=useMe();const path=usePathname();
 const manager=me.permissions?.includes('SALES_APPROVE');const ordering=me.permissions?.includes('SALES_ORDERS');
 const links=[...(ordering?[{href:'/sales/intelligence',label:'Sales intelligence',Icon:Sun},{href:'/sales/intelligence?tab=Alerts',label:'Alerts',Icon:ClipboardCheck}]:[]),...(manager?[{href:'/sales/approvals',label:'Approvals',Icon:ClipboardCheck},{href:'/sales/stock',label:'Stock',Icon:Boxes}]:ordering?[{href:'/sales/day',label:'My day',Icon:Sun}]:[]),{href:'/sales/orders',label:'Orders',Icon:PackagePlus},{href:'/sales/plan',label:'Loading plan',Icon:Truck},{href:'/sales/distributors',label:'Distributors',Icon:Users}];
 return <nav className="sales-quick-nav" aria-label="Sales shortcuts">{links.map(({href,label,Icon})=><Link key={href} href={href} aria-current={path===href?'page':undefined}><Icon /><span>{label}</span></Link>)}</nav>;
}
