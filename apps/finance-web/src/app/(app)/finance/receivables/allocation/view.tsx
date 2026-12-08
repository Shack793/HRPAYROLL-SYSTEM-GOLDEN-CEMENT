"use client";

import { Badge, Button, Card, cn, compactMoney, EmptyState, money, PageHeader, Segmented, Skeleton, StatCard, StatGrid, toNumber, number } from "@pms/ui";
import { HandCoins, ListChecks, MoonStar, X } from "lucide-react";
import { parseAsString, parseAsStringLiteral, useQueryState } from "nuqs";
import * as React from "react";
import { AllocationLog } from "@/components/allocation/log";
import { SettleAll } from "@/components/allocation/settle-all";
import { UnclaimedMoney } from "@/components/allocation/unclaimed";
import { Workbench } from "@/components/allocation/workbench";
import { CustomerPicker, type PickedCustomer } from "@/components/customer-picker";
import { SearchBox, today } from "@/components/toolbar";
import { api, useAction, useApi } from "@/lib/api";
import { useCan } from "@/lib/me";

type Reason = { kind: string; tone: "good" | "bad" | "warn" | "violet" | "neutral" | "accent"; text: string; amount: string | null };
type Row = {
  id: string; code: string; name: string; accountType: string; region: string | null; credit: string; held: string; available: string;
  openBalance: string; overdue: string; oldestOverdueDays: number; openInvoices: number; applies: string; closes: number; overdueCleared: string;
  creditDays: number; releases: { id: string; orderNo: string; total: string }[]; releasesValue: string;
  competing: { id: string; orderNo: string; total: string }[]; autoApply: boolean; reasons: Reason[]; score: number;
};
type Queue = {
  rows: Row[];
  summary: {
    waiting: string; held: string; owed: string; overdue: string; distributors: number; oldestCreditDays: number; releasableOrders: number;
    releasableValue: string; appliedCount: number; appliedAmount: string; autoCount: number; undoneCount: number; undoneAmount: string; invoicesSettled: number;
  };
};

const TABS = ["desk", "log"] as const;
const SORTS = ["impact", "age", "amount"] as const;
const FILTERS = { waiting: "With credit to apply", old: "Credit unused 3 days or more", release: "Applying it releases a held order" } as const;
type Filter = keyof typeof FILTERS;

/**
 * The cash allocation desk. Credit on account (overpayments, unapplied receipts, deposits) ranked by what applying
 * it would do, a workbench to split it, settle-all, undo, the day's log and close-out, and money with no owner yet.
 */
export default function AllocationPage() {
  const [tab, setTab] = useQueryState("tab", parseAsStringLiteral(TABS).withDefault("desk"));
  const [customerId, setCustomerId] = useQueryState("customer", parseAsString);
  const [sort, setSort] = useQueryState("sort", parseAsStringLiteral(SORTS).withDefault("impact"));
  const [filter, setFilter] = useQueryState("show", parseAsStringLiteral(["waiting", "old", "release"] as const));
  const [logDate, setLogDate] = React.useState<string | null>(null);
  const [q, setQ] = React.useState("");
  const [settle, setSettle] = React.useState(false);
  const queue = useApi<Queue>("/api/v1/allocation/queue", undefined, { refetchInterval: 60_000 });
  const can = useCan();
  const s = queue.data?.summary;

  const runNight = useAction(() => api<{ settled: number; applied: string }>("/api/v1/allocation/auto-apply/run", { body: {} }), {
    invalidate: ["/api/v1/allocation", "/api/v1/receivables", "/api/v1/billing"],
    success: (r) => (r.settled ? `Auto-apply ran: ${money(r.applied)} for ${number(r.settled)} distributor${r.settled === 1 ? "" : "s"}` : "Auto-apply ran: nothing to apply"),
  });

  const rows = React.useMemo(() => {
    const all = queue.data?.rows ?? [];
    const term = q.trim().toLowerCase();
    const picked = all.filter((r) => (!filter || filter === "waiting" || (filter === "old" ? r.creditDays >= 3 : r.releases.length > 0))
      && (!term || r.name.toLowerCase().includes(term) || r.code.toLowerCase().includes(term)));
    const by = sort === "age" ? (r: Row) => r.creditDays : sort === "amount" ? (r: Row) => toNumber(r.available) : (r: Row) => r.score;
    return [...picked].sort((a, b) => by(b) - by(a));
  }, [queue.data, q, filter, sort]);

  React.useEffect(() => {
    if (tab === "desk" && !customerId && rows.length && typeof window !== "undefined" && window.innerWidth >= 1024) setCustomerId(rows[0].id);
  }, [tab, customerId, rows, setCustomerId]);

  // On a phone the workbench sits under the worklist: bring it into view when a distributor is chosen.
  const bench = React.useRef<HTMLDivElement>(null);
  const open = (id: string) => {
    setCustomerId(id);
    if (typeof window !== "undefined" && window.innerWidth < 1024) setTimeout(() => bench.current?.scrollIntoView({ behavior: "smooth", block: "start" }), 50);
  };

  const pick = (f: Filter) => { setTab("desk"); setFilter(filter === f ? null : f); };

  return (
    <>
      <PageHeader title="Cash allocation"
        description="Credit already on account, applied to the invoices it should settle. Money held for trucks being loaded is never used."
        actions={
          <div className="flex items-center gap-2">
            {can("ALLOCATE") ? <Button variant="secondary" size="sm" loading={runNight.isPending} onClick={() => runNight.mutate(undefined)} title="Run the nightly auto-apply now"><MoonStar />Run auto-apply</Button> : null}
            {can("ALLOCATE") ? <Button variant="primary" size="sm" disabled={!rows.length && !queue.data?.rows.length} onClick={() => setSettle(true)}><ListChecks />Settle all suggested</Button> : null}
          </div>
        } />

      <StatGrid cols={4} className="mb-5">
        <StatCard label="Credit waiting" value={s ? toNumber(s.waiting) : null} money tone="violet" onClick={() => pick("waiting")} active={filter === "waiting"}
          sub={s ? (toNumber(s.held) > 0 ? `${number(s.distributors)} distributor${s.distributors === 1 ? "" : "s"} · ${compactMoney(s.held)} held for loading` : `${number(s.distributors)} distributor${s.distributors === 1 ? "" : "s"} · they owe ${compactMoney(s.owed)}`) : undefined} />
        <StatCard label="Oldest unused credit" value={s ? s.oldestCreditDays : null} suffix={s && s.oldestCreditDays === 1 ? " day" : " days"} tone={s && s.oldestCreditDays >= 7 ? "warn" : undefined}
          onClick={() => pick("old")} active={filter === "old"}
          sub={s ? (rows.length || queue.data?.rows.length ? `${(queue.data?.rows ?? []).filter((r) => r.creditDays >= 3).length} waiting 3 days or more` : "Nothing waiting") : undefined} />
        <StatCard label="Orders it would release" value={s ? s.releasableOrders : null} tone={s && s.releasableOrders ? "good" : undefined}
          onClick={() => pick("release")} active={filter === "release"}
          sub={s ? (s.releasableOrders ? `${compactMoney(s.releasableValue)} of held credit orders` : "No held order waits on this credit") : undefined} />
        <StatCard label="Applied today" value={s ? toNumber(s.appliedAmount) : null} money tone="good"
          onClick={() => { setLogDate(today()); setTab("log"); }} active={tab === "log"}
          sub={s ? `${s.appliedCount} application${s.appliedCount === 1 ? "" : "s"} · ${number(s.invoicesSettled)} invoice${s.invoicesSettled === 1 ? "" : "s"}${s.undoneCount ? ` · ${s.undoneCount} undone` : ""}` : undefined} />
      </StatGrid>

      <div className="mb-4 flex flex-wrap items-center justify-between gap-3">
        <Segmented value={tab} onChange={(v) => setTab(v)} options={[{ value: "desk", label: "Desk", count: queue.data?.rows.length }, { value: "log", label: "Log" }]} />
        {tab === "desk" && filter ? (
          <button type="button" onClick={() => setFilter(null)} className="inline-flex items-center gap-2 rounded-lg bg-accent-soft px-3 py-1.5 text-[12.5px] font-medium text-accent-ink hover:brightness-95">
            Showing: {FILTERS[filter]} <X className="size-3.5" />
          </button>
        ) : null}
      </div>

      {tab === "log" ? <AllocationLog key={logDate ?? "week"} initialDate={logDate} /> : (
        <>
          <UnclaimedMoney onOpenCustomer={open} />
          <div className="grid gap-5 lg:grid-cols-[360px_minmax(0,1fr)]">
            <Card className="h-fit p-3 lg:sticky lg:top-4">
              <div className="flex items-center justify-between gap-2 px-2 pb-2 pt-1">
                <p className="text-[12px] font-semibold uppercase tracking-[0.08em] text-faint">Worklist</p>
                <Segmented value={sort} onChange={(v) => setSort(v)} options={[{ value: "impact", label: "Impact" }, { value: "age", label: "Age" }, { value: "amount", label: "Amount" }]} />
              </div>
              <div className="px-1 pb-2"><SearchBox value={q} onChange={setQ} placeholder="Find in the worklist…" className="w-full sm:w-full" /></div>
              {queue.isLoading ? <div className="grid gap-2 p-2">{[0, 1, 2, 3].map((i) => <Skeleton key={i} className="h-16" />)}</div> : null}
              {queue.data && !rows.length ? (
                <p className="px-2 pb-3 pt-1 text-[13px] text-muted">{queue.data.rows.length ? "No distributor matches." : "Every distributor's free credit is applied."}</p>
              ) : null}
              <div className="grid max-h-[calc(100vh-330px)] min-h-[120px] gap-1 overflow-y-auto scrollbar-thin">
                {rows.map((r, idx) => <WorkRow key={r.id} r={r} rank={sort === "impact" ? idx + 1 : null} on={customerId === r.id} onClick={() => open(r.id)} />)}
              </div>
              <div className="mt-3 border-t border-border px-1 pt-3">
                <p className="mb-1.5 px-1 text-[12px] text-muted">Or open any distributor</p>
                <CustomerPicker value={null} onChange={(c: PickedCustomer | null) => c && open(c.id)} />
              </div>
            </Card>
            <div ref={bench} className="min-w-0 scroll-mt-20">
            {customerId ? <Workbench key={customerId} customerId={customerId} /> : (
              <Card><EmptyState icon={<HandCoins />} title="Choose a distributor" description="The worklist puts first the credit that frees held orders and clears overdue." /></Card>
            )}
            </div>
          </div>
        </>
      )}
      <SettleAll open={settle} onOpenChange={setSettle} />
    </>
  );
}

const TONE: Record<Reason["tone"], "good" | "bad" | "warn" | "violet" | "neutral" | "accent"> = { good: "good", bad: "bad", warn: "warn", violet: "violet", neutral: "neutral", accent: "accent" };

function WorkRow({ r, rank, on, onClick }: { r: Row; rank: number | null; on: boolean; onClick: () => void }) {
  const shown = r.reasons.filter((x) => x.kind !== "held").slice(0, 2);
  const more = r.reasons.filter((x) => x.kind !== "held").length - shown.length;
  return (
    <button type="button" onClick={onClick} aria-current={on ? "true" : undefined}
      className={cn("group grid grid-cols-[auto_minmax(0,1fr)_auto] gap-x-3 rounded-xl px-2.5 py-2.5 text-left transition-colors", on ? "bg-accent-soft ring-1 ring-accent/30" : "hover:bg-surface-2")}>
      <span className={cn("mt-0.5 grid size-6 place-items-center rounded-full text-[11px] font-semibold tabular", on ? "bg-accent text-white" : "bg-surface-3 text-muted")}>{rank ?? "•"}</span>
      <span className="min-w-0">
        <span className="flex items-center gap-1.5">
          <span className="truncate text-[13.5px] font-medium text-fg">{r.name}</span>
          {r.autoApply ? <MoonStar className="size-3.5 shrink-0 text-violet" aria-label="Applied every night" /> : null}
        </span>
        <span className="block text-[11.5px] text-faint">
          {r.code} · owes {compactMoney(r.openBalance)}{toNumber(r.overdue) > 0 ? <span className="text-bad"> · {compactMoney(r.overdue)} overdue</span> : null}
        </span>
        <span className="mt-1 flex flex-wrap gap-1">
          {shown.map((x) => <Badge key={x.kind} tone={TONE[x.tone]} dot={false} className="text-[10.5px]">{x.text}</Badge>)}
          {more > 0 ? <span className="text-[10.5px] text-faint">+{more}</span> : null}
        </span>
      </span>
      <span className="text-right">
        <span className="block text-[13px] font-semibold tabular text-violet">{compactMoney(r.available)}</span>
        {toNumber(r.held) > 0 ? <span className="block text-[10.5px] text-faint tabular">+{compactMoney(r.held)} held</span> : null}
        {r.creditDays > 0 ? <span className={cn("block text-[10.5px] tabular", r.creditDays >= 7 ? "text-warn" : "text-faint")}>{r.creditDays}d</span> : null}
      </span>
    </button>
  );
}
