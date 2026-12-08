"use client";

import { Badge, Button, cn, compactMoney, date, dateTime, money, number, relative, Sheet, Skeleton, toNumber } from "@pms/ui";
import {
  ArrowRight, BadgeCheck, ChevronDown, Crown, Gauge, History, Hourglass, KeyRound, LogOut, Mail, PauseCircle, Pencil, PlayCircle,
  ReceiptText, ShieldCheck, Store, Trash2, Truck, TriangleAlert, UserPlus, UserRoundCheck, Wallet,
} from "lucide-react";
import Link from "next/link";
import * as React from "react";
import { HistoryFold } from "@/components/history-fold";
import { useApi } from "@/lib/api";
import { BILLING, TERMS, type BillingOverview } from "@/lib/retailer-billing";
import { statusOf, type RetailerStatus } from "@/lib/stock";
import { useTeamActions } from "./actions";
import { Avatar, Chips, LimitMeter, PersonMenu, Presence } from "./members";
import { ACCESS, changeable, firstName, limitLabel, trimNumber, type Access, type Detail, type Person, type Team } from "./model";

const NOTICE: Record<string, { label: string; tone: "warn" | "good" | "bad" }> = {
  NEW: { label: "Being checked", tone: "warn" }, CONFIRMED: { label: "Confirmed", tone: "good" }, NOT_FOUND: { label: "Not found", tone: "bad" },
};
/** Orders shown before "All their orders". */
const RECENT = 5;
/** History entries shown when it is first opened. */
const FIRST_HISTORY = 8;

/**
 * One retailer, opened from their card: who they are and this month at a glance, what needs the owner, their trade account,
 * their latest orders, and (folded away until asked for) everything changed about them.
 */
export function MemberSheet({ team, id, onClose }: { team: Team; id: string | null; onClose: () => void }) {
  const fromList = team.people.find((p) => p.user_id === id) ?? null;
  const detail = useApi<Detail>(id ? `/api/v1/portal/team/${id}` : null);
  const p = detail.data?.person ?? fromList;
  const retailer = !!p && p.access !== "OWNER";
  const billing = useApi<BillingOverview>(id && retailer && team.access === "OWNER" ? BILLING : null, { retailer: id ?? undefined });
  const { ask } = useTeamActions();
  const can = !!p && changeable(team, p);
  return (
    <Sheet open={!!id} onOpenChange={(o) => !o && onClose()} width="max-w-xl"
      title={p?.name ?? "Retailer"} subtitle={p ? <span className="flex items-center gap-1.5"><Mail className="size-3.5" />{p.email}</span> : null}
      actions={p ? <PersonMenu team={team} p={p} /> : null}>
      {!p ? <Skeleton className="h-60" /> : (
        <div className="grid grid-cols-[minmax(0,1fr)] gap-5">
          <Hero team={team} p={p} can={can} />

          {p.status === "SUSPENDED" ? (
            <Notice tone="neutral" icon={<PauseCircle />} title={`Suspended ${relative(p.suspended_at)}${p.suspended_by_name ? ` by ${p.suspended_by_name}` : ""}`}
              text={p.suspend_reason ? `“${p.suspend_reason}”` : "They can't sign in until they're resumed."}
              action={can ? <Button size="sm" variant="primary" onClick={() => ask("resume", [p])}><PlayCircle />Resume</Button> : null} />
          ) : p.status === "INVITED" ? (
            <Notice tone="warn" icon={<KeyRound />} title="Hasn't signed in yet"
              text={`Give ${firstName(p.name)} their email and password. Forgot it? Set a new one.`}
              action={can ? <Button size="sm" variant="primary" onClick={() => ask("password", [p])}><KeyRound />New password</Button> : null} />
          ) : null}

          {retailer ? <NeedsYou p={p} billing={billing.data} /> : null}

          {p.access === "OWNER" ? (
            <section className="flex items-start gap-3 rounded-2xl border border-border bg-surface p-4">
              <span className="rp-tile-icon is-violet"><Crown /></span>
              <div className="min-w-0 flex-1">
                <p className="text-[13.5px] font-semibold text-ink">Owner</p>
                <p className="text-[12.5px] text-muted">Runs the account with you: money, invoices, payments and retailers.</p>
                {p.primary_owner && p.user_id !== team.me ? <p className="mt-1.5 text-[12px] text-faint">The main owner can only be changed by Golden Cement's sales team.</p> : null}
              </div>
              {can ? <Button size="sm" onClick={() => ask("demote", [p])}><UserRoundCheck />Make retailer</Button> : null}
            </section>
          ) : team.access === "OWNER" ? <TradeAccount p={p} billing={billing.data} failed={!!billing.error} /> : null}

          <RecentOrders p={p} orders={detail.data?.orders} />

          {detail.data?.notices.length ? (
            <section>
              <div className="rp-section-head"><h3><ReceiptText />Payments they told us about</h3></div>
              <ul className="rp-list">
                {detail.data.notices.map((n) => (
                  <li key={n.id}>
                    <Link href={n.order_id ? `/portal/orders/${n.order_id}` : "/portal/wallet"} className="rp-row">
                      <span className="rp-row-icon"><ReceiptText /></span>
                      <span className="min-w-0 flex-1">
                        <span className="flex flex-wrap items-center gap-x-2 gap-y-1">{n.order_no ? <b className="font-mono text-[12.5px] font-medium text-fg">{n.order_no}</b> : <b className="text-[12.5px] font-medium text-fg">Wallet top-up</b>}
                          <Badge tone={NOTICE[n.status]?.tone ?? "neutral"}>{NOTICE[n.status]?.label ?? n.status}</Badge></span>
                        <small>{relative(n.created_at)}</small>
                      </span>
                      <span className="rp-row-total">{money(n.amount)}</span>
                      <ArrowRight className="rp-row-go" />
                    </Link>
                  </li>
                ))}
              </ul>
            </section>
          ) : null}

          <HistoryPanel key={p.user_id} history={detail.data?.history} />

          {can ? (
            <section className="rp-manage" aria-label="Manage">
              <p className="w-full text-[12px] font-medium uppercase tracking-[0.08em] text-faint">Manage {firstName(p.name)}'s sign-in</p>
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

/** Who they are, this month at a glance, and the monthly limit with the button that changes it. */
function Hero({ team, p, can }: { team: Team; p: Person; can: boolean }) {
  const { ask } = useTeamActions();
  const value = toNumber(p.value_month);
  const devices = p.sessions ? ` · signed in on ${number(p.sessions)} device${p.sessions === 1 ? "" : "s"}` : "";
  const limit = limitLabel(p, (v) => compactMoney(v));
  return (
    <section className="rp-hero">
      <div className="flex items-start gap-4">
        <Avatar p={p} size="lg" />
        <div className="min-w-0 flex-1">
          <div className="flex flex-wrap items-center gap-1.5">
            <span className={cn("rp-role", p.access === "OWNER" && "is-owner")}>{p.access === "OWNER" ? <Crown /> : <Store />}{ACCESS[p.access]?.label ?? "Retailer"}</span>
            <Chips team={team} p={p} />
          </div>
          {p.status === "ACTIVE" ? <Presence p={p} className="mt-2 text-[13px] text-fg" /> : null}
          <p className="mt-1 text-[12px] text-faint">
            Added {date(p.created_at)}{p.invited_by_name ? ` by ${p.invited_by_name}` : p.added_by_golden_cement ? " by Golden Cement" : ""}{devices}
          </p>
        </div>
      </div>

      <dl className="rp-month" aria-label="This month">
        <div><dt>Orders this month</dt><dd>{number(p.orders_month)}</dd>
          <small>{p.pending ? `${number(p.pending)} waiting for you` : `${number(p.orders_total)} in all`}</small></div>
        <div><dt>Tonnes</dt><dd>{toNumber(p.tonnes_month) ? `${trimNumber(p.tonnes_month)} t` : "—"}</dd><small>sent or approved</small></div>
        <div><dt>Value</dt><dd title={money(value)}>{value ? value >= 1_000_000 ? compactMoney(value) : money(value) : "—"}</dd>
          <small>{p.last_order_at ? `last order ${relative(p.last_order_at)}` : "no orders yet"}</small></div>
      </dl>

      {p.access !== "OWNER" ? (
        <div className="rp-limit">
          <span className="rp-tile-icon"><Gauge /></span>
          <div className="min-w-0 flex-1">
            {limit && p.monthly_limit != null ? <LimitMeter p={p} />
              : <><p className="text-[13px] font-semibold text-fg">No monthly limit</p><p className="text-[12px] text-muted">Up to your free stock. You approve each order.</p></>}
          </div>
          {can ? <Button size="sm" variant="ghost" className="shrink-0" onClick={() => ask("rules", [p])}>{limit ? "Change" : "Set a limit"}</Button> : null}
        </div>
      ) : null}
    </section>
  );
}

/** What is waiting on the owner for this retailer: orders to approve, payments to check, money overdue. */
function NeedsYou({ p, billing }: { p: Person; billing: BillingOverview | undefined }) {
  const who = encodeURIComponent(p.user_id);
  const checking = billing?.totals.pending ?? 0;
  const overdue = toNumber(billing?.totals.overdue ?? 0);
  const items = [
    p.pending ? { key: "orders", tone: "is-warn", icon: <Hourglass />, text: <><b>{number(p.pending)} order{p.pending === 1 ? "" : "s"}</b> waiting for your approval</>,
      go: "Review", href: `/portal/retailer-orders?retailer=${who}&view=WAITING` } : null,
    checking ? { key: "pay", tone: "is-accent", icon: <BadgeCheck />, text: <><b>{number(checking)} payment{checking === 1 ? "" : "s"}</b> to check</>,
      go: "Check", href: `/portal/retailer-billing?retailer=${who}&tab=payments` } : null,
    overdue > 0 ? { key: "late", tone: "is-bad", icon: <TriangleAlert />, text: <><b>{money(overdue)}</b> overdue</>,
      go: "See invoices", href: `/portal/retailer-billing?retailer=${who}&tab=invoices` } : null,
  ].filter((x): x is NonNullable<typeof x> => !!x);
  if (!items.length) return null;
  return (
    <section className="rp-alerts" aria-label="Needs you">
      {items.map((x) => (
        <Link key={x.key} href={x.href} className={cn("rp-alert", x.tone)}>
          {x.icon}<span className="min-w-0 flex-1">{x.text}</span>
          <span className="rp-alert-go">{x.go}<ArrowRight /></span>
        </Link>
      ))}
    </section>
  );
}

/** Their trade account with you: the terms, what they owe, what is late, and the way in to invoices and payments. */
function TradeAccount({ p, billing, failed }: { p: Person; billing: BillingOverview | undefined; failed: boolean }) {
  const href = `/portal/retailer-billing?retailer=${encodeURIComponent(p.user_id)}`;
  if (failed) {
    return <Link href={href} className="rp-account-link rounded-2xl border border-border">Trade account, invoices & payments<ArrowRight /></Link>;
  }
  if (!billing) return <Skeleton className="h-[150px] rounded-[18px]" />;
  const a = billing.accounts[0] ?? billing.account;
  const terms = a?.terms ?? billing.settings.default_terms;
  const owed = toNumber(a?.outstanding ?? billing.totals.outstanding);
  const overdue = toNumber(billing.totals.overdue);
  const ahead = toNumber(a?.advance ?? billing.totals.advance);
  const limit = toNumber(a?.credit_limit ?? 0);
  const third = terms === "CREDIT"
    ? { label: "Credit left", value: limit ? money(Math.max(0, limit - owed)) : "No limit set", quiet: !limit, sub: limit ? `of ${money(limit)}` : null }
    : { label: "Paid ahead", value: ahead ? money(ahead) : "Nothing", quiet: !ahead, sub: null };
  return (
    <section className="rp-account" aria-label="Trade account">
      <div className="rp-account-head">
        <span className="rp-tile-icon"><Wallet /></span>
        <div className="min-w-0 flex-[1_1_150px]">
          <p className="text-[13.5px] font-semibold text-ink">Trade account</p>
          {a?.account_no ? <p className="font-mono text-[11.5px] text-faint">{a.account_no}</p> : null}
        </div>
        {terms ? <span className="rp-terms" title={TERMS[terms].description}>{TERMS[terms].label}</span> : null}
      </div>
      <dl className="rp-account-figs">
        <div><dt>Owes you</dt><dd className={cn(!owed && "is-quiet")}>{owed ? money(owed) : "Nothing"}</dd></div>
        <div><dt>Overdue</dt><dd className={cn(overdue ? "is-bad" : "is-quiet")}>{overdue ? money(overdue) : "Nothing"}</dd></div>
        <div><dt>{third.label}</dt><dd className={cn(third.quiet && "is-quiet")}>{third.value}</dd>{third.sub ? <small>{third.sub}</small> : null}</div>
      </dl>
      <Link href={href} className="rp-account-link">Invoices, payments & statement<ArrowRight /></Link>
    </section>
  );
}

/** Their latest orders, newest first, each a way into the order. */
function RecentOrders({ p, orders }: { p: Person; orders: Detail["orders"] | undefined }) {
  const total = Math.max(p.orders_total, orders?.length ?? 0);
  return (
    <section>
      <div className="rp-section-head">
        <h3><Truck />Recent orders</h3>
        {total ? <Link href={`/portal/retailer-orders?retailer=${encodeURIComponent(p.user_id)}`} className="rp-more">All {number(total)}<ArrowRight /></Link> : null}
      </div>
      {!orders ? <Skeleton className="h-40 rounded-2xl" /> : !orders.length ? <Empty text={`${firstName(p.name)} hasn't placed an order yet.`} /> : (
        <ul className="rp-list">
          {orders.slice(0, RECENT).map((o) => {
            const s = statusOf(o.status as RetailerStatus, o.handover, true);
            return (
              <li key={o.id}>
                <Link href={`/portal/retailer-orders/${o.id}`} className="rp-row">
                  <span className="rp-row-icon">{o.handover === "DELIVER" ? <Truck /> : <Store />}</span>
                  <span className="min-w-0 flex-1">
                    <span className="flex flex-wrap items-center gap-x-2 gap-y-1"><b className="font-mono text-[12.5px] font-medium text-fg">{o.order_no}</b><Badge tone={s.tone}>{s.label}</Badge></span>
                    <small>{trimNumber(o.tonnes)} t · {o.handover === "DELIVER" ? "Delivery" : "Collect"} · {relative(o.created_at)}</small>
                  </span>
                  <span className="rp-row-total">{money(o.total)}</span>
                  <ArrowRight className="rp-row-go" />
                </Link>
              </li>
            );
          })}
        </ul>
      )}
    </section>
  );
}

type Entry = Detail["history"][number];

/** Everything changed about them, folded away until the owner opens it; the same change made again and again reads once. */
function HistoryPanel({ history }: { history: Entry[] | undefined }) {
  const [all, setAll] = React.useState(false);
  const groups = React.useMemo(() => group(history ?? []), [history]);
  const shown = all ? groups : groups.slice(0, FIRST_HISTORY);
  if (!history) return <Skeleton className="h-[60px] rounded-2xl" />;
  return (
    <HistoryFold title="History" noun="change" count={history.length} latest={groups[0] ? { text: groups[0].text, at: groups[0].last } : null}>
      <ol className="relative grid gap-3.5 border-l border-border pl-5">
        {shown.map((g, i) => (
          <li key={i} className="relative">
            <span className={cn("absolute -left-[29px] top-0 grid size-[18px] place-items-center rounded-full border border-border bg-surface text-faint [&_svg]:size-3", g.tone)}>{g.icon}</span>
            <p className="text-[13px] text-fg">{g.text}{g.count > 1 ? <span className="rp-times">{number(g.count)} times</span> : null}</p>
            {g.reason ? <p className="text-[12.5px] text-muted">“{g.reason}”</p> : null}
            <p className="text-[11.5px] text-faint" title={dateTime(g.last)}>
              {g.actor ? `${g.actor} · ` : ""}{g.count > 1 ? `latest ${relative(g.last)}, first ${relative(g.first)}` : relative(g.last)}
            </p>
          </li>
        ))}
      </ol>
      {groups.length > FIRST_HISTORY ? (
        <button type="button" className="rp-more mt-3.5" onClick={() => setAll((a) => !a)}>
          {all ? "Show fewer" : `Show ${number(groups.length - FIRST_HISTORY)} more`}<ChevronDown className={cn("transition-transform", all && "rotate-180")} />
        </button>
      ) : null}
    </HistoryFold>
  );
}

/** Folds runs of the same change by the same person (a password set five times in a row) into one line. */
function group(history: Entry[]) {
  const out: { text: string; icon: React.ReactNode; tone?: string; reason: string | null; actor: string | null; count: number; last: string; first: string }[] = [];
  for (const h of history) {
    const e = describe(h);
    const prev = out[out.length - 1];
    if (prev && prev.text === e.text && prev.actor === h.actor_name && prev.reason === h.reason) { prev.count += 1; prev.first = h.at; continue; }
    out.push({ ...e, reason: h.reason, actor: h.actor_name, count: 1, last: h.at, first: h.at });
  }
  return out;
}

function describe(h: Entry): { text: string; icon: React.ReactNode; tone?: string } {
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

function limitOf(h: Entry) {
  if (!h.monthly_limit || !h.limit_unit) return null;
  return h.limit_unit === "GHS" ? `${compactMoney(h.monthly_limit)} a month` : `${trimNumber(h.monthly_limit)} t a month`;
}

function rulesLimit(h: Entry) {
  const l = limitOf(h);
  return l ? `, limit ${l}` : "";
}

function Notice({ tone, icon, title, text, action }: { tone: "warn" | "neutral"; icon: React.ReactNode; title: string; text: string; action: React.ReactNode }) {
  return (
    <div className={cn("flex flex-wrap items-center gap-3 rounded-2xl border p-3.5 [&>svg]:size-5", tone === "warn" ? "border-warn/30 bg-warn-soft text-warn" : "border-border bg-surface-2 text-muted")}>
      {icon}
      <div className="min-w-0 flex-1"><p className="text-[13px] font-semibold text-ink">{title}</p><p className="text-[12.5px] text-muted">{text}</p></div>
      {action}
    </div>
  );
}

function Empty({ text }: { text: string }) {
  return <p className="rounded-2xl border border-dashed border-border px-3 py-5 text-center text-[12.5px] text-muted">{text}</p>;
}
