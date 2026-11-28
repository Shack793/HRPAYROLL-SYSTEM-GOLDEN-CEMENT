"use client";
import { Can } from "@/components/can";

import type { CustomerView } from "@pms/api-client";
import { Badge, Button, type ColumnDef, DataTable, EmptyState, humanize, Meter, money, PageHeader, Segmented, StatusBadge, toNumber } from "@pms/ui";
import { Plus, Users } from "lucide-react";
import { useRouter } from "next/navigation";
import { parseAsInteger, parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import { CustomerForm, SEGMENTS } from "@/components/customer-form";
import { SearchBox, Toolbar } from "@/components/toolbar";
import { type Paged, useApi } from "@/lib/api";
import { parseAsFlag } from "@/lib/flags";
import { useCan } from "@/lib/me";

type DeskRow = { id: string; open_balance: string; overdue: string; utilisation: string | null; hold_reasons: string | null; deposits: string };
type Row = CustomerView & { desk?: DeskRow };

export default function CustomersPage() {
  const can = useCan();
  const router = useRouter();
  const [creating, setCreating] = useQueryState("new", parseAsFlag);
  const [q, setQ] = useQueryState("q", parseAsString.withDefault(""));
  const [type, setType] = useQueryState("type", parseAsString.withDefault(""));
  const [segment, setSegment] = useQueryState("segment", parseAsString.withDefault(""));
  const [page, setPage] = useQueryState("page", parseAsInteger.withDefault(0));
  const [size, setSize] = useQueryState("size", parseAsInteger.withDefault(25));
  const list = useApi<Paged<CustomerView>>("/api/v1/customers", { q, accountType: type, segment, page, size }, { keepPrevious: true });
  const desk = useApi<DeskRow[]>("/api/v1/credit/desk");

  const rows = React.useMemo<Row[] | undefined>(() => {
    const byId = new Map((desk.data ?? []).map((d) => [d.id, d]));
    return list.data?.items.map((c) => ({ ...c, desk: byId.get(c.id!) }));
  }, [list.data, desk.data]);

  const columns = React.useMemo<ColumnDef<Row, unknown>[]>(() => [
    { accessorKey: "name", header: "Distributor", cell: ({ row: { original: c } }) => (
      <div className="min-w-0"><p className="truncate font-medium text-fg">{c.name}</p><p className="text-[11.5px] text-faint">{c.code}{c.tin ? ` · ${c.tin}` : ""}</p></div>
    ) },
    { accessorKey: "segment", header: "Segment", cell: ({ row: { original: c } }) => <span className="text-muted">{humanize(c.segment)}</span> },
    { accessorKey: "accountType", header: "Account", cell: ({ row: { original: c } }) => (
      <div><Badge tone={c.accountType === "ACCOUNT" ? "accent" : c.accountType === "PREPAID" ? "violet" : "neutral"} dot={false}>{humanize(c.accountType)}</Badge>
        {c.accountType === "ACCOUNT" ? <p className="mt-0.5 text-[11.5px] text-faint">{c.termsDays} days</p> : null}</div>
    ) },
    { accessorKey: "region", header: "Region", cell: ({ row: { original: c } }) => <span className="text-muted">{c.region ?? "—"}</span> },
    { id: "owed", header: "Owes", meta: { align: "right" }, cell: ({ row: { original: c } }) => {
      if (c.accountType !== "ACCOUNT") return <span className="text-[12.5px] text-violet tabular">{toNumber(c.desk?.deposits) > 0 ? `${money(c.desk?.deposits)} in wallet` : "—"}</span>;
      return <div className="text-right"><p className="font-semibold tabular">{money(c.desk?.open_balance)}</p>
        {toNumber(c.desk?.overdue) > 0 ? <p className="text-[11.5px] text-bad tabular">{money(c.desk?.overdue)} overdue</p> : null}</div>;
    }, sortingFn: (a, b) => toNumber(a.original.desk?.open_balance) - toNumber(b.original.desk?.open_balance) },
    { id: "limit", header: "Credit used", cell: ({ row: { original: c } }) => c.accountType === "ACCOUNT"
      ? <div className="w-36"><Meter value={c.desk?.utilisation == null ? null : toNumber(c.desk.utilisation)} showLabel /><p className="text-[11.5px] text-faint">of {money(c.creditLimit, { decimals: false })}</p></div>
      : <span className="text-faint">—</span> },
    { accessorKey: "status", header: "Status", cell: ({ row: { original: c } }) => (
      <div className="flex flex-wrap gap-1"><StatusBadge status={c.status} />{c.desk?.hold_reasons ? <Badge tone="warn">On hold</Badge> : null}</div>
    ) },
  ], []);

  return (
    <>
      <PageHeader title="Distributor accounts"
        actions={can("CUSTOMERS_EDIT") ? <Button variant="primary" onClick={() => setCreating(true)}><Plus />New distributor</Button> : null} />
      <Toolbar>
        <SearchBox value={q} onChange={(v) => { setQ(v || null); setPage(0); }} placeholder="Name, code, TIN or phone" />
        <Segmented value={type} onChange={(v) => { setType(v || null); setPage(0); }} options={[
          { value: "", label: "All" }, { value: "ACCOUNT", label: "On credit" }, { value: "PREPAID", label: "Prepaid" }, { value: "CASH", label: "Cash" },
        ]} />
        <select value={segment} onChange={(e) => { setSegment(e.target.value || null); setPage(0); }} aria-label="Segment"
          className="h-9 rounded-lg border border-border bg-surface px-3 text-[13px] text-fg">
          <option value="">Every segment</option>{SEGMENTS.map((s) => <option key={s} value={s}>{humanize(s)}</option>)}
        </select>
      </Toolbar>
      <DataTable columns={columns} data={rows} loading={list.isLoading} onRowClick={(c) => router.push(`/customers/${c.id}`)} getRowId={(c) => c.id!}
        page={page} pageSize={size} onPageSizeChange={(s) => { setSize(s === 25 ? null : s); setPage(0); }} total={list.data?.total} onPageChange={setPage}
        empty={<EmptyState icon={<Users />} title="No distributors match" description="Try another search, or open a new account." />} />
      <Can any={["CUSTOMERS_EDIT"]}><CustomerForm open={creating && can("CUSTOMERS_EDIT")} onClose={() => setCreating(null)} /></Can>
    </>
  );
}
