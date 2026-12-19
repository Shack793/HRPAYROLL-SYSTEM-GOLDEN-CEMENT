// Pieces of the stock planning page: the cement and material sheets, the weekly chart, the planning settings dialog and how the plan works.
"use client";

import { Badge, Button, dateTime, Dialog, EmptyState, Field, Input, number, Sheet, toNumber } from "@pms/ui";
import { ChartSpline, FilePen, TriangleAlert } from "lucide-react";
import Link from "next/link";
import * as React from "react";
import { Bar, BarChart, CartesianGrid, ReferenceLine, ResponsiveContainer, Tooltip, XAxis, YAxis } from "recharts";
import { ConfirmDialog } from "@/components/operations/bits";
import { Facts, MiniTable, Section } from "@/components/toolbar";
import { api, useAction, useApi } from "@/lib/api";
import { decimalInput, OPS } from "@/lib/operations";
import {
  accuracyLine, amount, ARRIVAL_SOURCE, arrivalsLine, arrivalWhen, CHECKS, CONFIDENCE, confidenceWhy, daysText, DEFAULT_COVER, DEFAULT_LEAD_TIME, fieldError,
  forecastRange, type ItemSettings, levelNote, levelText, MATERIAL_STATUS, type MaterialPlan, methodLine, methodText, needText, orderByText, orderSum, type Plan,
  PLANNING, type PlanningSettings, type PlanSettings, plural, positionSum, PRODUCT_STATE, productionSum, type ProductPlan, recentUseText, reorderLevelFor, reorderSum,
  runsOutText, statusText, tonnesText, unitName, usedByText, type Week, weekdayText, type WeekRow, weekRows, weekSpan, wholeInput,
} from "@/lib/planning";

const invalidate = [`${OPS}/inventory`];
const DISPATCHED = "var(--chart-4)";
const FORECAST = "var(--chart-1)";
const BOX = "rounded-xl border border-border bg-surface p-4 text-[13.5px] text-fg";
const LIST = "grid list-disc gap-1.5 rounded-xl border border-border bg-surface py-4 pl-9 pr-4 text-[13.5px] text-fg";

export function Sub({ children }: { children: React.ReactNode }) {
  return <span className="block text-[11.5px] font-normal text-faint">{children}</span>;
}

function Key({ colour, label }: { colour: string; label: string }) {
  return <span className="inline-flex items-center gap-1.5"><span aria-hidden className="size-2.5 rounded-[3px]" style={{ background: colour }} />{label}</span>;
}

function WeekTip({ active, row }: { active?: boolean; row?: WeekRow }) {
  if (!active || !row) return null;
  const forecast = row.forecast !== null;
  const value = forecast ? row.forecast : row.actual;
  return (
    <div className="rounded-lg border border-border bg-surface px-3 py-2 text-[12px] shadow-pop">
      <p className="mb-1 text-muted">{weekSpan(row.start, row.days)}</p>
      <p className="flex items-center gap-2">
        <span aria-hidden className="h-0.5 w-3 rounded-full" style={{ background: forecast ? FORECAST : DISPATCHED }} />
        <span className="font-semibold tabular text-ink">{value === null ? "Before the first dispatch" : tonnesText(value)}</span>
        {value === null ? null : <span className="text-muted">{forecast ? "forecast" : "dispatched"}</span>}
      </p>
    </div>
  );
}

function WeeklyChart({ weeks }: { weeks: Week[] }) {
  const rows = weekRows(weeks);
  const first = rows.find((r) => r.forecast !== null);
  const partial = rows.find((r) => r.forecast !== null && r.days < 7);
  const past = rows.filter((r) => r.forecast === null).length;
  return (
    <figure className="grid gap-3 rounded-xl border border-border bg-surface p-4">
      <figcaption className="flex flex-wrap items-center justify-between gap-x-4 gap-y-1 text-[12.5px] text-muted">
        <span>Tonnes a week: the last {plural(past, "week")} dispatched, then the forecast</span>
        <span className="flex gap-4"><Key colour={DISPATCHED} label="Dispatched" /><Key colour={FORECAST} label="Forecast" /></span>
      </figcaption>
      <div className="h-[220px]">
        <ResponsiveContainer width="100%" height="100%">
          <BarChart data={rows} margin={{ top: 20, right: 4, left: 0, bottom: 0 }} barCategoryGap="22%">
            <CartesianGrid vertical={false} stroke="var(--border)" />
            <XAxis dataKey="label" tickLine={false} axisLine={false} interval="preserveStartEnd" minTickGap={12} tick={{ fill: "var(--faint)", fontSize: 11 }} />
            <YAxis tickLine={false} axisLine={false} width={56} tick={{ fill: "var(--faint)", fontSize: 11 }} tickFormatter={(v: number) => `${number(v)} t`} />
            <Tooltip cursor={{ fill: "var(--surface-3)", opacity: 0.6 }} content={({ active, payload }) => <WeekTip active={active} row={payload?.[0]?.payload as WeekRow | undefined} />} />
            {first ? <ReferenceLine x={first.label} position="start" stroke="var(--muted)" label={{ value: "Today", position: "top", fill: "var(--muted)", fontSize: 11 }} /> : null}
            <Bar dataKey="actual" stackId="week" fill={DISPATCHED} radius={[4, 4, 0, 0]} maxBarSize={20} isAnimationActive={false} />
            <Bar dataKey="forecast" stackId="week" fill={FORECAST} radius={[4, 4, 0, 0]} maxBarSize={20} isAnimationActive={false} />
          </BarChart>
        </ResponsiveContainer>
      </div>
      {partial ? <p className="text-[12px] text-muted">The last forecast bar covers {plural(partial.days, "day")}, not a whole week.</p> : null}
      <details className="text-[12.5px]">
        <summary className="cursor-pointer text-muted hover:text-fg">Show the weeks as a table</summary>
        <div className="mt-2">
          <MiniTable rows={rows} pageSize={Math.max(rows.length, 1)} cols={[
            { h: "Week", c: (r) => weekSpan(r.start, r.days) },
            { h: "Dispatched", right: true, c: (r) => (r.actual === null ? "—" : tonnesText(r.actual)) },
            { h: "Forecast", right: true, c: (r) => (r.forecast === null ? "—" : tonnesText(r.forecast)) },
          ]} />
        </div>
      </details>
    </figure>
  );
}

export function ProductSheet({ product: p, plan, onClose }: { product: ProductPlan | null; plan: Plan | undefined; onClose: () => void }) {
  const state = p ? PRODUCT_STATE[p.state] : null;
  return (
    <Sheet open={!!p} onOpenChange={(o) => !o && onClose()} width="max-w-3xl" title={p?.name ?? "Cement"} subtitle={p ? methodLine(p) : undefined}
      actions={state ? <Badge tone={state[1]}>{state[0]}</Badge> : null}>
      {p && plan ? <ProductBody p={p} plan={plan} /> : null}
    </Sheet>
  );
}

function ProductBody({ p, plan }: { p: ProductPlan; plan: Plan }) {
  const [confidence, tone] = CONFIDENCE[p.confidence];
  const suggested = toNumber(p.suggestedTonnes);
  const none = p.method === "NONE";
  return (
    <div className="grid gap-6">
      <Facts items={[
        ["In store", p.uom === "BAG" ? `${amount(p.onHand, p.uom)} (${tonnesText(p.onHandTonnes)})` : tonnesText(p.onHandTonnes)],
        [`Forecast, next ${plan.days} days`, none ? "No forecast yet" : `${tonnesText(p.forecastTonnes)}, likely ${forecastRange(p.lowTonnes, p.highTonnes)}`],
        ["An average day", none ? "—" : tonnesText(p.dailyTonnes)],
        ["Cover", `${daysText(p.coverDays)} (aim: ${plural(p.coverTargetDays, "day")})`],
        ["Runs out", runsOutText(p.runsOutOn)],
        ["Suggest producing", suggested > 0 ? tonnesText(p.suggestedTonnes) : "Nothing extra"],
      ]} />
      <Section title="Week by week">
        {none ? <EmptyState className="rounded-xl border border-border bg-surface py-10" icon={<ChartSpline />} title="No dispatches yet"
          description="The forecast starts after the first dispatch. Confirmed orders still count as demand." /> : <WeeklyChart weeks={p.weeks} />}
      </Section>
      <Section title="How it is forecast">
        <div className={`grid gap-2 ${BOX}`}>
          <p>{methodText(p)}</p>
          <p>{weekdayText(p)}</p>
          <p className="flex flex-wrap items-center gap-x-2 gap-y-1"><Badge tone={tone}>{confidence}</Badge><span className="text-muted">{confidenceWhy(p)}</span></p>
        </div>
      </Section>
      <Section title="Accuracy so far">
        <p className={BOX}>{accuracyLine(p.accuracy)}</p>
      </Section>
      <Section title="Orders and production">
        <ul className={LIST}>
          <li>Confirmed orders not yet loaded: {tonnesText(p.committedTonnes)} on {plural(p.committedOrders, "order")}. They count as the least demand.</li>
          {toNumber(p.likelyTonnes) > 0 ? <li>Awaiting approval or payment: {tonnesText(p.likelyTonnes)} more, counted once confirmed.</li> : null}
          <li>Production planned in the next {plural(plan.days, "day")}: {tonnesText(p.plannedTonnes)}.</li>
          <li>Demand counted: {tonnesText(p.demandTonnes)}, the larger of the forecast and the confirmed orders.</li>
          <li>Suggested production: {productionSum(p)}.</li>
        </ul>
      </Section>
      {suggested > 0 ? (
        <Section title={`To produce the suggested ${tonnesText(p.suggestedTonnes)}`}>
          {p.hasBoq ? (
            <MiniTable rows={p.materials} empty="Its bill of quantities lists no materials." cols={[
              { h: "Material", c: (m) => m.name },
              { h: "Needed", right: true, c: (m) => amount(m.quantity, m.uom) },
            ]} />
          ) : <p className="text-[13px] text-muted">There is no active bill of quantities for this cement, so the materials it needs are not worked out.</p>}
        </Section>
      ) : null}
    </div>
  );
}

export function MaterialSheet({ material: m, plan, approve, onClose }: { material: MaterialPlan | null; plan: Plan | undefined; approve: boolean; onClose: () => void }) {
  return (
    <Sheet open={!!m} onOpenChange={(o) => !o && onClose()} width="max-w-3xl" title={m?.name ?? "Material"} subtitle={m ? usedByText(m) : undefined}>
      {m && plan ? <MaterialBody key={m.itemId} m={m} plan={plan} approve={approve} /> : null}
    </Sheet>
  );
}

function MaterialBody({ m, plan, approve }: { m: MaterialPlan; plan: Plan; approve: boolean }) {
  const [label, tone] = MATERIAL_STATUS[m.status];
  const review = plan.settings.reviewDays;
  const order = orderSum(m, review);
  const need = toNumber(m.dailyNeed) > 0;
  return (
    <div className="grid gap-6">
      <div className="grid gap-2">
        <p className="flex flex-wrap items-center gap-x-2 gap-y-1 text-[13.5px] text-fg"><Badge tone={tone}>{label}</Badge>{statusText(m, review)}</p>
        {m.status === "SHORT" && toNumber(m.suggestedOrder) <= 0 ? (
          <p className="flex items-start gap-2 rounded-lg border border-bad/30 bg-bad-soft px-3 py-2 text-[13px] font-medium text-bad">
            <TriangleAlert className="mt-0.5 size-4 shrink-0" aria-hidden />What is on the way arrives too late: bring a delivery forward.
          </p>
        ) : null}
      </div>
      <div><Button asChild><Link href={`/procurement/requisitions?new=1&item=${m.itemId}${toNumber(m.suggestedOrder) > 0 ? `&qty=${toNumber(m.suggestedOrder)}` : ""}&source=STOCK_PLAN`}><FilePen />Raise a requisition</Link></Button></div>
      <Facts items={[
        ["In stock", `${amount(m.onHand, m.uom)}: ${amount(m.inWarehouse, m.uom)} in the warehouse, ${amount(m.inProduction, m.uom)} in production`],
        ["On the way", m.arrivals.length ? `${amount(m.expected, m.uom)} (${arrivalsLine(m.arrivals)})` : "Nothing booked"],
        ["Daily need", need ? `${amount(m.dailyNeed, m.uom)} a day, ${needText(m).toLowerCase()}` : needText(m)],
        ["Cover", daysText(m.coverDays)],
        ["Runs out", m.status === "NO_NEED" ? "—" : runsOutText(m.runsOutOn)],
        ["Order by", orderByText(m, plan.today)],
        ["Suggested order", toNumber(m.suggestedOrder) > 0 ? amount(m.suggestedOrder, m.uom) : "None"],
        ["Lead time", `${plural(m.leadTimeDays, "day")}${m.leadTimeSet ? "" : ", assumed"}`],
        ["Order size", m.orderMultiple ? amount(m.orderMultiple, m.uom) : "Any amount"],
      ]} />
      <Section title="How the order is worked out">
        {need ? (
          <ul className={LIST}>
            <li>Reorder point: {reorderSum(m, plan.settings.serviceLevelPct)}.</li>
            <li>{levelNote(m)}</li>
            <li>In stock and on the way: {positionSum(m)}.</li>
            {order ? <li>Suggested order: {order}.</li> : null}
          </ul>
        ) : <p className={BOX}>Nothing uses it at the moment, so no reorder point is worked out.</p>}
      </Section>
      <Section title="On the way">
        <MiniTable rows={m.arrivals} empty="Nothing booked: no open bulk discharge or truck pickup." cols={[
          { h: "What", c: (a) => <span>{ARRIVAL_SOURCE[a.source]}{a.onHold ? <Badge tone="warn" className="ml-2">On hold</Badge> : null}<Sub><span className="font-mono">{a.ref}</span></Sub></span> },
          { h: "Quantity", right: true, c: (a) => amount(a.quantity, m.uom) },
          { h: "When", c: (a) => arrivalWhen(a) },
        ]} />
      </Section>
      <Section title="Recent use">
        <p className={BOX}>{recentUseText(m)}</p>
      </Section>
      {approve ? <PlanningValues m={m} /> : null}
    </div>
  );
}

function PlanningValues({ m }: { m: MaterialPlan }) {
  const [lead, setLead] = React.useState(String(m.leadTimeDays));
  const [size, setSize] = React.useState(m.orderMultiple === null ? "" : String(toNumber(m.orderMultiple)));
  const [confirming, setConfirming] = React.useState(false);
  const save = useAction(() => api(`${PLANNING}/items/${m.itemId}`, { method: "PUT", body: { leadTimeDays: Number(lead), orderMultiple: size || null } }),
    { success: `Lead time and order size saved for ${m.name}`, invalidate });
  const level = reorderLevelFor(m.suggestedReorderPoint);
  const setLevel = useAction((value: number) => api(`${PLANNING}/items/${m.itemId}/reorder-level`, { method: "PUT", body: { level: value } }),
    { success: (_, value) => `Reorder level of ${m.name} set to ${amount(value, m.uom)}`, invalidate });
  const ok = CHECKS.leadTimeDays.ok(lead) && CHECKS.orderMultiple.ok(size);
  const current = m.reorderLevel === null ? "None set" : amount(m.reorderLevel, m.uom);
  return (
    <Section title="Planning values">
      <div className={`grid gap-4 ${BOX}`}>
        <div className="grid gap-4 sm:grid-cols-2">
          <Field label="Lead time (days)" hint={m.leadTimeSet ? "From placing an order to its arrival." : `Not set: ${plural(m.leadTimeDays, "day")} is assumed.`}
            error={fieldError(CHECKS.leadTimeDays, lead)}>
            <Input inputMode="numeric" value={lead} onChange={(e) => setLead(wholeInput(e.target.value, 3))} className="text-right tabular" />
          </Field>
          <Field label={`Order size in ${unitName(m.uom)} (optional)`} hint="Orders are rounded up to whole multiples of it." error={fieldError(CHECKS.orderMultiple, size)}>
            <Input inputMode="decimal" value={size} onChange={(e) => setSize(decimalInput(e.target.value))} className="text-right tabular" />
          </Field>
        </div>
        <div><Button variant="primary" disabled={!ok} loading={save.isPending} onClick={() => save.mutate(undefined)}>Save lead time and order size</Button></div>
      </div>
      {level !== null && m.status !== "NO_NEED" ? (
        <div className={`flex flex-wrap items-center justify-between gap-3 ${BOX}`}>
          <p className="text-muted">Reorder level in the warehouse: {current}. The suggested reorder point, rounded up, is {amount(level, m.uom)}.</p>
          <Button disabled={m.reorderLevel !== null && toNumber(m.reorderLevel) === level} onClick={() => setConfirming(true)}>Use as reorder level</Button>
          <ConfirmDialog open={confirming} onClose={() => setConfirming(false)} title="Use as reorder level" action="Use as reorder level"
            description={`The warehouse flags ${m.name} for reordering when stock falls to this level. The plan uses it whenever it is above its own reorder point.`}
            figures={[["Reorder level now", current], ["New reorder level", amount(level, m.uom)]]} onConfirm={() => setLevel.mutateAsync(level)} />
        </div>
      ) : null}
    </Section>
  );
}

export function SettingsDialog({ open, onClose }: { open: boolean; onClose: () => void }) {
  const q = useApi<PlanningSettings>(open ? `${PLANNING}/settings` : null);
  const d = q.data;
  const cement = d?.items.filter((i) => i.kind === "FINISHED_GOOD") ?? [];
  const stock = d?.items.filter((i) => i.kind !== "FINISHED_GOOD") ?? [];
  return (
    <Dialog open={open} onOpenChange={(o) => !o && onClose()} title="Planning settings" className="max-w-2xl"
      description="Each part is saved on its own. The plan and the count in the menu update when you save."
      footer={<Button variant="ghost" onClick={onClose}>Close</Button>}>
      {!d ? <p className="text-[13px] text-muted">{q.isError ? "The planning settings could not be loaded." : "Loading…"}</p> : (
        <div className="grid gap-6">
          <GeneralSettings settings={d.settings} />
          {cement.length ? <Section title="Cement: days of cover to keep">{cement.map((i) => <ItemRow key={i.itemId} item={i} />)}</Section> : null}
          {stock.length ? <Section title="Raw materials and packaging">{stock.map((i) => <ItemRow key={i.itemId} item={i} />)}</Section> : null}
        </div>
      )}
    </Dialog>
  );
}

function GeneralSettings({ settings }: { settings: PlanSettings }) {
  const [level, setLevel] = React.useState(levelText(settings.serviceLevelPct));
  const [history, setHistory] = React.useState(String(settings.historyDays));
  const [review, setReview] = React.useState(String(settings.reviewDays));
  const save = useAction(() => api(`${PLANNING}/settings`, { method: "PUT", body: { serviceLevelPct: level, historyDays: Number(history), reviewDays: Number(review) } }),
    { success: "Planning settings saved", invalidate });
  const ok = CHECKS.serviceLevel.ok(level) && CHECKS.historyDays.ok(history) && CHECKS.reviewDays.ok(review);
  return (
    <section className="grid gap-4">
      <div className="grid gap-4 sm:grid-cols-3">
        <Field label="Service level (%)" hint="How often stock should last until an order arrives." error={fieldError(CHECKS.serviceLevel, level)}>
          <Input inputMode="decimal" value={level} onChange={(e) => setLevel(decimalInput(e.target.value))} className="text-right tabular" />
        </Field>
        <Field label="History (days)" hint="Days of dispatches the forecast learns from." error={fieldError(CHECKS.historyDays, history)}>
          <Input inputMode="numeric" value={history} onChange={(e) => setHistory(wholeInput(e.target.value, 3))} className="text-right tabular" />
        </Field>
        <Field label="Review (days)" hint="How often stock is checked and orders placed." error={fieldError(CHECKS.reviewDays, review)}>
          <Input inputMode="numeric" value={review} onChange={(e) => setReview(wholeInput(e.target.value, 2))} className="text-right tabular" />
        </Field>
      </div>
      <div className="flex flex-wrap items-center justify-between gap-3">
        <p className="text-[12px] text-faint">{settings.updatedName ? `Last changed by ${settings.updatedName}, ${dateTime(settings.updatedAt)}` : "Not changed since it was set up"}</p>
        <Button variant="primary" disabled={!ok} loading={save.isPending} onClick={() => save.mutate(undefined)}>Save settings</Button>
      </div>
    </section>
  );
}

function ItemRow({ item }: { item: ItemSettings }) {
  const cement = item.kind === "FINISHED_GOOD";
  const [lead, setLead] = React.useState(item.leadTimeDays === null ? "" : String(item.leadTimeDays));
  const [size, setSize] = React.useState(item.orderMultiple === null ? "" : String(toNumber(item.orderMultiple)));
  const [cover, setCover] = React.useState(item.coverDays === null ? "" : String(item.coverDays));
  const save = useAction(() => api(`${PLANNING}/items/${item.itemId}`, {
    method: "PUT", body: cement ? { coverDays: Number(cover) } : { leadTimeDays: Number(lead), orderMultiple: size || null },
  }), { success: `Saved for ${item.name}`, invalidate });
  const ok = cement ? CHECKS.coverDays.ok(cover) : CHECKS.leadTimeDays.ok(lead) && CHECKS.orderMultiple.ok(size);
  return (
    <div className="grid gap-3 rounded-xl border border-border bg-surface p-3">
      <p className="text-[13.5px] font-medium text-ink">{item.name}<span className="ml-2 font-mono text-[11.5px] font-normal text-faint">{item.code}</span></p>
      {cement ? (
        <Field label="Days of cover to keep" hint={item.coverDays === null ? `Not set: ${DEFAULT_COVER} days is assumed.` : "Cement kept in store beyond the forecast."}
          error={fieldError(CHECKS.coverDays, cover)}>
          <Input inputMode="numeric" value={cover} onChange={(e) => setCover(wholeInput(e.target.value, 2))} className="text-right tabular sm:w-40" />
        </Field>
      ) : (
        <div className="grid gap-3 sm:grid-cols-2">
          <Field label="Lead time (days)" hint={item.leadTimeDays === null ? `Not set: ${DEFAULT_LEAD_TIME} days is assumed.` : undefined} error={fieldError(CHECKS.leadTimeDays, lead)}>
            <Input inputMode="numeric" value={lead} onChange={(e) => setLead(wholeInput(e.target.value, 3))} className="text-right tabular" />
          </Field>
          <Field label={`Order size in ${unitName(item.uom)} (optional)`} error={fieldError(CHECKS.orderMultiple, size)}>
            <Input inputMode="decimal" value={size} onChange={(e) => setSize(decimalInput(e.target.value))} className="text-right tabular" />
          </Field>
        </div>
      )}
      <div className="flex justify-end">
        <Button size="sm" variant="primary" disabled={!ok} loading={save.isPending} onClick={() => save.mutate(undefined)} aria-label={`Save ${item.name}`}>Save</Button>
      </div>
    </div>
  );
}

export function HowItWorks({ settings }: { settings: PlanSettings }) {
  return (
    <Section title="How this works">
      <ul className={`${LIST} text-muted`}>
        <li>The cement forecast starts from the last {settings.historyDays} days of dispatches, day by day.</li>
        <li>Once there are four weeks of steady dispatches, each day of the week keeps its usual share, so a quiet Sunday is not taken for a fall in sales.</li>
        <li>For cement that goes out most days, a four-week average, a weighted average that counts recent days more and a trend that levels off are each tested on
          the recent past, and the one that predicted it best is used. Cement sold only on some days gets a method made for that.</li>
        <li>Confirmed orders not yet loaded count as the least demand: when they add up to more than the forecast, the orders are used.</li>
        <li>What production needs comes from each cement&apos;s active bill of quantities, with its allowance for losses.</li>
        <li>Reorder point = daily need × lead time + safety stock. The safety stock covers how far the forecast can be off, so that stock lasts until an order
          arrives in {levelText(settings.serviceLevelPct)} % of cases, the service level.</li>
        <li>Suggested order = reorder point + {plural(settings.reviewDays, "day")} of use until the next review − stock and what is on the way, rounded up to the order size.</li>
        <li>On the way means open bulk discharges, for what is still to come, and booked truck pickups. A discharge on hold still counts and is marked.</li>
        <li>A forecast of the next 7 days is kept every night and later compared with what was dispatched, to measure accuracy.</li>
      </ul>
    </Section>
  );
}
