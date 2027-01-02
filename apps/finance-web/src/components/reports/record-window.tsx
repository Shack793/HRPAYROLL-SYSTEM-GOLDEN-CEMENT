"use client";

import "./record-window.css";
import { Badge, Button, cn, Dialog, DialogClose, DialogDescription, DialogTitle, Skeleton, toast, toNumber } from "@pms/ui";
import { useQueryClient } from "@tanstack/react-query";
import { AlertTriangle, ArrowLeft, Banknote, BookMarked, BookOpen, Building2, CalendarCheck, Check, ChevronLeft, ChevronRight, CircleAlert, Download, Eraser, ExternalLink, Factory, FileMinus, FileText, FileX2, HandCoins, Image as ImageIcon, Info, Link2, Package, PackageCheck, Printer, Receipt, ReceiptText, Scale, Search, ShieldCheck, TrendingUp, Truck, X } from "lucide-react";
import Link from "next/link";
import * as React from "react";
import { api, ApiError, useApi } from "@/lib/api";
import {
  type Block, type Column, docUrl, type Doc, type FieldItem, type Figure, isNumeric, type RecordDetail, type Row, show, size, statusTone,
  type Tone, TYPE_LABEL,
} from "@/lib/record-detail";

type Period = { from?: string; to?: string; asAt?: string };
type Move = "step" | "link" | "back";

const TYPE_ICON: Record<string, React.ReactNode> = {
  invoice: <FileText />, "credit-note": <FileMinus />, "write-off": <Eraser />, receipt: <Receipt />, customer: <Building2 />, slip: <Truck />,
  billable: <Truck />, product: <Package />, "collections-day": <CalendarCheck />, "tonnage-day": <Scale />, bill: <FileText />, payment: <Banknote />,
  advance: <HandCoins />, grn: <PackageCheck />, supplier: <Factory />, account: <BookOpen />, journal: <BookMarked />, check: <ShieldCheck />, voucher: <ReceiptText />, earnings: <TrendingUp />,
};

const badgeTone = (t?: Tone | null) => (t === "info" ? "accent" : t ?? "neutral") as "neutral" | "accent" | "good" | "warn" | "bad" | "violet";
const detailPath = "/api/v1/reports/details";
const detailQuery = (ref: string, p: Period) => ({ ref, from: p.from, to: p.to, asAt: p.asAt });

/**
 * One record behind a report row, centred over the report (a sheet from the bottom on a phone). View only.
 * A linked record opens in the same window with a Back arrow; ‹ › and ← → walk the report's rows in their
 * current order; the address carries ?open= so a copied link reopens it, and the browser's Back closes it.
 */
export function RecordWindow({ value, period, sequence, onOpen, onClose }: {
  value: string | null; period: Period; sequence: string[];
  onOpen: (ref: string, move: Move) => void; onClose: () => void;
}) {
  const [trail, setTrail] = React.useState<string[]>([]);
  React.useEffect(() => { if (!value) setTrail([]); }, [value]);
  const base = trail[0] ?? value;
  const index = base ? sequence.indexOf(base) : -1;
  const prev = index > 0 ? sequence[index - 1] : null;
  const next = index >= 0 && index < sequence.length - 1 ? sequence[index + 1] : null;

  const q = useApi<RecordDetail>(value ? detailPath : null, value ? detailQuery(value, period) : undefined);
  const d = q.data && q.data.ref === value ? q.data : q.isFetching ? undefined : q.data;

  // The next and previous rows are fetched ahead, so ‹ › feel instant.
  const client = useQueryClient();
  React.useEffect(() => {
    for (const r of [prev, next]) {
      if (!r) continue;
      const query = detailQuery(r, period);
      client.prefetchQuery({ queryKey: [detailPath, query], queryFn: () => api<RecordDetail>(detailPath, { query }), staleTime: 60_000 });
    }
  }, [prev, next, period, client]);

  const step = React.useCallback((r: string | null) => { if (r) { setTrail([]); onOpen(r, "step"); } }, [onOpen]);
  const follow = React.useCallback((r: string) => { if (value && r !== value) { setTrail((t) => [...t, value]); onOpen(r, "link"); } }, [value, onOpen]);
  const back = React.useCallback(() => {
    setTrail((t) => {
      const to = t[t.length - 1];
      if (to) onOpen(to, "back");
      return t.slice(0, -1);
    });
  }, [onOpen]);

  React.useEffect(() => {
    if (!value) return;
    const key = (e: KeyboardEvent) => {
      const el = e.target as HTMLElement | null;
      if (el?.closest("input, textarea, select, [role=tablist], iframe")) return;
      if (e.altKey || e.metaKey || e.ctrlKey) return;
      if (e.key === "ArrowLeft" && prev) { e.preventDefault(); step(prev); }
      if (e.key === "ArrowRight" && next) { e.preventDefault(); step(next); }
      if (e.key === "Backspace" && trail.length) { e.preventDefault(); back(); }
    };
    window.addEventListener("keydown", key);
    return () => window.removeEventListener("keydown", key);
  }, [value, prev, next, step, back, trail.length]);

  const error = q.error as ApiError | null;
  return (
    <Dialog bare open={!!value} onOpenChange={(o) => { if (!o) onClose(); }} className="order-modal rw-modal" title="Record">
      <DialogClose className="order-modal-close" aria-label="Close"><X /></DialogClose>
      <Bar trail={trail.length} onBack={back} prev={prev} next={next} onStep={step} index={index} total={sequence.length} />
      {error && !d ? <Failure error={error} onRetry={() => q.refetch()} /> : !d ? <Loading /> : (
        <Body key={d.ref} d={d} onFollow={follow} loading={q.isFetching} />
      )}
    </Dialog>
  );
}

function Bar({ trail, onBack, prev, next, onStep, index, total }: {
  trail: number; onBack: () => void; prev: string | null; next: string | null; onStep: (r: string | null) => void; index: number; total: number;
}) {
  return (
    <div className="rw-topbar">
      {trail ? <button type="button" className="rw-back" onClick={onBack} aria-label="Back to the previous record"><ArrowLeft />Back</button> : null}
      {index >= 0 && total > 1 ? (
        <div className="rw-pager" aria-label="Report rows">
          <button type="button" onClick={() => onStep(prev)} disabled={!prev} aria-label="Previous row" title="Previous row (←)"><ChevronLeft /></button>
          <span className="tabular">{index + 1} of {total}</span>
          <button type="button" onClick={() => onStep(next)} disabled={!next} aria-label="Next row" title="Next row (→)"><ChevronRight /></button>
        </div>
      ) : null}
    </div>
  );
}

function Loading() {
  return (
    <div className="rw-loading" aria-busy>
      <DialogTitle className="sr-only">Opening the record</DialogTitle><DialogDescription className="sr-only">Loading</DialogDescription>
      <div className="rw-hero"><Skeleton className="h-3 w-28" /><Skeleton className="mt-3 h-7 w-64" /><Skeleton className="mt-2 h-4 w-44" />
        <div className="rw-figures mt-5">{[0, 1, 2, 3].map((i) => <Skeleton key={i} className="h-[74px] rounded-[14px]" />)}</div></div>
      <div className="grid gap-3 p-6"><Skeleton className="h-9 w-80" /><Skeleton className="h-28" /><Skeleton className="h-40" /></div>
    </div>
  );
}

function Failure({ error, onRetry }: { error: ApiError; onRetry: () => void }) {
  const gone = error.status === 404;
  const denied = error.status === 403;
  return (
    <div className="rw-failure">
      <span className={cn("rw-failure-icon", gone ? "is-gone" : "is-bad")}>{gone ? <FileX2 /> : <CircleAlert />}</span>
      <DialogTitle className="text-[17px] font-semibold text-ink">{gone ? "This record is no longer here" : denied ? "You can't open this record" : "The record couldn't be opened"}</DialogTitle>
      <DialogDescription className="max-w-sm text-center text-[13.5px] text-muted">
        {gone ? "It was removed or reversed after the report ran. Refresh the report to see it as it is now." : denied ? "Your role doesn't include it." : error.message}
      </DialogDescription>
      {!gone && !denied ? <Button onClick={onRetry}>Try again</Button> : null}
    </div>
  );
}

/* ------------------------------------------------------------------ the record */

function Body({ d, onFollow, loading }: { d: RecordDetail; onFollow: (ref: string) => void; loading: boolean }) {
  const tabs = React.useMemo(() => [
    ...d.tabs.map((t) => ({ key: t.key, label: t.label, count: t.count ?? null })),
    ...(d.documents.length ? [{ key: "documents", label: "Documents", count: d.documents.length }] : []),
  ], [d]);
  const [tab, setTab] = useRememberedTab(tabs.map((t) => t.key));
  const pdf = d.documents.find((x) => x.contentType === "application/pdf");

  const print = () => {
    document.body.classList.add("rw-printing");
    const done = () => { document.body.classList.remove("rw-printing"); window.removeEventListener("afterprint", done); };
    window.addEventListener("afterprint", done);
    window.print();
  };
  const copy = async () => {
    try {
      await navigator.clipboard.writeText(window.location.href);
      toast.success("Link copied");
    } catch {
      toast.error("Couldn't copy the link");
    }
  };

  return (
    <>
      <header className={cn("rw-hero", `is-${d.tone ?? "neutral"}`)}>
        <span className="order-review-eyebrow">{TYPE_ICON[d.type] ?? <FileText />}{d.kind || TYPE_LABEL[d.type]}</span>
        <div className="rw-title-row">
          <DialogTitle className="rw-title">{d.number}</DialogTitle>
          {d.status ? <Badge tone={badgeTone(d.tone)}>{d.status}</Badge> : null}
        </div>
        <DialogDescription className="rw-sub">{d.subtitle || TYPE_LABEL[d.type]}</DialogDescription>
        {d.figures.length ? (
          <dl className={cn("rw-figures", `n-${Math.min(d.figures.length, 4)}`)}>
            {d.figures.slice(0, 4).map((f, i) => <FigureCard key={i} f={f} onFollow={onFollow} />)}
          </dl>
        ) : null}
      </header>
      {d.notice ? <div className={cn("rw-notice", `is-${d.notice.tone}`)} role="status"><AlertTriangle />{d.notice.text}</div> : null}

      <div className="rw-tabs" role="tablist" aria-label="Sections" onKeyDown={(e) => {
        if (e.key !== "ArrowLeft" && e.key !== "ArrowRight") return;
        e.preventDefault();
        const i = tabs.findIndex((t) => t.key === tab) + (e.key === "ArrowRight" ? 1 : -1);
        const t = tabs[(i + tabs.length) % tabs.length];
        setTab(t.key);
        (e.currentTarget.querySelector(`[data-key="${t.key}"]`) as HTMLElement | null)?.focus();
      }}>
        {tabs.map((t) => (
          <button key={t.key} type="button" role="tab" data-key={t.key} id={`rw-tab-${t.key}`} aria-controls={`rw-panel-${t.key}`}
            aria-selected={tab === t.key} tabIndex={tab === t.key ? 0 : -1} className={cn("rw-tab", tab === t.key && "is-on")} onClick={() => setTab(t.key)}>
            {t.label}{t.count ? <span className="rw-count tabular">{t.count}</span> : null}
          </button>
        ))}
      </div>

      <div className={cn("rw-body scrollbar-thin", loading && "is-loading")}>
        {d.tabs.map((t) => (
          <section key={t.key} role="tabpanel" id={`rw-panel-${t.key}`} aria-labelledby={`rw-tab-${t.key}`} hidden={tab !== t.key} className="rw-panel">
            <h3 className="rw-print-heading">{t.label}</h3>
            {t.blocks.map((b, i) => <BlockView key={i} b={b} onFollow={onFollow} />)}
          </section>
        ))}
        {d.documents.length ? (
          <section role="tabpanel" id="rw-panel-documents" aria-labelledby="rw-tab-documents" hidden={tab !== "documents"} className="rw-panel">
            <h3 className="rw-print-heading">Documents</h3>
            <Documents docs={d.documents} active={tab === "documents"} />
          </section>
        ) : null}
      </div>

      <footer className="order-modal-actions rw-actions">
        <Button variant="ghost" onClick={copy}><Link2 />Copy link</Button>
        {d.page ? <Link href={d.page.href} className="rw-open-in"><ExternalLink />{d.page.label}</Link> : null}
        <span className="flex-1" />
        <Button onClick={print}><Printer />Print</Button>
        {pdf ? <a className="rw-primary" href={docUrl(pdf.url, true)}><Download />{pdf.kind}</a> : null}
      </footer>
    </>
  );
}

/** The open tab survives ‹ ›: the next invoice opens on the same tab, if it has it. */
let rememberedTab: string | null = null;
function useRememberedTab(keys: string[]): [string, (k: string) => void] {
  const pick = () => (rememberedTab && keys.includes(rememberedTab) ? rememberedTab : keys[0] ?? "");
  const [tab, set] = React.useState(pick);
  const setTab = (k: string) => { rememberedTab = k; set(k); };
  return [keys.includes(tab) ? tab : keys[0] ?? "", setTab];
}

function FigureCard({ f, onFollow }: { f: Figure; onFollow: (r: string) => void }) {
  const inner = (
    <>
      <dt>{f.label}</dt>
      <dd className={cn(isNumeric(f.format) && "tabular", f.format === "text" && String(f.value ?? "").length > 18 && "is-long")}>{show(f.value, f.format, true)}</dd>
      {f.hint ? <span className="rw-figure-hint">{f.hint}</span> : null}
    </>
  );
  return f.open ? (
    <button type="button" className={cn("rw-figure is-link", f.tone && `is-${f.tone}`)} onClick={() => onFollow(f.open!)} title={`Open ${f.label.toLowerCase()}`}>{inner}<ChevronRight className="rw-figure-go" /></button>
  ) : <div className={cn("rw-figure", f.tone && `is-${f.tone}`)}>{inner}</div>;
}

/* ------------------------------------------------------------------ blocks */

function BlockView({ b, onFollow }: { b: Block; onFollow: (r: string) => void }) {
  const title = b.title ? <h4 className="rw-block-title">{b.title}</h4> : null;
  switch (b.kind) {
    case "fields": return <div className="rw-block">{title}<Fields items={b.items} onFollow={onFollow} /></div>;
    case "table": return <div className="rw-block">{title}<Table columns={b.columns} rows={b.rows} totals={b.totals} onFollow={onFollow} /></div>;
    case "note": return <Note tone={b.tone} title={b.title} text={b.text} />;
    case "bands": return <div className="rw-block">{title}<Bands b={b} /></div>;
    case "steps": return <div className="rw-block">{title}<Steps items={b.items} /></div>;
    case "timeline": return <div className="rw-block">{title}<Timeline items={b.items} /></div>;
    case "compare": return <div className="rw-block">{title}<Compare b={b} /></div>;
    case "bars": return <div className="rw-block">{title}<Bars b={b} /></div>;
    default: return null;
  }
}

function Fields({ items, onFollow }: { items: FieldItem[]; onFollow: (r: string) => void }) {
  return (
    <dl className="rw-fields">
      {items.map((f, i) => {
        const text = show(f.value, f.format ?? "text");
        return (
          <div key={i} className={cn("rw-field", String(text).length > 46 && "is-wide")}>
            <dt>{f.label}</dt>
            <dd className={cn(f.tone && `tone-${f.tone}`, isNumeric(f.format ?? "text") && "tabular")}>
              {f.open ? <button type="button" className="rw-link" onClick={() => onFollow(f.open!)}>{text}<ChevronRight /></button>
                : f.href ? <Link className="rw-link" href={f.href}>{text}<ExternalLink /></Link>
                  : f.format === "status" ? <Badge tone={badgeTone(statusTone(f.value))}>{text}</Badge> : text}
            </dd>
          </div>
        );
      })}
    </dl>
  );
}

const PAGE = 60;
function Table({ columns, rows, totals, onFollow }: { columns: Column[]; rows: Row[]; totals?: Record<string, unknown>; onFollow: (r: string) => void }) {
  const [q, setQ] = React.useState("");
  const [all, setAll] = React.useState(false);
  const needle = q.trim().toLowerCase();
  const found = needle ? rows.filter((r) => columns.some((c) => String(r[c.key] ?? "").toLowerCase().includes(needle))) : rows;
  const shown = all ? found : found.slice(0, PAGE);
  const hasTotals = totals && Object.keys(totals).length > 0;
  return (
    <div className="rw-table-wrap">
      {rows.length > 12 ? (
        <label className="rw-table-search"><Search /><input value={q} onChange={(e) => setQ(e.target.value)} placeholder={`Search ${rows.length} rows`} aria-label="Search this table" />
          {needle ? <span className="tabular">{found.length}</span> : null}</label>
      ) : null}
      <div className="rw-table scrollbar-thin">
        <table>
          <thead><tr>{columns.map((c) => <th key={c.key} className={cn(isNumeric(c.type) && "text-right")}>{c.label}</th>)}{rows.some((r) => r._open) ? <th aria-hidden /> : null}</tr></thead>
          <tbody>
            {shown.map((r, i) => {
              const open = r._open;
              return (
                <tr key={i} className={cn(open && "is-open", r._tone && `tone-${r._tone}`)} tabIndex={open ? 0 : undefined}
                  onClick={open ? () => onFollow(open) : undefined} onKeyDown={open ? (e) => { if (e.key === "Enter") { e.preventDefault(); onFollow(open); } } : undefined}
                  aria-label={open ? `Open ${String(r[columns[0]?.key] ?? "row")}` : undefined}>
                  {columns.map((c, j) => (
                    <td key={c.key} className={cn(isNumeric(c.type) && "text-right tabular", j === 0 && "is-first", c.type === "money" && toNumber(r[c.key] as string) < 0 && "is-negative")}>
                      {c.type === "status" && r[c.key] ? <Badge tone={badgeTone(statusTone(r[c.key]))}>{show(r[c.key], "status")}</Badge> : r[c.key] == null || r[c.key] === "" ? <span className="text-faint">—</span> : show(r[c.key], c.type)}
                    </td>
                  ))}
                  {rows.some((x) => x._open) ? <td className="rw-go" aria-hidden>{open ? <ChevronRight /> : null}</td> : null}
                </tr>
              );
            })}
          </tbody>
          {hasTotals && !needle ? (
            <tfoot><tr>{columns.map((c, i) => <td key={c.key} className={cn(isNumeric(c.type) && "text-right tabular")}>{i === 0 ? "Total" : totals![c.key] != null ? show(totals![c.key], c.type) : ""}</td>)}{rows.some((r) => r._open) ? <td /> : null}</tr></tfoot>
          ) : null}
        </table>
      </div>
      {found.length > PAGE && !all ? <button type="button" className="rw-more" onClick={() => setAll(true)}>Show all {found.length} rows</button> : null}
      {needle && !found.length ? <p className="rw-empty">No row matches "{q}".</p> : null}
    </div>
  );
}

function Note({ tone = "neutral", title, text }: { tone?: Tone; title?: string; text: string }) {
  const icon = tone === "bad" || tone === "warn" ? <AlertTriangle /> : tone === "good" ? <Check /> : <Info />;
  return <div className={cn("rw-note", `is-${tone}`)} role="note">{icon}<div>{title ? <strong>{title}</strong> : null}<p>{text}</p></div></div>;
}

function Bands({ b }: { b: Extract<Block, { kind: "bands" }> }) {
  const total = b.items.reduce((s, x) => s + Math.abs(toNumber(x.value as string)), 0) || 1;
  return (
    <div className="rw-bands">
      <div className="rw-bands-bar" role="img" aria-label={b.items.map((x) => `${x.label} ${show(x.value, b.format, true)}`).join(", ")}>
        {b.items.map((x, i) => (
          <span key={i} className={cn("rw-band", `is-${x.tone ?? "neutral"}`)} style={{ flexGrow: Math.abs(toNumber(x.value as string)) / total }}
            title={`${x.label}: ${show(x.value, b.format, true)}`} />
        ))}
      </div>
      <ul className="rw-bands-key">
        {b.items.map((x, i) => (
          <li key={i}><span className={cn("rw-swatch", `is-${x.tone ?? "neutral"}`)} aria-hidden /><span className="rw-key-label">{x.label}</span>
            <span className="rw-key-value tabular">{show(x.value, b.format, true)}</span>
            <span className="rw-key-share tabular">{Math.round((Math.abs(toNumber(x.value as string)) / total) * 100)}%</span></li>
        ))}
      </ul>
    </div>
  );
}

function Steps({ items }: { items: Extract<Block, { kind: "steps" }>["items"] }) {
  return (
    <ol className="rw-steps">
      {items.map((s, i) => (
        <li key={i} className={cn("rw-step", `is-${s.state}`)} aria-current={s.state === "current" ? "step" : undefined}>
          <span className="rw-step-dot" aria-hidden>{s.state === "done" ? <Check /> : s.state === "bad" ? <X /> : null}</span>
          <span className="rw-step-text"><span className="rw-step-label">{s.label}</span>
            {s.at ? <span className="rw-step-at">{show(s.at, String(s.at).length > 10 ? "datetime" : "date")}</span> : null}
            {s.detail ? <span className="rw-step-detail">{s.detail}</span> : null}</span>
        </li>
      ))}
    </ol>
  );
}

function Timeline({ items }: { items: Extract<Block, { kind: "timeline" }>["items"] }) {
  return (
    <ol className="rw-timeline">
      {items.map((e, i) => (
        <li key={i} className={cn(e.tone && `is-${e.tone}`)}>
          <span className="rw-tl-dot" aria-hidden />
          <p className="rw-tl-text">{e.text}</p>
          <p className="rw-tl-meta">{e.at ? show(e.at, String(e.at).length > 10 ? "datetime" : "date") : null}{e.who ? ` · ${e.who}` : ""}</p>
        </li>
      ))}
    </ol>
  );
}

function Compare({ b }: { b: Extract<Block, { kind: "compare" }> }) {
  const diff = toNumber(b.difference as string);
  return (
    <div className={cn("rw-compare", `is-${b.tone ?? "neutral"}`)}>
      <div className="rw-compare-side"><span>{b.left.label}</span><strong className="tabular">{show(b.left.value, "money", true)}</strong></div>
      <div className="rw-compare-mid" aria-hidden>{diff === 0 ? <Check /> : <span className="tabular">≠</span>}</div>
      <div className="rw-compare-side"><span>{b.right.label}</span><strong className="tabular">{show(b.right.value, "money", true)}</strong></div>
      <div className="rw-compare-verdict">
        <Badge tone={badgeTone(b.tone)}>{diff === 0 ? "Agrees" : `Differs by ${show(Math.abs(diff), "money", true)}`}</Badge>
        {b.verdict ? <span>{b.verdict}</span> : null}
      </div>
    </div>
  );
}

function Bars({ b }: { b: Extract<Block, { kind: "bars" }> }) {
  const max = Math.max(1, ...b.items.flatMap((x) => [Math.abs(toNumber(x.a as string)), Math.abs(toNumber(x.b as string))]));
  const two = b.series.length > 1;
  const [hover, setHover] = React.useState<number | null>(null);
  return (
    <div className="rw-bars">
      {two ? <ul className="rw-bars-key">{b.series.map((s, i) => <li key={s}><span className={cn("rw-swatch", i ? "is-b" : "is-a")} aria-hidden />{s}</li>)}</ul> : null}
      <div className="rw-bars-plot" role="img" aria-label={b.items.map((x) => `${x.label}: ${show(x.a, b.format, true)}${two ? `, ${show(x.b, b.format, true)}` : ""}`).join("; ")}
        onMouseLeave={() => setHover(null)}>
        {b.items.map((x, i) => (
          <div key={i} className={cn("rw-bar-col", hover === i && "is-hover")} onMouseEnter={() => setHover(i)} onFocus={() => setHover(i)} tabIndex={0}>
            <div className="rw-bar-stack">
              <span className="rw-colbar is-a" style={{ height: `${(Math.abs(toNumber(x.a as string)) / max) * 100}%` }} />
              {two ? <span className="rw-colbar is-b" style={{ height: `${(Math.abs(toNumber(x.b as string)) / max) * 100}%` }} /> : null}
            </div>
            <span className="rw-bar-label">{x.label}</span>
            {hover === i ? (
              <div className="rw-bar-tip" role="tooltip"><strong>{x.label}</strong>
                <span><i className="rw-swatch is-a" />{b.series[0]}: {show(x.a, b.format, true)}</span>
                {two ? <span><i className="rw-swatch is-b" />{b.series[1]}: {show(x.b, b.format, true)}</span> : null}</div>
            ) : null}
          </div>
        ))}
      </div>
    </div>
  );
}

/* ------------------------------------------------------------------ documents */

function Documents({ docs, active }: { docs: Doc[]; active: boolean }) {
  const [pick, setPick] = React.useState(0);
  const doc = docs[Math.min(pick, docs.length - 1)];
  const isPdf = doc.contentType === "application/pdf";
  const isImage = doc.contentType.startsWith("image/") && doc.contentType !== "image/svg+xml";
  const printDoc = () => {
    const f = document.createElement("iframe");
    f.style.cssText = "position:fixed;right:0;bottom:0;width:0;height:0;border:0;";
    f.src = docUrl(doc.url);
    f.onload = () => { try { f.contentWindow?.focus(); f.contentWindow?.print(); } catch { window.open(docUrl(doc.url), "_blank"); } setTimeout(() => f.remove(), 60_000); };
    document.body.appendChild(f);
  };
  return (
    <div className="rw-docs">
      <ul className="rw-doc-list" aria-label="Documents">
        {docs.map((x, i) => (
          <li key={x.url}>
            <button type="button" className={cn("rw-doc", i === pick && "is-on")} onClick={() => setPick(i)} aria-pressed={i === pick}>
              <span className="rw-doc-icon" aria-hidden>{x.contentType.startsWith("image/") ? <ImageIcon /> : <FileText />}</span>
              <span className="min-w-0 flex-1"><span className="rw-doc-name">{x.name}</span>
                <span className="rw-doc-meta">{[x.kind, size(x.size), x.addedBy].filter(Boolean).join(" · ")}</span></span>
            </button>
          </li>
        ))}
      </ul>
      <div className="rw-preview">
        <div className="rw-preview-bar">
          <span className="min-w-0 truncate font-medium text-fg">{doc.name}</span>
          <span className="flex-1" />
          <a className="rw-icon-btn" href={docUrl(doc.url)} target="_blank" rel="noreferrer" aria-label="Open in a new tab" title="Open in a new tab"><ExternalLink /></a>
          {isPdf ? <button type="button" className="rw-icon-btn" onClick={printDoc} aria-label="Print this document" title="Print"><Printer /></button> : null}
          <a className="rw-icon-btn" href={docUrl(doc.url, true)} aria-label="Download" title="Download"><Download /></a>
        </div>
        <div className="rw-preview-frame">
          {!active ? null : isPdf ? <iframe key={doc.url} src={`${docUrl(doc.url)}#view=FitH&toolbar=0`} title={doc.name} />
            : isImage ? <img src={docUrl(doc.url)} alt={doc.name} />
              : <div className="rw-preview-none"><FileText /><p>This file can't be shown here.</p><a className="rw-primary" href={docUrl(doc.url, true)}><Download />Download it</a></div>}
        </div>
      </div>
    </div>
  );
}
