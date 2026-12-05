"use client";

import { Button, Card, cn, compactMoney, EmptyState, LiveDot, Menu, NativeSelect, PageHeader, Segmented, Skeleton, StatCard, StatGrid, toNumber } from "@pms/ui";
import { ClipboardList, LayoutGrid, LayoutList, LogOut, PauseCircle, PlayCircle, RefreshCw, SearchX, ShieldCheck, UserPlus, Users, X } from "lucide-react";
import Link from "next/link";
import { parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import { createPortal } from "react-dom";
import { SearchBox } from "@/components/toolbar";
import { TeamActionsProvider, useTeamActions } from "@/components/portal/team/actions";
import { AccessTable, MemberCard, MemberRow } from "@/components/portal/team/members";
import { ACCESS, changeable, LEVELS, SHOW, SORTS, type Access, type Person, type SortKey, type Team } from "@/components/portal/team/model";
import { MemberSheet } from "@/components/portal/team/sheet";
import { useApi } from "@/lib/api";

/**
 * The account owner's team: who is on it, what each may do, who is online, who hasn't signed in yet, and what each
 * did in the last 30 days. Owners add people, change access (owner included), set passwords, suspend, resume,
 * sign out and delete, one at a time or several at once. Everyone else sees the team, read-only.
 */
export default function PortalTeam() {
  const team = useApi<Team>("/api/v1/portal/team", undefined, { refetchInterval: 30_000 });
  return (
    <TeamActionsProvider team={team.data}>
      <TeamPage team={team.data} loading={team.isLoading} error={team.error?.message} refresh={() => void team.refetch()} refreshing={team.isFetching} />
    </TeamActionsProvider>
  );
}

function TeamPage({ team, loading, error, refresh, refreshing }: { team?: Team; loading: boolean; error?: string; refresh: () => void; refreshing: boolean }) {
  const { ask, setAccess, busy } = useTeamActions();
  const [q, setQ] = useQueryState("q", parseAsString.withDefault(""));
  const [rawShow, setShow] = useQueryState("show", parseAsString.withDefault(""));
  const [rawLevel, setLevel] = useQueryState("access", parseAsString.withDefault("ALL"));
  const [rawSort, setSort] = useQueryState("sort", parseAsString.withDefault("name"));
  const [view, setView] = useQueryState("view", parseAsString.withDefault("cards"));
  const [openId, setOpenId] = useQueryState("person", parseAsString);
  const [picked, setPicked] = React.useState<Set<string>>(new Set());
  // The bulk bar is drawn on the body: the portal's entrance animation leaves a transform that would pin it to the page.
  const [mounted, setMounted] = React.useState(false);
  React.useEffect(() => setMounted(true), []);

  const show = SHOW[rawShow] ? rawShow : "";
  const level = (LEVELS as string[]).includes(rawLevel) ? (rawLevel as Access) : "ALL";
  const sort: SortKey = rawSort in SORTS ? (rawSort as SortKey) : "name";
  const owner = team?.access === "OWNER";
  const people = React.useMemo(() => team?.people ?? [], [team]);
  const seats = team?.seats ?? { used: people.length, limit: 20 };

  const rows = React.useMemo(() => {
    const needle = q.trim().toLowerCase();
    return people
      .filter((p) => !needle || p.name.toLowerCase().includes(needle) || p.email.toLowerCase().includes(needle))
      .filter((p) => level === "ALL" || p.access === level)
      .filter((p) => !show || SHOW[show].test(p))
      .sort((a, b) => Number(b.user_id === team?.me) - Number(a.user_id === team?.me) || SORTS[sort].cmp(a, b));
  }, [people, q, level, show, sort, team?.me]);

  // Only people still listed stay picked.
  React.useEffect(() => {
    setPicked((s) => {
      const keep = new Set([...s].filter((id) => people.some((p) => p.user_id === id && changeable(team, p))));
      return keep.size === s.size ? s : keep;
    });
  }, [people, team]);

  const count = (k: string) => people.filter(SHOW[k].test).length;
  const pick = (k: string) => setShow(show === k ? null : k);
  const ordersAll = people.reduce((n, p) => n + p.orders_30d, 0);
  const valueAll = people.reduce((n, p) => n + toNumber(p.value_30d), 0);
  const ordering = people.filter(SHOW.ordering.test);
  const online = count("online");
  const selectable = rows.filter((p) => changeable(team, p));
  const chosen = people.filter((p) => picked.has(p.user_id));
  const toggle = (id: string, on: boolean) => setPicked((s) => { const n = new Set(s); if (on) n.add(id); else n.delete(id); return n; });
  const canOpen = (p: Person) => owner || p.user_id === team?.me;
  const filtered = !!(q || show || level !== "ALL");
  const clearAll = () => { setQ(null); setShow(null); setLevel(null); };

  if (error) return <EmptyState icon={<Users />} title="Your team couldn't be loaded" description={error} action={<Button onClick={refresh}><RefreshCw />Try again</Button>} />;

  return (
    <div className={cn("min-w-0", chosen.length && "pb-44 md:pb-24")}>
      <PageHeader eyebrow="Your business" title="Your team"
        description="Give each person the access they need. Retailers place orders for this distributor account; accounts tell us about payments."
        actions={
          <>
            <Button asChild><Link href="/portal/team/orders"><ClipboardList />Team orders</Link></Button>
            {owner ? <Button variant="primary" onClick={() => ask("invite")} disabled={!team}><UserPlus />Add someone</Button> : null}
          </>
        } />

      <StatGrid cols={5} className="mb-5 grid-cols-2 gap-3 sm:gap-4">
        <StatCard label="People on the team" value={team ? seats.used : null} onClick={() => { setShow(null); setLevel(null); }}
          meter={team ? Math.round((seats.used / seats.limit) * 100) : null}
          sub={team ? `${seats.limit - seats.used} of ${seats.limit} places free` : undefined} />
        <StatCard label="Can place orders" value={team ? ordering.length : null} onClick={() => pick("ordering")} active={show === "ordering"}
          sub={`${ordering.filter((p) => p.access === "BUYER").length} retailer${ordering.filter((p) => p.access === "BUYER").length === 1 ? "" : "s"} · ${ordering.filter((p) => p.access === "OWNER").length} owner${ordering.filter((p) => p.access === "OWNER").length === 1 ? "" : "s"}`} />
        <StatCard label="Team orders, 30 days" value={team ? ordersAll : null} onClick={() => { pick("ordered"); setSort("orders"); }} active={show === "ordered"}
          sub={valueAll ? `${compactMoney(valueAll)} by ${count("ordered")} ${count("ordered") === 1 ? "person" : "people"}` : "No orders in the last 30 days"} />
        {owner ? (
          <StatCard label="Waiting to sign in" value={team ? count("invited") : null} tone={count("invited") ? "warn" : undefined} onClick={() => pick("invited")} active={show === "invited"}
            sub={count("invited") ? "Share their password to get them started" : "Everyone has signed in"} />
        ) : (
          <StatCard label="Online now" value={team ? online : null} tone={online ? "good" : undefined} onClick={() => pick("online")} active={show === "online"}
            sub={online ? "Signed in in the last few minutes" : "Nobody right now"} />
        )}
        <StatCard label="Suspended" value={team ? count("suspended") : null} onClick={() => pick("suspended")} active={show === "suspended"} className="col-span-2 lg:col-span-1"
          sub={count("suspended") ? "Can't sign in until resumed" : "Nobody is suspended"} />
      </StatGrid>

      {show ? (
        <div className="mb-3 flex flex-wrap items-center gap-2 rounded-lg bg-accent-soft px-3 py-1.5 text-[12.5px] text-accent-ink">
          <span className="min-w-0 flex-1">{rows.length} {rows.length === 1 ? "person" : "people"} {SHOW[show].label}</span>
          <button type="button" onClick={() => setShow(null)} className="font-semibold hover:underline">Show all</button>
        </div>
      ) : null}

      <div className="mb-4 flex flex-wrap items-center gap-2.5">
        <SearchBox value={q} onChange={(v) => setQ(v || null)} placeholder="Name or email" />
        <div className="-mx-1 max-w-full overflow-x-auto px-1 scrollbar-thin">
          <Segmented value={level} onChange={(v) => setLevel(v === "ALL" ? null : v)}
            options={[{ value: "ALL", label: "Everyone", count: people.length }, ...LEVELS.map((a) => ({ value: a, label: ACCESS[a].plural, count: people.filter((p) => p.access === a).length }))]} />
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
              <input type="checkbox" className="size-4 accent-[var(--accent)]" aria-label="Select everyone shown"
                checked={selectable.length > 0 && selectable.every((p) => picked.has(p.user_id))}
                onChange={(e) => setPicked(e.target.checked ? new Set(selectable.map((p) => p.user_id)) : new Set())} />
              Select all
            </label>
          ) : null}
          <NativeSelect aria-label="Sort" value={sort} onChange={(e) => setSort(e.target.value === "name" ? null : e.target.value)} className="h-8 w-36 text-[13px]">
            {(Object.keys(SORTS) as SortKey[]).map((k) => <option key={k} value={k}>{SORTS[k].label}</option>)}
          </NativeSelect>
          <Segmented value={view === "list" ? "list" : "cards"} onChange={(v) => setView(v === "cards" ? null : v)}
            options={[{ value: "cards", label: <LayoutGrid className="size-4" aria-label="Cards" /> }, { value: "list", label: <LayoutList className="size-4" aria-label="List" /> }]} />
        </div>
      </div>

      {loading || !team ? (
        <div className="grid gap-4 sm:grid-cols-2 2xl:grid-cols-3">{[0, 1, 2].map((i) => <Skeleton key={i} className="h-52 rounded-2xl" />)}</div>
      ) : people.length <= 1 && !filtered ? (
        <Card className="p-2">
          <EmptyState icon={<Users />} title="Just you so far"
            description="Add the people who order cement, follow deliveries or handle payments for your business. Each gets their own sign-in and only the access you give them."
            action={owner ? <Button variant="primary" onClick={() => ask("invite")}><UserPlus />Add your first team member</Button> : undefined} />
        </Card>
      ) : !rows.length ? (
        <Card className="p-2">
          <EmptyState icon={<SearchX />} title="Nobody matches" description="Try another name, or clear the filters."
            action={<Button onClick={clearAll}><X />Clear filters</Button>} />
        </Card>
      ) : view === "list" ? (
        <Card className="overflow-hidden">
          <ul className="divide-y divide-border">
            {rows.map((p) => (
              <MemberRow key={p.user_id} team={team} p={p} selected={picked.has(p.user_id)}
                onSelect={changeable(team, p) ? (on) => toggle(p.user_id, on) : undefined} onOpen={canOpen(p) ? () => setOpenId(p.user_id) : undefined} />
            ))}
          </ul>
        </Card>
      ) : (
        <div className="grid gap-4 sm:grid-cols-2 2xl:grid-cols-3">
          {rows.map((p) => (
            <MemberCard key={p.user_id} team={team} p={p} selected={picked.has(p.user_id)}
              onSelect={changeable(team, p) ? (on) => toggle(p.user_id, on) : undefined} onOpen={canOpen(p) ? () => setOpenId(p.user_id) : undefined} />
          ))}
          {owner && !filtered && seats.used < seats.limit ? (
            <button type="button" onClick={() => ask("invite")}
              className="flex min-h-52 flex-col items-center justify-center gap-2 rounded-2xl border-2 border-dashed border-border text-muted transition-colors hover:border-accent hover:bg-accent-soft/40 hover:text-accent-ink">
              <span className="grid size-11 place-items-center rounded-full bg-surface-2"><UserPlus className="size-5" /></span>
              <span className="text-[13.5px] font-semibold">Add someone</span>
              <span className="text-[12px]">{seats.limit - seats.used} places left</span>
            </button>
          ) : null}
        </div>
      )}

      <Card className="mt-6 p-5">
        <div className="mb-3 flex flex-wrap items-center justify-between gap-2">
          <p className="flex items-center gap-2 text-[14px] font-semibold text-ink"><ShieldCheck className="size-4 text-accent" />Who can do what</p>
          <p className="text-[12.5px] text-muted">Pick a level to see who has it.</p>
        </div>
        <AccessTable people={people} active={level} onPick={(a) => setLevel(a === "ALL" ? null : a)} />
      </Card>

      {team ? <MemberSheet team={team} id={openId} onClose={() => setOpenId(null)} /> : null}

      {chosen.length && mounted ? createPortal(
        <div role="toolbar" aria-label="Change the people you picked"
          className="fixed inset-x-3 bottom-[calc(80px+env(safe-area-inset-bottom))] z-40 md:bottom-4 mx-auto flex max-w-3xl flex-wrap items-center gap-2 rounded-2xl border border-border bg-surface/95 px-3 py-2.5 shadow-pop backdrop-blur animate-in fade-in-0 slide-in-from-bottom-3">
          <span className="px-1 text-[13px] font-semibold text-ink">{chosen.length} picked</span>
          <div className="ml-auto flex flex-wrap items-center gap-1.5">
            <Menu trigger={<Button size="sm" disabled={busy}>Set access</Button>}
              items={LEVELS.map((a) => ({ label: ACCESS[a].label, icon: React.createElement(ACCESS[a].icon), onSelect: () => { setAccess(chosen, a); } }))} />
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
