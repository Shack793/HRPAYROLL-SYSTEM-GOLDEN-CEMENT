"use client";

import { Badge, Button, Card, date, EmptyState, money, Pagination, Skeleton, number } from "@pms/ui";
import { Download, FileText, History } from "lucide-react";
import * as React from "react";
import { DateRange, SearchBox, today, Toolbar } from "@/components/toolbar";
import { download, type Paged, useApi } from "@/lib/api";
import type { Batch } from "./plan";
import { BatchLine } from "./workbench";

type CloseOut = {
  date: string; appliedCount: number; appliedAmount: string; autoCount: number; undoneCount: number; undoneAmount: string; invoicesSettled: number;
  byPerson: { name: string; count: number; amount: string }[]; stillWaiting?: string; stillWaitingDistributors?: number;
};

/** Every application of credit, with undo, and the day's close-out sheet for the cashier and the supervisor. */
export function AllocationLog({ initialDate }: { initialDate?: string | null }) {
  const [from, setFrom] = React.useState(initialDate ?? today(-6));
  const [to, setTo] = React.useState(initialDate ?? today());
  const [q, setQ] = React.useState("");
  const [page, setPage] = React.useState(0);
  const [size, setSize] = React.useState(20);
  const list = useApi<Paged<Batch>>("/api/v1/allocation/batches", { from, to, q: q || undefined, page, size }, { keepPrevious: true });
  const [day, setDay] = React.useState(initialDate ?? today());
  const close = useApi<CloseOut>("/api/v1/allocation/close-out", { date: day });
  const c = close.data;

  return (
    <div className="grid gap-5 lg:grid-cols-[minmax(0,1fr)_340px]">
      <Card className="overflow-hidden">
        <Toolbar className="mb-0 border-b border-border px-4 py-3">
          <SearchBox value={q} onChange={(v) => { setQ(v); setPage(0); }} placeholder="Advice, distributor, invoice or person…" className="w-72" />
          <DateRange from={from} to={to} onChange={(f, t) => { setFrom(f); setTo(t); setPage(0); }} />
        </Toolbar>
        <div className="px-3 py-2">
          {list.isLoading ? <div className="grid gap-2 p-2">{[0, 1, 2, 3].map((i) => <Skeleton key={i} className="h-12" />)}</div> : null}
          {list.data && !list.data.items.length ? <EmptyState icon={<History />} title="No credit applied in these dates" /> : null}
          <div className="grid gap-0.5">{list.data?.items.map((b) => <BatchLine key={b.id} b={b} showCustomer />)}</div>
        </div>
        {list.data && list.data.total > size ? (
          <div className="border-t border-border px-4 py-2"><Pagination page={page} pageSize={size} total={list.data.total} onPageChange={setPage} onPageSizeChange={(n) => { setSize(n); setPage(0); }} /></div>
        ) : null}
      </Card>

      <Card className="h-fit p-5">
        <div className="mb-3 flex items-center justify-between gap-2">
          <p className="text-[12px] font-semibold uppercase tracking-[0.08em] text-faint">Close-out sheet</p>
          <input type="date" value={day} max={today()} onChange={(e) => e.target.value && setDay(e.target.value)}
            className="h-8 rounded-md border border-border bg-surface px-2 text-[12.5px] text-fg outline-none focus:border-accent" aria-label="Close-out date" />
        </div>
        {!c ? <Skeleton className="h-48" /> : (
          <>
            <p className="text-[12px] text-muted">{date(c.date)}</p>
            <p className="mt-1 text-[24px] font-semibold tabular text-ink">{money(c.appliedAmount)}</p>
            <p className="text-[12.5px] text-muted">
              {c.appliedCount} application{c.appliedCount === 1 ? "" : "s"} · {number(c.invoicesSettled)} invoice{c.invoicesSettled === 1 ? "" : "s"}
              {c.autoCount ? ` · ${c.autoCount} overnight` : ""}
            </p>
            {c.undoneCount ? <p className="mt-1 text-[12.5px] text-bad">{c.undoneCount} undone · {money(c.undoneAmount)}</p> : null}
            <div className="mt-4 grid gap-1.5 border-t border-border pt-3">
              {c.byPerson.length ? c.byPerson.map((p) => (
                <div key={p.name} className="flex items-center justify-between gap-2 text-[12.5px]">
                  <span className="truncate text-fg">{p.name}</span>
                  <span className="text-muted tabular">{p.count} · {money(p.amount)}</span>
                </div>
              )) : <p className="text-[12.5px] text-muted">Nobody applied credit on this day.</p>}
            </div>
            {c.stillWaiting !== undefined ? (
              <div className="mt-3 flex items-center justify-between rounded-lg bg-violet-soft px-3 py-2 text-[12.5px]">
                <span className="text-violet">Still waiting</span>
                <span className="font-semibold tabular text-violet">{money(c.stillWaiting)}{c.stillWaitingDistributors ? <Badge tone="violet" dot={false} className="ml-2">{c.stillWaitingDistributors}</Badge> : null}</span>
              </div>
            ) : null}
            <div className="mt-4 flex gap-2">
              <Button size="sm" variant="secondary" className="flex-1" onClick={() => download("/api/v1/allocation/close-out.pdf", { date: day })}><FileText />PDF</Button>
              <Button size="sm" variant="secondary" className="flex-1" onClick={() => download("/api/v1/allocation/close-out.csv", { date: day })}><Download />CSV</Button>
            </div>
          </>
        )}
      </Card>
    </div>
  );
}
