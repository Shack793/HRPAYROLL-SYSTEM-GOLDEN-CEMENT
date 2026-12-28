"use client";

import { Badge, type ColumnDef, DataTable, humanize, NativeSelect, PageHeader, pctChange, relative, Segmented, StatCard, StatGrid, toNumber } from "@pms/ui";
import { useRouter } from "next/navigation";
import { parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import { SearchBox } from "@/components/toolbar";
import { api, useAction, useApi } from "@/lib/api";
import { useCan } from "@/lib/me";

type Row = {
  id: string; code: string; name: string; segment: string; account_type: string; status: string; region: string | null; phone: string | null;
  officer_id: string | null; officer_name: string | null; territory: string | null; last_order_at: string | null; month_tonnes: string;
  last_month_tonnes: string; last_month_to_date_tonnes?: string; open_orders: number;
};
type Member = { id: string; name: string };

const QUIET_DAYS = 30;
/** Tonnes by this day last month, so a month just started is compared like for like. */
const soFarLastMonth = (r: Row) => toNumber(r.last_month_to_date_tonnes ?? r.last_month_tonnes);
const quiet = (r: Row) => !r.last_order_at || Date.now() - Date.parse(r.last_order_at) > QUIET_DAYS * 86_400_000;
/** What each figure card shows in the table when clicked. */
const SHOW: Record<string, { label: string; test: (r: Row) => boolean }> = {
  ordering: { label: "ordering this month", test: (r) => toNumber(r.month_tonnes) > 0 },
  quiet: { label: `with no order in ${QUIET_DAYS} days`, test: quiet },
  unassigned: { label: "without a sales officer", test: (r) => !r.officer_id },
  down: { label: "behind last month so far", test: (r) => toNumber(r.month_tonnes) < soFarLastMonth(r) },
};

export default function Distributors() {
  const router = useRouter();
  const can = useCan();
  const manager = can("SALES_APPROVE");
  const [q, setQ] = useQueryState("q", parseAsString.withDefault(""));
  const [scope, setScope] = useQueryState("scope", parseAsString.withDefault("ALL"));
  const [rawShow, setShow] = useQueryState("show", parseAsString.withDefault(""));
  const show = SHOW[rawShow] ? rawShow : "";
  const list = useApi<Row[]>("/api/v1/sales/distributors", { q: q || undefined, scope: manager ? scope : undefined }, { keepPrevious: true });
  // Everyone in view (all, or the manager's "Mine"), whatever is typed in the search: the same request when nothing is.
  const everyone = useApi<Row[]>("/api/v1/sales/distributors", { scope: manager ? scope : undefined }, { keepPrevious: true });
  const total = everyone.data?.length;
  const byStatus = Object.entries((everyone.data ?? []).reduce<Record<string, number>>((m, r) => ({ ...m, [r.status]: (m[r.status] ?? 0) + 1 }), {}))
    .sort(([a], [b]) => (a === "ACTIVE" ? -1 : b === "ACTIVE" ? 1 : a.localeCompare(b)));
  const standing = !everyone.data ? undefined : !total ? "None yet"
    : byStatus.length === 1 && byStatus[0][0] === "ACTIVE" ? "All active"
    : byStatus.map(([s, n]) => `${n} ${humanize(s).toLowerCase()}`).join(" · ");
  const all = list.data ?? [];
  const rows = show ? all.filter(SHOW[show].test) : list.data;
  const count = (k: string) => all.filter(SHOW[k].test).length;
  const tonnesNow = all.reduce((n, r) => n + toNumber(r.month_tonnes), 0);
  const tonnesBefore = all.reduce((n, r) => n + toNumber(r.last_month_tonnes), 0);
  const tonnesSoFar = all.reduce((n, r) => n + soFarLastMonth(r), 0);
  const pick = (k: string) => setShow(show === k ? null : k);
  const staff = useApi<Member[]>(manager ? "/api/v1/sales/staff" : null);
  const assign = useAction((a: { id: string; officerId: string }) => api(`/api/v1/sales/distributors/${a.id}/assignment`, { method: "PUT", body: { officerId: a.officerId } }),
    { success: "Assigned", invalidate: ["/api/v1/sales"] });
  const cols = React.useMemo<ColumnDef<Row, unknown>[]>(() => [
    { accessorKey: "name", header: "Distributor", cell: ({ row: { original: r } }) => <div className="min-w-0"><p className="truncate font-medium text-fg">{r.name}</p><p className="text-[11.5px] text-faint">{r.code} · {humanize(r.segment)} · {r.region ?? "—"}</p></div> },
    { accessorKey: "account_type", header: "Pays", cell: ({ row: { original: r } }) => <Badge tone={r.account_type === "ACCOUNT" ? "accent" : r.account_type === "PREPAID" ? "violet" : "neutral"} dot={false}>{r.account_type === "ACCOUNT" ? "Credit" : humanize(r.account_type)}</Badge> },
    { accessorKey: "officer_name", header: "Sales officer", cell: ({ row: { original: r } }) => manager ? (
      <NativeSelect className="h-8 w-44 text-[13px]" aria-label={`Officer for ${r.name}`} value={r.officer_id ?? ""} onClick={(e) => e.stopPropagation()}
        onChange={(e) => e.target.value && assign.mutate({ id: r.id, officerId: e.target.value })}>
        <option value="">Not assigned</option>
        {(staff.data ?? []).map((m) => <option key={m.id} value={m.id}>{m.name}</option>)}
      </NativeSelect>
    ) : <span className="text-muted">{r.officer_name ?? "—"}</span> },
    { accessorKey: "month_tonnes", header: "This month", meta: { align: "right" }, cell: ({ row: { original: r } }) => {
      const now = toNumber(r.month_tonnes); const before = toNumber(r.last_month_tonnes);
      return <div className="text-right"><p className="font-semibold tabular">{now.toLocaleString("en-GH", { maximumFractionDigits: 0 })} t</p><p className="text-[11.5px] text-faint tabular">{before.toLocaleString("en-GH", { maximumFractionDigits: 0 })} t last month</p></div>;
    }, sortingFn: (a, b) => toNumber(a.original.month_tonnes) - toNumber(b.original.month_tonnes) },
    { accessorKey: "open_orders", header: "Open orders", meta: { align: "right" }, cell: ({ row: { original: r } }) => <span className="tabular">{r.open_orders || "—"}</span> },
    { accessorKey: "last_order_at", header: "Last order", cell: ({ row: { original: r } }) => <span className="text-muted">{r.last_order_at ? relative(r.last_order_at) : "Never"}</span> },
  ], [manager, staff.data, assign]);
  return (
    <>
      <PageHeader eyebrow="Sales" title="Distributors" />
      <StatGrid className="mb-5">
        <StatCard label="Distributors" value={total ?? null} onClick={() => setShow(null)} sub={standing} />
        <StatCard label="Tonnes this month" value={list.data ? tonnesNow : null} suffix="t" delta={tonnesSoFar ? pctChange(tonnesNow, tonnesSoFar) : null} deltaLabel="vs this point last month"
          onClick={() => pick("ordering")} active={show === "ordering"}
          sub={`${count("ordering")} distributor${count("ordering") === 1 ? "" : "s"} ordering · ${tonnesBefore.toLocaleString("en-GH", { maximumFractionDigits: 0 })} t last month`} />
        <StatCard label={`Quiet for ${QUIET_DAYS} days`} value={list.data ? count("quiet") : null} tone={count("quiet") ? "warn" : undefined} onClick={() => pick("quiet")} active={show === "quiet"}
          sub="No order lately: worth a call" />
        {manager ? (
          <StatCard label="Without a sales officer" value={list.data ? count("unassigned") : null} tone={count("unassigned") ? "warn" : undefined} onClick={() => pick("unassigned")} active={show === "unassigned"}
            sub={count("unassigned") ? "Assign them below" : "Everyone has an officer"} />
        ) : (
          <StatCard label="Behind last month" value={list.data ? count("down") : null} onClick={() => pick("down")} active={show === "down"}
            sub="Fewer tonnes than by this day last month" />
        )}
      </StatGrid>
      {show ? (
        <div className="mb-3 flex flex-wrap items-center gap-2 rounded-lg bg-accent-soft px-3 py-1.5 text-[12.5px] text-accent-ink">
          <span className="min-w-0 flex-1">{rows?.length ?? 0} distributor{rows?.length === 1 ? "" : "s"} {SHOW[show].label}</span>
          <button type="button" onClick={() => setShow(null)} className="font-semibold hover:underline">Show all</button>
        </div>
      ) : null}
      <div className="mb-4 flex flex-wrap items-center gap-2.5">
        <SearchBox value={q} onChange={(v) => setQ(v || null)} placeholder="Name, code or region" />
        {manager ? <Segmented value={scope} onChange={setScope} options={[{ value: "ALL", label: "All" }, { value: "MINE", label: "Mine" }]} /> : null}
        {q && list.data && total !== undefined ? <span className="text-[12.5px] text-muted tabular" aria-live="polite">{list.data.length} of {total}</span> : null}
      </div>
      <DataTable columns={cols} data={rows} loading={list.isLoading} getRowId={(r) => r.id} onRowClick={(r) => router.push(`/sales/distributors/${r.id}`)} empty="No distributors match." />
    </>
  );
}
