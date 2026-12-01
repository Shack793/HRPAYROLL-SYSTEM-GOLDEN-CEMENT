"use client";

import * as React from 'react';
import { Area, AreaChart, CartesianGrid, ReferenceLine, ResponsiveContainer, Tooltip as ChartTooltip, XAxis, YAxis } from 'recharts';
import { ArrowDownRight, ArrowRight, ArrowUpRight, Banknote, Check, ChevronRight, CircleAlert, Download, Expand, FileCheck2, Layers, MessageCircle, RefreshCw, Send, ShieldCheck, Sparkles, Truck, Users, Wallet, X } from 'lucide-react';
import { Badge, Button, Card, Dialog, Field, Input, NativeSelect, Skeleton, Textarea, compactMoney, date, dateTime, money, number, toNumber } from '@pms/ui';
import { useCan } from '@/lib/me';
import { api, download, useAction, useApi } from '@/lib/api';
import { CommandClock } from '@/components/command-clock';
import { BrandMark } from '@/components/brand';
import { MiniTable, SearchBox, monthStart, today } from '@/components/toolbar';

type Row = Record<string, string | number | null>;
type Issue = Row & { key: string; category: string; severity: string; reference: string; evidence: string; party: string; amount: string; age_days: number; owner_name: string | null; due_date: string | null; next_action: string | null; workflow_status: string };
type Customer = Row & { id: string; name: string; code: string; revenue: string; cogs: string; owed: string; overdue: string; exposure: string; credit_limit: string; missing_costs: number; days_to_pay: string | null };
type Forecast = { opening: string; delayDays: number; collectionPercent: number; basis: string; weeks: { week: number; start: string; end: string; opening: string; inflow: string; outflow: string; closing: string }[] };
type Snapshot = { asAt: string; from: string; to: string; period: Row; previous: Row; balances: Row; target: (Row & { sales: string; name: string }) | null; targetApplies: boolean; forecast: Forecast; customers: Customer[]; exceptions: Issue[]; exceptionCounts: Row; briefing: { label: string; text: string; evidence: string }[] };
type Answer = { supported: boolean; answer: string; evidence?: string; asAt: string; from: string; to: string; method?: string };
const n = (value: unknown) => toNumber(value as string);
const sourceNames: Record<string, string> = { invoices: 'Issued invoices', receivables: 'Current open distributor invoices', receipts: 'Posted receipts', dispatch: 'Recorded deliveries', unbilled: 'Unbilled deliveries and drafts', bank: 'Unmatched bank deposits', reconciled: 'Matched bank inflows', overdue: 'Overdue invoices', margin: 'Revenue and cost ledger entries', cash: 'Cash, bank and MoMo ledger movements', promises: 'Broken payment promises' };
const questions = ['How much did we collect?', 'Which distributors owe us?', 'What is our gross margin?', 'What is our cash outlook?', 'How much is unbilled?', 'How many tonnes were dispatched?'];

export default function ExecutiveCockpit() {
  const can = useCan();
  const [from, setFrom] = React.useState(monthStart());
  const [to, setTo] = React.useState(today());
  const [delay, setDelay] = React.useState(0);
  const [collection, setCollection] = React.useState(100);
  const [scenario, setScenario] = React.useState({ delayDays: 0, collectionPercent: 100 });
  React.useEffect(() => { const timer = setTimeout(() => setScenario({ delayDays: delay, collectionPercent: collection }), 300); return () => clearTimeout(timer); }, [delay, collection]);
  const valid = !!from && !!to && from <= to && to <= today() && (Date.parse(to) - Date.parse(from)) / 86400000 <= 366;
  const query = { from, to, ...scenario };
  const result = useApi<Snapshot>(valid ? '/api/v1/executive' : null, query, { refetchInterval: 60000 });
  const data = result.data;
  const [presenting, setPresenting] = React.useState(false);
  const [evidence, setEvidence] = React.useState<{ kind: string; customerId?: string; sourceId?: string; name?: string } | null>(null);
  const [review, setReview] = React.useState<Issue | null>(null);
  const [question, setQuestion] = React.useState('');
  const [answer, setAnswer] = React.useState<Answer | null>(null);
  const [customerSearch, setCustomerSearch] = React.useState('');
  const [riskFilter, setRiskFilter] = React.useState('all');
  const [pdfError, setPdfError] = React.useState('');
  const [pdfBusy, setPdfBusy] = React.useState(false);
  const ask = useAction((text: string) => api<Answer>('/api/v1/executive/ask', { body: { question: text, ...query } }), { invalidate: [], onSuccess: setAnswer });
  React.useEffect(() => { setAnswer(null); setEvidence(null); }, [from, to, scenario.delayDays, scenario.collectionPercent]);
  const ownsFullscreen = React.useRef(false);
  React.useEffect(() => {
    const close = (event: KeyboardEvent) => {
      if (event.key === 'Escape') {
        setPresenting(false);
        if (ownsFullscreen.current && document.fullscreenElement) void document.exitFullscreen().catch(() => {});
      }
    };
    const sync = () => { if (!document.fullscreenElement && ownsFullscreen.current) { ownsFullscreen.current = false; setPresenting(false); } };
    document.addEventListener('keydown', close);
    document.addEventListener('fullscreenchange', sync);
    return () => {
      document.removeEventListener('keydown', close);
      document.removeEventListener('fullscreenchange', sync);
      if (ownsFullscreen.current && document.fullscreenElement) void document.exitFullscreen().catch(() => {});
    };
  }, []);
  const toggleBoard = () => {
    if (presenting) {
      setPresenting(false);
      if (ownsFullscreen.current && document.fullscreenElement) void document.exitFullscreen().catch(() => {});
    } else {
      setPresenting(true);
      if (document.documentElement.requestFullscreen) void document.documentElement.requestFullscreen().then(() => { ownsFullscreen.current = true; }).catch(() => {});
    }
  };
  const boardPack = async () => {
    setPdfBusy(true); setPdfError('');
    try { await download('/api/v1/executive/board-pack.pdf', query); }
    catch (error) { setPdfError(error instanceof Error ? error.message : 'Could not download the board pack.'); }
    finally { setPdfBusy(false); }
  };
  const show = (kind: string) => setEvidence({ kind });
  const rows = (data?.customers ?? []).filter(c => `${c.name} ${c.code}`.toLowerCase().includes(customerSearch.toLowerCase()));
  const issues = (data?.exceptions ?? []).filter(i => riskFilter === 'all' || (riskFilter === 'high' ? i.severity === 'high' : riskFilter === 'unassigned' ? !i.owner_name : i.workflow_status === 'ACKNOWLEDGED'));
  const p = data?.period ?? {}, b = data?.balances ?? {}, prev = data?.previous ?? {};
  const gross = n(p.revenue) - n(p.cogs);
  const margin = n(p.revenue) > 0 ? gross / n(p.revenue) * 100 : null;
  const gaps = n(p.missing_costs);
  const weeks = data?.forecast.weeks.map(w => ({ ...w, closingValue: n(w.closing), inflowValue: n(w.inflow), outflowValue: n(w.outflow), label: `W${w.week}` })) ?? [];
  const low = weeks.length ? Math.min(...weeks.map(w => w.closingValue)) : 0;
  const count = data?.exceptionCounts ?? {};
  return <div className="executive-board" data-presenting={presenting}>
    <section className="executive-hero">
      <div className="executive-hero-top"><BrandMark emblemClassName="w-[52px]" /><span className="executive-edition"><ShieldCheck className="size-3.5" />Executive intelligence</span></div>
      <div className="executive-hero-main"><div><p className="executive-kicker">THE BUSINESS. IN PERSPECTIVE.</p><h1>Chairman’s cockpit<span>A clear view. A confident next move.</span></h1><p className="executive-live"><span />{data ? `Updated ${dateTime(data.asAt)} · Africa/Accra` : 'Connecting to Golden Cement records…'}</p></div><CommandClock /></div>
      <div className="executive-controls"><div className="executive-dates"><label>From<Input type="date" value={from} max={to || today()} onChange={e => setFrom(e.target.value)} /></label><label>To<Input type="date" value={to} min={from} max={today()} onChange={e => setTo(e.target.value)} /></label><button className="executive-month" onClick={() => { setFrom(monthStart()); setTo(today()); }}>This month</button></div><div className="executive-actions"><Button onClick={() => void result.refetch()} disabled={!valid || result.isFetching} aria-label="Refresh executive data"><RefreshCw className={result.isFetching ? 'animate-spin' : ''} /></Button><Button onClick={toggleBoard}>{presenting ? <X /> : <Expand />}{presenting ? 'Exit board view' : 'Board view'}</Button><Button variant="primary" onClick={() => void boardPack()} loading={pdfBusy} disabled={!data || !valid}><Download />Board pack PDF</Button></div></div>
    </section>
    {!valid ? <p role="alert" className="executive-notice">Select a reporting period of up to 367 days ending no later than today.</p> : null}
    {pdfError ? <p role="alert" className="executive-notice">{pdfError}</p> : null}
    {result.error ? <Card className="p-6"><p role="alert">Could not load executive data: {result.error.message}</p><Button className="mt-3" onClick={() => void result.refetch()}>Try again</Button></Card> : null}
    {!data && valid && !result.error ? <div className="grid gap-4 sm:grid-cols-2 xl:grid-cols-4">{[0, 1, 2, 3].map(i => <Skeleton key={i} className="h-44" />)}</div> : null}
    {data ? <>
      <div className="executive-metrics">
        <Metric label="Posted net revenue" value={compactMoney(p.revenue)} exactValue={money(p.revenue)} current={n(p.revenue)} previous={n(prev.revenue)} icon={<Banknote />} onClick={() => show('margin')} detail={data.target && data.targetApplies ? `${money(data.target.sales)} approved full-month target` : 'Against preceding equal-length period'} />
        <Metric label="Cash collected" value={compactMoney(p.collected)} exactValue={money(p.collected)} current={n(p.collected)} previous={n(prev.collected)} icon={<Wallet />} onClick={() => show('receipts')} detail="Posted receipts · selected period" />
        <Metric label="Overdue receivables" value={compactMoney(b.overdue)} exactValue={money(b.overdue)} icon={<CircleAlert />} onClick={() => show('overdue')} detail={`${money(b.receivables)} total open · as of today`} tone={n(b.overdue) > 0 ? 'warn' : ''} />
        <Metric label={gaps > 0 ? 'Provisional gross margin' : 'Recorded gross margin'} value={margin === null ? '—' : `${margin.toFixed(1)}%`} icon={<Layers />} onClick={() => show('margin')} detail={gaps > 0 ? `${gaps} invoice${gaps === 1 ? '' : 's'} with incomplete costs` : `${money(gross)} gross contribution`} />
      </div>
      {data.target && data.targetApplies && n(data.target.sales) > 0 ? <section className="executive-target"><div><p className="executive-kicker">PLAN VS PERFORMANCE</p><h2>{(n(p.revenue) / n(data.target.sales) * 100).toFixed(1)}% of approved monthly revenue target</h2><p>{money(p.revenue)} posted · {money(data.target.sales)} full-month budget · {data.target.name}</p></div><div><span>{money(Math.max(0, n(data.target.sales) - n(p.revenue)))} remaining</span><div className="executive-target-track"><span style={{ width: `${Math.max(0, Math.min(100, n(p.revenue) / n(data.target.sales) * 100))}%` }} /></div><small>Full-month target; no daily proration</small></div></section> : <div className="executive-target-empty"><span>No approved monthly revenue target applies to this period. Actuals remain fully visible.</span>{can('BUDGETS_EDIT') ? <a href="/budgets">Manage budgets →</a> : null}</div>}
      <section className="executive-briefing"><div className="executive-section-heading"><div><p className="executive-kicker">YOUR DAILY BRIEFING</p><h2>What deserves your attention</h2></div><Sparkles className="size-5 text-accent" /></div><div className="executive-briefing-grid">{data.briefing.map((item, i) => <button key={item.label} onClick={() => show(item.evidence)}><span className="executive-brief-number">0{i + 1}</span><div><h3>{item.label}</h3><p>{item.text}</p><span className="executive-source">View supporting records<ArrowRight className="size-3.5" /></span></div></button>)}</div></section>
      <section className="executive-panel"><Heading eyebrow="OPERATIONS → FINANCE" title="From dispatch to cash" note={`${date(from)} — ${date(to)}`} /><div className="executive-flow">{[
        { key: 'dispatch', label: 'Dispatched', value: `${number(p.tonnes)} t`, sub: `${number(p.deliveries)} delivery references`, icon: <Truck /> },
        { key: 'invoices', label: 'Invoiced', value: compactMoney(p.invoiced), sub: `${compactMoney(p.unbilled)} estimated unbilled in period`, icon: <Layers /> },
        { key: 'receipts', label: 'Collected', value: compactMoney(p.collected), sub: 'Cash received in period', icon: <Banknote /> },
        { key: 'reconciled', label: 'Reconciled', value: compactMoney(p.reconciled), sub: 'Matched incoming bank lines', icon: <FileCheck2 /> },
      ].map((step, i) => <button className="executive-flow-step" key={step.key} onClick={() => show(step.key)}><span className="executive-flow-top"><span>{step.icon}</span><small>0{i + 1}</small></span><span className="executive-flow-label">{step.label}</span><strong>{step.value}</strong><span className="executive-flow-sub">{step.sub}</span><ChevronRight className="executive-flow-arrow size-4" /></button>)}</div><p className="executive-footnote">Independent period totals. Receipts and bank deposits may settle earlier invoices; these stages are not a matched delivery cohort.</p></section>
      <section className="executive-panel" id="executive-cash"><Heading eyebrow="LOOK AHEAD" title="13-week cash outlook" note="Scenario · GHS" /><div className="executive-cash-grid"><div><div className="executive-cash-balance"><div><span>Cash, bank & MoMo today</span><strong>{money(b.cash)}</strong></div><div><span>Lowest projected balance</span><strong className={low < 0 ? 'text-bad' : 'text-accent'}>{money(low)}</strong></div></div><div className="executive-chart" role="img" aria-label="Projected weekly closing cash balance"><ResponsiveContainer width="100%" height="100%"><AreaChart data={weeks} margin={{ top: 16, right: 10, bottom: 0, left: 0 }}><defs><linearGradient id="executiveCashFill" x1="0" y1="0" x2="0" y2="1"><stop offset="0%" stopColor="var(--accent)" stopOpacity={.35} /><stop offset="100%" stopColor="var(--accent)" stopOpacity={.02} /></linearGradient></defs><CartesianGrid vertical={false} stroke="var(--border)" strokeDasharray="3 5" /><XAxis dataKey="label" stroke="var(--faint)" tickLine={false} axisLine={false} fontSize={10} /><YAxis width={65} tickFormatter={value => compactMoney(value, false)} stroke="var(--faint)" tickLine={false} axisLine={false} fontSize={10} /><ChartTooltip contentStyle={{ background: 'var(--surface)', border: '1px solid var(--border)', borderRadius: 12, color: 'var(--ink)' }} formatter={value => [money(Number(value)), 'Projected closing']} labelFormatter={label => { const w = weeks.find(w => w.label === label); return w ? `${date(w.start)} — ${date(w.end)}` : label; }} /><ReferenceLine y={0} stroke="var(--bad)" strokeDasharray="4 4" /><Area type="monotone" dataKey="closingValue" stroke="var(--accent)" fill="url(#executiveCashFill)" strokeWidth={2.5} isAnimationActive={false} /></AreaChart></ResponsiveContainer></div></div><div className="executive-scenario"><div className="flex items-center gap-2"><Sparkles className="size-4 text-accent" /><h3>What if…</h3></div><label htmlFor="collection-delay">Collections arrive later<strong>{delay} days</strong></label><input id="collection-delay" type="range" min="0" max="30" step="1" value={delay} onChange={e => setDelay(Number(e.target.value))} /><label htmlFor="collection-percent">Open balances collected<strong>{collection}%</strong></label><input id="collection-percent" type="range" min="20" max="100" step="5" value={collection} onChange={e => setCollection(Number(e.target.value))} /><Button onClick={() => { setDelay(0); setCollection(100); }}>Reset assumptions</Button>{result.isFetching ? <p className="text-[12px] text-muted">Updating outlook…</p> : null}<p className="text-[12px] leading-relaxed text-muted">Forecast only. No journals or payments are changed.</p></div></div><p className="executive-footnote">{data.forecast.basis}</p><details className="executive-week-details"><summary>View weekly inflows and obligations</summary><MiniTable rows={data.forecast.weeks} pageSize={13} cols={[{ h: 'Week of', c: w => date(w.start) }, { h: 'Expected in', right: true, c: w => money(w.inflow) }, { h: 'Bills due', right: true, c: w => money(w.outflow) }, { h: 'Closing', right: true, c: w => <span className={n(w.closing) < 0 ? 'text-bad' : 'font-semibold'}>{money(w.closing)}</span> }]} /></details></section>
      <div className="executive-risk-strip">{[{ key: 'unbilled', label: 'Unbilled deliveries', evidence: 'unbilled' }, { key: 'overdue', label: 'Overdue invoices', evidence: 'overdue' }, { key: 'banking', label: 'Unmatched deposits', evidence: 'bank' }, { key: 'promises', label: 'Broken promises', evidence: 'overdue' }].map(item => <button key={item.key} onClick={() => show(item.evidence)}><strong>{number(count[item.key])}</strong><span>{item.label}</span><ArrowRight className="size-4" /></button>)}</div>
      <section className="executive-panel"><Heading eyebrow="ACT BEFORE IT GROWS" title="Exception centre" note={`${data.exceptions.length} review items in capped queues`} /><div className="executive-toolbar"><div className="executive-chips" aria-label="Exception filters">{[['all', 'All'], ['high', 'High priority'], ['unassigned', 'Unassigned'], ['reviewed', 'Acknowledged']].map(([value, label]) => <button key={value} aria-pressed={riskFilter === value} onClick={() => setRiskFilter(value)}>{label}</button>)}</div><p className="text-[11px] text-muted">Current exceptions · independent of reporting period</p></div><MiniTable rows={issues} pageSize={6} empty="No exceptions match this filter." cols={[
        { h: 'Review item', c: i => <div className="grid gap-1.5"><div><Badge tone={i.severity === 'high' ? 'warn' : 'neutral'}>{i.category}</Badge></div><button className="text-left font-mono text-[12px] text-accent hover:underline" onClick={() => setEvidence({ kind: i.evidence, sourceId: String(i.source_id), name: i.category + ' · ' + i.reference })}>{i.reference}</button><span className="max-w-52 whitespace-normal text-[12px] text-muted">{i.party}</span></div> },
        { h: 'Value / age', c: i => <div className="grid gap-1 whitespace-nowrap"><strong className="tabular">{money(i.amount)}</strong><span className="text-[12px] text-muted">{i.age_days} days</span></div> },
        { h: 'Ownership', c: i => <div className="grid max-w-56 gap-1 whitespace-normal"><span className="font-medium">{i.owner_name || 'Unassigned'}</span><span className="text-[12px] text-muted">{i.due_date ? `Due ${date(i.due_date)}` : 'Needs an owner and next action'}</span>{i.next_action ? <span className="text-[12px] text-muted">{i.next_action}</span> : null}{i.workflow_status === 'ACKNOWLEDGED' ? <span className="text-[11px] text-good">Acknowledged · source still open</span> : null}</div> },
        ...(can('EXECUTIVE_MANAGE') ? [{ h: '', c: (i: Issue) => <Button size="sm" onClick={() => setReview(i)}>{i.owner_name ? 'Update review' : 'Take ownership'}</Button> }] : []),
      ]} /><p className="executive-footnote">Review flags indicate items to investigate, not proven errors. Acknowledgement never clears an invoice, deposit or underlying obligation.</p></section>
      <section className="executive-panel"><Heading eyebrow="VALUE & EXPOSURE" title="Know your distributors" note="Period contribution · current credit exposure" /><div className="executive-toolbar"><SearchBox value={customerSearch} onChange={setCustomerSearch} placeholder="Find a distributor" /><p className="text-[11px] text-muted">Up to 100 distributors ranked by exposure</p></div><MiniTable rows={rows} pageSize={8} empty="No distributor activity matches this search." cols={[
        { h: 'Customer', c: c => <button className="grid max-w-60 gap-1 text-left" onClick={() => setEvidence({ kind: 'receivables', customerId: c.id, name: c.name })}><strong className="whitespace-normal text-accent hover:underline">{c.name}</strong><span className="font-mono text-[11px] text-muted">{c.code}</span></button> },
        { h: 'Net revenue', right: true, c: c => money(c.revenue) },
        { h: 'Gross contribution', right: true, c: c => <div><span>{money(n(c.revenue) - n(c.cogs))}</span><small className="mt-1 block text-faint">{n(c.missing_costs) > 0 ? `${c.missing_costs} cost gaps · provisional` : n(c.revenue) > 0 ? `${((n(c.revenue) - n(c.cogs)) / n(c.revenue) * 100).toFixed(1)}% recorded margin` : 'No period revenue'}</small></div> },
        { h: 'Current exposure', right: true, c: c => <div><strong>{money(c.exposure)}</strong><small className="mt-1 block text-faint">{n(c.credit_limit) > 0 ? `${(n(c.exposure) / n(c.credit_limit) * 100).toFixed(0)}% of credit limit` : 'No credit limit configured'}</small></div> },
        { h: 'Payment behaviour', c: c => <div className="whitespace-nowrap"><span className={n(c.overdue) > 0 ? 'text-warn' : 'text-good'}>{n(c.overdue) > 0 ? `${compactMoney(c.overdue)} overdue` : 'No overdue balance'}</span><small className="mt-1 block text-faint">{c.days_to_pay == null ? 'No receipt history' : `${c.days_to_pay} weighted days to pay`}</small></div> },
      ]} /><p className="executive-footnote">Gross contribution uses posted revenue less recorded standard cost of sales, before overhead and finance costs. Exposure includes open invoices, unbilled deliveries and active loading reservations.</p></section>
      <section className="executive-ask"><div className="executive-section-heading"><div><p className="executive-kicker">ASK GOLDEN CEMENT</p><h2>Your next question, answered.</h2></div><MessageCircle className="size-6 text-accent" /></div><p className="text-[13px] text-muted">Answers calculated from your recorded business data, with sources and reporting dates.</p><div className="executive-question-chips">{questions.map(q => <button key={q} disabled={ask.isPending} onClick={() => { setQuestion(q); ask.mutate(q); }}>{q}<ArrowRight className="size-3" /></button>)}</div><form className="executive-question-form" onSubmit={e => { e.preventDefault(); if (question.trim()) ask.mutate(question.trim()); }}><Input aria-label="Ask Golden Cement" placeholder="Ask about collections, overdue debt, margin or cash…" maxLength={300} value={question} onChange={e => setQuestion(e.target.value)} /><Button type="submit" variant="primary" disabled={!question.trim()} loading={ask.isPending}><Send />Ask</Button></form>{ask.error ? <p role="alert" className="text-[13px] text-bad">{ask.error.message}</p> : null}{answer ? <div className="executive-answer" aria-live="polite"><p>{answer.answer}</p><div><span>{date(answer.from)} — {date(answer.to)} · {dateTime(answer.asAt)}</span>{answer.evidence ? <button onClick={() => show(answer.evidence!)}>View source records<ArrowRight className="size-3.5" /></button> : null}</div><small>Structured, calculated answers · supported finance questions · no external AI service</small></div> : null}</section>
      <footer className="executive-footer"><BrandMark className="executive-footer-mark" emblemClassName="w-8" /><span>GHS · Africa/Accra · Recorded data refreshed every minute</span><span>Board pack includes the selected period and cash assumptions</span></footer>
    </> : null}
    <Evidence open={evidence} onClose={() => setEvidence(null)} from={from} to={to} />
    {can('EXECUTIVE_MANAGE') ? <Review issue={review} onClose={() => setReview(null)} /> : null}
  </div>;
}

function Heading({ eyebrow, title, note }: { eyebrow: string; title: string; note?: string }) { return <div className="executive-section-heading"><div><p className="executive-kicker">{eyebrow}</p><h2>{title}</h2></div>{note ? <span>{note}</span> : null}</div>; }
function Metric({ label, value, exactValue, current, previous, icon, onClick, detail, tone = '' }: { label: string; value: string; exactValue?: string; current?: number; previous?: number; icon: React.ReactNode; onClick: () => void; detail: string; tone?: string }) {
  const delta = previous != null && previous !== 0 && current != null ? (current - previous) / Math.abs(previous) * 100 : null;
  return <button className="executive-metric" data-tone={tone} onClick={onClick} aria-label={label + ": " + (exactValue || value)}><span className="executive-metric-top"><span>{label}</span><i>{icon}</i></span><strong title={exactValue || value}>{exactValue ? <><small className="executive-currency">GH₵</small><span>{value.replace(/^GH₵\s*/, '')}</span></> : value}</strong><span className="executive-metric-bottom">{delta !== null ? <b className={delta >= 0 ? 'text-good' : 'text-warn'}>{delta >= 0 ? <ArrowUpRight /> : <ArrowDownRight />}{Math.abs(delta).toFixed(1)}%</b> : null}<span>{detail}</span></span><ArrowRight className="executive-metric-arrow size-4" /></button>;
}
function Evidence({ open, onClose, from, to }: { open: { kind: string; customerId?: string; sourceId?: string; name?: string } | null; onClose: () => void; from: string; to: string }) {
  const result = useApi<{ rows: Row[]; asAt: string }>(open ? '/api/v1/executive/evidence' : null, { kind: open?.kind, customerId: open?.customerId, sourceId: open?.sourceId, from, to });
  return <Dialog open={!!open} onOpenChange={o => !o && onClose()} title={open?.name || sourceNames[open?.kind || ''] || 'Supporting records'} className="max-w-3xl" footer={<Button onClick={onClose}>Close</Button>}><p className="mb-4 text-[12px] text-muted">{open && ['overdue', 'unbilled', 'bank', 'promises', 'receivables'].includes(open.kind) ? 'Current open balances' : `${date(from)} — ${date(to)}`} · Latest 100 matching records · GHS</p>{result.error ? <p role="alert" className="text-bad">{result.error.message}</p> : !result.data ? <Skeleton className="h-52" /> : <MiniTable rows={result.data.rows} cols={[{ h: 'Reference / date', c: r => <div><p className="font-mono text-[12px]">{r.reference}</p><p className="mt-1 text-[11px] text-muted">{date(String(r.date))}</p></div> }, { h: 'Party / account', c: r => <span className="block max-w-60 whitespace-normal">{r.party}</span> }, { h: 'Amount', right: true, c: r => <span>{money(r.amount)}{r.outstanding != null ? <small className="mt-1 block text-muted">{money(r.outstanding)} outstanding</small> : null}</span> }, { h: 'Status', c: r => <Badge>{String(r.status ?? '').toLowerCase().replaceAll('_', ' ')}</Badge> }]} />}</Dialog>;
}
function Review({ issue, onClose }: { issue: Issue | null; onClose: () => void }) {
  const [due, setDue] = React.useState(today());
  const [next, setNext] = React.useState('');
  const [status, setStatus] = React.useState('IN_PROGRESS');
  React.useEffect(() => { if (issue) { setDue(issue.due_date || today()); setNext(issue.next_action || ''); setStatus(issue.workflow_status === 'ACKNOWLEDGED' ? 'ACKNOWLEDGED' : 'IN_PROGRESS'); } }, [issue]);
  const save = useAction(() => api('/api/v1/executive/exceptions/ownership', { body: { key: issue?.key, dueDate: due, nextAction: next, status } }), { success: 'Review assigned to you', invalidate: ['/api/v1/executive'], onSuccess: onClose });
  return <Dialog open={!!issue} onOpenChange={o => !o && onClose()} title="Own this exception" footer={<><Button onClick={onClose}>Cancel</Button><Button variant="primary" loading={save.isPending} disabled={!due || next.trim().length < 5} onClick={() => save.mutate(undefined)}><Check />Save under my name</Button></>}><div className="grid gap-4"><div className="rounded-xl border border-border bg-accent-soft p-4"><p className="font-medium">{issue?.category}</p><p className="mt-1 font-mono text-[12px] text-muted">{issue?.reference}</p>{issue?.owner_name ? <p className="mt-2 text-[12px] text-muted">Current owner: {issue.owner_name}. Saving assigns this review to you.</p> : null}</div><Field label="Due date"><Input type="date" value={due} onChange={e => setDue(e.target.value)} /></Field><Field label="Next action"><Textarea maxLength={500} value={next} onChange={e => setNext(e.target.value)} placeholder="e.g. Call the distributor and confirm a payment date" /></Field><Field label="Review status"><NativeSelect value={status} onChange={e => setStatus(e.target.value)}><option value="IN_PROGRESS">In progress</option><option value="ACKNOWLEDGED">Acknowledged</option></NativeSelect></Field></div></Dialog>;
}
