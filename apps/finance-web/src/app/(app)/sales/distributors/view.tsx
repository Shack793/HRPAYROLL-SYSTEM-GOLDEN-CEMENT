"use client";

import { Badge, type ColumnDef, DataTable, humanize, NativeSelect, PageHeader, relative, Segmented, toNumber } from "@pms/ui";
import { useRouter } from "next/navigation";
import { parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import { SearchBox } from "@/components/toolbar";
import { api, useAction, useApi } from "@/lib/api";
import { useCan } from "@/lib/me";

type Row = {
  id: string; code: string; name: string; segment: string; account_type: string; status: string; region: string | null; phone: string | null;
  officer_id: string | null; officer_name: string | null; territory: string | null; last_order_at: string | null; month_tonnes: string;
  last_month_tonnes: string; open_orders: number;
};
type Member = { id: string; name: string };

export default function Distributors() {
  const router = useRouter();
  const can = useCan();
  const manager = can("SALES_APPROVE");
  const [q, setQ] = useQueryState("q", parseAsString.withDefault(""));
  const [scope, setScope] = useQueryState("scope", parseAsString.withDefault("ALL"));
  const list = useApi<Row[]>("/api/v1/sales/distributors", { q: q || undefined, scope: manager ? scope : undefined }, { keepPrevious: true });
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
      <PageHeader eyebrow="Sales" title="Distributors" description={manager ? "Every distributor, who looks after them and how they're ordering." : "The distributors you look after."} />
      <div className="mb-4 flex flex-wrap items-center gap-2.5">
        <SearchBox value={q} onChange={(v) => setQ(v || null)} placeholder="Name, code or region" />
        {manager ? <Segmented value={scope} onChange={setScope} options={[{ value: "ALL", label: "All" }, { value: "MINE", label: "Mine" }]} /> : null}
      </div>
      <DataTable columns={cols} data={list.data} loading={list.isLoading} getRowId={(r) => r.id} onRowClick={(r) => router.push(`/sales/distributors/${r.id}`)} empty="No distributors match." />
    </>
  );
}
