"use client";

import { Button, date, NativeSelect, PageHeader, Pagination, Skeleton } from "@pms/ui";
import { Plus } from "lucide-react";
import * as React from "react";
import { DateRange, SearchBox, Toolbar } from "@/components/toolbar";
import { type Paged, useApi } from "@/lib/api";
import { CORR, type LetterView, type Options, PRIORITY, STATUS, STATUSES_OUT } from "@/lib/correspondence";
import { useCan } from "@/lib/me";
import { LetterDetailSheet, LetterDialog, LetterStatusBadge, PriorityBadge } from "../parts";

export default function OutgoingRegister() {
  const can = useCan();
  const options = useApi<Options>(`${CORR}/options`);
  const [q, setQ] = React.useState("");
  const [status, setStatus] = React.useState("");
  const [priority, setPriority] = React.useState("");
  const [from, setFrom] = React.useState("");
  const [to, setTo] = React.useState("");
  const [page, setPage] = React.useState(0);
  const [size, setSize] = React.useState(50);
  const [openId, setOpenId] = React.useState<string | null>(null);
  const [creating, setCreating] = React.useState(false);
  const list = useApi<Paged<LetterView>>(`${CORR}/letters`,
    { direction: "OUT", status, priority, q, from, to, page, size }, { keepPrevious: true });
  React.useEffect(() => { setPage(0); }, [q, status, priority, from, to]);
  const rows = list.data?.items ?? [];
  const manage = can("CORRESPONDENCE_MANAGE");
  return (
    <>
      <PageHeader eyebrow="Correspondence" title="Outgoing letters" description="Letters from the company: draft them, send them to the general manager for approval, then dispatch and close them."
        actions={manage ? <Button variant="primary" onClick={() => setCreating(true)}><Plus className="size-4" />Draft letter</Button> : undefined} />
      <Toolbar>
        <SearchBox value={q} onChange={setQ} placeholder="Find by reference, subject or addressee" />
        <NativeSelect value={status} onChange={(e) => setStatus(e.target.value)} className="h-9 w-auto" aria-label="Status">
          <option value="">Any status</option>
          {STATUSES_OUT.map((s) => <option key={s} value={s}>{STATUS[s]?.[0] ?? s}</option>)}
        </NativeSelect>
        <NativeSelect value={priority} onChange={(e) => setPriority(e.target.value)} className="h-9 w-auto" aria-label="Priority">
          <option value="">Any priority</option>
          {Object.keys(PRIORITY).map((p) => <option key={p} value={p}>{PRIORITY[p][0]}</option>)}
        </NativeSelect>
        <DateRange from={from} to={to} onChange={(a, b) => { setFrom(a); setTo(b); }} />
      </Toolbar>
      {list.isLoading ? <Skeleton className="h-72" /> : (
        <div className="overflow-x-auto rounded-xl border border-border bg-surface">
          <table className="w-full text-[13px]">
            <thead>
              <tr className="border-b border-border bg-surface-2 text-left text-[11.5px] font-semibold uppercase tracking-[0.06em] text-faint">
                <th className="whitespace-nowrap px-3 py-2">Reference</th>
                <th className="whitespace-nowrap px-3 py-2">Subject</th>
                <th className="whitespace-nowrap px-3 py-2">Category</th>
                <th className="whitespace-nowrap px-3 py-2">Priority</th>
                <th className="whitespace-nowrap px-3 py-2">Status</th>
                <th className="whitespace-nowrap px-3 py-2">Letter date</th>
                <th className="whitespace-nowrap px-3 py-2">Signatory</th>
              </tr>
            </thead>
            <tbody>
              {!rows.length ? (
                <tr><td colSpan={7} className="px-3 py-8 text-center text-muted">No outgoing letters match.</td></tr>
              ) : rows.map((l) => (
                <tr key={l.id} onClick={() => setOpenId(l.id)} className="cursor-pointer border-b border-border last:border-0 hover:bg-surface-2">
                  <td className="whitespace-nowrap px-3 py-2 font-medium text-ink">{l.referenceNo}</td>
                  <td className="px-3 py-2">
                    <p className="max-w-md truncate font-medium text-ink">{l.subject}</p>
                    <p className="text-[12px] text-muted">To {l.correspondent}</p>
                  </td>
                  <td className="whitespace-nowrap px-3 py-2 text-muted">{l.category}</td>
                  <td className="whitespace-nowrap px-3 py-2"><PriorityBadge priority={l.priority} /></td>
                  <td className="whitespace-nowrap px-3 py-2"><LetterStatusBadge status={l.status} /></td>
                  <td className="whitespace-nowrap px-3 py-2 text-muted">{date(l.letterDate)}</td>
                  <td className="whitespace-nowrap px-3 py-2 text-muted">{l.signatory || "—"}</td>
                </tr>
              ))}
            </tbody>
          </table>
          <Pagination page={list.data?.page ?? page} pageSize={list.data?.size ?? size} total={list.data?.total ?? 0}
            onPageChange={setPage} onPageSizeChange={(s) => { setSize(s); setPage(0); }} />
        </div>
      )}
      <LetterDetailSheet id={openId} onClose={() => setOpenId(null)} />
      {manage && options.data ? (
        <LetterDialog open={creating} onClose={() => setCreating(false)} direction="OUT" options={options.data}
          onSaved={(l) => { setCreating(false); setOpenId(l.id); }} />
      ) : null}
    </>
  );
}
