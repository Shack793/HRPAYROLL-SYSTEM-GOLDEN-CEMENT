"use client";

import { Badge, Button, cn, compactMoney, LiveDot, Menu, relative, toNumber, Tooltip } from "@pms/ui";
import { Check, ChevronDown, Crown, Eye, KeyRound, LogOut, MoreHorizontal, PauseCircle, Pencil, PlayCircle, Trash2, UserRoundCheck } from "lucide-react";
import * as React from "react";
import { useTeamActions } from "./actions";
import { ACCESS, CAN, changeable, firstName, initials, LEVELS, tint, type Access, type Person, type Team } from "./model";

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

/** Their access: a menu of the four levels for an owner who may change them, a plain badge for everyone else. */
export function AccessPill({ team, p, size = "sm" }: { team: Team; p: Person; size?: "sm" | "md" }) {
  const { setAccess } = useTeamActions();
  const m = ACCESS[p.access];
  const look = cn("inline-flex items-center gap-1.5 rounded-full border font-medium", size === "md" ? "h-8 px-3 text-[13px]" : "h-6 px-2.5 text-[12px]",
    p.access === "OWNER" ? "border-violet/30 bg-violet-soft text-violet" : "border-border bg-surface-2 text-fg");
  if (!changeable(team, p)) return <span className={look}><m.icon className="size-3.5" />{m.label}</span>;
  return (
    <Menu align="start" trigger={
      <button type="button" className={cn(look, "transition-colors hover:border-border-strong")} aria-label={`${p.name} is ${m.label}. Change access`}>
        <m.icon className="size-3.5" />{m.label}<ChevronDown className="size-3 opacity-60" />
      </button>
    } items={LEVELS.map((a: Access) => ({
      icon: React.createElement(ACCESS[a].icon),
      label: (
        <span className="flex w-60 items-start gap-2">
          <span className="min-w-0 flex-1"><span className="block font-medium">{ACCESS[a].label}</span><span className="block whitespace-normal text-[11.5px] leading-snug text-muted">{ACCESS[a].what}</span></span>
          {a === p.access ? <Check className="mt-0.5 text-accent" /> : null}
        </span>
      ),
      onSelect: () => setAccess([p], a),
    }))} />
  );
}

/** Everything an owner can do to one person, in one menu. */
export function PersonMenu({ team, p, onOpen, size = "icon-sm" }: { team: Team; p: Person; onOpen?: () => void; size?: "icon-sm" | "icon" }) {
  const { ask, setAccess } = useTeamActions();
  const self = p.user_id === team.me;
  const owner = team.access === "OWNER";
  const can = changeable(team, p);
  const items: Parameters<typeof Menu>[0]["items"] = [];
  if (onOpen && (owner || self)) items.push({ label: "View activity", icon: <Eye />, onSelect: onOpen });
  if (owner && (can || self)) items.push({ label: self ? "Change my name" : "Change name", icon: <Pencil />, onSelect: () => ask("rename", [p]) });
  if (can) {
    if (p.active) {
      items.push({ label: "Set a new password", icon: <KeyRound />, onSelect: () => ask("password", [p]) });
      items.push({ label: "Sign out everywhere", icon: <LogOut />, onSelect: () => ask("signout", [p]) });
    }
    if (p.access !== "OWNER") items.push({ label: "Make owner", icon: <Crown />, onSelect: () => setAccess([p], "OWNER") });
    else items.push({ label: "Make retailer instead", icon: <UserRoundCheck />, onSelect: () => setAccess([p], "BUYER") });
    items.push("separator");
    items.push(p.active
      ? { label: "Suspend…", icon: <PauseCircle />, onSelect: () => ask("suspend", [p]) }
      : { label: "Resume", icon: <PlayCircle />, onSelect: () => ask("resume", [p]) });
    items.push({ label: "Delete…", icon: <Trash2 />, danger: true, onSelect: () => ask("delete", [p]) });
  }
  if (!items.length) return null;
  return <Menu trigger={<Button size={size} variant="ghost" aria-label={`Actions for ${p.name}`}><MoreHorizontal /></Button>} items={items} />;
}

const ignoreClick = (e: React.MouseEvent) => !!(e.target as HTMLElement).closest("button,a,input,label,[role=menuitem]");

/** One person as a card: who, what they may do, where they are and their last 30 days. */
export function MemberCard({ team, p, selected, onSelect, onOpen }: {
  team: Team; p: Person; selected: boolean; onSelect?: (on: boolean) => void; onOpen?: () => void;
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
      <div className="mt-3 flex flex-wrap items-center gap-1.5"><AccessPill team={team} p={p} /><Chips team={team} p={p} /></div>
      <div className="mt-4 rounded-xl bg-surface-2/70 px-1 py-2">
        <dl className="grid grid-cols-3 divide-x divide-border text-center">
          <Figure label="Orders" value={String(p.orders_30d)} />
          <Figure label="Value" value={toNumber(p.value_30d) ? compactMoney(p.value_30d) : "—"} />
          <Figure label="Payments told" value={String(p.notices_30d)} />
        </dl>
        <p className="mt-1 text-center text-[10.5px] uppercase tracking-wider text-faint">last 30 days</p>
      </div>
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

/** The same person as one compact row, for owners with a bigger team. */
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
        <AccessPill team={team} p={p} />
        {p.status === "INVITED" ? <Badge tone="warn">Waiting</Badge> : p.status === "SUSPENDED" ? <Badge tone="neutral">Suspended</Badge> : null}
      </div>
      <Presence p={p} className="col-span-3 col-start-1 row-start-3 text-[12.5px] md:col-span-1 md:col-start-auto md:row-start-auto" />
      <span className="hidden text-right text-[13px] tabular text-fg md:block">{p.orders_30d} <span className="text-faint">orders</span></span>
      <span className="hidden text-right text-[13px] font-medium tabular text-fg md:block">{toNumber(p.value_30d) ? compactMoney(p.value_30d) : "—"}</span>
      <div className="col-start-3 row-start-1 md:col-start-auto md:row-start-auto"><PersonMenu team={team} p={p} onOpen={onOpen} /></div>
    </li>
  );
}

/** Who can do what, straight from the server's rules; a column header filters the team to that level. */
export function AccessTable({ people, active, onPick }: { people: Person[]; active: string; onPick: (a: Access | "ALL") => void }) {
  const count = (a: Access) => people.filter((p) => p.access === a).length;
  return (
    <>
    {/* Phones: one block per level, what it allows underneath. */}
    <div className="grid gap-2 sm:hidden">
      {LEVELS.map((a) => {
        const m = ACCESS[a];
        const on = active === a;
        return (
          <button key={a} type="button" onClick={() => onPick(on ? "ALL" : a)} aria-pressed={on}
            className={cn("rounded-xl border p-3 text-left transition-colors", on ? "border-accent bg-accent-soft/50" : "border-border")}>
            <span className="flex items-center gap-2">
              <m.icon className={cn("size-4", on ? "text-accent" : "text-faint")} />
              <span className="text-[13.5px] font-semibold text-fg">{m.label}</span>
              <span className="ml-auto text-[12px] tabular text-muted">{count(a)} {count(a) === 1 ? "person" : "people"}</span>
            </span>
            <span className="mt-2 flex flex-wrap gap-1">
              {CAN.filter((r) => r.who.includes(a)).map((r) => (
                <span key={r.what} className="inline-flex items-center gap-1 rounded-full bg-surface-2 px-2 py-0.5 text-[11.5px] text-fg"><Check className="size-3 text-good" />{r.what}</span>
              ))}
            </span>
          </button>
        );
      })}
    </div>
    <div className="hidden overflow-x-auto sm:block">
      <table className="w-full min-w-[560px] border-separate border-spacing-0 text-[13px]">
        <caption className="sr-only">What each level may do</caption>
        <thead>
          <tr>
            <th scope="col" className="w-[40%] pb-2 text-left text-[12px] font-medium text-muted">They can…</th>
            {LEVELS.map((a) => {
              const m = ACCESS[a];
              const on = active === a;
              return (
                <th key={a} scope="col" className="pb-2">
                  <button type="button" onClick={() => onPick(on ? "ALL" : a)} aria-pressed={on}
                    className={cn("mx-auto flex flex-col items-center gap-0.5 rounded-xl px-2.5 py-1.5 transition-colors", on ? "bg-accent-soft text-accent-ink" : "text-fg hover:bg-surface-2")}>
                    <m.icon className={cn("size-4", on ? "text-accent" : "text-faint")} />
                    <span className="text-[12.5px] font-semibold">{m.label}</span>
                    <span className="text-[11px] font-normal tabular text-muted">{count(a)} {count(a) === 1 ? "person" : "people"}</span>
                  </button>
                </th>
              );
            })}
          </tr>
        </thead>
        <tbody>
          {CAN.map((row) => (
            <tr key={row.what} className="[&>*]:border-t [&>*]:border-border">
              <th scope="row" className="py-2 pr-3 text-left font-normal text-fg">{row.what}</th>
              {LEVELS.map((a) => (
                <td key={a} className={cn("py-2 text-center", active === a && "bg-accent-soft/40")}>
                  {row.who.includes(a) ? <Check className="mx-auto size-4 text-good" aria-label="Yes" /> : <span className="text-faint" aria-label="No">–</span>}
                </td>
              ))}
            </tr>
          ))}
        </tbody>
      </table>
    </div>
    </>
  );
}
