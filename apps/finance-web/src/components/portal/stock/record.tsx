"use client";

import { Badge, cn, type ColumnDef, DataTable, dateTime, NativeSelect, Segmented } from "@pms/ui";
import { ScrollText } from "lucide-react";
import Link from "next/link";
import * as React from "react";
import { HistoryFold } from "@/components/history-fold";
import { type Paged, useApi } from "@/lib/api";
import { MOVE, MOVE_FILTERS, qty, signed, type StockMove, type StockProduct } from "@/lib/stock";

/**
 * Every bag in and out of the store, newest first, with the balance after it. Lines are never changed or deleted: a
 * mistake is put right by a count or a correction, which shows here too.
 */
export function StockRecord({ products, sku, onSku, open, onOpenChange }: {
  products: StockProduct[]; sku: string; onSku: (s: string) => void; open: boolean; onOpenChange: (open: boolean) => void;
}) {
  const [kind, setKind] = React.useState<string>("ALL");
  const [page, setPage] = React.useState(0);
  const [size, setSize] = React.useState(15);
  React.useEffect(() => setPage(0), [sku, kind]);
  const moves = useApi<Paged<StockMove>>("/api/v1/portal/stock/moves", { sku: sku || undefined, kind, page, size }, { keepPrevious: true, refetchInterval: 30_000 });
  const byId = React.useMemo(() => new Map(products.map((p) => [p.sku, p])), [products]);

  const cols = React.useMemo<ColumnDef<StockMove, unknown>[]>(() => [
    { id: "when", header: "When", cell: ({ row: { original: m } }) => <span className="whitespace-nowrap text-muted">{dateTime(m.created_at)}</span> },
    ...(sku ? [] : [{ id: "product", header: "Product", cell: ({ row: { original: m } }) => <span className="font-medium text-fg">{byId.get(m.sku)?.name ?? m.sku}</span> } as ColumnDef<StockMove, unknown>]),
    { id: "what", header: "What", cell: ({ row: { original: m } }) => {
      const k = MOVE[m.kind];
      const link = m.retailer_order_id ? `/portal/retailer-orders/${m.retailer_order_id}` : m.order_id ? `/portal/orders/${m.order_id}` : null;
      return (
        <div className="grid gap-0.5">
          <span className="flex flex-wrap items-center gap-2"><Badge tone={k?.tone ?? "neutral"}>{k?.label ?? m.kind}</Badge>
            {m.ref ? link ? <Link href={link} className="font-mono text-[12px] text-accent-ink hover:underline" onClick={(e) => e.stopPropagation()}>{m.ref}</Link>
              : <span className="font-mono text-[12px] text-muted">{m.ref}</span> : null}</span>
          {m.note ? <span className="text-[12px] text-muted">{m.note}</span> : null}
        </div>
      );
    } },
    { id: "change", header: "Change", meta: { align: "right" }, cell: ({ row: { original: m } }) => {
      const p = byId.get(m.sku);
      return <span className={cn("font-semibold tabular", Number(m.quantity) > 0 ? "text-good" : "text-bad")}>{signed(m.quantity)} <span className="font-normal text-faint">{p?.uom === "TONNE" ? "t" : ""}</span></span>;
    } },
    { id: "balance", header: "In store after", meta: { align: "right" }, cell: ({ row: { original: m } }) => <span className="tabular text-fg">{qty(m.balance, byId.get(m.sku)?.uom)}</span> },
    { id: "by", header: "By", cell: ({ row: { original: m } }) => <span className="text-muted">{m.created_name ?? "—"}</span> },
  ], [byId, sku]);

  const newest = moves.data?.items[0];
  const product = sku ? byId.get(sku)?.name : null;
  return (
    <HistoryFold id="record" title={product ? `Stock record · ${product}` : "Stock record"} icon={<ScrollText />} noun="entry"
      count={moves.data?.total ?? 0} open={open} onOpenChange={onOpenChange}
      empty={moves.isLoading ? "Loading…" : "Your record starts with your first count."}
      latest={newest ? { text: `${MOVE[newest.kind]?.label ?? newest.kind} ${signed(newest.quantity)}${sku ? "" : ` · ${byId.get(newest.sku)?.name ?? newest.sku}`}`, at: newest.created_at } : null}>
      <div className="mb-3 flex flex-wrap items-center justify-between gap-3">
        <p className="max-w-[560px] text-[12.5px] text-muted">Every bag in and out. Nothing here is ever changed or deleted: a count or a correction puts a mistake right, and shows here too.</p>
        <NativeSelect aria-label="Product" value={sku} onChange={(e) => onSku(e.target.value)} className="w-auto min-w-[200px]">
          <option value="">All products</option>
          {products.filter((p) => p.stocked).map((p) => <option key={p.sku} value={p.sku}>{p.name}</option>)}
        </NativeSelect>
      </div>
      <div className="-mx-1 mb-3 overflow-x-auto px-1 pb-1">
        <Segmented value={kind} onChange={setKind} options={MOVE_FILTERS.map((f) => ({ value: f.value, label: f.label }))} />
      </div>
      <DataTable columns={cols} data={moves.data?.items} loading={moves.isLoading} getRowId={(m) => m.id} dense
        page={page} pageSize={size} total={moves.data?.total} onPageChange={setPage} onPageSizeChange={(s) => { setSize(s); setPage(0); }}
        empty={kind === "ALL" && !sku ? "Your record starts with your first count." : "Nothing like that yet."} />
    </HistoryFold>
  );
}
