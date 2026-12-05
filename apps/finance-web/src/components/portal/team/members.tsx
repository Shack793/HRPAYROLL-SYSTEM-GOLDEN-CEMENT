"use client";

import { Badge, Button, cn, compactMoney, LiveDot, Menu, relative, toNumber, Tooltip } from "@pms/ui";
import { ArrowRight, CheckCheck, Clock3, Crown, Eye, Gauge, KeyRound, LogOut, MoreHorizontal, PauseCircle, Pencil, PlayCircle, Send, SlidersHorizontal, Trash2, UserRoundCheck } from "lucide-react";
import * as React from "react";
import { useTeamActions } from "./actions";
import { changeable, firstName, initials, limitLabel, limitUse, tint, trimNumber, type Person, type Team } from "./model";

export function Avatar({ p, size = "md" }: { p: Person; size?: "md" | "lg" }) {
  return (
    <span className="relative shrink-0">
      <span className={cn("grid place-items-center rounded-full font-semibold", tint(p.user_id),
        size === "lg" ? "size-14 text-[17px]" : "size-11 text-[14px]", p.status === "SUSPENDED" && "grayscale opacity-60")}>{initials(p.name)}</span>
      <span aria-hidden className={cn("absolute bottom-0 right-0 rounded-full border-2 border-surface",
        size === "lg" ? "size-4" : "size-3.5",
        p.online ? "bg-good" : p.status === "INVITED" ? "bg-warn" : p.status === "SUSPENDED" ? "bg-faint" : "bg-surface-3")} />
    </span>
  );
}

/** Where they are: online now, last seen, waiting for first sign-in, or suspended and why. */
export function Presence({ p, className }: { p: Person; className?: string }) {
  if (p.status === "SUSPENDED") {
    return (
      <span className={cn("min-w-0 text-muted", className)}>
        <span className="flex items-center gap-1.5"><PauseCircle className="size-3.5 shrink-0 text-faint" />
          <span className="truncate">Suspended {relative(p.suspended_at)}{p.suspended_by_name ? ` by ${firstName(p.suspended_by_name)}` : ""}</span></span>
        {p.suspend_reason ? <span className="mt-0.5 block truncate text-faint" title={p.suspend_reason}>“{p.suspend_reason}”</span> : null}
      </span>
    );
  }
  if (p.status === "INVITED") {
    return <span className={cn("flex min-w-0 items-center gap-1.5 text-warn", className)}><KeyRound className="size-3.5 shrink-0" /><span className="truncate">Hasn't signed in yet · added {relative(p.created_at)}</span></span>;
  }
  if (p.online) return <span className={cn("flex items-center gap-1.5 font-medium text-good", className)}><LiveDot />Online now</span>;
  const last = p.last_seen ?? p.last_order_at ?? p.last_notice_at;
  return <span className={cn("truncate text-muted", className)}>{last ? `${p.last_seen ? "Last seen" : "Last active"} ${relative(last)}` : `Added ${relative(p.created_at)}`}</span>;
}

export function Chips({ team, p }: { team: Team; p: Person }) {
  return (
    <>
      {p.primary_owner ? <Badge tone="violet" dot={false} className="gap-1"><Crown className="size-3" />Main owner</Badge> : null}
      {p.user_id === team.me ? <Badge tone="neutral" dot={false}>You</Badge> : null}
      {p.status === "INVITED" ? <Badge tone="warn">Waiting to sign in</Badge> : null}
      {p.status === "SUSPENDED" ? <Badge tone="neutral">Suspended</Badge> : null}
    </>
  );
}

/** How their orders go (approved by the owner or straight to the plant) and their monthly limit; opens the rules for an owner. */
export function RulesPill({ team, p }: { team: Team; p: Person }) {
  const { ask } = useTeamActions();
  if (p.access === "OWNER") {
    return <span className="inline-flex h-6 items-center gap-1.5 rounded-full border border-violet/30 bg-violet-soft px-2.5 text-[12px] font-medium text-violet"><Crown className="size-3.5" />Owner</span>;
  }
  const limit = limitLabel(p, (v) => compactMoney(v));
  const look = "inline-flex h-6 max-w-full items-center gap-1.5 rounded-full border px-2.5 text-[12px] font-medium";
  const body = (
    <>
      <span className={cn(look, p.needs_approval ? "border-accent/30 bg-accent-soft text-accent-ink" : "border-border bg-surface-2 text-fg")}>
        {p.needs_approval ? <CheckCheck className="size-3.5 shrink-0" /> : <Send className="size-3.5 shrink-0" />}
        <span className="truncate">{p.needs_approval ? "You approve" : "Straight to plant"}</span>
      </span>
      {limit ? <span className={cn(look, "border-border bg-surface text-muted")}><Gauge className="size-3.5 shrink-0" /><span className="truncate">{limit}</span></span> : null}
    </>
  );
  if (!changeable(team, p)) return body;
  return (
    <button type="button" onClick={() => ask("rules", [p])} className="flex min-w-0 flex-wrap items-center gap-1.5 rounded-full transition-opacity hover:opacity-80"
      aria-label={`${p.name}'s ordering rules: ${p.needs_approval ? "you approve each order" : "orders go straight to Golden Cement"}${limit ? `, ${limit}` : ", no limit"}. Change`}>
      {body}
    </button>
  );
}

/** Everything an owner can do to one person, in one menu. */
export function PersonMenu({ team, p, onOpen, size = "icon-sm" }: { team: Team; p: Person; onOpen?: () => void; size?: "icon-sm" | "icon" }) {
  const { ask } = useTeamActions();
  const self = p.user_id === team.me;
  const owner = team.access === "OWNER";
  const can = changeable(team, p);
  const items: Parameters<typeof Menu>[0]["items"] = [];
  if (onOpen && (owner || self)) items.push({ label: "View activity", icon: <Eye />, onSelect: onOpen });
  if (can && p.access !== "OWNER") items.push({ label: "Ordering rules…", icon: <SlidersHorizontal />, onSelect: () => ask("rules", [p]) });
  if (owner && (can || self)) items.push({ label: self ? "Change my name" : "Change name", icon: <Pencil />, onSelect: () => ask("rename", [p]) });
  if (can) {
    if (p.active) {
      items.push({ label: "Set a new password", icon: <KeyRound />, onSelect: () => ask("password", [p]) });
      items.push({ label: "Sign out everywhere", icon: <LogOut />, onSelect: () => ask("signout", [p]) });
    }
    if (p.access === "OWNER") items.push({ label: "Make retailer instead", icon: <UserRoundCheck />, onSelect: () => ask("demote", [p]) });
    items.push("separator");
    items.push(p.active
      ? { label: "Suspend…", icon: <PauseCircle />, onSelect: () => ask("suspend", [p]) }
      : { label: "Resume", icon: <PlayCircle />, onSelect: () => ask("resume", [p]) });
    items.push({ label: "Delete…", icon: <Trash2 />, danger: true, onSelect: () => ask("delete", [p]) });
  }
  if (!items.length) return null;
  return <Menu trigger={<Button size={size} variant="ghost" aria-label={`Actions for ${p.name}`}><MoreHorizontal /></Button>} items={items} />;
}

/** This month against their limit: a thin bar that turns amber near it and red at it. */
export function LimitMeter({ p, className }: { p: Person; className?: string }) {
  const use = limitUse(p);
  if (use == null) return null;
  const used = p.limit_unit === "GHS" ? compactMoney(p.value_month) : trimNumber(p.tonnes_month);
  const limit = p.limit_unit === "GHS" ? compactMoney(p.monthly_limit ?? 0) : `${trimNumber(p.monthly_limit)} t`;
  return (
    <div className={cn("grid gap-1", className)}>
      <div className="flex justify-between text-[11.5px]"><span className="text-muted">Monthly limit</span><span className="tabular text-fg">{used} of {limit}</span></div>
      <div className="h-1.5 overflow-hidden rounded-full bg-surface-3" role="meter" aria-valuemin={0} aria-valuemax={100} aria-valuenow={Math.min(100, use)} aria-label={`${use}% of the monthly limit used`}>
        <div className={cn("h-full rounded-full transition-[width]", use >= 100 ? "bg-bad" : use >= 80 ? "bg-warn" : "bg-accent")} style={{ width: `${Math.max(3, Math.min(100, use))}%` }} />
      </div>
    </div>
  );
}

const ignoreClick = (e: React.MouseEvent) => !!(e.target as HTMLElement).closest("button,a,input,label,[role=menuitem]");

/** One retailer as a card: who, how their orders go, what waits for you, their month and where they are. */
export function MemberCard({ team, p, selected, onSelect, onOpen, onWaiting }: {
  team: Team; p: Person; selected: boolean; onSelect?: (on: boolean) => void; onOpen?: () => void; onWaiting?: () => void;
}) {
  const { ask } = useTeamActions();
  return (
    <article onClick={(e) => { if (onOpen && !ignoreClick(e)) onOpen(); }}
      className={cn("group relative flex min-w-0 flex-col rounded-2xl border bg-surface p-4 shadow-[0_1px_2px_rgba(11,27,51,.05)] transition duration-200",
        onOpen && "cursor-pointer hover:-translate-y-0.5 hover:border-border-strong hover:shadow-pop",
        selected ? "border-accent ring-2 ring-[var(--glow)]" : "border-border", p.status === "SUSPENDED" && "bg-surface-2/50")}>
      <div className="flex items-start gap-3">
        <Avatar p={p} />
        <div className="min-w-0 flex-1 pt-0.5">
          {onOpen ? (
            <button type="button" onClick={onOpen} className="block max-w-full truncate text-left text-[15px] font-semibold text-ink hover:text-accent">{p.name}</button>
          ) : <p className="truncate text-[15px] font-semibold text-ink">{p.name}</p>}
          <p className="truncate text-[12.5px] text-muted">{p.email}</p>
        </div>
        {onSelect ? (
          <label className={cn("grid size-8 cursor-pointer place-items-center rounded-lg transition-opacity hover:bg-surface-3", !selected && "opacity-60 group-hover:opacity-100 [@media(hover:none)]:opacity-100")}>
            <input type="checkbox" checked={selected} onChange={(e) => onSelect(e.target.checked)} aria-label={`Select ${p.name}`} className="size-4 accent-[var(--accent)]" />
          </label>
        ) : null}
        <PersonMenu team={team} p={p} onOpen={onOpen} />
      </div>
      <div className="mt-3 flex flex-wrap items-center gap-1.5"><RulesPill team={team} p={p} /><Chips team={team} p={p} /></div>
      {p.pending > 0 && onWaiting ? (
        <button type="button" onClick={onWaiting}
          className="mt-3 flex items-center gap-2 rounded-xl border border-warn/30 bg-warn-soft px-3 py-2 text-left text-[12.5px] font-semibold text-warn transition-colors hover:bg-warn-soft/70">
          <Clock3 className="size-4 shrink-0" />{p.pending} order{p.pending === 1 ? "" : "s"} waiting for your approval<ArrowRight className="ml-auto size-3.5" />
        </button>
      ) : null}
      <div className="mt-4 rounded-xl bg-surface-2/70 px-1 py-2">
        <dl className="grid grid-cols-3 divide-x divide-border text-center">
          <Figure label="Orders" value={String(p.orders_month)} />
          <Figure label="Tonnes" value={toNumber(p.tonnes_month) ? trimNumber(p.tonnes_month) : "—"} />
          <Figure label="Value" value={toNumber(p.value_month) ? compactMoney(p.value_month) : "—"} />
        </dl>
        <p className="mt-1 text-center text-[10.5px] uppercase tracking-wider text-faint">this month</p>
      </div>
      <LimitMeter p={p} className="mt-3 px-0.5" />
      <div className="mt-auto flex min-h-8 items-center justify-between gap-2 pt-3 text-[12.5px]">
        <Presence p={p} className="min-w-0" />
        {p.status === "INVITED" && changeable(team, p) ? (
          <Button size="sm" variant="soft" className="h-7 shrink-0 px-2.5 text-[12px]" onClick={() => ask("password", [p])}><KeyRound />New password</Button>
        ) : p.status === "SUSPENDED" && changeable(team, p) ? (
          <Button size="sm" variant="soft" className="h-7 shrink-0 px-2.5 text-[12px]" onClick={() => ask("resume", [p])}><PlayCircle />Resume</Button>
        ) : null}
      </div>
    </article>
  );
}

function Figure({ label, value }: { label: string; value: string }) {
  return (
    <div className="min-w-0 px-1.5">
      <dt className="truncate text-[11px] text-muted">{label}</dt>
      <dd className="truncate text-[15px] font-semibold tabular text-ink">{value}</dd>
    </div>
  );
}

/** The same retailer as one compact row, for owners with many retailers. */
export function MemberRow({ team, p, selected, onSelect, onOpen }: {
  team: Team; p: Person; selected: boolean; onSelect?: (on: boolean) => void; onOpen?: () => void;
}) {
  return (
    <li onClick={(e) => { if (onOpen && !ignoreClick(e)) onOpen(); }}
      className={cn("grid grid-cols-[auto_minmax(0,1fr)_auto] items-center gap-x-3 gap-y-2 px-4 py-3 transition-colors md:grid-cols-[auto_minmax(0,1.6fr)_minmax(0,1fr)_minmax(0,1.3fr)_88px_96px_auto]",
        onOpen && "cursor-pointer hover:bg-surface-2/70", selected && "bg-accent-soft/40")}>
      <div className="flex items-center gap-2">
        {onSelect ? <input type="checkbox" checked={selected} onChange={(e) => onSelect(e.target.checked)} aria-label={`Select ${p.name}`} className="size-4 accent-[var(--accent)]" /> : null}
        <Avatar p={p} />
      </div>
      <div className="min-w-0">
        <p className="flex min-w-0 items-center gap-1.5">
          {onOpen ? <button type="button" onClick={onOpen} className="truncate text-left font-semibold text-ink hover:text-accent">{p.name}</button>
            : <span className="truncate font-semibold text-ink">{p.name}</span>}
          {p.primary_owner ? <Tooltip content="Main owner"><Crown className="size-3.5 shrink-0 text-violet" aria-label="Main owner" /></Tooltip> : null}
          {p.user_id === team.me ? <span className="text-[12px] text-faint">(you)</span> : null}
        </p>
        <p className="truncate text-[12.5px] text-muted">{p.email}</p>
      </div>
      <div className="col-span-3 col-start-1 row-start-2 flex flex-wrap items-center gap-1.5 md:col-span-1 md:col-start-auto md:row-start-auto">
        <RulesPill team={team} p={p} />
        {p.pending ? <Badge tone="warn">{p.pending} waiting</Badge> : null}
        {p.status === "INVITED" ? <Badge tone="warn">Not signed in</Badge> : p.status === "SUSPENDED" ? <Badge tone="neutral">Suspended</Badge> : null}
      </div>
      <Presence p={p} className="col-span-3 col-start-1 row-start-3 text-[12.5px] md:col-span-1 md:col-start-auto md:row-start-auto" />
      <span className="hidden text-right text-[13px] tabular text-fg md:block">{trimNumber(p.tonnes_month)} <span className="text-faint">t</span></span>
      <span className="hidden text-right text-[13px] font-medium tabular text-fg md:block">{p.orders_month} <span className="font-normal text-faint">order{p.orders_month === 1 ? "" : "s"}</span></span>
      <div className="col-start-3 row-start-1 md:col-start-auto md:row-start-auto"><PersonMenu team={team} p={p} onOpen={onOpen} /></div>
    </li>
  );
}
