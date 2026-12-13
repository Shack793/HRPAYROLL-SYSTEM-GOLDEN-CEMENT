"use client";

import {
  type ColumnDef,
  flexRender,
  getCoreRowModel,
  getPaginationRowModel,
  getSortedRowModel,
  type SortingState,
  useReactTable,
} from "@tanstack/react-table";
import { ArrowDown, ArrowUp } from "lucide-react";
import * as React from "react";
import { cn } from "../lib/cn";
import { Pagination } from "./pagination";
import { Skeleton } from "./primitives";

export type { ColumnDef } from "@tanstack/react-table";

/**
 * The list every screen uses: sticky header, sortable columns, row selection for bulk actions,
 * keyboard navigation (j / k to move, Enter to open), skeleton rows while loading, a totals footer
 * and paging: by the server when {@code onPageChange} is given, otherwise in the browser (15 rows a
 * page by default; sorting still covers every row).
 */
export function DataTable<T>({
  columns, data, loading, onRowClick, empty, footer, selectable, selected, onSelectedChange, getRowId,
  page, pageSize, total, onPageChange, onPageSizeChange, paginate = true, dense, className, rowClassName,
}: {
  columns: ColumnDef<T, unknown>[];
  data: T[] | undefined;
  loading?: boolean;
  onRowClick?: (row: T) => void;
  empty?: React.ReactNode;
  footer?: React.ReactNode;
  selectable?: boolean;
  selected?: Set<string>;
  onSelectedChange?: (s: Set<string>) => void;
  getRowId?: (row: T) => string;
  page?: number;
  pageSize?: number;
  total?: number;
  onPageChange?: (page: number) => void;
  onPageSizeChange?: (size: number) => void;
  /** Set false for short reference lists that read better whole. */
  paginate?: boolean;
  dense?: boolean;
  className?: string;
  rowClassName?: (row: T) => string | undefined;
}) {
  const [sorting, setSorting] = React.useState<SortingState>([]);
  const [cursor, setCursor] = React.useState(-1);
  const rows = data ?? [];
  const server = Boolean(onPageChange);
  const local = paginate && !server;
  const [localPage, setLocalPage] = React.useState(0);
  const [localSize, setLocalSize] = React.useState(pageSize ?? 15);
  // A new filter changes the length: start again at page 1. A live refresh keeps the page.
  React.useEffect(() => setLocalPage(0), [rows.length]);
  const localPages = Math.max(1, Math.ceil(rows.length / localSize));
  const currentLocal = Math.min(localPage, localPages - 1);
  const table = useReactTable({
    data: rows,
    columns,
    state: { sorting, ...(local ? { pagination: { pageIndex: currentLocal, pageSize: localSize } } : {}) },
    onSortingChange: setSorting,
    getCoreRowModel: getCoreRowModel(),
    getSortedRowModel: getSortedRowModel(),
    ...(local ? { getPaginationRowModel: getPaginationRowModel() } : {}),
    autoResetPageIndex: false,
    getRowId: getRowId ? (r) => getRowId(r) : undefined,
  });
  const visible = table.getRowModel().rows;
  const bodyRef = React.useRef<HTMLTableSectionElement>(null);

  React.useEffect(() => setCursor(-1), [data]);

  const onKeyDown = (e: React.KeyboardEvent) => {
    if (e.target instanceof HTMLInputElement) return;
    if (e.key === "j" || e.key === "ArrowDown") {
      e.preventDefault();
      setCursor((c) => Math.min(visible.length - 1, c + 1));
    } else if (e.key === "k" || e.key === "ArrowUp") {
      e.preventDefault();
      setCursor((c) => Math.max(0, c - 1));
    } else if (e.key === "Enter" && cursor >= 0 && onRowClick) {
      onRowClick(visible[cursor].original);
    }
  };

  React.useEffect(() => {
    if (cursor < 0) return;
    bodyRef.current?.children[cursor]?.scrollIntoView({ block: "nearest" });
  }, [cursor]);

  const allIds = getRowId ? rows.map(getRowId) : [];
  const allSelected = selectable && allIds.length > 0 && allIds.every((id) => selected?.has(id));
  const toggleAll = () => onSelectedChange?.(allSelected ? new Set() : new Set(allIds));
  const toggle = (id: string) => {
    const next = new Set(selected);
    if (next.has(id)) next.delete(id);
    else next.add(id);
    onSelectedChange?.(next);
  };

  const cell = dense ? "px-3 py-2" : "px-4 py-3";

  return (
    <div className={cn("overflow-hidden rounded-xl border border-border bg-surface shadow-card", className)}>
      <div className="overflow-x-auto scrollbar-thin" tabIndex={0} onKeyDown={onKeyDown} aria-label="Table, use j and k to move">
        <table className="w-full border-collapse text-[13.5px]">
          <thead className="sticky top-0 z-10 bg-surface-2">
            {table.getHeaderGroups().map((hg) => (
              <tr key={hg.id} className="border-b border-border">
                {selectable ? (
                  <th className="w-10 px-4 py-2.5">
                    <input type="checkbox" checked={!!allSelected} onChange={toggleAll} aria-label="Select all" className="size-4 accent-[var(--accent)]" />
                  </th>
                ) : null}
                {hg.headers.map((h) => {
                  const align = (h.column.columnDef.meta as { align?: string } | undefined)?.align;
                  const sorted = h.column.getIsSorted();
                  return (
                    <th key={h.id}
                      className={cn("whitespace-nowrap px-4 py-2.5 text-[11.5px] font-semibold uppercase tracking-[0.06em] text-muted",
                        align === "right" ? "text-right" : "text-left", h.column.getCanSort() && "cursor-pointer select-none hover:text-fg")}
                      onClick={h.column.getCanSort() ? h.column.getToggleSortingHandler() : undefined}>
                      <span className={cn("inline-flex items-center gap-1", align === "right" && "flex-row-reverse")}>
                        {h.isPlaceholder ? null : flexRender(h.column.columnDef.header, h.getContext())}
                        {sorted === "asc" ? <ArrowUp className="size-3" /> : sorted === "desc" ? <ArrowDown className="size-3" /> : null}
                      </span>
                    </th>
                  );
                })}
              </tr>
            ))}
          </thead>
          <tbody ref={bodyRef}>
            {loading && rows.length === 0
              ? Array.from({ length: 6 }).map((_, i) => (
                  <tr key={i} className="border-b border-border last:border-0">
                    {selectable ? <td className={cell} /> : null}
                    {columns.map((_, j) => (
                      <td key={j} className={cell}><Skeleton className="h-4 w-[70%]" /></td>
                    ))}
                  </tr>
                ))
              : visible.map((row, i) => {
                  const id = getRowId ? getRowId(row.original) : row.id;
                  return (
                    <tr key={row.id}
                      onClick={onRowClick ? () => onRowClick(row.original) : undefined}
                      className={cn("border-b border-border transition-colors last:border-0",
                        onRowClick && "cursor-pointer hover:bg-surface-2",
                        cursor === i && "bg-accent-soft/60",
                        selected?.has(id) && "bg-accent-soft/40",
                        rowClassName?.(row.original))}>
                      {selectable ? (
                        <td className={cell} onClick={(e) => e.stopPropagation()}>
                          <input type="checkbox" checked={!!selected?.has(id)} onChange={() => toggle(id)} aria-label="Select row" className="size-4 accent-[var(--accent)]" />
                        </td>
                      ) : null}
                      {row.getVisibleCells().map((c) => {
                        const align = (c.column.columnDef.meta as { align?: string } | undefined)?.align;
                        return (
                          <td key={c.id} className={cn(cell, "align-middle", align === "right" && "whitespace-nowrap text-right tabular")}>
                            {flexRender(c.column.columnDef.cell, c.getContext())}
                          </td>
                        );
                      })}
                    </tr>
                  );
                })}
          </tbody>
          {footer && rows.length > 0 ? (
            <tfoot className="border-t border-border-strong bg-surface-2 font-semibold">
              <tr><td colSpan={table.getVisibleFlatColumns().length + (selectable ? 1 : 0)} className="px-4 py-2.5">{footer}</td></tr>
            </tfoot>
          ) : null}
        </table>
      </div>
      {!loading && rows.length === 0 ? empty : null}
      {server && total !== undefined && pageSize ? (
        <Pagination page={page ?? 0} pageSize={pageSize} total={total} onPageChange={onPageChange!} onPageSizeChange={onPageSizeChange} />
      ) : null}
      {local && !loading ? (
        <Pagination page={currentLocal} pageSize={localSize} total={rows.length} onPageChange={setLocalPage}
          onPageSizeChange={(s) => { setLocalSize(s); setLocalPage(0); }} />
      ) : null}
    </div>
  );
}
