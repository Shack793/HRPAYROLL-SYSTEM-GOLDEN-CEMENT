"use client";

import { Badge, Button, cn, compactMoney, dateTime, money, relative, Sheet, Skeleton, toNumber } from "@pms/ui";
import { ArrowRight, CheckCheck, Crown, Gauge, History, KeyRound, LogOut, Mail, PauseCircle, Pencil, PlayCircle, ReceiptText, ShieldCheck, Trash2, UserPlus, UserRoundCheck } from "lucide-react";
import Link from "next/link";
import * as React from "react";
import { OrderBadge } from "@/components/sales/bits";
import { useApi } from "@/lib/api";
import { statusOf, type RetailerStatus } from "@/lib/stock";
import { useTeamActions } from "./actions";
import { Avatar, Chips, LimitMeter, PersonMenu, Presence } from "./members";
import { ACCESS, changeable, firstName, limitLabel, trimNumber, type Access, type Detail, type Team } from "./model";

const NOTICE: Record<string, { label: string; tone: "warn" | "good" | "bad" }> = {
  NEW: { label: "Being checked", tone: "warn" }, CONFIRMED: { label: "Confirmed", tone: "good" }, NOT_FOUND: { label: "Not found", tone: "bad" },
};

/** One retailer, opened from their card: their ordering rules, this month, their orders, and everything changed about them. */
export function MemberSheet({ team, id, onClose }: { team: Team; id: string | null; onClose: () => void }) {
  const fromList = team.people.find((p) => p.user_id === id) ?? null;
  const detail = useApi<Detail>(id ? `/api/v1/portal/team/${id}` : null);
  const p = detail.data?.person ?? fromList;
  const { ask } = useTeamActions();
  const can = !!p && changeable(team, p);
  return (
    <Sheet open={!!id} onOpenChange={(o) => !o && onClose()} width="max-w-xl"
      title={p?.name ?? "Retailer"} subtitle={p ? <span className="flex items-center gap-1.5"><Mail className="size-3.5" />{p.email}</span> : null}
      actions={p ? <PersonMenu team={team} p={p} /> : null}>
      {!p ? <Skeleton className="h-60" /> : (
        <div className="grid gap-6">
          <section className="flex items-start gap-4">
            <Avatar p={p} size="lg" />
            <div className="min-w-0 flex-1">
              <div className="flex flex-wrap items-center gap-1.5"><Chips team={team} p={p} /></div>
              {p.status === "ACTIVE" ? <Presence p={p} className="mt-1.5 text-[13px]" /> : null}
              <p className="mt-1 text-[12.5px] text-faint">
                Added {relative(p.created_at)}{p.invited_by_name ? ` by ${p.invited_by_name}` : p.added_by_golden_cement ? " by Golden Cement" : ""}
                {p.sessions ? ` · signed in on ${p.sessions} device${p.sessions === 1 ? "" : "s"}` : ""}
              </p>
            </div>
          </section>

          {p.status === "SUSPENDED" ? (
            <Notice tone="neutral" icon={<PauseCircle />} title={`Suspended ${relative(p.suspended_at)}${p.suspended_by_name ? ` by ${p.suspended_by_name}` : ""}`}
              text={p.suspend_reason ? `“${p.suspend_reason}”` : "They can't sign in until they're resumed."}
              action={can ? <Button size="sm" variant="primary" onClick={() => ask("resume", [p])}><PlayCircle />Resume</Button> : null} />
          ) : p.status === "INVITED" ? (
            <Notice tone="warn" icon={<KeyRound />} title="Hasn't signed in yet"
              text={`Give ${firstName(p.name)} their email and password. Forgot it? Set a new one.`}
              action={can ? <Button size="sm" variant="primary" onClick={() => ask("password", [p])}><KeyRound />New password</Button> : null} />
          ) : null}

          {p.access === "OWNER" ? (
            <section className="flex items-start gap-2.5 rounded-xl border border-border p-3">
              <Crown className="mt-0.5 size-4 text-violet" />
              <div className="min-w-0 flex-1">
                <p className="text-[13px] font-semibold text-fg">Owner</p>
                <p className="text-[12.5px] text-muted">Runs the account with you: money, invoices, payments and retailers.</p>
                {p.primary_owner && p.user_id !== team.me ? <p className="mt-1.5 text-[12px] text-faint">The main owner can only be changed by Golden Cement's sales team.</p> : null}
              </div>
              {can ? <Button size="sm" onClick={() => ask("demote", [p])}><UserRoundCheck />Make retailer</Button> : null}
            </section>
          ) : (
            <section>
              <div className="mb-2 flex items-center justify-between">
                <h3 className="text-[13px] font-semibold text-ink">Their orders</h3>
                {can ? <Button size="sm" variant="ghost" onClick={() => ask("rules", [p])}><Gauge />Change limit</Button> : null}
              </div>
              <div className="grid gap-2 sm:grid-cols-2">
                <div className="flex items-start gap-2.5 rounded-xl border border-border p-3">
                  <CheckCheck className="mt-0.5 size-4 shrink-0 text-accent" />
                  <div className="min-w-0"><p className="text-[13px] font-semibold text-fg">You approve each order</p>
                    <p className="text-[12px] text-muted">The bags come from your store.</p></div>
                </div>
                <div className="flex items-start gap-2.5 rounded-xl border border-border p-3">
                  <Gauge className="mt-0.5 size-4 shrink-0 text-faint" />
                  <div className="min-w-0 flex-1"><p className="text-[13px] font-semibold text-fg">{limitLabel(p, (v) => compactMoney(v)) ?? "No monthly limit"}</p>
                    {p.monthly_limit != null ? <LimitMeter p={p} className="mt-1.5" /> : <p className="text-[12px] text-muted">They can order up to your free stock.</p>}</div>
                </div>
              </div>
            </section>
          )}

          {p.access !== "OWNER" ? <Button asChild><Link href={`/portal/retailer-billing?retailer=${encodeURIComponent(p.user_id)}`}>Trade account, invoices & payments<ArrowRight /></Link></Button> : null}
          <section>
            <h3 className="mb-2 text-[13px] font-semibold text-ink">This month</h3>
            <dl className="grid grid-cols-3 gap-2">
              <Tile label="Orders" value={String(p.orders_month)} sub={p.pending ? `${p.pending} waiting for you` : `${p.orders_total} in all`} />
              <Tile label="Tonnes" value={toNumber(p.tonnes_month) ? `${trimNumber(p.tonnes_month)} t` : "—"} sub="sent or approved" />
              <Tile label="Value" value={toNumber(p.value_month) ? compactMoney(p.value_month) : "—"} sub={toNumber(p.value_month) ? money(p.value_month) : "No orders yet"} />
            </dl>
          </section>

          <section>
            <div className="mb-2 flex items-center justify-between">
              <h3 className="text-[13px] font-semibold text-ink">Their orders</h3>
              {p.orders_total || p.pending ? <Link href={`/portal/retailer-orders?mode=list&retailer=${p.user_id}`} className="text-[12.5px] font-semibold text-accent hover:underline">All their orders →</Link> : null}
            </div>
            {!detail.data ? <Skeleton className="h-24" /> : !detail.data.orders.length ? <Empty text={`${firstName(p.name)} hasn't placed an order yet.`} /> : (
              <ul className="divide-y divide-border overflow-hidden rounded-xl border border-border">
                {detail.data.orders.map((o) => (
                  <li key={o.id}>
                    <Link href={`/portal/retailer-orders/${o.id}`} className="flex items-center gap-3 px-3 py-2.5 text-[13px] hover:bg-surface-2">
                      <span className="font-mono text-[12.5px] text-fg">{o.order_no}</span>
                      <Badge tone={statusOf(o.status as RetailerStatus, o.handover, true).tone}>{statusOf(o.status as RetailerStatus, o.handover, true).label}</Badge>
                      <span className="ml-auto text-[12.5px] tabular text-muted">{trimNumber(o.tonnes)} t</span>
                      <span className="font-medium tabular text-fg">{money(o.total)}</span>
                      <span className="hidden w-20 text-right text-[12px] text-faint sm:block">{relative(o.created_at)}</span>
                      <ArrowRight className="size-3.5 text-faint" />
                    </Link>
                  </li>
                ))}
              </ul>
            )}
          </section>

          {detail.data?.notices.length ? (
            <section>
              <h3 className="mb-2 text-[13px] font-semibold text-ink">Payments they told us about</h3>
              <ul className="divide-y divide-border overflow-hidden rounded-xl border border-border">
                {detail.data.notices.map((n) => (
                  <li key={n.id}>
                    <Link href={`/portal/orders/${n.order_id}`} className="flex items-center gap-3 px-3 py-2.5 text-[13px] hover:bg-surface-2">
                      <ReceiptText className="size-4 text-faint" />
                      <span className="font-mono text-[12.5px] text-fg">{n.order_no}</span>
                      <Badge tone={NOTICE[n.status]?.tone ?? "neutral"}>{NOTICE[n.status]?.label ?? n.status}</Badge>
                      <span className="ml-auto font-medium tabular text-fg">{money(n.amount)}</span>
                      <span className="hidden w-20 text-right text-[12px] text-faint sm:block">{relative(n.created_at)}</span>
                    </Link>
                  </li>
                ))}
              </ul>
            </section>
          ) : null}

          <section>
            <h3 className="mb-2 flex items-center gap-1.5 text-[13px] font-semibold text-ink"><History className="size-4 text-faint" />History</h3>
            {!detail.data ? <Skeleton className="h-20" /> : !detail.data.history.length ? <Empty text="No changes recorded yet." /> : (
              <ol className="relative grid gap-3 border-l border-border pl-5">
                {detail.data.history.map((h, i) => {
                  const e = describe(h);
                  return (
                    <li key={i} className="relative">
                      <span className={cn("absolute -left-[29px] top-0 grid size-[18px] place-items-center rounded-full border border-border bg-surface text-faint [&_svg]:size-3", e.tone)}>{e.icon}</span>
                      <p className="text-[13px] text-fg">{e.text}</p>
                      {h.reason ? <p className="text-[12.5px] text-muted">“{h.reason}”</p> : null}
                      <p className="text-[11.5px] text-faint" title={dateTime(h.at)}>{h.actor_name ? `${h.actor_name} · ` : ""}{relative(h.at)}</p>
                    </li>
                  );
                })}
              </ol>
            )}
          </section>

          {can ? (
            <section className="flex flex-wrap gap-2 border-t border-border pt-4">
              <Button size="sm" onClick={() => ask("rename", [p])}><Pencil />Change name</Button>
              {p.active ? <Button size="sm" onClick={() => ask("password", [p])}><KeyRound />New password</Button> : null}
              {p.active ? <Button size="sm" onClick={() => ask("signout", [p])}><LogOut />Sign out everywhere</Button> : null}
              {p.active ? <Button size="sm" onClick={() => ask("suspend", [p])}><PauseCircle />Suspend</Button>
                : <Button size="sm" onClick={() => ask("resume", [p])}><PlayCircle />Resume</Button>}
              <Button size="sm" variant="ghost" className="text-bad hover:text-bad" onClick={() => ask("delete", [p])}><Trash2 />Delete</Button>
            </section>
          ) : null}
        </div>
      )}
    </Sheet>
  );
}

function describe(h: Detail["history"][number]): { text: string; icon: React.ReactNode; tone?: string } {
  const label = (a: string | null) => (a && ACCESS[a as Access]?.label) ?? a ?? "";
  switch (h.action) {
    case "sales.team_invited": return { text: `Added as ${label(h.after_access)}${rulesLimit(h)}`, icon: <UserPlus />, tone: "text-good" };
    case "sales.team_rules": return { text: limitOf(h) ? `Monthly limit set to ${limitOf(h)}` : "Monthly limit removed", icon: <Gauge /> };
    case "sales.team_access": return h.after_access === "OWNER"
      ? { text: `Made an owner (was ${label(h.before_access)})`, icon: <Crown />, tone: "text-violet" }
      : h.after_access === "BUYER" && h.before_access === "OWNER" ? { text: "Made a retailer (was an owner)", icon: <UserRoundCheck /> }
      : { text: `Access changed from ${label(h.before_access)} to ${label(h.after_access)}`, icon: <ShieldCheck /> };
    case "sales.team_suspended": case "sales.team_removed": return { text: "Suspended", icon: <PauseCircle />, tone: "text-warn" };
    case "sales.team_resumed": case "sales.team_restored": return { text: "Resumed", icon: <PlayCircle />, tone: "text-good" };
    case "sales.team_password_set": return { text: "Given a new password", icon: <KeyRound /> };
    case "sales.team_signed_out": return { text: "Signed out everywhere", icon: <LogOut /> };
    case "sales.team_renamed": return { text: `Name changed to ${h.name ?? "—"}`, icon: <Pencil /> };
    default: return { text: h.action.replace("sales.team_", "").replace(/_/g, " "), icon: <History /> };
  }
}

function limitOf(h: Detail["history"][number]) {
  if (!h.monthly_limit || !h.limit_unit) return null;
  return h.limit_unit === "GHS" ? `${compactMoney(h.monthly_limit)} a month` : `${trimNumber(h.monthly_limit)} t a month`;
}

function rulesLimit(h: Detail["history"][number]) {
  const l = limitOf(h);
  return l ? `, limit ${l}` : "";
}

function Tile({ label, value, sub }: { label: string; value: string; sub: string }) {
  return (
    <div className="min-w-0 rounded-xl border border-border bg-surface p-3">
      <dt className="truncate text-[11.5px] text-muted">{label}</dt>
      <dd className="mt-0.5 truncate text-[18px] font-semibold tabular text-ink">{value}</dd>
      <dd className="truncate text-[11.5px] text-faint">{sub}</dd>
    </div>
  );
}

function Notice({ tone, icon, title, text, action }: { tone: "warn" | "neutral"; icon: React.ReactNode; title: string; text: string; action: React.ReactNode }) {
  return (
    <div className={cn("flex flex-wrap items-center gap-3 rounded-xl border p-3 [&>svg]:size-5", tone === "warn" ? "border-warn/30 bg-warn-soft text-warn" : "border-border bg-surface-2 text-muted")}>
      {icon}
      <div className="min-w-0 flex-1"><p className="text-[13px] font-semibold text-ink">{title}</p><p className="text-[12.5px] text-muted">{text}</p></div>
      {action}
    </div>
  );
}

function Empty({ text }: { text: string }) {
  return <p className="rounded-xl border border-dashed border-border px-3 py-4 text-center text-[12.5px] text-muted">{text}</p>;
}
