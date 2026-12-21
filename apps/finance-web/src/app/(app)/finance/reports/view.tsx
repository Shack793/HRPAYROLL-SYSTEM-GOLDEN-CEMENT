"use client";
import "@/components/payables/presentation.css";
import { Can } from "@/components/can";

import type { Definition } from "@pms/api-client";
import { Button, Card, Dialog, Field, Input, NativeSelect, PageHeader, Skeleton, EmptyState } from "@pms/ui";
import { ArrowRight, BookOpen, ChartColumn, Coins, Download, FileSpreadsheet, Landmark, Receipt, Scale, Truck } from "lucide-react";
import { AccessLink as Link } from "@/components/access-link";
import * as React from "react";
import { monthStart, today, matchesQuery, SearchBox, Toolbar } from "@/components/toolbar";
import { download, useApi } from "@/lib/api";
import { useCan } from "@/lib/me";

const GROUP_ICON: Record<string, React.ReactNode> = { Receivables: <Coins />, Tax: <Landmark />, Sales: <Truck />, Accounting: <Scale />, Payables: <Receipt /> };

export default function ReportsPage() {
  const can = useCan();
  const { data, isLoading } = useApi<Definition[]>("/api/v1/reports");
  const [pmsExport, setPmsExport] = React.useState(false);
  const [q, setQ] = React.useState("");
  const groups = new Map<string, Definition[]>();
  for (const d of (data ?? []).filter((x) => matchesQuery(q, x.title, x.description, x.group))) groups.set(d.group!, [...(groups.get(d.group!) ?? []), d]);

  return (
    <div className="ap-workspace">
      <PageHeader title="Reports" eyebrow="Finance / Reporting library" description="From individual supplier movements to the complete financial picture."
        actions={can("EXPORTS") ? <Button onClick={() => setPmsExport(true)}><FileSpreadsheet />PMS export</Button> : null} />
      <Toolbar className="ap-toolbar"><SearchBox value={q} onChange={setQ} placeholder="Find a report, e.g. VAT or ageing" /></Toolbar>
      {!isLoading && !groups.size ? <EmptyState icon={<ChartColumn />} title="No report matches" /> : null}
      {isLoading ? <div className="grid gap-4 md:grid-cols-2">{[0, 1, 2, 3].map((i) => <Skeleton key={i} className="h-44" />)}</div> : null}
      <div className="grid gap-4 md:grid-cols-2 xl:grid-cols-3">
        {[...groups.entries()].map(([group, defs]) => (
          <Card key={group} className="ap-report-card p-2">
            <p className="flex items-center gap-2 px-3 pb-1 pt-2.5 text-[12px] font-semibold uppercase tracking-[0.08em] text-faint [&_svg]:size-4">{GROUP_ICON[group] ?? <BookOpen />}{group}</p>
            {defs.map((d) => (
              <Link textOnly key={d.key} href={`/finance/reports/${d.key}`} className="group flex items-start gap-3 rounded-lg px-3 py-2.5 hover:bg-surface-2">
                <ChartColumn className="mt-0.5 size-4 shrink-0 text-faint group-hover:text-accent" />
                <span className="min-w-0 flex-1"><span className="block text-[14px] font-medium text-fg group-hover:text-accent">{d.title}</span><span className="block text-[12.5px] text-muted">{d.description}</span></span>
                <ArrowRight className="mt-0.5 size-4 shrink-0 text-faint transition-transform group-hover:translate-x-0.5 group-hover:text-accent" />
              </Link>
            ))}
          </Card>
        ))}
      </div>
      <Can any={["EXPORTS"]}><PmsExportDialog open={pmsExport} onClose={() => setPmsExport(false)} /></Can>
    </div>
  );
}

function PmsExportDialog({ open, onClose }: { open: boolean; onClose: () => void }) {
  const [layout, setLayout] = React.useState("journal");
  const [from, setFrom] = React.useState(monthStart());
  const [to, setTo] = React.useState(today());
  return (
    <Dialog className="ap-modal" open={open} onOpenChange={(o) => !o && onClose()} title="PMS ledger export"
      footer={<><Button onClick={onClose}>Cancel</Button><Button variant="primary" onClick={() => { download("/api/v1/exports/pms", { layout, from, to }); onClose(); }}><Download />Download</Button></>}>
      <div className="grid gap-4 sm:grid-cols-2">
        <Field label="What" className="sm:col-span-2"><NativeSelect value={layout} onChange={(e) => setLayout(e.target.value)}>
          <option value="journal">Journals (nominal ledger, JD/JC)</option><option value="transactions">Transactions (sales, credit notes, receipts, supplier bills and payments)</option>
        </NativeSelect></Field>
        <Field label="From"><Input type="date" value={from} onChange={(e) => setFrom(e.target.value)} /></Field>
        <Field label="To"><Input type="date" value={to} onChange={(e) => setTo(e.target.value)} /></Field>
      </div>
    </Dialog>
  );
}
