"use client";

import { ChevronLeft, ChevronRight, ChevronsLeft, ChevronsRight } from "lucide-react";
import * as React from "react";
import { cn } from "../lib/cn";
import { Button } from "./primitives";

export const PAGE_SIZES = [10, 15, 25, 50] as const;

/**
 * Paging under a list: which rows are showing, how many per page, and the pages. Shown once a list is
 * longer than the smallest page, so short lists stay uncluttered.
 */
export function Pagination({ page, pageSize, total, onPageChange, onPageSizeChange, sizes = PAGE_SIZES, className }: {
  page: number;
  pageSize: number;
  total: number;
  onPageChange: (page: number) => void;
  onPageSizeChange?: (size: number) => void;
  sizes?: readonly number[];
  className?: string;
}) {
  const pages = Math.max(1, Math.ceil(total / pageSize));
  if (total <= Math.min(pageSize, sizes[0] ?? pageSize)) return null;
  const first = page * pageSize + 1;
  const last = Math.min(total, (page + 1) * pageSize);
  const go = (p: number) => onPageChange(Math.max(0, Math.min(pages - 1, p)));

  return (
    <nav aria-label="Pages" className={cn("flex flex-wrap items-center justify-between gap-x-4 gap-y-2 border-t border-border px-4 py-2.5 text-[12.5px] text-muted", className)}>
      <span className="tabular">
        <span className="font-medium text-fg">{first.toLocaleString()}–{last.toLocaleString()}</span> of {total.toLocaleString()}
      </span>
      <div className="flex flex-wrap items-center gap-3">
        {onPageSizeChange ? (
          <label className="flex items-center gap-2">
            <span>Rows</span>
            <select value={pageSize} aria-label="Rows per page" onChange={(e) => onPageSizeChange(Number(e.target.value))}
              className="h-8 rounded-md border border-border-strong bg-surface px-2 text-[12.5px] text-fg outline-none focus:border-accent">
              {sizes.map((s) => <option key={s} value={s}>{s}</option>)}
            </select>
          </label>
        ) : null}
        {pages > 1 ? (
          <div className="flex items-center gap-0.5">
            <Button size="icon-sm" variant="ghost" disabled={page === 0} onClick={() => go(0)} aria-label="First page"><ChevronsLeft /></Button>
            <Button size="icon-sm" variant="ghost" disabled={page === 0} onClick={() => go(page - 1)} aria-label="Previous page"><ChevronLeft /></Button>
            {pageWindow(page, pages).map((p, i) =>
              p === null ? (
                <span key={`gap-${i}`} className="px-1 text-faint" aria-hidden>…</span>
              ) : (
                <button key={p} type="button" onClick={() => go(p)} aria-label={`Page ${p + 1}`} aria-current={p === page ? "page" : undefined}
                  className={cn("h-8 min-w-8 rounded-md px-2 text-[12.5px] font-medium tabular transition-colors",
                    p === page ? "bg-accent-soft text-accent-ink" : "text-muted hover:bg-surface-3 hover:text-fg")}>
                  {p + 1}
                </button>
              ),
            )}
            <Button size="icon-sm" variant="ghost" disabled={page + 1 >= pages} onClick={() => go(page + 1)} aria-label="Next page"><ChevronRight /></Button>
            <Button size="icon-sm" variant="ghost" disabled={page + 1 >= pages} onClick={() => go(pages - 1)} aria-label="Last page"><ChevronsRight /></Button>
          </div>
        ) : null}
      </div>
    </nav>
  );
}

/** Page numbers around the current one, with the first and last always reachable. */
function pageWindow(page: number, pages: number): (number | null)[] {
  if (pages <= 7) return Array.from({ length: pages }, (_, i) => i);
  const out: (number | null)[] = [0];
  const start = Math.max(1, Math.min(page - 1, pages - 4));
  const end = Math.min(pages - 2, Math.max(page + 1, 3));
  if (start > 1) out.push(null);
  for (let p = start; p <= end; p++) out.push(p);
  if (end < pages - 2) out.push(null);
  out.push(pages - 1);
  return out;
}

/**
 * Paging for a list held in memory. Returns the rows of the current page and the props for
 * {@link Pagination}. Goes back to the first page when the list changes length (a new filter),
 * and stays put when the same list refreshes (live updates).
 */
export function usePaged<T>(rows: readonly T[] | undefined, initialSize = 15) {
  const all = rows ?? [];
  const [page, setPage] = React.useState(0);
  const [pageSize, setPageSize] = React.useState(initialSize);
  const length = all.length;
  React.useEffect(() => setPage(0), [length]);
  const pages = Math.max(1, Math.ceil(length / pageSize));
  const current = Math.min(page, pages - 1);
  return {
    rows: all.slice(current * pageSize, (current + 1) * pageSize),
    pager: {
      page: current, pageSize, total: length, onPageChange: setPage,
      onPageSizeChange: (s: number) => { setPageSize(s); setPage(0); },
    },
  };
}
