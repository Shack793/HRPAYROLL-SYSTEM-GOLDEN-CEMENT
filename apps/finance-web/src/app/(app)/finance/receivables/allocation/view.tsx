"use client";

import { Button, Card, cn, compactMoney, EmptyState, Menu, money, PageHeader, Segmented, Sheet, Skeleton, StatCard, StatGrid, toNumber, number } from "@pms/ui";
import { BadgeCheck, Ellipsis, FileText, HandCoins, ListChecks, MoonStar, X } from "lucide-react";
import { parseAsString, parseAsStringLiteral, useQueryState } from "nuqs";
import * as React from "react";
import { AllocationLog } from "@/components/allocation/log";
import { SettleAll } from "@/components/allocation/settle-all";
import { type Unclaimed, UnmatchedMoney } from "@/components/allocation/unclaimed";
import { Workbench } from "@/components/allocation/workbench";
import { type QueueRow, Worklist } from "@/components/allocation/worklist";
import { CustomerPicker, type PickedCustomer } from "@/components/customer-picker";
import { SearchBox, today } from "@/components/toolbar";
import { api, download, useAction, useApi } from "@/lib/api";
import { useCan } from "@/lib/me";

type Queue = {
  rows: QueueRow[];
  summary: {
    waiting: string; held: string; owed: string; overdue: string; distributors: number; oldestCreditDays: number; releasableOrders: number;
    releasableValue: string; appliedCount: number; appliedAmount: string; autoCount: number; undoneCount: number; undoneAmount: string; invoicesSettled: number;
  };
};

// "desk" and "log" are the old names, kept so links and bookmarks still land.
const TABS = ["apply", "unmatched", "history", "desk", "log"] as const;
type Tab = "apply" | "unmatched" | "history";
const SORTS = ["impact", "age", "amount"] as const;
const FILTERS = { old: "Waiting 3 days or more", release: "Frees a held order" } as const;
type Filter = keyof typeof FILTERS;

function useDesktop() {
  const [wide, setWide] = React.useState(true);
  React.useEffect(() => {
    const m = window.matchMedia("(min-width: 1024px)");
    const on = () => setWide(m.matches);
    on();
    m.addEventListener("change", on);
    return () => m.removeEventListener("change", on);
  }, []);
  return wide;
}

/**
 * Cash allocation: money sitting on distributors' accounts, put against their open invoices. To apply (one click
 * for the suggested split, or review it), Unmatched money (payments with no owner yet), and History (undo, advice,
 * close-out). Money held for trucks being loaded is never used here.
 */
export default function AllocationPage() {
  const [rawTab, setRawTab] = useQueryState("tab", parseAsStringLiteral(TABS).withDefault("apply"));
  const tab: Tab = rawTab === "desk" ? "apply" : rawTab === "log" ? "history" : rawTab;
  const setTab = (t: Tab) => setRawTab(t === "apply" ? null : t);
  const [customerId, setCustomerId] = useQueryState("customer", parseAsString);
  const [sort, setSort] = useQueryState("sort", parseAsStringLiteral(SORTS).withDefault("impact"));
  const [filter, setFilter] = useQueryState("show", parseAsStringLiteral(["old", "release"] as const));
  const [logDate, setLogDate] = React.useState<string | null>(null);
  const [q, setQ] = React.useState("");
  const [settle, setSettle] = React.useState(false);
  const queue = useApi<Queue>("/api/v1/allocation/queue", undefined, { refetchInterval: 60_000 });
  const unclaimed = useApi<Unclaimed>("/api/v1/allocation/unclaimed", undefined, { refetchInterval: 60_000 });
  const can = useCan();
  const desktop = useDesktop();
  const s = queue.data?.summary;
  const all = queue.data?.rows ?? [];

  const runNight = useAction(() => api<{ settled: number; applied: string }>("/api/v1/allocation/auto-apply/run", { body: {} }), {
    invalidate: ["/api/v1/allocation", "/api/v1/receivables", "/api/v1/billing"],
    success: (r) => (r.settled ? `Nightly apply ran: ${money(r.applied)} for ${number(r.settled)} distributor${r.settled === 1 ? "" : "s"}` : "Nightly apply ran: nothing to apply"),
  });

  const rows = React.useMemo(() => {
    const term = q.trim().toLowerCase();
    const picked = all.filter((r) => (!filter || (filter === "old" ? r.creditDays >= 3 : r.releases.length > 0))
      && (!term || r.name.toLowerCase().includes(term) || r.code.toLowerCase().includes(term)));
    const by = sort === "age" ? (r: QueueRow) => r.creditDays : sort === "amount" ? (r: QueueRow) => toNumber(r.available) : (r: QueueRow) => r.score;
    return [...picked].sort((a, b) => by(b) - by(a));
  }, [all, q, filter, sort]);

  // On a wide screen the first distributor opens by itself, so there's always something to work on.
  React.useEffect(() => {
    if (tab === "apply" && desktop && !customerId && rows.length) setCustomerId(rows[0].id);
  }, [tab, desktop, customerId, rows, setCustomerId]);

  const open = (id: string) => { setTab("apply"); setCustomerId(id); };
  const at = customerId ? rows.findIndex((r) => r.id === customerId) : -1;
  const nextRow = at >= 0 ? rows[at + 1] ?? null : rows.find((r) => r.id !== customerId) ?? null;
  const next = nextRow ? { id: nextRow.id, name: nextRow.name } : null;
  const goNext = React.useCallback(() => { if (nextRow) setCustomerId(nextRow.id); }, [nextRow, setCustomerId]);

  const pick = (f: Filter) => { setTab("apply"); setFilter(filter === f ? null : f); };
  const over3 = all.filter((r) => r.creditDays >= 3).length;
  const unmatchedCount = (unclaimed.data?.bankLines ?? 0) + (unclaimed.data?.notices ?? 0);

  const bench = customerId ? <Workbench key={customerId} customerId={customerId} next={next} onNext={nextRow ? goNext : undefined} dockChat={desktop} /> : null;

  return (
    <>
      <PageHeader title="Cash allocation"
        actions={
          <div className="flex items-center gap-2">
            {can("ALLOCATE") ? (
              <Button variant="primary" size="sm" disabled={!all.length} onClick={() => setSettle(true)}><ListChecks />Apply all suggestions</Button>
            ) : null}
            <Menu
              trigger={<Button variant="secondary" size="icon-sm" aria-label="More"><Ellipsis /></Button>}
              items={[
                ...(can("ALLOCATE") ? [{ label: "Run nightly apply now", icon: <MoonStar />, onSelect: () => runNight.mutate(undefined), disabled: runNight.isPending }] : []),
                { label: "Today's close-out (PDF)", icon: <FileText />, onSelect: () => download("/api/v1/allocation/close-out.pdf", { date: today() }) },
              ]} />
          </div>
        } />

      <StatGrid cols={4} className="mb-5 grid-cols-2 gap-3 sm:gap-4 max-sm:[&_.stat-card]:p-3 max-sm:[&_.stat-value]:text-[17px]">
        <StatCard label="Money to apply" value={s ? toNumber(s.waiting) : null} money tone="violet" onClick={() => { setFilter(null); setTab("apply"); }} active={tab === "apply" && !filter}
          sub={s ? `${number(s.distributors)} distributor${s.distributors === 1 ? "" : "s"}${toNumber(s.held) > 0 ? ` · ${compactMoney(s.held)} held for loading` : ""}` : undefined} />
        <StatCard label="Waiting longest" value={s ? s.oldestCreditDays : null} suffix={s && s.oldestCreditDays === 1 ? " day" : " days"} tone={s && s.oldestCreditDays >= 7 ? "warn" : undefined}
          onClick={() => pick("old")} active={filter === "old"} sub={s ? (over3 ? `${over3} waiting 3+ days` : "None waiting long") : undefined} />
        <StatCard label="Would free held orders" value={s ? s.releasableOrders : null} tone={s && s.releasableOrders ? "good" : undefined}
          onClick={() => pick("release")} active={filter === "release"} sub={s ? (s.releasableOrders ? `${compactMoney(s.releasableValue)} on hold` : "None to free") : undefined} />
        <StatCard label="Applied today" value={s ? toNumber(s.appliedAmount) : null} money tone="good"
          onClick={() => { setLogDate(today()); setTab("history"); }} active={tab === "history"}
          sub={s ? `${s.appliedCount} application${s.appliedCount === 1 ? "" : "s"} · ${number(s.invoicesSettled)} invoice${s.invoicesSettled === 1 ? "" : "s"}${s.undoneCount ? ` · ${s.undoneCount} undone` : ""}` : undefined} />
      </StatGrid>

      <div className="mb-4 flex flex-wrap items-center justify-between gap-3">
        <Segmented value={tab} onChange={(v) => setTab(v)} options={[
          { value: "apply", label: "To apply", count: all.length },
          { value: "unmatched", label: "Unmatched money", count: unmatchedCount || undefined },
          { value: "history", label: "History" },
        ]} />
        {tab === "apply" && filter ? (
          <button type="button" onClick={() => setFilter(null)} className="inline-flex items-center gap-2 rounded-full bg-accent-soft px-3 py-1.5 text-[12.5px] font-medium text-accent-ink hover:brightness-95">
            {FILTERS[filter]} <X className="size-3.5" />
          </button>
        ) : null}
      </div>

      {tab === "history" ? <AllocationLog key={logDate ?? "week"} initialDate={logDate} /> : tab === "unmatched" ? <UnmatchedMoney onOpenCustomer={open} /> : (
        <div className="grid gap-5 lg:grid-cols-[400px_minmax(0,1fr)]">
          <Card className="h-fit p-3 lg:sticky lg:top-4">
            <div className="flex items-center justify-between gap-2 px-1.5 pb-2.5 pt-1">
              <p className="text-[13px] font-semibold text-fg">Distributors</p>
              <Segmented value={sort} onChange={(v) => setSort(v === "impact" ? null : v)} options={[{ value: "impact", label: "Best first" }, { value: "age", label: "Oldest" }, { value: "amount", label: "Largest" }]} />
            </div>
            {all.length > 5 ? <div className="px-0.5 pb-2"><SearchBox value={q} onChange={setQ} placeholder="Find a distributor…" className="w-full sm:w-full" /></div> : null}
            {queue.isLoading ? <div className="grid gap-2 p-1">{[0, 1, 2, 3].map((i) => <Skeleton key={i} className="h-24 rounded-2xl" />)}</div> : null}
            {queue.data && !rows.length ? (
              all.length ? <p className="px-2 pb-3 pt-1 text-[13px] text-muted">No distributor matches.</p>
                : <EmptyState icon={<BadgeCheck />} title="All money applied" description={unmatchedCount ? "Check the unmatched money." : undefined} />
            ) : null}
            <div className={cn("overflow-y-auto scrollbar-thin", desktop && "max-h-[calc(100vh-300px)] min-h-30")}>
              <Worklist rows={rows} selected={customerId} ranked={sort === "impact"} onReview={(id) => setCustomerId(id)} />
            </div>
            <div className="mt-2 border-t border-border px-1 pt-3">
              <CustomerPicker value={null} placeholder="Open any distributor…" onChange={(c: PickedCustomer | null) => c && setCustomerId(c.id)} />
            </div>
          </Card>
          {desktop ? (
            <div className="alloc-pane min-w-0" key={customerId ?? "none"}>
              {bench ?? <Card><EmptyState icon={<HandCoins />} title="Choose a distributor" /></Card>}
            </div>
          ) : (
            <Sheet open={!!customerId} onOpenChange={(v) => { if (!v) setCustomerId(null); }} width="max-w-none" className="[&>div:last-child]:px-3 [&>div:last-child]:pb-0 [&>div:last-child]:pt-3"
              title="Apply money">
              {bench}
            </Sheet>
          )}
        </div>
      )}
      <SettleAll open={settle} onOpenChange={setSettle} />
    </>
  );
}
