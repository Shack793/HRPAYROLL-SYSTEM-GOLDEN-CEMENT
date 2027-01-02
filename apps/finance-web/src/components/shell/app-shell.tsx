"use client";

import type { Me } from "@pms/api-client";
import { cn, CommandPalette, type CommandItem, Kbd, LiveDot, Menu, Tooltip, compactMoney } from "@pms/ui";
import { ClipboardList, EyeOff, FileText, LayoutDashboard, LogOut, Moon, PackagePlus, PanelLeft, Plus, Receipt, Search, Store, Sun, Truck, UserRound, Users, UsersRound, Wallet, X } from "lucide-react";
import Link from "next/link";
import { usePathname, useRouter, useSearchParams } from "next/navigation";
import * as React from "react";
import { Dialog as NavigationDialog } from "radix-ui";
import { BrandLockup, Emblem } from "@/components/brand";
import { rankRoles, roleLabel, roleTitle } from "@/lib/roles";
import { useTheme } from "@/components/providers";
import { api, markSigningOut, signOut, useApi } from "@/lib/api";
import { LiveProvider, useLive } from "@/lib/live";
import { isRetailer, MeProvider } from "@/lib/me";
import { canAccessPage, hasAnyPermission, homeFor } from "@/lib/access";
import { IdleGuard } from "./idle-guard";
import { NAV, type NavGroup } from "./nav";
import { PortalTools, PortalMobileNav } from "@/components/portal/tools";
import { SecondFactorPrompt } from "@/components/second-factor-prompt";
import { ChatNotifier } from "@/components/chat/notifier";
import { MailNotifier } from "@/components/mail/mail-notifier";
import { MailHealthBanner } from "@/components/shell/mail-health-banner";
import { MeetRinger } from "@/components/meet/meet-ringer";
import { ChatWidget } from "@/components/chat/widget";

export function AppShell({ me, children, portal = false, hrUrl }: { me: Me; children: React.ReactNode; portal?: boolean; hrUrl?: string }) {
  return (
    <MeProvider me={me}>
      <LiveProvider>
        {portal ? <Shell me={me} portal>{children}</Shell> : <Shell me={me} hrUrl={hrUrl}>{children}</Shell>}
      </LiveProvider>
      <SecondFactorPrompt portal={portal} />
    </MeProvider>
  );
}

function Shell({ me, children, portal = false, hrUrl }: { me: Me; children: React.ReactNode; portal?: boolean; hrUrl?: string }) {
  const pathname = usePathname();
  const router = useRouter();
  const params = useSearchParams();
  const [collapsed, setCollapsed] = React.useState(false);
  const [mobileOpen, setMobileOpen] = React.useState(false);
  const [paletteOpen, setPaletteOpen] = React.useState(false);
  const perms = new Set(me.permissions ?? []);
  const mobileTrigger = React.useRef<HTMLButtonElement>(null);

  React.useEffect(() => {
    try { setCollapsed(localStorage.getItem("pms-nav") === "collapsed"); } catch { /* Browsers may disable storage. */ }
  }, []);
  React.useEffect(() => setMobileOpen(false), [pathname]);
  React.useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      if ((e.metaKey || e.ctrlKey) && e.key.toLowerCase() === "k") {
        e.preventDefault();
        setPaletteOpen((o) => !o);
      }
      if (e.key === "/" && !(e.target instanceof HTMLInputElement) && !(e.target instanceof HTMLTextAreaElement)) {
        e.preventDefault();
        setPaletteOpen(true);
      }
    };
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  }, []);

  React.useEffect(() => {
    const desktop = window.matchMedia("(min-width: 1024px)");
    const closeDrawer = () => { if (desktop.matches) setMobileOpen(false); };
    desktop.addEventListener("change", closeDrawer);
    return () => desktop.removeEventListener("change", closeDrawer);
  }, []);

  const counts = useApi<{ pending: number; awaitingMe: number }>(!portal && canAccessPage(me, "/finance/approvals") ? "/api/v1/approvals/counts" : null, undefined, { refetchInterval: 60_000 });
  const unbilled = useApi<{ unbilled: number }>(!portal && canAccessPage(me, "/finance/billing/unbilled") ? "/api/v1/billing/items/summary" : null, undefined, { refetchInterval: 60_000 });
  const cc = useApi<{ attention?: { bank_lines?: number } }>(!portal && perms.has("COMMAND_CENTRE") ? "/api/v1/command-centre" : null);
  const sales = useApi<{ waiting: number; held: number; claims: number; applications: number; notices: number }>(
    !portal && (perms.has("SALES_VIEW") || perms.has("RECEIPTS_RECORD")) ? "/api/v1/sales/counts" : null, undefined, { refetchInterval: 60_000 });
  const portalHome = useApi<{ needsYou?: unknown[]; access?: string; retailer?: boolean; approvals?: number; stockLow?: number; counts?: Record<string, number> }>(portal ? "/api/v1/portal/home" : null, undefined, { refetchInterval: 120_000 });
  const retailer = portal && isRetailer(me);
  const complaints = useApi<{ unread: number }>(!portal && canAccessPage(me, "/sales/complaints") ? "/api/v1/sales/complaints/unread" : null, undefined, { refetchInterval: 120_000 });
  const fleet = useApi<{ total: number }>(!portal && perms.has("FLEET_APPROVE") ? "/api/v1/operations/fleet/approvals/counts" : null, undefined, { refetchInterval: 60_000 });
  const supply = useApi<{ awaitingSignOff: number; unmatched: number }>(!portal && (perms.has("SUPPLY_MANAGE") || perms.has("OPERATIONS_APPROVE"))
    ? "/api/v1/supply/summary" : null, undefined, { refetchInterval: 120_000 });
  const hse = useApi<{ attention: number }>(!portal && perms.has("HSE_MANAGE") ? "/api/v1/hse/summary" : null, undefined, { refetchInterval: 120_000 });
  const lab = useApi<{ attention: number }>(!portal && perms.has("QUALITY_RECORD") ? "/api/v1/quality/summary" : null, undefined, { refetchInterval: 120_000 });
  const corporate = useApi<{ attention: number }>(!portal && perms.has("COMPLIANCE_VIEW") ? "/api/v1/compliance/summary" : null, undefined, { refetchInterval: 120_000 });
  const planning = useApi<{ orderNow: number; runsOut: number }>(!portal && canAccessPage(me, "/operations/planning") ? "/api/v1/operations/inventory/forecast/summary" : null,
    undefined, { refetchInterval: 120_000 });
  const purchasing = useApi<{ toApprove: number; toBuy: number; mineReturned: number }>(!portal && canAccessPage(me, "/procurement/requisitions") ? "/api/v1/procurement/summary" : null,
    undefined, { refetchInterval: 120_000 });
  const mail = useApi<{ unread: number }>(!portal && canAccessPage(me, "/webmail") ? "/api/v1/mail/unread" : null, undefined, { refetchInterval: 120_000 });
  const meet = useApi<{ liveNow: number; invitations: number }>(!portal && canAccessPage(me, "/emeet") ? "/api/v1/meet/summary" : null, undefined, { refetchInterval: 60_000 });
  const correspondence = useApi<{ inbox: number; toSubmit: number; pendingReview: number; pendingApproval: number }>(
    !portal && canAccessPage(me, "/correspondence/inbox") ? "/api/v1/correspondence/summary" : null, undefined, { refetchInterval: 60_000 });
  const badges: Record<string, number | undefined> = {
    mail: mail.data?.unread,
    meet: meet.data ? meet.data.invitations + meet.data.liveNow : undefined,
    approvals: counts.data?.awaitingMe,
    unbilled: unbilled.data?.unbilled,
    bank: cc.data?.attention?.bank_lines,
    orders: sales.data?.waiting,
    held: sales.data?.held,
    claims: perms.has("SALES_VIEW") ? sales.data?.claims : undefined,
    complaints: complaints.data?.unread,
    applications: sales.data?.applications,
    notices: sales.data?.notices,
    needs: retailer ? (portalHome.data?.counts ? (portalHome.data.counts.declined ?? 0) + (portalHome.data.counts.returned ?? 0) + (portalHome.data.counts.on_the_way ?? 0) : undefined)
      : portalHome.data?.needsYou?.length,
    retailerOrders: portalHome.data?.approvals,
    stockLow: portalHome.data?.stockLow,
    fleet: fleet.data?.total,
    supply: supply.data ? (perms.has("SUPPLY_MANAGE") ? supply.data.unmatched : 0) + (perms.has("OPERATIONS_APPROVE") ? supply.data.awaitingSignOff : 0) : undefined,
    hse: hse.data?.attention,
    lab: lab.data?.attention,
    corporate: corporate.data?.attention,
    procurement: purchasing.data ? (perms.has("PROCUREMENT_APPROVE") ? purchasing.data.toApprove : 0) + (perms.has("PROCUREMENT_MANAGE") ? purchasing.data.toBuy : 0) + purchasing.data.mineReturned || undefined : undefined,
    planning: (planning.data?.orderNow ?? 0) + (planning.data?.runsOut ?? 0) || undefined,
    correspondence: correspondence.data?.inbox || undefined,
    correspondenceReview: correspondence.data ? (correspondence.data.toSubmit ?? 0) + (correspondence.data.pendingReview ?? 0) || undefined : undefined,
    correspondenceApproval: correspondence.data?.pendingApproval || undefined,
  };

  const toggle = () => {
    const next = !collapsed;
    setCollapsed(next);
    try { localStorage.setItem("pms-nav", next ? "collapsed" : "open"); } catch { /* Keep the current choice in memory. */ }
  };

  // A retailer orders and follows their own orders; the account's money and its retailers are the distributor's.
  const portalNav: NavGroup[] = retailer ? [
    { label: "Ordering", items: [
      { href: "/portal/retailer", label: "Home", icon: <LayoutDashboard />, badge: "needs" },
      { href: "/portal/order", label: "Order cement", icon: <PackagePlus /> },
      { href: "/portal/retailer-orders", label: "My orders", icon: <ClipboardList /> },
      { href: "/portal/retailer-billing", label: "My account", icon: <Receipt /> },
      { href: "/portal/complaint", label: "Send a complaint", icon: <EyeOff /> },
    ] },
  ] : [
    { label: "Ordering", items: [
      { href: "/portal", label: "Home", icon: <LayoutDashboard />, badge: "needs" },
      { href: "/portal/order", label: "Place an order", icon: <PackagePlus /> },
      { href: "/portal/orders", label: "Orders", icon: <ClipboardList /> },
      { href: "/portal/tracking", label: "Truck board", icon: <Truck /> },
      { href: "/portal/trucks", label: "Trucks and sites", icon: <Truck /> },
      { href: "/portal/saved", label: "Saved orders", icon: <PackagePlus /> },
    ] },
    { label: "Account", items: [
      { href: "/portal/wallet", label: "Wallet", icon: <Wallet /> },
      { href: "/portal/account", label: "Invoices", icon: <FileText /> },
      { href: "/portal/account?tab=payments", label: "Payments", icon: <Receipt /> },
      { href: "/portal/account?tab=statement", label: "Statement", icon: <FileText /> },
      { href: "/portal/complaint", label: "Send a complaint", icon: <EyeOff /> },
    ] },
    { label: "Your business", items: [{ href: "/portal/team", label: "Retailers", icon: <Users /> }, { href: "/portal/retailer-orders", label: "Retailer orders", icon: <ClipboardList />, badge: "retailerOrders" }, { href: "/portal/stock", label: "Stock", icon: <Store />, badge: "stockLow" }, { href: "/portal/retailer-billing", label: "Retailer accounts", icon: <Receipt /> }] },
  ];
  const portalAccess = useApi<{ access: string }>(portal ? "/api/v1/portal/home" : null);
  const groups = portal ? portalNav.map(g => ({ ...g, items: g.items.filter(i => (!["/portal/order", "/portal/saved"].includes(i.href) || ["OWNER", "BUYER"].includes(portalAccess.data?.access ?? ""))
      // The wallet is the account's money: the owner and their accounts people.
      && (i.href !== "/portal/wallet" || ["OWNER", "ACCOUNTS"].includes(portalAccess.data?.access ?? ""))) })) : NAV.map((g) => ({ ...g, items: g.items.filter((i) => canAccessPage(me, i.href)
    && !(i.href === "/finance" && me.roles?.includes("executive"))
    && (!i.menuFor || hasAnyPermission(me, i.menuFor))
    && !(i.menuHiddenFor && hasAnyPermission(me, i.menuHiddenFor))) })).filter((g) => g.items.length);

  const commandItems: CommandItem[] = [
    ...groups.flatMap((g) => g.items.map((i) => ({ id: `nav:${i.href}`, group: "Go to", label: i.label, hint: g.label, icon: i.icon, onSelect: () => router.push(i.href) }))),
    ...(hrUrl ? [{ id: "mod:hr", group: "Go to", label: "HR & Payroll", hint: "HR & Payroll", icon: <UsersRound />, onSelect: () => window.location.assign(hrUrl) }] : []),
    ...(perms.has("RECEIPTS_RECORD") ? [{ id: "act:receipt", group: "Actions", label: "Record a receipt", icon: <Receipt />, keywords: ["payment", "cash", "momo"], onSelect: () => router.push("/finance/receivables/receipts?new=1") }] : []),
    ...(perms.has("BILLING_RUN") ? [{ id: "act:run", group: "Actions", label: "Start a billing run", icon: <Plus />, keywords: ["invoice"], onSelect: () => router.push("/finance/billing/runs?new=1") }] : []),
    ...(perms.has("CUSTOMERS_EDIT") ? [{ id: "act:customer", group: "Actions", label: "Add a distributor account", icon: <Users />, onSelect: () => router.push("/finance/customers?new=1") }] : []),
    ...(perms.has("SALES_ORDERS") ? [{ id: "act:order", group: "Actions", label: "Take an order for a distributor", icon: <PackagePlus />, keywords: ["sales", "order"], onSelect: () => router.push("/sales/orders/new") }] : []),
    ...(portal ? [{ id: "act:place", group: "Actions", label: "Place an order", icon: <PackagePlus />, keywords: ["order", "cement"], onSelect: () => router.push("/portal/order") }] : []),
  ];

  const search = React.useCallback(async (q: string): Promise<CommandItem[]> => {
    if (portal) return [];
    const [customers, invoices] = await Promise.all([
      (canAccessPage(me, "/finance/customers") ? api<{ items: { id: string; name: string; code: string; accountType: string }[] }>("/api/v1/customers", { query: { q, size: 5 } }).catch(() => ({ items: [] })) : Promise.resolve({ items: [] })),
      (canAccessPage(me, "/finance/billing/invoices") ? api<{ items: { id: string; invoiceNo: string | null; customerName: string; total: string; status: string }[] }>("/api/v1/billing/invoices", { query: { q, size: 6 } }).catch(() => ({ items: [] })) : Promise.resolve({ items: [] })),
    ]);
    return [
      ...customers.items.map((c) => ({ id: `cust:${c.id}`, group: "Distributors", label: c.name, hint: c.code, icon: <Users />, onSelect: () => router.push(`/finance/customers/${c.id}`) })),
      ...invoices.items.map((i) => ({ id: `inv:${i.id}`, group: "Invoices", label: `${i.invoiceNo ?? "Draft"} · ${i.customerName}`, hint: compactMoney(i.total), icon: <FileText />, onSelect: () => router.push(`/finance/billing/invoices?open=${i.id}`) })),
    ];
  }, [router, portal, me]);

  const tab = params.get("tab");
  const currentHref = portal && tab && tab !== "invoices" ? `${pathname}?tab=${tab}` : pathname;
  const isActive = (href: string) => portal
    ? href === currentHref || (!href.includes("?") && href !== "/portal" && !(href === "/portal/team" && currentHref === "/portal/team/dashboard") && currentHref.startsWith(`${href}/`))
    : ["/finance", "/sales", "/operations", "/operations/hse", "/operations/lab", "/corporate", "/procurement", "/management"].includes(href) ? pathname === href
      : href === "/driver" ? pathname === href || pathname.startsWith("/driver/trips/") : pathname === href || pathname.startsWith(`${href}/`);
  const plant = pathname.startsWith("/operations") || (perms.has("OPERATIONS_VIEW") && !perms.has("FINANCE_VIEW"));
  // Messages and the profile belong to everyone: the header names the workspace the person starts their day in.
  const area = pathname === "/messages" || pathname.startsWith("/profile") ? homeFor(me) : pathname;
  const currentPage = groups.flatMap((g) => g.items).find((i) => isActive(i.href))?.label ?? (pathname.endsWith("/profile") ? "Profile" : pathname.endsWith("/messages") ? "Live Chat" : portal ? "Distributor portal" : "Finance workspace");

  const renderNav = (compact: boolean) => (
    <nav aria-label={portal ? "Distributor navigation" : "Finance navigation"} className="flex flex-1 flex-col gap-5 overflow-y-auto px-3 pb-4 scrollbar-thin">
      {hrUrl ? (
        <div className="grid gap-0.5">
          {!compact ? <p className="px-2.5 pb-1 text-[10.5px] font-semibold uppercase tracking-[0.14em] text-faint">Modules</p> : <div className="mx-2.5 mb-1 h-px bg-border" />}
          {(() => {
            // HR & Payroll is served by its own engine on the same host: a full page load, not client navigation.
            const link = (
              <a href={hrUrl} aria-label="HR & Payroll"
                className={cn("group relative flex h-9 items-center gap-3 rounded-lg px-2.5 text-[13.5px] font-medium text-muted transition-colors hover:bg-surface-3/70 hover:text-fg [&_svg]:size-[17px] [&_svg]:shrink-0",
                  compact && "justify-center px-0")}>
                <span className="text-faint group-hover:text-muted"><UsersRound /></span>
                {!compact ? <span className="sidebar-label flex-1 truncate">HR &amp; Payroll</span> : null}
              </a>
            );
            return compact ? <Tooltip content="HR & Payroll" side="right">{link}</Tooltip> : link;
          })()}
        </div>
      ) : null}
      {groups.map((g) => (
        <div key={g.label} className="grid gap-0.5">
          {!compact ? <p className="px-2.5 pb-1 text-[10.5px] font-semibold uppercase tracking-[0.14em] text-faint">{g.label}</p> : <div className="mx-2.5 mb-1 h-px bg-border" />}
          {g.items.map((i) => {
            const active = isActive(i.href);
            const badge = i.badge ? badges[i.badge] : undefined;
            const link = (
              <Link key={i.href} href={i.href} onClick={() => setMobileOpen(false)} aria-label={i.label} aria-current={active ? "page" : undefined}
                className={cn("group relative flex h-9 items-center gap-3 rounded-lg px-2.5 text-[13.5px] font-medium transition-colors [&_svg]:size-[17px] [&_svg]:shrink-0",
                  active ? "bg-surface text-ink shadow-[0_1px_2px_rgba(11,27,51,.06)] ring-1 ring-border" : "text-muted hover:bg-surface-3/70 hover:text-fg",
                  compact && "justify-center px-0")}>
                {active ? <span className="absolute -left-3 top-2 h-5 w-[3px] rounded-r-full bg-accent" aria-hidden /> : null}
                <span className={cn(active ? "text-accent" : "text-faint group-hover:text-muted")}>{i.icon}</span>
                {!compact ? <span className="sidebar-label flex-1 truncate">{i.label}</span> : null}
                {badge ? (
                  <span className={cn("rounded-full bg-accent px-1.5 text-[11px] font-semibold leading-[18px] text-accent-fg tabular",
                    compact && "absolute right-1 top-1 min-w-4 px-1 text-center text-[10px] leading-4")}>{badge > 99 ? "99+" : badge}</span>
                ) : null}
              </Link>
            );
            return compact ? <Tooltip key={i.href} content={i.label} side="right">{link}</Tooltip> : link;
          })}
        </div>
      ))}
    </nav>
  );

  return (
    <div className={cn("finance-shell flex min-h-dvh", portal && "portal-shell")}>
      <aside id="desktop-sidebar" aria-label="Sidebar" data-collapsed={collapsed}
        className={cn("finance-sidebar desktop-sidebar sticky top-0 z-40 hidden h-dvh shrink-0 flex-col border-r border-border bg-surface-2/60 backdrop-blur lg:flex",
          collapsed ? "w-[76px]" : "w-[252px]")}>
        <Brand collapsed={collapsed} portal={portal} />
        {renderNav(collapsed)}
        <SidebarFooter me={me} collapsed={collapsed} portal={portal} />
      </aside>

      <NavigationDialog.Root open={mobileOpen} onOpenChange={setMobileOpen}>
        <NavigationDialog.Portal>
          <NavigationDialog.Overlay className="sidebar-backdrop fixed inset-0 z-50 bg-black/45 backdrop-blur-sm data-[state=open]:animate-in data-[state=open]:fade-in-0 data-[state=closed]:animate-out data-[state=closed]:fade-out-0" />
          <NavigationDialog.Content className="finance-sidebar mobile-sidebar fixed inset-y-0 left-0 z-50 flex w-[min(300px,calc(100vw-40px))] flex-col shadow-pop outline-none data-[state=open]:animate-in data-[state=open]:slide-in-from-left data-[state=closed]:animate-out data-[state=closed]:slide-out-to-left"
            onCloseAutoFocus={(event) => { event.preventDefault(); mobileTrigger.current?.focus(); }}>
            <NavigationDialog.Title className="sr-only">Navigation menu</NavigationDialog.Title>
            <NavigationDialog.Description className="sr-only">{portal ? "Distributor portal navigation" : "Finance workspace navigation"}</NavigationDialog.Description>
            <NavigationDialog.Close className="sidebar-drawer-close" aria-label="Close navigation"><X aria-hidden="true" /></NavigationDialog.Close>
            <Brand collapsed={false} portal={portal} />
            {renderNav(false)}
            <SidebarFooter me={me} collapsed={false} portal={portal} />
          </NavigationDialog.Content>
        </NavigationDialog.Portal>
      </NavigationDialog.Root>

      <div className="flex min-w-0 flex-1 flex-col">
        <header className="workspace-header sticky top-0 z-30 flex h-[76px] items-center gap-3 border-b border-border bg-bg/80 px-4 backdrop-blur-md md:px-6">
          <button ref={mobileTrigger} className="navigation-trigger lg:hidden" onClick={() => setMobileOpen(true)} aria-expanded={mobileOpen} aria-haspopup="dialog" aria-label="Open navigation"><PanelLeft className="size-5" /></button>
          <button className="navigation-trigger hidden lg:inline-flex" onClick={toggle} aria-expanded={!collapsed} aria-controls="desktop-sidebar" aria-label={collapsed ? "Expand navigation" : "Collapse navigation"}><PanelLeft className="size-[18px]" /></button>
          <div className="mr-auto hidden min-w-0 md:block"><p className="text-[10px] font-semibold uppercase tracking-[.18em] text-faint">Workspace / {portal ? "Distributor portal" : area.startsWith("/executive") ? "Executive" : area.startsWith("/correspondence") ? "Correspondence" : area.startsWith("/corporate") ? "Corporate affairs" : plant || area.startsWith("/operations") ? "Operations" : area.startsWith("/sales") ? "Sales" : "Finance"}</p><p className="mt-1 truncate text-sm font-semibold text-ink">{currentPage}</p></div>
          <button onClick={() => setPaletteOpen(true)} aria-label="Search anything"
            className="flex size-9 shrink-0 items-center justify-center gap-2 rounded-lg border border-border bg-surface text-[13.5px] text-faint shadow-[0_1px_1px_rgba(11,27,51,.03)] transition-colors hover:border-border-strong sm:h-9 sm:w-auto sm:min-w-0 sm:max-w-[330px] sm:flex-1 sm:justify-start sm:px-3">
            <Search className="size-4" />
            <span className="hidden min-w-0 flex-1 truncate text-left sm:block">Search anything…</span>
            <Kbd>⌘K</Kbd>
          </button>
          <div className="ml-auto flex shrink-0 items-center gap-2">
            {!portal && perms.has("FINANCE_VIEW") ? <LiveStatus /> : null}
            {portal ? <PortalTools /> : null}
            <ThemeButton />
            <a href="/api/auth/logout" onClick={(e) => markSigningOut(e)}
              className="group inline-flex h-10 shrink-0 items-center justify-center gap-2 whitespace-nowrap rounded-xl border border-border bg-surface px-2 text-xs font-semibold text-ink shadow-sm transition-[background-color,border-color,box-shadow,transform] duration-200 hover:border-border-strong hover:bg-surface-3 hover:shadow-md focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-accent active:scale-[.97] sm:px-3 sm:text-[13px]">
              <LogOut aria-hidden="true" className="size-4 transition-transform duration-200 group-hover:translate-x-0.5" />
              <span>Sign Out</span>
            </a>
          </div>
        </header>
        {!portal && perms.has("SETTINGS_EDIT") ? <MailHealthBanner /> : null}
        <main key={pathname} className="workspace-main mx-auto w-[95%] min-w-0 flex-1 py-6 md:py-8">{children}</main>
      </div>

      <CommandPalette open={paletteOpen} onOpenChange={setPaletteOpen} items={commandItems} onSearch={portal ? undefined : search} />
      {portal ? <PortalMobileNav /> : null}
      <ChatNotifier portal={portal} />
      {!portal && canAccessPage(me, "/webmail") ? <MailNotifier /> : null}
      {!portal && canAccessPage(me, "/emeet") ? <MeetRinger /> : null}
      <ChatWidget portal={portal} />
      <IdleGuard />
    </div>
  );
}

function Brand({ collapsed, portal = false }: { collapsed: boolean; portal?: boolean }) {
  return (
    <div className={cn("sidebar-brand flex h-[104px] shrink-0 items-center px-5", collapsed && "justify-center px-0")}>
      {collapsed ? (
        <Emblem className="w-11 drop-shadow-[0_6px_14px_rgba(0,0,0,.35)]" title="Golden Cement Ghana Ltd." />
      ) : (
        <BrandLockup className="sidebar-label" product={portal ? "Distributor portal" : "Golden Cement"} name={portal ? undefined : "SmartProSys"} />
      )}
    </div>
  );
}

function SidebarFooter({ me, collapsed, portal = false }: { me: Me; collapsed: boolean; portal?: boolean }) {
  const router = useRouter();
  const initials = (me.name ?? me.username ?? "?").split(/\s+/).map((p) => p[0]).slice(0, 2).join("").toUpperCase();
  // The role that reaches furthest names the person; all of them show on hover.
  const role = roleTitle(me.roles);
  const allRoles = rankRoles(me.roles).map(roleLabel).join(", ");
  return (
    <div className="border-t border-border p-3">
      <Menu
        align="start"
        trigger={
          <button className={cn("flex w-full items-center gap-2.5 rounded-lg p-1.5 text-left hover:bg-surface-3", collapsed && "justify-center")}>
            <span className="grid size-8 shrink-0 place-items-center rounded-full bg-accent-soft text-[12px] font-semibold text-accent-ink">{initials}</span>
            {!collapsed ? (
              <span className="min-w-0">
                <span className="block truncate text-[13px] font-medium text-fg">{me.name}</span>
                <span className="block truncate text-[11.5px] text-faint" title={allRoles}>{role}</span>
              </span>
            ) : null}
          </button>
        }
        items={[
          { label: me.email ?? me.username, onSelect: () => undefined, disabled: true },
          "separator",
          ...(portal ? [{ label: "Privacy notice", icon: <FileText />, onSelect: () => router.push("/privacy") }] : []),
          { label: "Profile", icon: <UserRound />, onSelect: () => router.push(portal ? "/portal/profile" : "/profile") },
          { label: "Sign out", icon: <LogOut />, onSelect: signOut },
        ]}
      />
    </div>
  );
}

function LiveStatus() {
  const { connected, lastEventAt } = useLive();
  const [pulse, setPulse] = React.useState(false);
  React.useEffect(() => {
    if (!lastEventAt) return;
    setPulse(true);
    const t = setTimeout(() => setPulse(false), 900);
    return () => clearTimeout(t);
  }, [lastEventAt]);
  return (
    <Tooltip content={connected ? "Live: figures update as postings happen" : "Reconnecting to live updates…"}>
      <span className={cn("live-status flex h-8 items-center gap-2 rounded-full border border-border bg-surface px-3 text-[12px] font-medium transition-colors",
        connected ? "text-good" : "text-faint", pulse && "border-good")}>
        <LiveDot live={connected} />
        {connected ? "Live" : "Offline"}
      </span>
    </Tooltip>
  );
}

function ThemeButton() {
  const { resolvedTheme, setTheme } = useTheme();
  return (
    <div className="theme-toggle" role="group" aria-label="Color theme">
      <span className="theme-toggle-thumb" aria-hidden="true" />
      <button type="button" className="theme-choice theme-choice-light" aria-label="Use light mode" aria-pressed={resolvedTheme === "light"} onClick={() => setTheme("light")} title="Light mode">
        <Sun aria-hidden="true" /><span>Light</span>
      </button>
      <button type="button" className="theme-choice theme-choice-dark" aria-label="Use dark mode" aria-pressed={resolvedTheme === "dark"} onClick={() => setTheme("dark")} title="Dark mode">
        <Moon aria-hidden="true" /><span>Dark</span>
      </button>
    </div>
  );
}
