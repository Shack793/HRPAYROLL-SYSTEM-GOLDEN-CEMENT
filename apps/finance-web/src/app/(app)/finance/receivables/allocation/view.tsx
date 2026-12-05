"use client";

import { Button, Card, cn, compactMoney, date, EmptyState, money, PageHeader, Skeleton, StatCard, StatGrid, toNumber } from "@pms/ui";
import { HandCoins, Sparkles } from "lucide-react";
import { parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import { CustomerPicker, type PickedCustomer } from "@/components/customer-picker";
import { api, useAction, useApi } from "@/lib/api";

type DeskRow = { id: string; code: string; name: string; account_type: string; open_balance: string; deposits: string; overdue: string };
type OpenItems = {
  customer: { id: string; code: string; name: string; accountType: string };
  invoices: { id: string; invoiceNo: string; invoiceDate: string; dueDate: string; total: string; balance: string; status: string; daysOverdue: number }[];
  openTotal: string;
  credit: string;
};

/** Applies credit already on an account (overpayments, unapplied receipts, deposits) to the invoices it should settle. */
export default function AllocationPage() {
  const [customerId, setCustomerId] = useQueryState("customer", parseAsString);
  const desk = useApi<DeskRow[]>("/api/v1/credit/desk");
  const waiting = (desk.data ?? []).filter((r) => toNumber(r.deposits) > 0.004 && toNumber(r.open_balance) > 0.004);

  return (
    <>
      <PageHeader title="Cash allocation" />
      <StatGrid cols={3} className="mb-5">
        <StatCard label="Credit waiting to be applied" value={desk.data ? waiting.reduce((n, r) => n + toNumber(r.deposits), 0) : null} money tone="violet"
          sub="Overpayments, unapplied receipts and deposits" />
        <StatCard label="Owed by those distributors" value={desk.data ? waiting.reduce((n, r) => n + toNumber(r.open_balance), 0) : null} money
          sub={desk.data ? (waiting.some((r) => toNumber(r.overdue) > 0) ? <span className="text-bad">{money(waiting.reduce((n, r) => n + toNumber(r.overdue), 0))} of it overdue</span> : "None of it overdue") : undefined} />
        <StatCard label="Distributors to settle" value={desk.data ? waiting.length : null}
          onClick={waiting.length ? () => setCustomerId(waiting[0].id) : undefined}
          sub={waiting.length ? `Start with ${waiting[0].name}` : "Every credit is applied"} />
      </StatGrid>
      <div className="grid gap-5 lg:grid-cols-[340px_minmax(0,1fr)]">
        <Card className="h-fit p-3">
          <p className="px-2 pb-2 pt-1 text-[12px] font-semibold uppercase tracking-[0.08em] text-faint">Credit waiting to be applied</p>
          {desk.isLoading ? <div className="grid gap-2 p-2">{[0, 1, 2].map((i) => <Skeleton key={i} className="h-12" />)}</div> : null}
          {!desk.isLoading && !waiting.length ? <p className="px-2 pb-3 text-[13px] text-muted">Every distributor's credit is already applied.</p> : null}
          <div className="grid gap-1">
            {waiting.map((r) => (
              <button key={r.id} type="button" onClick={() => setCustomerId(r.id)}
                className={cn("flex items-center gap-3 rounded-lg px-2.5 py-2 text-left transition-colors", customerId === r.id ? "bg-accent-soft" : "hover:bg-surface-2")}>
                <span className="min-w-0 flex-1">
                  <span className="block truncate text-[13.5px] font-medium text-fg">{r.name}</span>
                  <span className="block text-[11.5px] text-faint">owes {compactMoney(r.open_balance)}</span>
                </span>
                <span className="text-[13px] font-semibold text-violet tabular">{compactMoney(r.deposits)}</span>
              </button>
            ))}
          </div>
          <div className="mt-3 border-t border-border px-1 pt-3">
            <p className="mb-1.5 px-1 text-[12px] text-muted">Or find any distributor</p>
            <CustomerPicker value={null} onChange={(c: PickedCustomer | null) => c && setCustomerId(c.id)} />
          </div>
        </Card>
        {customerId ? <Workbench key={customerId} customerId={customerId} /> : (
          <Card><EmptyState icon={<HandCoins />} title="Choose a distributor" /></Card>
        )}
      </div>
    </>
  );
}

function Workbench({ customerId }: { customerId: string }) {
  const { data, isLoading } = useApi<OpenItems>(`/api/v1/receivables/customers/${customerId}/open-items`);
  const [split, setSplit] = React.useState<Record<string, string>>({});
  const credit = toNumber(data?.credit);
  const used = Object.values(split).reduce((s, v) => s + toNumber(v), 0);
  const left = credit - used;

  const autoFill = () => {
    let rest = credit;
    const next: Record<string, string> = {};
    for (const i of data?.invoices ?? []) {
      if (rest <= 0.004) break;
      const take = Math.min(rest, toNumber(i.balance));
      next[i.id] = take.toFixed(2);
      rest -= take;
    }
    setSplit(next);
  };

  const apply = useAction(() => api(`/api/v1/receivables/customers/${customerId}/apply-credit`, {
    body: { allocations: Object.entries(split).filter(([, v]) => toNumber(v) > 0).map(([invoiceId, amount]) => ({ invoiceId, amount: toNumber(amount).toFixed(2) })) },
  }), { success: (_, __) => `Applied ${money(used)}`, invalidate: ["/api/v1/receivables", "/api/v1/billing", "/api/v1/credit", "/api/v1/customers"], onSuccess: () => setSplit({}) });

  if (isLoading || !data) return <Card className="p-5"><Skeleton className="h-64" /></Card>;
  return (
    <Card className="overflow-hidden">
      <div className="grid gap-4 border-b border-border p-5 sm:grid-cols-3">
        <div className="sm:col-span-1">
          <p className="text-[12px] text-muted">{data.customer.code}</p>
          <p className="text-[17px] font-semibold text-ink">{data.customer.name}</p>
        </div>
        <StatCard label="Credit on account" value={credit} money tone="violet" className="bg-surface-2 shadow-none" />
        <StatCard label="Owed on open invoices" value={toNumber(data.openTotal)} money className="bg-surface-2 shadow-none" />
      </div>
      {!data.invoices.length ? <EmptyState icon={<HandCoins />} title="Nothing open" /> : (
        <>
          <div className="flex items-center justify-between gap-3 px-5 py-3">
            <p className="text-[13px] text-muted">{data.invoices.length} open invoice{data.invoices.length === 1 ? "" : "s"}, oldest first</p>
            <Button size="sm" variant="soft" disabled={credit <= 0} onClick={autoFill}><Sparkles />Fill oldest first</Button>
          </div>
          <div className="max-h-[460px] overflow-y-auto border-y border-border scrollbar-thin">
            {data.invoices.map((i) => {
              const v = split[i.id] ?? "";
              const full = Math.abs(toNumber(v) - toNumber(i.balance)) < 0.005;
              return (
                <div key={i.id} className={cn("grid grid-cols-[1fr_auto_auto] items-center gap-4 border-b border-border px-5 py-2.5 text-[13px] last:border-0 sm:grid-cols-[150px_1fr_120px_150px]", toNumber(v) > 0 && "bg-accent-soft/35")}>
                  <span className="font-mono text-[12.5px] text-ink">{i.invoiceNo}</span>
                  <span className={cn("hidden sm:block", i.daysOverdue > 0 ? "text-bad" : "text-muted")}>due {date(i.dueDate)}{i.daysOverdue > 0 ? ` · ${i.daysOverdue} days late` : ""}</span>
                  <span className="text-right tabular text-muted">{money(i.balance)}</span>
                  <div className="flex items-center gap-1.5">
                    <input value={v} inputMode="decimal" placeholder="0.00" aria-label={`Apply to ${i.invoiceNo}`}
                      onChange={(e) => setSplit((s) => ({ ...s, [i.id]: e.target.value.replace(/[^0-9.]/g, "") }))}
                      className="h-8 w-full rounded-md border border-border bg-surface px-2 text-right tabular outline-none focus:border-accent" />
                    <button type="button" title="Apply the full balance" disabled={left <= 0 && !full}
                      onClick={() => setSplit((s) => ({ ...s, [i.id]: Math.min(toNumber(i.balance), left + toNumber(v)).toFixed(2) }))}
                      className={cn("h-8 rounded-md px-2 text-[11.5px] font-semibold", full ? "bg-good-soft text-good" : "bg-surface-3 text-muted hover:text-fg")}>Full</button>
                  </div>
                </div>
              );
            })}
          </div>
          <div className="flex flex-wrap items-center justify-between gap-3 bg-surface-2 px-5 py-3.5">
            <p className={cn("text-[13px]", left < -0.004 ? "text-bad" : "text-muted")}>
              Applying <span className="font-semibold text-fg tabular">{money(used)}</span> · {left < -0.004 ? `${money(-left)} more than the credit available` : `${money(left)} stays on account`}
            </p>
            <Button variant="primary" disabled={used <= 0 || left < -0.004} loading={apply.isPending} onClick={() => apply.mutate(undefined)}>Apply {money(used)}</Button>
          </div>
        </>
      )}
    </Card>
  );
}
