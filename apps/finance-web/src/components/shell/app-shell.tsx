"use client";

import type { Me } from "@pms/api-client";
import { cn, CommandPalette, type CommandItem, Kbd, LiveDot, Menu, Tooltip, compactMoney } from "@pms/ui";
import { X, FileText, LogOut, Moon, PanelLeft, Plus, Receipt, Search, Sun, UserRound, Users } from "lucide-react";
import Link from "next/link";
import { usePathname, useRouter, useSearchParams } from "next/navigation";
import * as React from "react";
import { Dialog as NavigationDialog } from "radix-ui";
import { BrandLockup, Monogram } from "@/components/brand";
import { useTheme } from "@/components/providers";
import { api, useApi } from "@/lib/api";
import { LiveProvider, useLive } from "@/lib/live";
import { MeProvider } from "@/lib/me";
import { canAccessPage } from "@/lib/access";
import { financePath } from "@/lib/paths";
import { IdleGuard } from "./idle-guard";
import { NAV, type NavGroup } from "./nav";

export function AppShell({ me, children, portal = false }: { me: Me; children: React.ReactNode; portal?: boolean }) {
  return (
    <MeProvider me={me}>
      {portal ? <Shell me={me} portal>{children}</Shell> : <LiveProvider><Shell me={me}>{children}</Shell></LiveProvider>}
    </MeProvider>
  );
}

function Shell({ me, children, portal = false }: { me: Me; children: React.ReactNode; portal?: boolean }) {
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

  const counts = useApi<{ pending: number; awaitingMe: number }>(!portal && canAccessPage(me, "/approvals") ? "/api/v1/approvals/counts" : null, undefined, { refetchInterval: 60_000 });
  const unbilled = useApi<{ unbilled: number }>(!portal && canAccessPage(me, "/billing/unbilled") ? "/api/v1/billing/items/summary" : null, undefined, { refetchInterval: 60_000 });
  const cc = useApi<{ attention?: { bank_lines?: number } }>(!portal && perms.has("COMMAND_CENTRE") ? "/api/v1/command-centre" : null);
  const badges: Record<string, number | undefined> = {
    approvals: counts.data?.awaitingMe,
    unbilled: unbilled.data?.unbilled,
    bank: cc.data?.attention?.bank_lines,
  };

  const toggle = () => {
    const next = !collapsed;
    setCollapsed(next);
    try { localStorage.setItem("pms-nav", next ? "collapsed" : "open"); } catch { /* Keep the current choice in memory. */ }
  };

  const portalNav: NavGroup[] = [{ label: "Your account", items: [
    { href: "/portal", label: "Account overview", icon: <Users /> },
    { href: "/portal?tab=invoices", label: "Invoices", icon: <FileText /> },
    { href: "/portal?tab=payments", label: "Payments", icon: <Receipt /> },
    { href: "/portal?tab=statement", label: "Statement", icon: <FileText /> },
  ] }];
  const groups = portal ? portalNav : NAV.map((g) => ({ ...g, items: g.items.filter((i) => canAccessPage(me, i.href) && !(i.href === "/" && me.roles?.includes("executive"))) })).filter((g) => g.items.length);

  const commandItems: CommandItem[] = [
    ...groups.flatMap((g) => g.items.map((i) => ({ id: `nav:${i.href}`, group: "Go to", label: i.label, hint: g.label, icon: i.icon, onSelect: () => router.push(i.href) }))),
    ...(perms.has("RECEIPTS_RECORD") ? [{ id: "act:receipt", group: "Actions", label: "Record a receipt", icon: <Receipt />, keywords: ["payment", "cash", "momo"], onSelect: () => router.push("/receivables/receipts?new=1") }] : []),
    ...(perms.has("BILLING_RUN") ? [{ id: "act:run", group: "Actions", label: "Start a billing run", icon: <Plus />, keywords: ["invoice"], onSelect: () => router.push("/billing/runs?new=1") }] : []),
    ...(perms.has("CUSTOMERS_EDIT") ? [{ id: "act:customer", group: "Actions", label: "Add a customer", icon: <Users />, onSelect: () => router.push("/customers?new=1") }] : []),
  ];

  const search = React.useCallback(async (q: string): Promise<CommandItem[]> => {
    if (portal) return [];
    const [customers, invoices] = await Promise.all([
      (canAccessPage(me, "/customers") ? api<{ items: { id: string; name: string; code: string; accountType: string }[] }>("/api/v1/customers", { query: { q, size: 5 } }).catch(() => ({ items: [] })) : Promise.resolve({ items: [] })),
      (canAccessPage(me, "/billing/invoices") ? api<{ items: { id: string; invoiceNo: string | null; customerName: string; total: string; status: string }[] }>("/api/v1/billing/invoices", { query: { q, size: 6 } }).catch(() => ({ items: [] })) : Promise.resolve({ items: [] })),
    ]);
    return [
      ...customers.items.map((c) => ({ id: `cust:${c.id}`, group: "Customers", label: c.name, hint: c.code, icon: <Users />, onSelect: () => router.push(`/customers/${c.id}`) })),
      ...invoices.items.map((i) => ({ id: `inv:${i.id}`, group: "Invoices", label: `${i.invoiceNo ?? "Draft"} · ${i.customerName}`, hint: compactMoney(i.total), icon: <FileText />, onSelect: () => router.push(`/billing/invoices?open=${i.id}`) })),
    ];
  }, [router, portal, me]);

  const currentHref = portal && params.has("tab") ? `${pathname}?tab=${params.get("tab")}` : pathname;
  const currentPage = groups.flatMap((g) => g.items).find((i) => i.href === currentHref)?.label ?? (pathname.endsWith("/profile") ? "Profile" : portal ? "Customer account" : "Finance workspace");

  const renderNav = (compact: boolean) => (
    <nav aria-label={portal ? "Customer navigation" : "Finance navigation"} className="flex flex-1 flex-col gap-5 overflow-y-auto px-3 pb-4 scrollbar-thin">
      {groups.map((g) => (
        <div key={g.label} className="grid gap-0.5">
          {!compact ? <p className="px-2.5 pb-1 text-[10.5px] font-semibold uppercase tracking-[0.14em] text-faint">{g.label}</p> : <div className="mx-2.5 mb-1 h-px bg-border" />}
          {g.items.map((i) => {
            const active = portal ? i.href === currentHref : i.href === "/" ? pathname === "/" : pathname.startsWith(i.href);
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
    <div className="finance-shell flex min-h-dvh">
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
            <NavigationDialog.Description className="sr-only">{portal ? "Customer account navigation" : "Finance workspace navigation"}</NavigationDialog.Description>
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
          <div className="mr-auto hidden min-w-0 md:block"><p className="text-[10px] font-semibold uppercase tracking-[.18em] text-faint">Workspace / {portal ? "Customer portal" : "Finance"}</p><p className="mt-1 truncate text-sm font-semibold text-ink">{currentPage}</p></div>
          <button onClick={() => setPaletteOpen(true)} aria-label="Search anything"
            className="flex size-9 shrink-0 items-center justify-center gap-2 rounded-lg border border-border bg-surface text-[13.5px] text-faint shadow-[0_1px_1px_rgba(11,27,51,.03)] transition-colors hover:border-border-strong sm:h-9 sm:w-auto sm:min-w-0 sm:max-w-[330px] sm:flex-1 sm:justify-start sm:px-3">
            <Search className="size-4" />
            <span className="hidden min-w-0 flex-1 truncate text-left sm:block">Search anything…</span>
            <Kbd>⌘K</Kbd>
          </button>
          <div className="ml-auto flex shrink-0 items-center gap-2">
            {!portal ? <LiveStatus /> : null}
            <ThemeButton />
            <a href={financePath("/api/auth/logout")}
              className="group inline-flex h-10 shrink-0 items-center justify-center gap-2 whitespace-nowrap rounded-xl border border-border bg-surface px-2 text-xs font-semibold text-ink shadow-sm transition-[background-color,border-color,box-shadow,transform] duration-200 hover:border-border-strong hover:bg-surface-3 hover:shadow-md focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-accent active:scale-[.97] sm:px-3 sm:text-[13px]">
              <LogOut aria-hidden="true" className="size-4 transition-transform duration-200 group-hover:translate-x-0.5" />
              <span>Sign Out</span>
            </a>
          </div>
        </header>
        <main key={pathname} className="workspace-main mx-auto w-[95%] min-w-0 flex-1 py-6 md:py-8">{children}</main>
      </div>

      <CommandPalette open={paletteOpen} onOpenChange={setPaletteOpen} items={commandItems} onSearch={portal ? undefined : search} />
      <IdleGuard />
    </div>
  );
}

function Brand({ collapsed, portal = false }: { collapsed: boolean; portal?: boolean }) {
  return (
    <div className={cn("sidebar-brand flex h-[88px] shrink-0 items-center px-5", collapsed && "justify-center px-0")}>
      {collapsed ? (
        <Monogram className="size-9 drop-shadow-[0_6px_14px_rgba(0,0,0,.35)]" title="Golden Cement" />
      ) : (
        <BrandLockup className="sidebar-label" product={portal ? "Customer portal" : "Finance & Billing"} />
      )}
    </div>
  );
}

function SidebarFooter({ me, collapsed, portal = false }: { me: Me; collapsed: boolean; portal?: boolean }) {
  const router = useRouter();
  const initials = (me.name ?? me.username ?? "?").split(/\s+/).map((p) => p[0]).slice(0, 2).join("").toUpperCase();
  const role = [...(me.roles ?? [])][0]?.replace(/_/g, " ") ?? "";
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
                <span className="block truncate text-[11.5px] capitalize text-faint">{role}</span>
              </span>
            ) : null}
          </button>
        }
        items={[
          { label: me.email ?? me.username, onSelect: () => undefined, disabled: true },
          "separator",
          ...(portal ? [{ label: "Privacy notice", icon: <FileText />, onSelect: () => router.push("/privacy") }] : []),
          { label: "Profile", icon: <UserRound />, onSelect: () => router.push(portal ? "/portal/profile" : "/profile") },
          { label: "Sign out", icon: <LogOut />, onSelect: () => (window.location.href = financePath("/api/auth/logout")) },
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
