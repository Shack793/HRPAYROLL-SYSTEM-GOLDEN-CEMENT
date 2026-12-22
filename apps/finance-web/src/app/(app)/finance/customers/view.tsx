"use client";
import { Can } from "@/components/can";

import type { CustomerView } from "@pms/api-client";
import { Badge, Button, type ColumnDef, DataTable, EmptyState, humanize, Meter, money, PageHeader, Segmented, StatCard, StatGrid, StatusBadge, toNumber } from "@pms/ui";
import { Plus, Users } from "lucide-react";
import { useRouter } from "next/navigation";
import { parseAsInteger, parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import { CATEGORIES, categoryLabel, CustomerForm } from "@/components/customer-form";
import { SearchBox, Toolbar } from "@/components/toolbar";
import { type Paged, useApi } from "@/lib/api";
import { parseAsFlag } from "@/lib/flags";
import { useCan } from "@/lib/me";

type DeskRow = { id: string; account_type: string; open_balance: string; overdue: string; oldest_overdue_days: number; utilisation: string | null; hold_reasons: string | null; deposits: string };

/** What each figure card shows in the table when clicked. */
const FLAGS: Record<string, { label: string; test: (d: DeskRow | undefined) => boolean }> = {
  owing: { label: "owing on invoices", test: (d) => toNumber(d?.open_balance) > 0 },
  overdue: { label: "with overdue invoices", test: (d) => toNumber(d?.overdue) > 0 },
  attention: { label: "on hold or over their limit", test: (d) => !!d?.hold_reasons || toNumber(d?.utilisation) >= 100 },
  wallet: { label: "with money in a prepaid wallet", test: (d) => d?.account_type !== "ACCOUNT" && toNumber(d?.deposits) > 0 },
};
type Row = CustomerView & { desk?: DeskRow };

export default function CustomersPage() {
  const can = useCan();
  const router = useRouter();
  const [creating, setCreating] = useQueryState("new", parseAsFlag);
  const [q, setQ] = useQueryState("q", parseAsString.withDefault(""));
  const [type, setType] = useQueryState("type", parseAsString.withDefault(""));
  const [category, setCategory] = useQueryState("category", parseAsString.withDefault(""));
  const [page, setPage] = useQueryState("page", parseAsInteger.withDefault(0));
  const [size, setSize] = useQueryState("size", parseAsInteger.withDefault(25));
  const [rawFlag, setFlag] = useQueryState("show", parseAsString.withDefault(""));
  const flag = FLAGS[rawFlag] ? rawFlag : "";
  // A card filter needs every distributor's balance, so it reads the whole list (at most 500) and pages in the browser.
  const list = useApi<Paged<CustomerView>>("/api/v1/customers", flag ? { q, accountType: type, category, page: 0, size: 500 } : { q, accountType: type, category, page, size }, { keepPrevious: true });
  const desk = useApi<DeskRow[]>("/api/v1/credit/desk");

  const rows = React.useMemo<Row[] | undefined>(() => {
    const byId = new Map((desk.data ?? []).map((d) => [d.id, d]));
    const all = list.data?.items.map((c) => ({ ...c, desk: byId.get(c.id!) }));
    return flag ? all?.filter((c) => FLAGS[flag].test(c.desk)) : all;
  }, [list.data, desk.data, flag]);
  const d = desk.data ?? [];
  const sum = (pick: (r: DeskRow) => unknown, rows = d) => rows.reduce((n, r) => n + toNumber(pick(r) as string), 0);
  const owing = d.filter(FLAGS.owing.test);
  const late = d.filter(FLAGS.overdue.test);
  const attention = d.filter(FLAGS.attention.test);
  const wallets = d.filter(FLAGS.wallet.test);
  const oldest = Math.max(0, ...late.map((r) => Number(r.oldest_overdue_days) || 0));
  const show = (f: string) => { setFlag(flag === f ? null : f); setPage(0); };

  const columns = React.useMemo<ColumnDef<Row, unknown>[]>(() => [
    { accessorKey: "name", header: "Distributor", cell: ({ row: { original: c } }) => (
      <div className="min-w-0"><p className="truncate font-medium text-fg">{c.name}</p><p className="text-[11.5px] text-faint">{c.code}{c.tin ? ` · ${c.tin}` : ""}</p></div>
    ) },
    { accessorKey: "category", header: "Category", cell: ({ row: { original: c } }) => <span className="text-muted">{categoryLabel(c.category)}</span> },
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
      <StatGrid className="mb-5">
        <StatCard label="Trade receivables" value={desk.data ? sum((r) => r.open_balance) : null} money onClick={() => show("owing")} active={flag === "owing"}
          sub={`${owing.length} distributor${owing.length === 1 ? "" : "s"} with open invoices`} />
        <StatCard label="Overdue" value={desk.data ? sum((r) => r.overdue) : null} money tone={late.length ? "bad" : undefined} onClick={() => show("overdue")} active={flag === "overdue"}
          sub={late.length ? <span className="text-bad">{late.length} distributor{late.length === 1 ? "" : "s"} · oldest {oldest} day{oldest === 1 ? "" : "s"}</span> : "Nobody is overdue"} />
        <StatCard label="On hold or over limit" value={desk.data ? attention.length : null} tone={attention.length ? "warn" : undefined} onClick={() => show("attention")} active={flag === "attention"}
          sub={`${d.filter((r) => r.hold_reasons).length} on credit hold · ${d.filter((r) => toNumber(r.utilisation) >= 100).length} over their limit`} />
        <StatCard label="In prepaid wallets" value={desk.data ? sum((r) => r.deposits, wallets) : null} money tone="violet" onClick={() => show("wallet")} active={flag === "wallet"}
          sub={`${wallets.length} prepaid or cash account${wallets.length === 1 ? "" : "s"} holding money`} />
      </StatGrid>
      <Toolbar>
        <SearchBox value={q} onChange={(v) => { setQ(v || null); setPage(0); }} placeholder="Name, code, TIN or phone" />
        <Segmented value={type} onChange={(v) => { setType(v || null); setPage(0); }} options={[
          { value: "", label: "All" }, { value: "ACCOUNT", label: "On credit" }, { value: "PREPAID", label: "Prepaid" }, { value: "CASH", label: "Cash" },
        ]} />
        <select value={category} onChange={(e) => { setCategory(e.target.value || null); setPage(0); }} aria-label="Category"
          className="h-9 rounded-lg border border-border bg-surface px-3 text-[13px] text-fg">
          <option value="">Every category</option>{CATEGORIES.map((c) => <option key={c.value} value={c.value}>{c.label}</option>)}
        </select>
      </Toolbar>
      {flag ? (
        <div className="mb-3 flex flex-wrap items-center gap-2 rounded-lg bg-accent-soft px-3 py-1.5 text-[12.5px] text-accent-ink">
          <span className="min-w-0 flex-1">{rows?.length ?? 0} distributor{rows?.length === 1 ? "" : "s"} {FLAGS[flag].label}</span>
          <button type="button" onClick={() => setFlag(null)} className="font-semibold hover:underline">Show all</button>
        </div>
      ) : null}
      {flag ? (
        <DataTable key={flag} columns={columns} data={rows} loading={list.isLoading || desk.isLoading} onRowClick={(c) => router.push(`/finance/customers/${c.id}`)} getRowId={(c) => c.id!}
          empty={<EmptyState icon={<Users />} title="No distributors match" />} />
      ) : (
        <DataTable columns={columns} data={rows} loading={list.isLoading} onRowClick={(c) => router.push(`/finance/customers/${c.id}`)} getRowId={(c) => c.id!}
          page={page} pageSize={size} onPageSizeChange={(s) => { setSize(s === 25 ? null : s); setPage(0); }} total={list.data?.total} onPageChange={setPage}
          empty={<EmptyState icon={<Users />} title="No distributors match" />} />
      )}
      <Can any={["CUSTOMERS_EDIT"]}><CustomerForm open={creating && can("CUSTOMERS_EDIT")} onClose={() => setCreating(null)} /></Can>
    </>
  );
}
