"use client";
import * as React from "react";
import Link from "next/link";
import { TruckPhoto } from "@/components/sales/truck-photo";
import {
  ArrowRight, BadgeCheck, Ban, Bookmark, CalendarClock, Check, CheckCheck, ChevronDown, CircleAlert, Copy, Factory, FileCheck2, FilePlus2, FileText,
  HandCoins, Hourglass, LayoutGrid, type LucideIcon, PackageCheck, PencilLine, RefreshCw, Rows3, Scale, Send, Tag, Timer, Trash2, Truck, Undo2, Wallet, Wrench,
} from "lucide-react";
import { useRouter } from "next/navigation";
import { Button, cn, type ColumnDef, compactMoney, DataTable, Dialog, EmptyState, Field, Input, money, Pagination, relative, Segmented, Skeleton, toNumber, dateTime, usePaged } from "@pms/ui";
import { useApi } from "@/lib/api";
import { MessageMenu } from "@/components/chat/drawer";
import { truckChats } from "@/lib/chat";
import { useRetailer } from "@/lib/me";
import { usePortalPreferences } from "@/lib/portal";
import { changeNote, collectionExpired, eventNote, eventTitle, type EventView, type OrderStatus, type Position, type SlipStatus, type SlipView, STEPS, stepOf, shortDay, qty } from "@/lib/sales";
import { ChangeRows, OrderBadge, SlipBadge } from "@/components/sales/bits";
import { kg, tonnesOfKg, weighedFull } from "@/components/sales/weights";
import { SearchBox } from "@/components/toolbar";
import { hasWeighing, TicketButton } from "@/components/portal/weighbridge-ticket";
import { BreakdownNote, RoadBreakdownButton } from "@/components/sales/breakdown";

export function TruckArt({ bulk = false, kind }: { bulk?: boolean; kind?: string }) {
  const tanker = kind ? kind === "TANKER" : bulk;
  const neutral = kind === "UNKNOWN" || (kind !== undefined && !["TIPPER", "FLATBED", "TANKER"].includes(kind));
  return <svg viewBox="0 0 240 100" aria-hidden="true" data-vehicle-kind={kind ?? (bulk ? "TANKER" : "CEMENT_TRUCK")}><ellipse cx="124" cy="84" rx="100" ry="5" fill="currentColor" opacity=".09" />
    <path d="M19 62h168v13H19z" fill="#6c7971" /><path d="M187 38h22l15 21v17h-39V42z" fill={tanker ? '#4d6b87' : '#28543e'} /><path d="M195 43h12l11 16h-23z" fill="#b5d2d5" /><path d="M217 67h7v5h-7z" fill="#e6ce80" />
    {neutral ? <path d="M24 55h152v9H24z" fill="#879390" /> : kind === "TIPPER" ? <><path d="M25 32h150l-13 31H38z" fill="#71816e" /><path d="M40 38h117M53 38v23m27-23v23m27-23v23m27-23v23" stroke="#a8b59d" strokeWidth="3" /></> : tanker ? <><rect x="26" y="31" width="150" height="33" rx="16" fill="#b6bfc0" /><path d="M40 35h121" stroke="#e1e6df" strokeWidth="3" /><path d="M54 64l9 10 10-10m60 0 9 10 10-10" fill="#879390" /></> : kind === "FLATBED" ? <path d="M23 54h156v10H23z" fill="#45664a" /> : <><path d="M23 44h156v20H23z" fill="#45664a" />{[0,1,2,3,4,5].map(i => <g key={i}><rect x={27+i*24} y="32" width="22" height="13" rx="2" fill="#d7c99e" stroke="#a79d7e" /><rect x={27+i*24} y="19" width="22" height="12" rx="2" fill="#e4d8b7" stroke="#b3a686" /></g>)}<path d="M35 18v45m65-45v45m65-45v45" stroke="#7d765e" strokeWidth="2" /></>}
    <text x="78" y={tanker ? 52 : 59} fill={tanker ? '#31483e' : '#e5d59e'} fontSize="8" fontWeight="700" letterSpacing="1">GOLDEN CEMENT</text>
    {[40,66,155,205].map(x => <g key={x}><circle cx={x} cy="76" r="10" fill="#242b2a" /><circle cx={x} cy="76" r="5" fill="#a7aeaa" /><circle cx={x} cy="76" r="2" fill="#66716b" /></g>)}</svg>;
}

export function CreditPanel({ position, overdue = 0 }: { position: Position; overdue?: number }) {
  const account = position.accountType === 'ACCOUNT';
  const available = Math.max(0, toNumber(position.available));
  const reserved = Math.max(0, toNumber(position.reserved));
  const used = account ? Math.max(0, toNumber(position.exposure) - reserved) : 0;
  const scale = Math.max(available + reserved + used, toNumber(position.limit), 1);
  const [amount, setAmount] = React.useState('');
  const preview = Math.max(0, Number(amount) || 0);
  return <section className="portal-panel" aria-label="Credit and wallet">
    <div className="portal-section-head"><div><h2>{account ? 'Credit' : 'Wallet'}</h2></div><Link href="/portal/account" aria-label="Open account" className="portal-icon-button"><ArrowRight /></Link></div>
    <p className="text-[30px] font-semibold tracking-tight text-ink tabular">{money(available)}</p><p className="text-xs text-muted mt-1">Available</p>
    <div className="portal-credit-bar" aria-hidden="true"><span style={{ width: `${available/scale*100}%`, background:'var(--accent)' }} /><span style={{ width:`${reserved/scale*100}%`, background:'var(--gold-2)' }} /><span style={{ width:`${used/scale*100}%`, background:'var(--muted)' }} /></div>
    <div className="portal-credit-legend"><span><i style={{ background:'var(--accent)' }} />Available</span><span><i style={{ background:'var(--gold-2)' }} />Reserved {money(reserved)}</span>{account ? <span><i style={{ background:'var(--muted)' }} />Used {money(used)}</span> : null}</div>
    {overdue > 0 ? <Link href="/portal/account" className="mt-4 flex items-start gap-2 rounded-xl bg-bad-soft p-3 text-xs text-bad"><CircleAlert className="size-4 shrink-0" />{money(overdue)} overdue · Review invoices</Link> : null}
    {position.onHold ? <p className="mt-4 rounded-xl bg-warn-soft p-3 text-xs text-warn">{(position.holds ?? []).every((h) => h === "OVERDUE")
      ? "On credit hold: an invoice is overdue. Orders paid in full still go ahead."
      : "On hold. Call your sales officer."}</p> : null}
    <div className="mt-5 border-t border-border pt-4"><Field label="Try an order value (GH₵)"><Input type="number" min="0" inputMode="decimal" placeholder="Enter an order value" value={amount} onChange={e => setAmount(e.target.value)} /></Field><p className={`mt-2 text-xs ${preview > available ? 'text-warn' : 'text-muted'}`} aria-live="polite">{preview > available ? `${money(preview-available)} short` : `${money(available-preview)} left`}</p></div>
  </section>;
}

type BoardFilter = 'ALL' | 'PLANT' | 'ROAD';
type BoardView = 'grid' | 'table';
const AT_PLANT: SlipStatus[] = ['ISSUED', 'WEIGHED_IN', 'LOADED', 'HELD'];
const BOARD_VIEW_KEY = 'pms-truck-board-view';
const GRID_SIZES = [8, 12, 24, 48] as const;
const slipHref = (s: SlipView) => `/portal/orders/${s.orderId}#slip-${s.id}`;
const inFilter = (s: SlipView, f: BoardFilter) => f === 'ALL' || (f === 'PLANT' ? AT_PLANT.includes(s.status) : s.status === 'DISPATCHED');
/** How far the truck has come: booked, weighed in, loaded, weighed out. A held truck stays at loading. */
const truckStage = (s: SlipView) => s.status === 'HELD' ? 2 : ['ISSUED', 'WEIGHED_IN', 'LOADED', 'DISPATCHED'].indexOf(s.status);
const truckLoad = (s: SlipView) => qty(s.status === 'DISPATCHED' && s.bagsLoaded && s.uom === 'BAG' ? s.bagsLoaded : s.quantity, s.uom);
function truckNote(s: SlipView) {
  const ticket = s.weighbridgeTicket ? ` · weighing ${s.weighbridgeTicket}` : '';
  return s.leftAt ? `Left the plant ${dateTime(s.leftAt)}${ticket}` : s.dispatchedAt ? `${s.grossKg ? 'Weighed out' : 'Billed'} ${dateTime(s.dispatchedAt)}${ticket}`
    : s.status === 'LOADED' && s.loadedAt ? `Loaded at the bay ${dateTime(s.loadedAt)}` : s.weighedInAt ? `Loading since ${dateTime(s.weighedInAt)}` : 'Waiting to load';
}
/** A time on the truck board: the clock alone for today, else the day and the clock. */
function at(iso: string | null | undefined) {
  if (!iso) return null;
  const d = new Date(iso), now = new Date();
  const time = d.toLocaleTimeString('en-GH', { hour: '2-digit', minute: '2-digit', hour12: false });
  return d.toDateString() === now.toDateString() ? time : `${d.toLocaleDateString('en-GH', { day: 'numeric', month: 'short' })} ${time}`;
}

/** Every weight and time a truck has so far, in the order they happen; steps still to come show a dash. */
function truckLog(s: SlipView): { key: string; label: string; at: string | null; value: React.ReactNode }[] {
  const full = s.grossKg != null;
  return [
    { key: 'in', label: 'In at the gate', at: at(s.enteredAt), value: null },
    { key: 'empty', label: 'Weighed empty', at: at(s.weighedInAt), value: s.tareKg != null ? kg(s.tareKg) : null },
    { key: 'loaded', label: 'Loaded', at: at(s.loadedAt), value: s.bagsLoaded != null && s.uom !== 'TONNE' ? `${toNumber(s.bagsLoaded).toLocaleString('en-GH')} bags` : null },
    { key: 'full', label: 'Weighed full', at: full ? at(s.dispatchedAt) : null, value: full ? kg(s.grossKg) : null },
    { key: 'net', label: 'Cement (net)', at: null, value: weighedFull(s) ? <><strong className="text-ink">{kg(s.netKg)}</strong> <span className="text-faint">({tonnesOfKg(s.netKg)})</span></> : null },
    { key: 'out', label: 'Out of the gate', at: at(s.leftAt), value: null },
  ];
}

function TruckLog({ s }: { s: SlipView }) {
  return <ol className="portal-truck-log" aria-label="Weights and times">
    {truckLog(s).map(r => {
      const done = r.at != null || r.value != null;
      return <li key={r.key} data-done={done || undefined}>
        <span className="portal-truck-log-dot" aria-hidden="true" />
        <span className="portal-truck-log-label">{r.label}</span>
        <span className="portal-truck-log-value tabular">{r.value}{r.value && r.at ? <span className="text-faint"> · </span> : null}{r.at}{!done ? <span className="text-faint">—</span> : null}</span>
      </li>;
    })}
  </ol>;
}

function StageBar({ s, className }: { s: SlipView; className?: string }) {
  const stage = truckStage(s);
  return <div className={cn('portal-truck-stage', className)} aria-hidden="true">{[0, 1, 2, 3].map(i => <span key={i} className={i <= stage ? 'is-done' : ''} />)}</div>;
}

/** The distributor's trucks: cards or a table, filtered, searched and in pages. On the home page, the first three as cards. */
export function TruckBoard({ compact = false }: { compact?: boolean }) {
  const retailer = useRetailer();
  const router = useRouter();
  const q = useApi<SlipView[]>('/api/v1/portal/tracking', undefined, { refetchInterval:15000 });
  const [search, setSearch] = React.useState('');
  const [filter, setFilter] = React.useState<BoardFilter>('ALL');
  const [view, setViewState] = React.useState<BoardView>('grid');
  const top = React.useRef<HTMLElement>(null);
  // The chosen view is remembered on this computer; it is read after the first paint so the server and browser agree.
  React.useEffect(() => { try { if (localStorage.getItem(BOARD_VIEW_KEY) === 'table') setViewState('table'); } catch { /* private mode */ } }, []);
  const setView = (v: BoardView) => { setViewState(v); try { localStorage.setItem(BOARD_VIEW_KEY, v); } catch { /* private mode */ } };
  const all = q.data ?? [];
  const needle = search.trim().toLowerCase();
  const found = needle ? all.filter(s => [s.vehicleReg, s.driverName, s.orderNo, s.slipNo, s.invoiceNo].join(' ').toLowerCase().includes(needle)) : all;
  const filtered = found.filter(s => inFilter(s, filter));
  const count = (f: BoardFilter) => q.data ? found.filter(s => inFilter(s, f)).length : undefined;
  const paged = usePaged(filtered, 12);
  const toPage = (p: number) => {
    paged.pager.onPageChange(p);
    if (top.current && top.current.getBoundingClientRect().top < 0) top.current.scrollIntoView({ behavior: 'smooth', block: 'start' });
  };
  const columns = React.useMemo<ColumnDef<SlipView, unknown>[]>(() => [
    { id: 'truck', header: 'Truck', accessorFn: s => s.vehicleReg ?? '', cell: ({ row: { original: s } }) => <div className="flex items-center gap-3">
      <span className="portal-truck-thumb"><TruckPhoto bulk={s.uom === 'TONNE'} company={s.companyTruck === true} registration={s.vehicleReg} /></span>
      <div className="whitespace-nowrap"><p className={s.vehicleReg ? 'font-semibold text-ink' : 'text-muted'}>{s.vehicleReg || 'Not assigned'}</p><p className="font-mono text-[11.5px] text-faint">{s.slipNo}</p></div></div> },
    { id: 'status', header: 'Status', accessorFn: truckStage, cell: ({ row: { original: s } }) => <div className="grid w-max gap-1.5 whitespace-nowrap"><span className="justify-self-start"><SlipBadge status={s.status} left={s.leftAt} /></span><StageBar s={s} /></div> },
    { id: 'driver', header: 'Driver', accessorFn: s => s.driverName ?? '', cell: ({ row: { original: s } }) => s.driverName ? <div className="whitespace-nowrap"><p className="font-medium text-fg">{s.driverName}</p>{s.driverPhone ? <a href={`tel:${s.driverPhone}`} onClick={e => e.stopPropagation()} className="text-[11.5px] text-faint hover:text-accent-ink">{s.driverPhone}</a> : null}</div> : <span className="whitespace-nowrap text-muted">Awaiting assignment</span> },
    { id: 'load', header: 'Load', accessorFn: s => toNumber(s.tonnes), cell: ({ row: { original: s } }) => <div className="whitespace-nowrap"><p className="font-medium text-fg">{truckLoad(s)}</p>{s.uom !== 'TONNE' ? <p className="text-[11.5px] text-faint tabular">{toNumber(s.tonnes).toLocaleString('en-GH')} t</p> : null}</div> },
    { id: 'weighbridge', header: 'Weights and times', enableSorting: false, cell: ({ row: { original: s } }) => <div className="min-w-60">
      <TruckLog s={s} />
      {s.holdReason ? <p className="mt-1 max-w-64 truncate text-[11.5px] text-warn" title={s.holdReason}>{s.holdReason}</p> : null}
      <BreakdownNote s={s} className="mt-1.5 max-w-72" /></div> },
    { id: 'scheduled', header: 'Scheduled', accessorFn: s => s.scheduledDate ?? '', cell: ({ row: { original: s } }) => <div className="whitespace-nowrap"><p className="font-medium text-fg">{shortDay(s.scheduledDate)}</p><p className="text-[11.5px] text-faint">{s.status === 'ISSUED' && s.collectBy ? `By ${collectByText(s.collectBy)} · ` : ''}{s.loadingPoint ? `Loading point ${s.loadingPoint}` : 'No loading point yet'}</p></div> },
    { id: 'order', header: 'Order', accessorFn: s => s.orderNo, cell: ({ row: { original: s } }) => <div className="whitespace-nowrap"><Link href={slipHref(s)} onClick={e => e.stopPropagation()} className="font-mono text-[12.5px] font-medium text-accent-ink hover:underline">{s.orderNo}</Link>{s.invoiceNo ? <p className="font-mono text-[11.5px] text-faint">{s.invoiceNo}</p> : null}</div> },
    { id: 'actions', header: () => <span className="sr-only">Actions</span>, enableSorting: false, meta: { align: 'right' }, cell: ({ row: { original: s } }) => <span className="inline-flex items-center justify-end gap-1.5" onClick={e => e.stopPropagation()}>
      <Button asChild size="sm" variant="ghost" className="h-7 px-2"><a href={`/api/bff/api/v1/portal/slips/${s.id}/pdf`} target="_blank" rel="noopener" aria-label={`Loading slip ${s.slipNo}`} title="Loading slip"><FileText /></a></Button>
      {hasWeighing(s) ? <TicketButton s={s} icon /> : null}
      <RoadBreakdownButton s={s} icon />
      {!retailer && s.vehicleReg && s.status !== 'CANCELLED' ? <MessageMenu portal compact options={truckChats(s.id)} className="h-7 px-2" /> : null}</span> },
  ], [retailer]);

  if (compact) {
    const first = filtered.slice(0, 3);
    return <section className="portal-panel" aria-label="Truck operations">
      <div className="portal-section-head"><div><h2>Your trucks, in focus</h2></div><Link href="/portal/tracking" className="text-xs font-semibold text-accent-ink">View all trucks →</Link></div>
      {q.error ? <EmptyState title="Truck updates are unavailable" action={<Button onClick={() => q.refetch()}>Try again</Button>} /> : !q.data ? <Skeleton className="h-52" /> : !first.length ? <EmptyState icon={<Truck />} title="No trucks in this view" />
        : <div className="portal-truck-grid">{first.map(s => <TruckCard key={s.id} s={s} retailer={retailer} />)}</div>}
    </section>;
  }

  return <section ref={top} aria-label="Truck operations" className="truck-board min-w-0 scroll-mt-24">
    <div className="board-heading"><div><h2>Your truck board</h2><p>Every truck. Every milestone. All in one place.</p></div><div className="board-update"><span><i />Updates every 15 seconds</span><Button size="sm" loading={q.isFetching} onClick={() => q.refetch()}><RefreshCw />Refresh</Button></div></div>
    <div className="board-overview" aria-label="Fleet overview">{([
      { label: 'Total trucks', value: all.length, icon: Truck, filter: 'ALL', note: 'Across your orders' },
      { label: 'At the plant', value: all.filter(s => AT_PLANT.includes(s.status)).length, icon: Factory, filter: 'PLANT', note: 'Booked, weighing or loading' },
      { label: 'Dispatched', value: all.filter(s => s.status === 'DISPATCHED').length, icon: PackageCheck, filter: 'ROAD', note: 'Dispatch completed' },
    ] as const).map(item => <button type="button" key={item.label} className="board-metric" aria-pressed={filter === item.filter} onClick={() => setFilter(item.filter)}><span className="board-metric-icon"><item.icon /></span><span><span className="board-metric-label">{item.label}</span><strong>{q.data ? item.value : '—'}</strong><small>{item.note}</small></span><ArrowRight className="board-metric-arrow" /></button>)}</div>
    <div className="portal-board-tools">
      <SearchBox value={search} onChange={setSearch} placeholder="Registration, driver, order or slip" className="sm:w-80" />
      <Segmented value={filter} onChange={setFilter} options={[{ value: 'ALL', label: 'All trucks', count: count('ALL') }, { value: 'PLANT', label: 'At the plant', count: count('PLANT') }, { value: 'ROAD', label: 'Dispatched', count: count('ROAD') }]} />
      <Segmented className="portal-board-view" value={view} onChange={setView} options={[{ value: 'grid', label: <><LayoutGrid className="size-3.5" aria-hidden="true" />Grid</> }, { value: 'table', label: <><Rows3 className="size-3.5" aria-hidden="true" />Table</> }]} />
    </div>
    {q.error ? <EmptyState title="Truck updates are unavailable" action={<Button onClick={() => q.refetch()}>Try again</Button>} />
      : !q.data ? (view === 'table' ? <Skeleton className="h-72 rounded-xl" /> : <div className="portal-truck-grid is-board">{[1, 2, 3, 4].map(i => <Skeleton key={i} className="h-80 rounded-[19px]" />)}</div>)
      : !filtered.length ? <EmptyState icon={<Truck />} title={needle ? 'No trucks match your search' : 'No trucks in this view'} action={needle ? <Button onClick={() => setSearch('')}>Clear search</Button> : undefined} />
      : view === 'table' ? <DataTable dense columns={columns} data={filtered} getRowId={s => s.id} onRowClick={s => router.push(slipHref(s))} rowClassName={s => s.status === 'HELD' ? 'bg-warn-soft/40' : undefined} />
      : <><div className={cn('portal-truck-grid is-board portal-enter', filtered.length <= 2 && 'board-small-fleet')} key={`${filter}-${paged.pager.page}`}>{paged.rows.map(s => <TruckCard key={s.id} s={s} retailer={retailer} />)}</div>
        <Pagination {...paged.pager} onPageChange={toPage} sizes={GRID_SIZES} className="portal-board-pages" /></>}
  </section>;
}

function TruckCard({ s, retailer }: { s: SlipView; retailer: boolean }) {
  const gone = s.status === 'DISPATCHED';
  const [expanded, setExpanded] = React.useState(false);
  const stage = truckStage(s);
  return <article className="portal-truck board-card" data-status={s.status}>
    <Link href={slipHref(s)} className="portal-truck-link" aria-label={`${s.vehicleReg || 'Truck'} on ${s.orderNo}`} />
    <div className="flex flex-wrap justify-between items-center gap-2"><strong className="text-sm text-ink">{s.vehicleReg || 'Truck not assigned'}</strong><SlipBadge status={s.status} left={s.leftAt} /></div>
    <div className={`portal-truck-scene ${['WEIGHED_IN','LOADED','DISPATCHED'].includes(s.status) ? 'is-moving' : ''}`}><TruckPhoto bulk={s.uom === 'TONNE'} company={s.companyTruck === true} registration={s.vehicleReg} /><span className="board-load-tag">{s.uom === 'TONNE' ? 'BULK CEMENT' : 'BAGGED CEMENT'}</span></div>
    <div className="board-progress"><StageBar s={s} /><div>{['Booked', 'Weighing', 'Loaded', 'Dispatched'].map((label, i) => <span key={label} data-reached={i <= stage}>{label}</span>)}</div></div>
    <dl className="portal-facts"><div><dt>Driver</dt><dd>{s.driverName || 'Awaiting assignment'}</dd></div><div><dt>Load</dt><dd>{truckLoad(s)}</dd></div>{gone ? <div><dt>Invoice</dt><dd className={s.invoiceNo ? 'font-mono' : undefined}>{s.invoiceNo ?? (s.companyTruck && !s.deliveryConfirmedAt ? 'Once you confirm delivery' : 'Being issued')}</dd></div> : <div><dt>Scheduled</dt><dd>{shortDay(s.scheduledDate)}{s.status === 'ISSUED' && s.collectBy ? ` · by ${collectByText(s.collectBy)}` : ''}</dd></div>}<div><dt>Weighing</dt><dd className="font-mono">{s.weighbridgeTicket ?? '—'}</dd></div>{s.siteName ? <div><dt>Deliver to</dt><dd>{s.siteName}</dd></div> : null}</dl>
    <div className="board-milestones portal-truck-above"><button type="button" aria-expanded={expanded} onClick={() => setExpanded(v => !v)}><span><Scale className="size-4" />Weights & milestones</span><ChevronDown className={cn('size-4 transition-transform', expanded && 'rotate-180')} /></button>{expanded ? <TruckLog s={s} /> : <p>{truckNote(s)}</p>}</div>
    {s.driverPhone ? <a className="board-call portal-truck-above" href={`tel:${s.driverPhone}`}>Call driver · {s.driverPhone}</a> : null}
    {s.holdReason ? <p className="rounded-lg bg-warn-soft p-3 text-xs text-warn">{s.holdReason}</p> : null}
    <BreakdownNote s={s} className="portal-truck-above" />
    <RoadBreakdownButton s={s} className="portal-truck-above justify-self-start" />
    <div className="flex flex-wrap items-center justify-between gap-2 border-t border-border pt-3"><Link className="portal-truck-above text-xs font-medium text-accent-ink" href={slipHref(s)}>{s.orderNo} →</Link><span className="flex items-center gap-3"><a className="portal-truck-above text-xs text-muted hover:text-ink" href={`/api/bff/api/v1/portal/slips/${s.id}/pdf`} target="_blank" rel="noopener"><FileText className="inline size-3 mr-1" />Loading slip</a>{hasWeighing(s) ? <TicketButton s={s} className="portal-truck-above" /> : null}{!retailer && s.vehicleReg && s.status !== 'CANCELLED' ? <MessageMenu portal options={truckChats(s.id)} className="portal-truck-above h-7 px-2 text-xs" /> : null}</span></div>
  </article>;
}

const EVENT_ICON: Record<string, LucideIcon> = {
  CREATED: FilePlus2, SUBMITTED: Send, CHANGED: PencilLine, REPRICED: Tag, APPROVED: CheckCheck, REVIEW_APPROVED: CheckCheck, RETURNED: Undo2,
  REJECTED: Ban, REVIEW_DECLINED: Ban, CANCELLED: Ban, CREDIT_HOLD: Hourglass, CONFIRMED: FileCheck2, TRUCKS_ASSIGNED: Truck, RESCHEDULED: CalendarClock,
  PAYMENT_NOTICE: HandCoins, PAYMENT_CONFIRMED: BadgeCheck, PAYMENT_NOT_FOUND: CircleAlert, WALLET_PAYMENT: Wallet, PICKUP_DEADLINE_SET: Timer,
  SENT_FOR_LOADING: Factory, LOADING: Factory, LOADING_STARTED: Scale, WEIGHED_IN: Scale, LOADED: PackageCheck, MARKED_LOADED: PackageCheck,
  TRUCK_HELD: CircleAlert, TRUCK_RELEASED: Check, TRUCK_BROKE_DOWN: Wrench, ROAD_BREAKDOWN: Wrench, PICKUP_DEADLINE_EXTENDED: Timer, TRUCK_REWEIGH: RefreshCw, TRUCK_DISPATCHED: Scale, TRUCK_LEFT: Truck, DISPATCHED: Scale, DELIVERED: PackageCheck,
  CLOSED: BadgeCheck, INVOICED: FileText, CLAIM_RAISED: CircleAlert, CLAIM_ACCEPTED: Check, CLAIM_REJECTED: Ban, SENT_FOR_REVIEW: Send,
};
const BAD_EVENTS = new Set(["REJECTED", "REVIEW_DECLINED", "CANCELLED", "PAYMENT_NOT_FOUND", "TRUCK_HELD", "CLAIM_REJECTED"]);
const WARN_EVENTS = new Set(["CHANGED", "RETURNED", "CREDIT_HOLD", "CLAIM_RAISED", "TRUCK_REWEIGH", "TRUCK_BROKE_DOWN", "ROAD_BREAKDOWN"]);
const FOLD_AFTER = 4;

/**
 * The order's way from sending to delivery. Each step reached shows its day; choosing one lists what happened in it, newest
 * first, with an order's changes laid out as before and after. An order that left the way (cancelled, not accepted) says why.
 */
export function OrderJourney({ status, events, review, paidHeld = false }: { status: OrderStatus; events: EventView[]; review?: string | null; paidHeld?: boolean }) {
  const at = stepOf(status);
  const ended = at === null;
  const [selected, setSelected] = React.useState<number | null>(null);
  const [all, setAll] = React.useState(false);
  const newest = React.useMemo(() => [...events].reverse(), [events]);
  // When the order last came into each step.
  const reached = STEPS.map((s) => newest.find((e) => s.status.includes(e.toStatus as OrderStatus) && !s.status.includes(e.fromStatus as OrderStatus))?.at ?? null);
  const furthest = ended ? reached.reduce((m, r, i) => (r ? i : m), -1) : at;
  const done = (i: number) => (ended ? i <= furthest : i < at);
  const active = selected ?? (ended ? null : Math.max(0, at));
  const choose = (i: number) => { setSelected(i === selected && ended ? null : i); setAll(false); };

  const step = active === null ? null : STEPS[active];
  const end = ended ? newest.find((e) => e.toStatus === status) ?? null : null;
  const list = step ? newest.filter((e) => step.status.includes(e.toStatus as OrderStatus)) : [];
  const shown = all ? list : list.slice(0, FOLD_AFTER);
  const state = active === null ? null : done(active) ? "Done" : active === at ? "Now" : ended ? "Not reached" : "Not yet";

  return <section className="portal-journey" aria-label="Order journey">
    <div className="portal-section-head"><div><p className="portal-eyebrow">From our plant to your business</p><h2>Your order journey</h2></div><OrderBadge status={status} review={review} paidHeld={paidHeld} portal /></div>
    <div className={cn("portal-journey-steps", ended && "is-ended")}>{STEPS.map((s, i) => {
      const isDone = done(i), isNow = i === at;
      // The way to the next step is filled once the order has been there.
      return <button type="button" key={s.label} aria-pressed={i === active} onClick={() => choose(i)} data-way={i < (ended ? furthest : at) ? "taken" : undefined}>
        <span className={`portal-journey-node ${isDone ? "is-done" : isNow ? "is-current" : ""}`}>{isDone ? <Check className="size-4" /> : i + 1}</span>
        <span className="grid gap-0.5"><span className={cn("portal-journey-label", (isDone || isNow) && "is-reached")}>{s.label}</span>
          {(isDone || isNow) && reached[i] ? <span className="portal-journey-when">{shortDay(reached[i])}</span> : null}</span>
      </button>;
    })}</div>
    <div className={cn("portal-stage", !step && "is-ended")} aria-live="polite">
      <div className="portal-stage-head">
        {!step ? <span className="portal-stage-icon is-bad"><Ban /></span> : null}
        <div className="min-w-0 flex-1">
          <p className="portal-stage-title">{step ? step.label : end ? eventTitle(end) : "Stopped"}</p>
          <p className="portal-stage-sub">{step ? (reached[active!] && (done(active!) || active === at) ? `Reached ${dateTime(reached[active!])}` : "Not reached yet")
            : end ? dateTime(end.at) : "This order left the delivery journey."}</p>
        </div>
        {state ? <span className={cn("portal-stage-chip", state === "Now" ? "is-now" : state === "Done" ? "is-done" : "")}>{state}</span> : null}
      </div>
      {/* Why it stopped; a lapsed collection deadline is told by the card below. */}
      {!step ? end?.note && !collectionExpired(end) ? <p className="mt-2 pl-11 text-[13px] text-muted">{end.note}</p> : null
        : shown.length ? <ol className="portal-stage-events">{shown.map((e) => <JourneyEvent key={e.id} e={e} />)}</ol>
        : <p className="mt-3 text-[12.5px] text-muted">{active !== null && active > (at ?? furthest) ? "Nothing here yet." : "No updates recorded for this step."}</p>}
      {list.length > FOLD_AFTER ? <button type="button" className="portal-stage-more" onClick={() => setAll((v) => !v)}>
        <ChevronDown className={cn("size-3.5 transition-transform", all && "rotate-180")} />{all ? "Show fewer" : `Show ${list.length - FOLD_AFTER} earlier ${list.length - FOLD_AFTER === 1 ? "update" : "updates"}`}
      </button> : null}
    </div>
  </section>;
}

function JourneyEvent({ e }: { e: EventView }) {
  const Icon = EVENT_ICON[e.kind] ?? Check;
  // "X must pay first: GHS … needed" repeats the payment panel above the journey.
  const note = e.kind === "CREDIT_HOLD" ? null : eventNote(e);
  const change = e.kind === "CHANGED" ? changeNote(note) : null;
  const tone = BAD_EVENTS.has(e.kind) ? "is-bad" : WARN_EVENTS.has(e.kind) ? "is-warn" : "";
  return <li className="portal-stage-event">
    <span className={cn("portal-stage-icon", tone)}><Icon /></span>
    <div className="min-w-0">
      <div className="flex flex-wrap items-baseline justify-between gap-x-3 gap-y-0.5">
        <p className="text-[13.5px] font-medium text-ink">{eventTitle(e)}</p>
        <time className="text-[12px] tabular text-faint" dateTime={e.at}>{dateTime(e.at)}</time>
      </div>
      {change ? <>{change.lead ? <p className="mt-0.5 text-[12.5px] text-muted">{change.lead}</p> : null}
        <ChangeRows changes={change.changes} compact className="mt-2 rounded-lg border border-border bg-surface px-3 py-2.5" /></>
        : note ? <p className="mt-0.5 break-words text-[12.5px] text-muted">{note}</p> : null}
    </div>
  </li>;
}

export function SaveOrder({ orderId }: { orderId: string }) {
  const prefs = usePortalPreferences();
  const [open,setOpen]=React.useState(false);
  const [name,setName]=React.useState('');
  const templates=prefs.data?.templates ?? [];
  const existing=templates.some(t=>t.orderId===orderId);
  return <><Button size="sm" disabled={!prefs.data || existing} onClick={()=>setOpen(true)}><Bookmark />{existing ? 'Saved to favourites' : 'Save as favourite'}</Button><Dialog open={open} onOpenChange={setOpen} title="Save this order" description="Prices and stock are checked again when you reuse it."
    footer={<Button variant="primary" disabled={!name.trim() || templates.length >=12 || prefs.save.isPending} onClick={()=>prefs.save.mutate({key:'templates',value:[...templates,{name:name.trim(),orderId}]},{onSuccess:()=>setOpen(false)})}>Save favourite</Button>}><Field label="Name"><Input maxLength={80} placeholder="Weekly site delivery" value={name} onChange={e=>setName(e.target.value)} /></Field>{templates.length>=12 ? <p className="mt-3 text-xs text-warn">Remove a favourite before saving another.</p> : null}</Dialog></>;
}

export function SavedOrders() {
  const prefs=usePortalPreferences();
  const home=useApi<{access:string}>('/api/v1/portal/home');
  if(!home.data || !prefs.data) return <Skeleton className="h-56" />;
  if(!['OWNER','BUYER'].includes(home.data.access)) return <EmptyState title="Ordering is managed by your buying team" />;
  const rows=prefs.data.templates ?? [];
  return <section className="portal-panel"><div className="portal-section-head"><div><h2>Your favourite orders</h2></div><Link href="/portal/orders" className="text-xs font-medium text-accent-ink">Choose an order to save →</Link></div>{!rows.length ? <EmptyState icon={<Bookmark />} title="Make your next order quicker" /> : <div className="portal-saved-grid">{rows.map((t,i)=><article className="portal-truck" key={`${t.orderId}-${i}`}><SavedOrderPreview orderId={t.orderId} /><h3 className="text-lg font-semibold text-ink break-words">{t.name}</h3><p className="text-xs text-muted">Products, site and payment method from your saved order.</p><div className="flex items-center justify-between gap-3"><Button variant="primary" asChild><Link href={`/portal/order?from=${t.orderId}`}><Copy />Use this order</Link></Button><Button size="icon-sm" aria-label={`Remove ${t.name}`} disabled={prefs.save.isPending} onClick={()=>prefs.save.mutate({key:'templates',value:rows.filter((_,index)=>i!==index)})}><Trash2 /></Button></div></article>)}</div>}</section>;
}

export function AnimatedValue({ value, kind = 'money' }: { value:number; kind?:'money'|'tonnes'|'number' }) {
  const [display,setDisplay]=React.useState(value);
  const previous=React.useRef<number | null>(null);
  const preferences=useApi<{motion?:boolean}>('/api/v1/portal/preferences');
  React.useEffect(()=>{
    const start=previous.current ?? 0; previous.current=value;
    if(window.matchMedia('(prefers-reduced-motion: reduce)').matches || preferences.data?.motion===false){setDisplay(value);return;}
    let frame=0;const began=performance.now();
    const tick=(time:number)=>{const t=Math.min(1,(time-began)/550);setDisplay(start+(value-start)*(1-Math.pow(1-t,3)));if(t<1)frame=requestAnimationFrame(tick);};
    frame=requestAnimationFrame(tick);return()=>cancelAnimationFrame(frame);
  },[value,preferences.data?.motion]);
  const format=(n:number)=>kind==='money'?(Math.abs(n)>=1e6?compactMoney(n):money(n)):`${Math.round(n).toLocaleString('en-GH')}${kind==='tonnes'?' t':''}`;
  return <span aria-label={kind==='money'?money(value):format(value)} title={kind==='money'?money(value):format(value)}><span aria-hidden="true">{format(display)}</span></span>;
}

function SavedOrderPreview({orderId}:{orderId:string}) {
 const q=useApi<import('@/lib/sales').OrderDetail>(`/api/v1/portal/orders/${orderId}`);
 if(q.error)return <p className="text-xs text-warn">Original order unavailable. Remove this favourite.</p>;
 if(!q.data)return <Skeleton className="h-28" />;
 const o=q.data.order;
 return <><div className="portal-truck-scene"><TruckArt bulk={q.data.lines.some(l=>l.kind==='PRODUCT'&&l.uom==='TONNE')} /></div><p className="font-mono text-xs text-faint">{o.orderNo}</p><ul className="grid gap-1 text-xs text-muted">{q.data.lines.filter(l=>l.kind==='PRODUCT').map(l=><li key={l.id}>{qty(l.quantity,l.uom)} · {l.description}</li>)}</ul><p className="text-xs text-muted">{o.collection==='DELIVERY'?o.siteName??'Delivery':'Pickup at Tsopoli'} · {o.trucks} trucks</p></>;
}

/** The end of a truck's 48 hours, in Ghana time: "Wed 30 Dec, 00:00". */
function collectByText(at: string): string {
  return new Date(at).toLocaleString("en-GB", { weekday: "short", day: "numeric", month: "short", hour: "2-digit", minute: "2-digit", hour12: false, timeZone: "Africa/Accra" });
}
