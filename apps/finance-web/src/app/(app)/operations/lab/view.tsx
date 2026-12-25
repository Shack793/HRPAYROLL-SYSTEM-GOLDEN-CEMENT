// Lab dashboard: the quality flow, today's figures, what needs doing and the laboratory's safety actions.
"use client";

import { Badge, Button, Card, date, dateTime, EmptyState, PageHeader, Skeleton } from "@pms/ui";
import Link from "next/link";
import * as React from "react";
import { ConfirmDialog, Tile } from "@/components/operations/bits";
import { DepartmentActions } from "@/components/operations/hse-actions";
import { AcknowledgeFeedback } from "@/components/operations/lab-feedback";
import { MillReadings } from "@/components/operations/mill-readings";
import { MiniTable, Section } from "@/components/toolbar";
import { api, useAction, useApi } from "@/lib/api";
import { type Feedback, LAB, label, type Overview, percentOf, plural, rangeText, type Receipt, SILO_DECISION, type Silo, STAGE, trim } from "@/lib/lab";
import { useCan } from "@/lib/me";
import { Dash, invalidate, SiloDialog, Sub, useOptions } from "./parts";

const STEPS: { name: string; what: string; key: keyof Overview["flow"] }[] = [
  { name: "Raw materials", what: "Tested on receipt", key: "raw_materials" },
  { name: "Cement mill", what: "Grinding to the recipe", key: "mill" },
  { name: "Mill control", what: "Blaine, residue, SO₃, temperature", key: "mill" },
  { name: "Cement silo", what: "Stored by grade", key: "silo" },
  { name: "Bag packing", what: "Weight checks at the spouts", key: "bag_checks" },
  { name: "Bulk loading", what: "Trucks filled from the silo", key: "bulk" },
  { name: "Reference sampling", what: "Sealed and labelled", key: "reference" },
  { name: "Chemical tests", what: "SO₃, LOI, IR, chloride", key: "chemical" },
  { name: "Physical tests", what: "Strength at 2, 7 and 28 days, setting, soundness", key: "physical" },
];

export default function Dashboard() {
  const can = useCan();
  const record = can("QUALITY_RECORD");
  const approve = can("QUALITY_APPROVE");
  const q = useApi<Overview>(`${LAB}/overview`, undefined, { refetchInterval: 60_000 });
  const options = useOptions();
  const testName = (code: string) => options.data?.parameters.find((p) => p.code === code)?.label ?? code;
  const [take, setTake] = React.useState<Receipt | null>(null);
  const [ack, setAck] = React.useState<Feedback | null>(null);
  const [silo, setSilo] = React.useState<{ start: Silo | null } | null>(null);
  const sample = useAction(({ id, note }: { id: string; note: string }) => api(`${LAB}/samples`, { body: { stage: "RAW_MATERIAL", ticketId: id, note: note || undefined } }),
    { success: "Sample registered", invalidate });
  const o = q.data;
  const overdue = o?.due.filter((d) => d.overdue).length ?? 0;
  const held = o?.silos.filter((s) => s.decision === "HELD").length ?? 0;
  return (
    <>
      <PageHeader eyebrow="Laboratory" title="Lab dashboard" description="Samples, tests that are due and what needs a decision today."
        actions={<div className="flex flex-wrap gap-2">
          {record ? <Button asChild variant="primary"><Link href="/operations/lab/samples?new=1">Register sample</Link></Button> : null}
          {record ? <Button asChild variant="ghost"><Link href="/operations/lab/bags?new=1">Check bags</Link></Button> : null}
        </div>} />
      {!o ? <div className="grid grid-cols-2 gap-3 md:grid-cols-3 xl:grid-cols-6">{Array.from({ length: 6 }, (_, i) => <Skeleton key={i} className="h-24" />)}</div> : (
        <>
          <Card className="mb-4 p-4">
            <ol className="grid grid-cols-1 gap-x-6 gap-y-3 sm:grid-cols-2 lg:grid-cols-3">
              {STEPS.map((s, i) => (
                <li key={i} className="flex items-start gap-3">
                  <span className="grid size-6 shrink-0 place-items-center rounded-full bg-surface-3 text-[12px] font-semibold text-muted">{i + 1}</span>
                  <div className="min-w-0 flex-1">
                    <p className="text-[13.5px] font-medium text-ink">{s.name}</p>
                    <p className="text-[12px] text-faint">{s.what}</p>
                  </div>
                  <span className="text-[16px] font-semibold tabular text-ink" title="Today">{o.flow[s.key]}</span>
                </li>
              ))}
            </ol>
            <p className="mt-3 border-t border-border pt-3 text-[13px] text-muted">Results feed back to the mill: <span className="font-semibold text-ink">{o.flow.feedback}</span> waiting</p>
          </Card>
          <div className="mb-6 grid grid-cols-2 gap-3 md:grid-cols-3 xl:grid-cols-6">
            <Tile label="Samples today" value={o.counts.samples_today} sub={`${o.counts.testing} still testing`} />
            <Tile label="Tests due" value={o.due.length} tone={overdue ? "bad" : undefined} sub={overdue ? `${overdue} overdue` : "Today or tomorrow"} />
            <Tile label="Out of specification (7 days)" value={o.counts.out_of_spec_7} tone={o.counts.out_of_spec_7 ? "warn" : undefined} />
            <Tile label="Right first time" value={percentOf(o.counts.in_spec_30, o.counts.checked_30)} sub={`${o.counts.in_spec_30} of ${plural(o.counts.checked_30, "sample")}, 30 days`} />
            <Tile label="Bag checks today" value={o.counts.bag_checks_today} tone={o.counts.bag_checks_failed_today ? "bad" : undefined}
              sub={`${o.counts.bag_checks_failed_today} failed`} />
            <Tile label="Silos on hold" value={held} tone={held ? "bad" : undefined} />
          </div>
          <div className="grid gap-6">
            {can("MILL_LOG_VIEW") ? <MillReadings /> : null}
            {o.receipts.length ? (
              <Section title="Deliveries to test">
                <MiniTable rows={o.receipts} cols={[
                  { h: "Weighing", sort: (r) => r.weighed_at, c: (r) => <div><p className="font-mono text-[12.5px] text-ink">{r.ticket_no}</p><Sub>{dateTime(r.weighed_at)}</Sub></div> },
                  { h: "Material", sort: (r) => r.material, c: (r) => r.material ?? <Dash /> },
                  { h: "Supplier", sort: (r) => r.supplier_name, c: (r) => r.supplier_name ?? <Dash /> },
                  { h: "Truck", sort: (r) => r.vehicle_reg, c: (r) => r.vehicle_reg ? <span className="font-mono">{r.vehicle_reg}</span> : <Dash /> },
                  ...(record ? [{ h: "", c: (r: Receipt) => <Button size="sm" variant="primary" onClick={() => setTake(r)}>Take sample</Button> }] : []),
                ]} />
              </Section>
            ) : null}
            {o.due.length ? (
              <Section title="Tests due">
                <MiniTable rows={o.due} cols={[
                  { h: "Sample", sort: (d) => d.sampleNo, c: (d) => <Link className="font-mono text-accent hover:underline" href={`/operations/lab/samples?open=${d.sampleId}`}>{d.sampleNo}</Link> },
                  { h: "Test", sort: (d) => d.label, c: (d) => d.label },
                  { h: "Stage", sort: (d) => d.stage, c: (d) => <span>{label(STAGE, d.stage)}<Sub>{[d.subject, d.point].filter(Boolean).join(" · ")}</Sub></span> },
                  { h: "Due", sort: (d) => d.dueOn, c: (d) => <span className={d.overdue ? "font-semibold text-bad" : undefined}>{date(d.dueOn)}{d.overdue ? " (overdue)" : ""}</span> },
                ]} />
              </Section>
            ) : null}
            {o.feedback.length ? (
              <Section title="Mill feedback">
                <MiniTable rows={o.feedback} cols={[
                  { h: "Sample", sort: (f) => f.sampleNo, c: (f) => <Link className="font-mono text-accent hover:underline" href={`/operations/lab/samples?open=${f.sampleId}`}>{f.sampleNo}</Link> },
                  { h: "What", c: (f) => <span>{f.message}<Sub>{dateTime(f.createdAt)}</Sub></span> },
                  ...(record || can("FINISHED_GOODS_MANAGE") ? [{ h: "", c: (f: Feedback) => <Button size="sm" variant="primary" onClick={() => setAck(f)}>Acknowledge</Button> }] : []),
                ]} />
              </Section>
            ) : null}
            {record ? <DepartmentActions title="Safety actions for the laboratory" only="LABORATORY" /> : null}
            <Section title="Silos" actions={approve ? <Button size="sm" variant="primary" onClick={() => setSilo({ start: null })}>Release or hold</Button> : null}>
              {!o.silos.length ? <Card><EmptyState title="No silo decision recorded yet" /></Card> : (
                <div className="grid gap-3 sm:grid-cols-2 xl:grid-cols-3">
                  {o.silos.map((s) => (
                    <div key={s.id} className="rounded-xl border border-border bg-surface p-4 shadow-card">
                      <div className="flex items-start justify-between gap-2">
                        <div><p className="text-[14px] font-semibold text-ink">{s.silo}</p><p className="text-[12.5px] text-muted">{s.subject}</p></div>
                        <Badge tone={SILO_DECISION[s.decision][1]}>{SILO_DECISION[s.decision][0]}</Badge>
                      </div>
                      <p className="mt-2 text-[12.5px] text-muted">
                        {s.sampleNo ? <>Based on <Link className="font-mono text-accent hover:underline" href={`/operations/lab/samples?open=${s.sampleId}`}>{s.sampleNo}</Link>. </> : null}
                        By {s.decidedName ?? "—"}, {dateTime(s.decidedAt)}
                      </p>
                      {s.note ? <p className="mt-1 text-[12.5px] text-faint">{s.note}</p> : null}
                      {approve ? <Button className="mt-3" size="sm" variant="ghost" onClick={() => setSilo({ start: s })}>Release or hold</Button> : null}
                    </div>
                  ))}
                </div>
              )}
            </Section>
            {o.outOfSpec.length ? (
              <Section title="Out of specification (7 days)">
                <MiniTable rows={o.outOfSpec} cols={[
                  { h: "Sample", sort: (r) => r.sample_no, c: (r) => <Link className="font-mono text-accent hover:underline" href={`/operations/lab/samples?open=${r.sample_id}`}>{r.sample_no}</Link> },
                  { h: "Stage", sort: (r) => r.stage, c: (r) => <span>{label(STAGE, r.stage)}<Sub>{[r.subject, r.point].filter(Boolean).join(" · ")}</Sub></span> },
                  { h: "Test", sort: (r) => testName(r.parameter), c: (r) => testName(r.parameter) },
                  { h: "Result", right: true, c: (r) => <span className="font-semibold text-bad">{trim(r.value)}</span> },
                  { h: "Limit", c: (r) => rangeText(r.min_value, r.max_value) },
                  { h: "Tested", sort: (r) => r.tested_at, c: (r) => dateTime(r.tested_at) },
                ]} />
              </Section>
            ) : null}
            {o.bagChecks.length ? (
              <Section title="Bag checks today">
                <MiniTable rows={o.bagChecks} cols={[
                  { h: "Number", c: (b) => <Link className="font-mono text-accent hover:underline" href="/operations/lab/bags">{b.checkNo}</Link> },
                  { h: "When", sort: (b) => b.checkedAt, c: (b) => dateTime(b.checkedAt) },
                  { h: "Packer", c: (b) => b.spout ? `${b.packer} · ${b.spout}` : b.packer },
                  { h: "Grade", c: (b) => b.subject },
                  { h: "Average", right: true, c: (b) => `${trim(b.meanKg)} kg` },
                  { h: "Result", c: (b) => <Badge tone={b.passed ? "good" : "bad"}>{b.passed ? "Passed" : "Failed"}</Badge> },
                ]} />
              </Section>
            ) : null}
          </div>
        </>
      )}
      <ConfirmDialog open={!!take} onClose={() => setTake(null)} title="Take a sample" description={take ? `Register a sample for ticket ${take.ticket_no}.` : undefined}
        figures={take ? [["Material", take.material ?? "—"], ["Supplier", take.supplier_name ?? "—"], ["Truck", take.vehicle_reg ?? "—"]] : undefined}
        action="Register sample" note="optional" onConfirm={(note) => sample.mutateAsync({ id: take!.id, note })} />
      <AcknowledgeFeedback item={ack} onClose={() => setAck(null)} />
      <SiloDialog open={!!silo} start={silo?.start} onClose={() => setSilo(null)} />
    </>
  );
}
