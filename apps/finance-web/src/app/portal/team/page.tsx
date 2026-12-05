"use client";

import { Button, Card, cn, compactMoney, EmptyState, LiveDot, Menu, NativeSelect, PageHeader, Segmented, Skeleton, StatCard, StatGrid, toNumber } from "@pms/ui";
import { Check, CheckCheck, ClipboardList, Eye, EyeOff, LayoutGrid, LayoutList, LogOut, PauseCircle, PlayCircle, RefreshCw, SearchX, Send, ShieldCheck, Store, UserPlus, X } from "lucide-react";
import Link from "next/link";
import { parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import { createPortal } from "react-dom";
import { SearchBox } from "@/components/toolbar";
import { ApprovalsPanel } from "@/components/portal/retailers/approvals";
import { TeamActionsProvider, useTeamActions } from "@/components/portal/team/actions";
import { Avatar, Chips, MemberCard, MemberRow, PersonMenu, Presence } from "@/components/portal/team/members";
import { changeable, isRetailer, OWNER_ONLY, RETAILER_CAN, SHOW, SORTS, trimNumber, type Person, type SortKey, type Team } from "@/components/portal/team/model";
import { MemberSheet } from "@/components/portal/team/sheet";
import { api, useAction, useApi } from "@/lib/api";

const RULE_FILTERS = ["approval", "direct", "limited"] as const;

/**
 * The account owner's retailers: the shops and builders who order cement through this account. Orders waiting for
 * the owner's approval come first; then each retailer with their rules (approval, monthly limit), this month and
 * their sign-in. Owners add retailers, change their rules, set passwords, suspend, resume, sign out and delete them,
 * and choose whether retailers see prices.
 */
export default function PortalRetailers() {
  const team = useApi<Team>("/api/v1/portal/team", undefined, { refetchInterval: 30_000 });
  return (
    <TeamActionsProvider team={team.data}>
      <RetailersPage team={team.data} loading={team.isLoading} error={team.error?.message} refresh={() => void team.refetch()} refreshing={team.isFetching} />
    </TeamActionsProvider>
  );
}

function RetailersPage({ team, loading, error, refresh, refreshing }: { team?: Team; loading: boolean; error?: string; refresh: () => void; refreshing: boolean }) {
  const { ask, setApproval, busy } = useTeamActions();
  const [q, setQ] = useQueryState("q", parseAsString.withDefault(""));
  const [rawShow, setShow] = useQueryState("show", parseAsString.withDefault(""));
  const [rawSort, setSort] = useQueryState("sort", parseAsString.withDefault("name"));
  const [view, setView] = useQueryState("view", parseAsString.withDefault("cards"));
  const [openId, setOpenId] = useQueryState("person", parseAsString);
  const [add, setAdd] = useQueryState("add", parseAsString);
  const [picked, setPicked] = React.useState<Set<string>>(new Set());
  // The bulk bar is drawn on the body: the portal's entrance animation leaves a transform that would pin it to the page.
  const [mounted, setMounted] = React.useState(false);
  React.useEffect(() => setMounted(true), []);

  const owner = team?.access === "OWNER";
  const people = React.useMemo(() => team?.people ?? [], [team]);
  const retailers = React.useMemo(() => people.filter(isRetailer), [people]);
  const owners = people.filter((p) => !isRetailer(p));
  const seats = team?.seats ?? { used: people.length, limit: 20 };
  const show = SHOW[rawShow] ? rawShow : "";
  const sort: SortKey = rawSort in SORTS ? (rawSort as SortKey) : "name";

  // ?add=1 (from the home page) opens "Add a retailer" once; ?show=approvals scrolls to what's waiting.
  React.useEffect(() => {
    if (add && owner) { ask("invite"); void setAdd(null); }
  }, [add, owner]); // eslint-disable-line react-hooks/exhaustive-deps
  const scrolled = React.useRef(false);
  React.useEffect(() => {
    if (rawShow !== "approvals" || !team || scrolled.current) return;
    scrolled.current = true;
    requestAnimationFrame(() => document.getElementById("approvals")?.scrollIntoView({ behavior: "smooth", block: "start" }));
  }, [rawShow, team]);

  const rows = React.useMemo(() => {
    const needle = q.trim().toLowerCase();
    return retailers
      .filter((p) => !needle || p.name.toLowerCase().includes(needle) || p.email.toLowerCase().includes(needle))
      .filter((p) => !show || SHOW[show].test(p))
      .sort(SORTS[sort].cmp);
  }, [retailers, q, show, sort]);

  // Only people still listed stay picked.
  React.useEffect(() => {
    setPicked((s) => {
      const keep = new Set([...s].filter((id) => retailers.some((p) => p.user_id === id && changeable(team, p))));
      return keep.size === s.size ? s : keep;
    });
  }, [retailers, team]);

  const count = (k: string) => retailers.filter(SHOW[k].test).length;
  const pick = (k: string) => setShow(show === k ? null : k);
  const active = retailers.filter((p) => p.active).length;
  const monthTonnes = retailers.reduce((n, p) => n + toNumber(p.tonnes_month), 0);
  const monthOrders = retailers.reduce((n, p) => n + p.orders_month, 0);
  const monthValue = retailers.reduce((n, p) => n + toNumber(p.value_month), 0);
  const pending = team?.pending ?? 0;
  const online = count("online");
  const selectable = rows.filter((p) => changeable(team, p));
  const chosen = retailers.filter((p) => picked.has(p.user_id));
  const toggle = (id: string, on: boolean) => setPicked((s) => { const n = new Set(s); if (on) n.add(id); else n.delete(id); return n; });
  const filtered = !!(q || show);
  const clearAll = () => { setQ(null); setShow(null); };
  const toApprovals = () => { void setShow("approvals"); document.getElementById("approvals")?.scrollIntoView({ behavior: "smooth", block: "start" }); };

  if (error) return <EmptyState icon={<Store />} title="Your retailers couldn't be loaded" description={error} action={<Button onClick={refresh}><RefreshCw />Try again</Button>} />;

  return (
    <div className={cn("min-w-0", chosen.length && "pb-44 md:pb-24")}>
      <PageHeader eyebrow="Your business" title="Your retailers"
        description="The shops and builders who order cement through your account. You choose whether each order waits for you, and how much they may order a month. They never see your balance, invoices or payments."
        actions={
          <>
            <Button asChild><Link href="/portal/team/orders"><ClipboardList />Retailer orders</Link></Button>
            {owner ? <Button variant="primary" onClick={() => ask("invite")} disabled={!team}><UserPlus />Add a retailer</Button> : null}
          </>
        } />

      <StatGrid cols={5} className="mb-5 grid-cols-2 gap-3 sm:gap-4">
        <StatCard label="Waiting for your approval" value={team ? pending : null} tone={pending ? "warn" : undefined} onClick={toApprovals} active={rawShow === "approvals"}
          sub={pending ? "Golden Cement sees them once you approve" : "Nothing waiting"} />
        <StatCard label="Retailers" value={team ? active : null} onClick={() => { setShow(null); }}
          meter={team ? Math.round((seats.used / seats.limit) * 100) : null}
          sub={team ? `${retailers.length - active ? `${retailers.length - active} suspended · ` : ""}${Math.max(0, seats.limit - seats.used)} places free` : undefined} />
        <StatCard label="Ordered this month" value={team ? monthTonnes : null} suffix=" t" decimals={monthTonnes % 1 ? 1 : 0}
          onClick={() => { pick("ordered"); void setSort("month"); }} active={show === "ordered"}
          sub={monthOrders ? `${monthOrders} order${monthOrders === 1 ? "" : "s"} · ${compactMoney(monthValue)}` : "No retailer orders yet this month"} />
        <StatCard label="Waiting to sign in" value={team ? count("invited") : null} tone={count("invited") ? "warn" : undefined} onClick={() => pick("invited")} active={show === "invited"}
          sub={count("invited") ? "Share their password to get them started" : "Everyone has signed in"} />
        <StatCard label="Suspended" value={team ? count("suspended") : null} onClick={() => pick("suspended")} active={show === "suspended"} className="col-span-2 lg:col-span-1"
          sub={count("suspended") ? "Can't sign in until resumed" : "Nobody is suspended"} />
      </StatGrid>

      {team && (pending > 0 || rawShow === "approvals") ? <div className="mb-6"><ApprovalsPanel id="approvals" /></div> : null}

      {show ? (
        <div className="mb-3 flex flex-wrap items-center gap-2 rounded-lg bg-accent-soft px-3 py-1.5 text-[12.5px] text-accent-ink">
          <span className="min-w-0 flex-1">{rows.length} retailer{rows.length === 1 ? "" : "s"} {SHOW[show].label}</span>
          <button type="button" onClick={() => setShow(null)} className="font-semibold hover:underline">Show all</button>
        </div>
      ) : null}

      <div className="mb-4 flex flex-wrap items-center gap-2.5">
        <SearchBox value={q} onChange={(v) => setQ(v || null)} placeholder="Name or email" />
        <div className="-mx-1 max-w-full overflow-x-auto px-1 scrollbar-thin">
          <Segmented value={(RULE_FILTERS as readonly string[]).includes(show) ? show : "ALL"} onChange={(v) => setShow(v === "ALL" ? null : v)}
            options={[
              { value: "ALL", label: <span className="whitespace-nowrap">All</span>, count: retailers.length },
              { value: "approval", label: <span className="whitespace-nowrap">You approve</span>, count: count("approval") },
              { value: "direct", label: <span className="whitespace-nowrap">Straight to plant</span>, count: count("direct") },
              { value: "limited", label: <span className="whitespace-nowrap">With a limit</span>, count: count("limited") },
            ]} />
        </div>
        {online ? (
          <button type="button" onClick={() => pick("online")} aria-pressed={show === "online"}
            className={cn("inline-flex h-8 items-center gap-2 rounded-full border px-3 text-[12.5px] font-medium transition-colors",
              show === "online" ? "border-good bg-good-soft text-good" : "border-border text-muted hover:border-border-strong hover:text-fg")}>
            <LiveDot />{online} online now
          </button>
        ) : null}
        <div className="ml-auto flex items-center gap-2">
          {owner && selectable.length ? (
            <label className="hidden items-center gap-2 text-[12.5px] text-muted sm:flex">
              <input type="checkbox" className="size-4 accent-[var(--accent)]" aria-label="Select every retailer shown"
                checked={selectable.length > 0 && selectable.every((p) => picked.has(p.user_id))}
                onChange={(e) => setPicked(e.target.checked ? new Set(selectable.map((p) => p.user_id)) : new Set())} />
              Select all
            </label>
          ) : null}
          <NativeSelect aria-label="Sort" value={sort} onChange={(e) => setSort(e.target.value === "name" ? null : e.target.value)} className="h-8 w-40 text-[13px]">
            {(Object.keys(SORTS) as SortKey[]).map((k) => <option key={k} value={k}>{SORTS[k].label}</option>)}
          </NativeSelect>
          <Segmented value={view === "list" ? "list" : "cards"} onChange={(v) => setView(v === "cards" ? null : v)}
            options={[{ value: "cards", label: <LayoutGrid className="size-4" aria-label="Cards" /> }, { value: "list", label: <LayoutList className="size-4" aria-label="List" /> }]} />
        </div>
      </div>

      {loading || !team ? (
        <div className="grid gap-4 sm:grid-cols-2 2xl:grid-cols-3">{[0, 1, 2].map((i) => <Skeleton key={i} className="h-60 rounded-2xl" />)}</div>
      ) : !retailers.length ? (
        <Card className="p-2">
          <EmptyState icon={<Store />} title="No retailers yet"
            description="Add the shops and builders you supply. Each gets their own sign-in to order cement through your account; their orders come to you to approve first."
            action={owner ? <Button variant="primary" onClick={() => ask("invite")}><UserPlus />Add your first retailer</Button> : undefined} />
        </Card>
      ) : !rows.length ? (
        <Card className="p-2">
          <EmptyState icon={<SearchX />} title="No retailer matches" description="Try another name, or clear the filters."
            action={<Button onClick={clearAll}><X />Clear filters</Button>} />
        </Card>
      ) : view === "list" ? (
        <Card className="overflow-hidden">
          <ul className="divide-y divide-border">
            {rows.map((p) => (
              <MemberRow key={p.user_id} team={team} p={p} selected={picked.has(p.user_id)}
                onSelect={changeable(team, p) ? (on) => toggle(p.user_id, on) : undefined} onOpen={owner ? () => setOpenId(p.user_id) : undefined} />
            ))}
          </ul>
        </Card>
      ) : (
        <div className="grid gap-4 sm:grid-cols-2 2xl:grid-cols-3">
          {rows.map((p) => (
            <MemberCard key={p.user_id} team={team} p={p} selected={picked.has(p.user_id)} onWaiting={toApprovals}
              onSelect={changeable(team, p) ? (on) => toggle(p.user_id, on) : undefined} onOpen={owner ? () => setOpenId(p.user_id) : undefined} />
          ))}
          {owner && !filtered && seats.used < seats.limit ? (
            <button type="button" onClick={() => ask("invite")}
              className="flex min-h-60 flex-col items-center justify-center gap-2 rounded-2xl border-2 border-dashed border-border text-muted transition-colors hover:border-accent hover:bg-accent-soft/40 hover:text-accent-ink">
              <span className="grid size-11 place-items-center rounded-full bg-surface-2"><UserPlus className="size-5" /></span>
              <span className="text-[13.5px] font-semibold">Add a retailer</span>
              <span className="text-[12px]">{seats.limit - seats.used} places left</span>
            </button>
          ) : null}
        </div>
      )}

      {team ? <HowItWorks team={team} owners={owners} onOpen={(id) => setOpenId(id)} /> : null}

      {team ? <MemberSheet team={team} id={openId} onClose={() => setOpenId(null)} /> : null}

      {chosen.length && mounted ? createPortal(
        <div role="toolbar" aria-label="Change the retailers you picked"
          className="fixed inset-x-3 bottom-[calc(80px+env(safe-area-inset-bottom))] z-40 md:bottom-4 mx-auto flex max-w-3xl flex-wrap items-center gap-2 rounded-2xl border border-border bg-surface/95 px-3 py-2.5 shadow-pop backdrop-blur animate-in fade-in-0 slide-in-from-bottom-3">
          <span className="px-1 text-[13px] font-semibold text-ink">{chosen.length} picked</span>
          <div className="ml-auto flex flex-wrap items-center gap-1.5">
            <Menu trigger={<Button size="sm" disabled={busy}>Their orders…</Button>}
              items={[
                { label: "Wait for my approval", icon: <CheckCheck />, onSelect: () => setApproval(chosen, true) },
                { label: "Go straight to Golden Cement", icon: <Send />, onSelect: () => setApproval(chosen, false) },
              ]} />
            {chosen.some((p) => p.active) ? <Button size="sm" disabled={busy} onClick={() => ask("suspend", chosen.filter((p) => p.active))}><PauseCircle />Suspend</Button> : null}
            {chosen.some((p) => !p.active) ? <Button size="sm" disabled={busy} onClick={() => ask("resume", chosen.filter((p) => !p.active))}><PlayCircle />Resume</Button> : null}
            {chosen.some((p) => p.active) ? <Button size="sm" disabled={busy} aria-label="Sign out everywhere" onClick={() => ask("signout", chosen.filter((p) => p.active))}><LogOut /><span className="hidden sm:inline">Sign out</span></Button> : null}
            <Button size="icon-sm" variant="ghost" aria-label="Clear selection" onClick={() => setPicked(new Set())}><X /></Button>
          </div>
        </div>, document.body,
      ) : null}

      {refreshing && team ? <span className="sr-only" aria-live="polite">Updating</span> : null}
    </div>
  );
}

/** What retailers can and can't see, the prices switch, and who owns the account. */
function HowItWorks({ team, owners, onOpen }: { team: Team; owners: Person[]; onOpen: (id: string) => void }) {
  const prices = useAction((showPrices: boolean) => api("/api/v1/portal/retailers/settings", { method: "PUT", body: { showPrices } }), {
    success: (_r, on) => on ? "Retailers now see prices and order values" : "Prices are hidden from retailers again",
    invalidate: ["/api/v1/portal/team", "/api/v1/portal/retailers"],
  });
  const on = prices.isPending ? !!prices.variables : team.showPrices;
  const owner = team.access === "OWNER";
  return (
    <div className="mt-6 grid gap-4 lg:grid-cols-[minmax(0,1.4fr)_minmax(0,1fr)]">
      <Card className="p-5">
        <p className="mb-4 flex items-center gap-2 text-[14px] font-semibold text-ink"><ShieldCheck className="size-4 text-accent" />What retailers can do</p>
        <div className="grid gap-5 sm:grid-cols-2">
          <ul className="grid content-start gap-2 text-[13px] text-fg">
            {RETAILER_CAN.map((t) => <li key={t} className="flex gap-2"><Check className="mt-0.5 size-4 shrink-0 text-good" />{t}</li>)}
          </ul>
          <div>
            <p className="mb-2 text-[12px] font-semibold uppercase tracking-[0.08em] text-muted">Stays with you</p>
            <ul className="grid gap-2 text-[13px] text-muted">
              {OWNER_ONLY.map((t) => <li key={t} className="flex gap-2"><EyeOff className="mt-0.5 size-4 shrink-0 text-faint" />{t}</li>)}
            </ul>
          </div>
        </div>
        <div className="mt-5 flex items-start gap-3 border-t border-border pt-4">
          <span className={cn("grid size-9 shrink-0 place-items-center rounded-lg", on ? "bg-accent-soft text-accent" : "bg-surface-3 text-muted")}>{on ? <Eye className="size-4" /> : <EyeOff className="size-4" />}</span>
          <div className="min-w-0 flex-1">
            <p className="text-[13.5px] font-semibold text-ink">Show prices to retailers</p>
            <p className="text-[12.5px] text-muted">{on
              ? "They see Golden Cement's prices and what each of their orders is worth. Never your balance or credit."
              : "They see products, tonnes and trucks, but no prices or order values. Useful when you sell to them at your own price."}</p>
          </div>
          {owner ? (
            <button type="button" role="switch" aria-checked={on} aria-label="Show prices to retailers" disabled={prices.isPending}
              onClick={() => prices.mutate(!on)}
              className={cn("relative mt-1 h-6 w-11 shrink-0 rounded-full transition-colors disabled:opacity-60", on ? "bg-accent" : "bg-surface-3")}>
              <span className={cn("absolute top-0.5 size-5 rounded-full bg-white shadow transition-[left]", on ? "left-[22px]" : "left-0.5")} />
            </button>
          ) : null}
        </div>
      </Card>
      <Card className="p-5">
        <p className="mb-1 text-[14px] font-semibold text-ink">Who runs this account</p>
        <p className="mb-3 text-[12.5px] text-muted">Owners see everything. To add or change an owner, ask Golden Cement's sales team.</p>
        <ul className="grid gap-2">
          {owners.map((p) => (
            <li key={p.user_id} className="flex items-center gap-3 rounded-xl border border-border p-2.5">
              <Avatar p={p} />
              <div className="min-w-0 flex-1">
                <button type="button" onClick={() => onOpen(p.user_id)} className="block max-w-full truncate text-left text-[13.5px] font-semibold text-ink hover:text-accent">{p.name}</button>
                <div className="mt-0.5 flex flex-wrap items-center gap-1.5 text-[12px]"><Chips team={team} p={p} />{!p.primary_owner && p.user_id !== team.me ? <Presence p={p} /> : null}</div>
              </div>
              <PersonMenu team={team} p={p} onOpen={() => onOpen(p.user_id)} />
            </li>
          ))}
        </ul>
        {owners.some((p) => !p.primary_owner) ? (
          <p className="mt-3 text-[12px] text-faint">Owners added before retailers existed keep running the account until you make them retailers.</p>
        ) : null}
        <p className="mt-3 text-[12px] text-faint">{trimNumber(team.seats.used)} of {team.seats.limit} places used, owners included.</p>
      </Card>
    </div>
  );
}
