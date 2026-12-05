"use client";
import * as React from "react";
import Link from "next/link";
import { usePathname } from "next/navigation";
import { Bell, Bookmark, CheckCheck, Home, PackagePlus, PackageSearch, Pause, Play, Receipt, Truck, WifiOff } from "lucide-react";
import { Button, EmptyState, relative, Sheet } from "@pms/ui";
import { useApi } from "@/lib/api";
import { useRetailer } from "@/lib/me";
import { usePortalPreferences, type PortalEvent } from "@/lib/portal";
import { EVENT_LABEL } from "@/lib/sales";

export function PortalTools() {
  const [open, setOpen] = React.useState(false);
  const trigger = React.useRef<HTMLButtonElement>(null);
  const prefs = usePortalPreferences();
  const events = useApi<PortalEvent[]>("/api/v1/portal/activity", undefined, { refetchInterval: 20000 });
  const unread = (events.data ?? []).filter(e => !prefs.data?.readIds?.includes(e.id));
  const read = (ids: string[]) => prefs.save.mutate({ key: "readIds", value: [...new Set([...(prefs.data?.readIds ?? []), ...ids])].slice(-200) });
  const motion = prefs.data?.motion !== false;
  React.useEffect(() => {
    const shell = document.querySelector('.portal-shell');
    shell?.setAttribute('data-motion', motion ? 'on' : 'off');
    return () => { shell?.removeAttribute('data-motion'); };
  }, [motion]);
  return <>
    <div className="portal-tools">
      <button className="portal-icon-button" type="button" aria-label={motion ? "Pause portal animations" : "Enable portal animations"} aria-pressed={!motion} disabled={prefs.save.isPending} onClick={() => prefs.save.mutate({ key: "motion", value: !motion })}>{motion ? <Pause /> : <Play />}</button>
      <button ref={trigger} className="portal-icon-button relative" type="button" aria-label={`Notifications${unread.length ? `, ${unread.length} unread` : ''}`} aria-haspopup="dialog" onClick={() => setOpen(true)}><Bell />{unread.length ? <span className="portal-unread">{unread.length > 9 ? '9+' : unread.length}</span> : null}</button>
    </div>
    <Sheet open={open} onOpenChange={setOpen} title="Your updates" subtitle="Order, truck and payment activity" className="portal-notifications" onCloseAutoFocus={event=>{event.preventDefault();trigger.current?.focus();}}>
      <div className="mb-5 flex items-center justify-between gap-3"><span className="text-[13px] text-muted">{unread.length} unread</span><Button size="sm" disabled={!unread.length || prefs.save.isPending} onClick={() => read(unread.map(e => e.id))}><CheckCheck />Mark all read</Button></div>
      {events.error ? <EmptyState title="Updates are unavailable" action={<Button onClick={() => events.refetch()}>Try again</Button>} /> : !events.data?.length ? <EmptyState icon={<Bell />} title="You're all caught up" /> : <ol className="grid gap-3">{events.data.map(e => <li key={e.id}><Link href={`/portal/orders/${e.order_id}`} onClick={() => { read([e.id]); setOpen(false); }} className={`portal-notification ${prefs.data?.readIds?.includes(e.id) ? '' : 'is-unread'}`}><span className="portal-update-dot" /><div className="min-w-0"><p className="font-semibold text-ink">{EVENT_LABEL[e.kind] ?? e.kind.replaceAll('_', ' ').toLowerCase()}</p><p className="mt-1 font-mono text-xs text-accent-ink">{e.order_no}</p>{e.note ? <p className="mt-1 text-sm text-muted break-words">{e.note}</p> : null}<p className="mt-2 text-xs text-faint">{relative(e.at)}</p></div></Link></li>)}</ol>}
    </Sheet>
  </>;
}

export function PortalMobileNav() {
  const path = usePathname();
  const home = useApi<{ access: string }>("/api/v1/portal/home");
  const retailer = useRetailer();
  const canOrder = ['OWNER', 'BUYER'].includes(home.data?.access ?? '');
  // Retailers have their own home and no account; distributors keep theirs.
  const links = retailer ? [
    { href: '/portal/retailer', label: 'Home', Icon: Home },
    { href: '/portal/orders', label: 'My orders', Icon: PackageSearch },
    { href: '/portal/order', label: 'Order', Icon: PackagePlus },
    { href: '/portal/tracking', label: 'Deliveries', Icon: Truck },
    { href: '/portal/saved', label: 'Saved', Icon: Bookmark },
  ] : [
    { href: '/portal', label: 'Home', Icon: Home },
    { href: '/portal/orders', label: 'Orders', Icon: PackageSearch },
    ...(canOrder ? [{ href: '/portal/order', label: 'Order', Icon: PackagePlus }] : []),
    { href: '/portal/tracking', label: 'Trucks', Icon: Truck },
    { href: '/portal/account', label: 'Account', Icon: Receipt },
  ];
  const [online, setOnline] = React.useState(true);
  React.useEffect(() => { const sync = () => setOnline(navigator.onLine); sync(); window.addEventListener('online', sync); window.addEventListener('offline', sync); return () => { window.removeEventListener('online', sync); window.removeEventListener('offline', sync); }; }, []);
  return <>{!online ? <div className="portal-offline" role="status"><WifiOff className="size-4" />You're offline. Your draft stays on this device.</div> : null}<nav className="portal-mobile-nav" aria-label="Quick navigation">{links.map(({ href, label, Icon }) => <Link key={href} href={href} aria-current={(path === href || (href === '/portal/orders' && path.startsWith('/portal/orders/'))) ? 'page' : undefined}><Icon /><span>{label}</span></Link>)}</nav></>;
}
