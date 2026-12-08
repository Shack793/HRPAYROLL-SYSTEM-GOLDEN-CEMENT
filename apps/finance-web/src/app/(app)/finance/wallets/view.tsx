"use client";

import NumberFlow from "@number-flow/react";
import {
  Badge, Button, cn, compactMoney, date, EmptyState, money, PageHeader, relative, Sheet, Skeleton, Sparkline, StatCard, toNumber, Segmented,
} from "@pms/ui";
import { Plus, RefreshCw, Wallet } from "lucide-react";
import { AccessLink as Link } from "@/components/access-link";
import { useRouter } from "next/navigation";
import { useQueryState, parseAsString } from "nuqs";
import * as React from "react";
import { MiniTable, matchesQuery, SearchBox, Toolbar } from "@/components/toolbar";
import { api, useAction, useApi } from "@/lib/api";
import { useCan } from "@/lib/me";

type WalletRow = {
  id: string; code: string; name: string; phone: string | null; wallet_low_threshold: string; status: string; account_type: string; balance: string; reserved: string;
  available: string; last_top_up: string | null; last_top_up_at: string | null; used_30d: string; low: boolean; days_left: string | null;
};
type Detail = {
  customer: { id: string; code: string; name: string; walletLowThreshold: string };
  balance: string; reserved: string; available: string;
  lines: { date: string; entryNo: string; sourceType: string; sourceNo: string; memo: string; in: string; out: string; balance: string }[];
};

export default function WalletsPage() {
  const [open, setOpen] = useQueryState("open");
  const { data, isLoading } = useApi<WalletRow[]>("/api/v1/wallets");
  const rows = data ?? [];
  const [q, setQ] = useQueryState("q", parseAsString.withDefault(""));
  const [only, setOnly] = useQueryState("only", parseAsString.withDefault(""));
  const shown = rows.filter((w) => (only !== "low" || w.low) && matchesQuery(q, w.name, w.code, w.phone));
  const total = rows.reduce((s, w) => s + toNumber(w.available), 0);
  const low = rows.filter((w) => w.low);
  const used = rows.reduce((s, w) => s + toNumber(w.used_30d), 0);

  return (
    <>
      <PageHeader title="Distributor wallets" description="Money distributors have paid in that no invoice has used yet. It pays their next orders; what an approved order is waiting to collect is held for it." />
      <div className="mb-6 grid gap-4 sm:grid-cols-3">
        <StatCard label="Held in wallets" money value={total} sub={`${rows.length} distributor${rows.length === 1 ? "" : "s"} · free to spend`} />
        <StatCard label="Running low" value={low.length} sub={low.length ? low.map((w) => w.name).join(", ") : "Every wallet is above its warning level"} />
        <StatCard label="Drawn in 30 days" money value={used} sub="Loads paid from wallets" />
      </div>
      <Toolbar>
        <SearchBox value={q} onChange={(v) => setQ(v || null)} placeholder="Distributor, code or phone" />
        <Segmented value={only} onChange={(v) => setOnly(v || null)} options={[{ value: "", label: "All wallets" }, { value: "low", label: "Running low", count: low.length }]} />
      </Toolbar>
      {!isLoading && rows.length > 0 && !shown.length ? <EmptyState icon={<Wallet />} title="No wallet matches" /> : null}
      {isLoading ? <div className="grid gap-4 md:grid-cols-2 xl:grid-cols-3">{[0, 1, 2].map((i) => <Skeleton key={i} className="h-48" />)}</div> : null}
      {!isLoading && !rows.length ? <EmptyState icon={<Wallet />} title="No distributor has money on account yet" /> : null}
      <div className="grid gap-4 md:grid-cols-2 xl:grid-cols-3">
        {shown.map((w) => <WalletCard key={w.id} w={w} onOpen={() => setOpen(w.id)} />)}
      </div>
      <WalletSheet id={open} onClose={() => setOpen(null)} />
    </>
  );
}

function WalletCard({ w, onOpen }: { w: WalletRow; onOpen: () => void }) {
  const threshold = toNumber(w.wallet_low_threshold);
  const available = toNumber(w.available);
  const days = w.days_left == null ? null : toNumber(w.days_left);
  const pct = threshold > 0 ? Math.min(100, (available / (threshold * 4)) * 100) : 100;
  return (
    <button type="button" onClick={onOpen}
      className={cn("group grid gap-3 rounded-xl border bg-surface p-4 text-left shadow-card transition-[transform,border-color] hover:-translate-y-0.5",
        w.low ? "border-warn/40" : "border-border hover:border-border-strong")}>
      <div className="flex items-start justify-between gap-3">
        <div className="min-w-0"><p className="truncate font-semibold text-ink">{w.name}</p><p className="text-[12px] text-faint">{w.code}{w.account_type === "PREPAID" ? " · prepaid" : w.account_type === "CASH" ? " · cash" : " · on account"}{w.phone ? ` · ${w.phone}` : ""}</p></div>
        {w.low ? <Badge tone="warn">Low</Badge> : <Badge tone="good">Healthy</Badge>}
      </div>
      <div className="flex items-baseline gap-1.5 text-ink">
        <span className="text-[14px] font-semibold text-muted">GH₵</span>
        <NumberFlow value={available} format={{ minimumFractionDigits: 2, maximumFractionDigits: 2 }} locales="en-GH" className="text-[26px] font-semibold leading-none tracking-[-0.02em] tabular" />
      </div>
      <div className="grid gap-1.5">
        <div className="h-1.5 overflow-hidden rounded-full bg-surface-3">
          <div className="h-full rounded-full transition-[width] duration-700" style={{ width: `${pct}%`, background: w.low ? "var(--warn)" : "var(--violet)" }} />
        </div>
        <div className="flex justify-between text-[12px] text-muted">
          <span>warns below {compactMoney(threshold)}</span>
          <span className={days !== null && days <= 2 ? "font-medium text-warn" : undefined}>{days === null ? "no recent loads" : days < 1 ? "less than a day of loads" : `about ${Math.round(days)} day${Math.round(days) === 1 ? "" : "s"} of loads`}</span>
        </div>
      </div>
      <div className="flex justify-between border-t border-border pt-2.5 text-[12px] text-muted">
        <span>{w.last_top_up ? <>Last paid in <span className="font-medium text-fg tabular">{compactMoney(w.last_top_up)}</span> {relative(w.last_top_up_at)}</> : "No payments yet"}</span>
        {toNumber(w.reserved) > 0 ? <span className="text-violet">{compactMoney(w.reserved)} held for orders</span> : null}
      </div>
    </button>
  );
}

function WalletSheet({ id, onClose }: { id: string | null; onClose: () => void }) {
  const can = useCan();
  const router = useRouter();
  const { data } = useApi<Detail>(id ? `/api/v1/wallets/${id}` : null);
  const settle = useAction(() => api<{ settled?: number }>(`/api/v1/wallets/${id}/settle`, { method: "POST" }), {
    success: "Open invoices settled from the wallet", invalidate: ["/api/v1/wallets", "/api/v1/billing", "/api/v1/receivables"],
  });
  const lines = data?.lines ?? [];
  const trend = lines.slice(-40).map((l) => toNumber(l.balance));
  return (
    <Sheet open={!!id} onOpenChange={(o) => !o && onClose()} width="max-w-3xl" title={data?.customer.name ?? "Wallet"}
      subtitle={data ? <Link textOnly href={`/finance/customers/${data.customer.id}`} className="hover:text-accent hover:underline">{data.customer.code} · customer account</Link> : null}
      actions={data ? <>
        {can("RECEIPTS_RECORD") ? <Button size="sm" variant="primary" onClick={() => router.push(`/finance/receivables/receipts?new=1&customer=${data.customer.id}`)}><Plus />Top up</Button> : null}
        {can("WALLETS_MANAGE") ? <Button size="sm" loading={settle.isPending} onClick={() => settle.mutate(undefined)}><RefreshCw />Settle open invoices</Button> : null}
      </> : null}>
      {!data ? <Skeleton className="h-64" /> : (
        <div className="grid gap-6">
          <div className="grid gap-3 sm:grid-cols-3">
            <Tile label="Balance" value={money(data.balance)} />
            <Tile label="Reserved for loading" value={money(data.reserved)} />
            <Tile label="Available" value={money(data.available)} strong />
          </div>
          {trend.length > 2 ? (
            <div className="rounded-xl border border-border bg-surface p-4">
              <p className="mb-2 text-[12px] text-muted">Balance after each movement</p>
              <Sparkline data={trend} labels={lines.slice(-40).map((l) => date(l.date))} format={(v) => money(v)} height={70} tone="accent" />
            </div>
          ) : null}
          <MiniTable rows={[...lines].reverse()} cols={[
            { h: "Date", c: (l) => <span className="text-muted">{date(l.date)}</span> },
            { h: "Movement", c: (l) => <div><p className="font-mono text-[12px]">{l.sourceNo}</p><p className="text-[11.5px] text-faint">{l.memo}</p></div> },
            { h: "In", right: true, c: (l) => toNumber(l.in) ? <span className="text-good">{money(l.in)}</span> : "" },
            { h: "Out", right: true, c: (l) => toNumber(l.out) ? money(l.out) : "" },
            { h: "Balance", right: true, c: (l) => <span className="font-medium">{money(l.balance)}</span> },
          ]} />
        </div>
      )}
    </Sheet>
  );
}

function Tile({ label, value, strong }: { label: string; value: string; strong?: boolean }) {
  return (
    <div className="rounded-xl border border-border bg-surface p-3.5">
      <p className="text-[12px] text-muted">{label}</p>
      <p className={cn("mt-0.5 font-semibold tabular", strong ? "text-[20px] text-violet" : "text-[18px] text-ink")}>{value}</p>
    </div>
  );
}
