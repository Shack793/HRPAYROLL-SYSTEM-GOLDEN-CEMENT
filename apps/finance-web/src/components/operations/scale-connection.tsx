"use client";

import { Badge, Button, Dialog, EmptyState, relative, Skeleton, time, toast } from "@pms/ui";
import { CheckCheck, CheckCircle2, Copy, PlugZap, Radio, Scale, Settings2, ShieldCheck } from "lucide-react";
import * as React from "react";
import { OperationsError, RefreshStatus } from "@/components/operations/workspace";
import { useApi } from "@/lib/api";
import { type GatewayConnection, kg, OPS, type ScalePc, type ScaleState } from "@/lib/operations";

const LABEL: Record<ScaleState, string> = { CONNECTED: "Receiving automatically", OFFLINE: "Heartbeat overdue", SOURCE_UNAVAILABLE: "Scale feed unavailable", ATTENTION: "Connected · review needed", NEVER_CONNECTED: "Not connected yet", DISABLED: "Switched off" };

/** The weighbridge software's connection: its gateway heartbeat, and the latest weighings it sent. */
export function ScaleConnection({ onTicket }: { onTicket: (id: string) => void }) {
  const connection = useApi<GatewayConnection>(`${OPS}/weighbridge/connection`, undefined, { refetchInterval: 5_000 });
  const [setup, setSetup] = React.useState(false);
  const data = connection.data;
  const latest = data?.recent[0];
  const [now, setNow] = React.useState(Date.now);
  React.useEffect(() => { const timer = setInterval(() => setNow(Date.now()), 10_000); return () => clearInterval(timer); }, []);
  return <section className="ops-panel" aria-label="Scale connection and automatic intake">
    <div className="ops-section-heading mb-5"><div><h2 className="flex items-center gap-2"><Radio className="size-4 text-accent" />Scale connection</h2></div>
      <div className="flex flex-wrap gap-1"><RefreshStatus updatedAt={connection.dataUpdatedAt} refreshing={connection.isFetching} onRefresh={() => connection.refetch()} />
        <Button size="sm" onClick={() => setSetup(true)}><Settings2 />Connection guide</Button></div>
    </div>
    {connection.error ? <OperationsError message="Couldn't refresh. Data may be out of date." retry={() => connection.refetch()} /> : null}
    {!data ? connection.error ? null : <Skeleton className="h-48" /> : <div className="ops-intake">
      <div className="ops-connection">
        {(data.scales ?? []).map(s => <ScaleRow key={s.scaleId} scale={s} now={now} staleAfter={data.staleAfterSeconds} />)}
        {!data.gateways.length ? (data.scales ?? []).length ? null : <><div className="ops-connection-label"><PlugZap className="size-4 text-muted" />Awaiting gateway connection</div>
          </> : data.gateways.map(g => {
          const state = now - new Date(g.lastSeenAt).getTime() > data.staleAfterSeconds * 1000 ? "OFFLINE" : g.state;
          return <div key={g.source} className="mb-4 last:mb-0"><div className="ops-connection-label"><span className="ops-health-dot" data-state={state} />{LABEL[state]}</div>
            <p className="mt-2 text-xs text-muted">{g.source} · Seen {relative(g.lastSeenAt)}</p>
            <div className="mt-3 flex flex-wrap gap-2"><Badge tone={g.pending ? "warn" : "neutral"}>{g.pending} queued</Badge><Badge tone={g.parked ? "bad" : "neutral"}>{g.parked} held</Badge>{g.scanErrors > 0 ? <Badge tone="warn">{g.scanErrors} source issues</Badge> : null}</div>
            {g.parked > 0 ? <p className="mt-3 text-xs leading-relaxed text-warn">Resolve the held truck, then retry it on the gateway.</p> : null}
          </div>;
        })}
        <div className="ops-intake-reading">{latest ? Number(latest.netKg ?? latest.weightKg).toLocaleString("en-GH", { maximumFractionDigits: 1 }) : "—"}<small>kg</small></div>
        <p className="ops-intake-reading-caption">{latest ? `${latest.netKg ? "Net" : "Latest weight"} · ${latest.vehicleReg} · ${latest.ticketNo} · ${time(latest.receivedAt)}` : "No weighing from the software yet"}</p>
        <div className="mt-4 flex items-center justify-between border-t border-border pt-3 text-xs"><span className="text-muted">Weighings from the software today</span><strong className="tabular text-ink">{data.acceptedToday}</strong></div>
      </div>
      <div className="min-w-0"><div className="mb-1 flex items-center justify-between text-[11px] font-medium uppercase tracking-wider text-faint"><span>Latest weighings from the software</span><span>Weighed / received</span></div>
        {data.recent.length ? data.recent.slice(0, 4).map(r => <button key={r.clientRef} className="ops-receipt" onClick={() => onTicket(r.ticketId)} aria-label={`Open ${r.ticketNo} for ${r.vehicleReg}`}>
          <span className="ops-receipt-icon"><CheckCheck /></span><span className="ops-receipt-body"><strong>{r.vehicleReg}</strong><p className="truncate">{r.ticketNo} · {r.kind === "DISPATCH" ? "cement out" : "material in"}</p></span>
          <span className="ops-receipt-value">{kg(r.netKg ?? r.weightKg)}<p>{time(r.capturedAt)} / {time(r.receivedAt)}</p></span>
        </button>) : <EmptyState icon={<Scale />} title="No weighings from the software yet" />}
      </div>
    </div>}
    <ConnectionGuide open={setup} onClose={() => setSetup(false)} />
  </section>;
}

/** One scale PC: its state, when it was last heard from, its tickets today and its own queue. */
function ScaleRow({ scale: s, now, staleAfter }: { scale: ScalePc; now: number; staleAfter: number }) {
  const state: ScaleState = s.state === "CONNECTED" && s.lastSeenAt && now - new Date(s.lastSeenAt).getTime() > staleAfter * 1000 ? "OFFLINE" : s.state;
  return <div className="mb-4 border-b border-border pb-4 last:mb-0" aria-label={`${s.label}: ${LABEL[state]}`}>
    <div className="ops-connection-label"><span className="ops-health-dot" data-state={state} />{s.label}<span className="ml-auto text-xs font-medium text-muted">{LABEL[state]}</span></div>
    <p className="mt-2 text-xs text-muted">{s.lastSeenAt ? `Seen ${relative(s.lastSeenAt)}` : "Never seen"} · {s.ticketsToday} today</p>
    {s.pending || s.parked || s.scanErrors ? <div className="mt-2 flex flex-wrap gap-2">{s.pending ? <Badge tone="warn">{s.pending} queued</Badge> : null}{s.parked ? <Badge tone="bad">{s.parked} held</Badge> : null}{s.scanErrors ? <Badge tone="warn">{s.scanErrors} source issues</Badge> : null}</div> : null}
  </div>;
}

function ConnectionGuide({ open, onClose }: { open: boolean; onClose: () => void }) {
  const copy = async (value: string) => { try { await navigator.clipboard.writeText(value); toast.success("Copied"); } catch { toast.error("Copy unavailable. Select the endpoint to copy it."); } };
  return <Dialog open={open} onOpenChange={v => !v && onClose()} title="Connect the scale PCs" description="Credentials stay on each PC." className="max-w-2xl"
    footer={<Button variant="primary" onClick={onClose}>Done</Button>}>
    <div className="grid gap-5">
      <div className="rounded-xl border border-border bg-surface-2 p-4 text-sm"><p className="font-semibold text-ink">Entry PC and exit PC → Golden Cement</p><p className="mt-2 text-xs leading-relaxed text-muted">Each scale PC sends its own weighings under its own numbers. The entry PC's weighing opens the visit; the exit PC's completes it.</p></div>
      <ol className="grid gap-4 text-[13px] text-muted">
        <li><strong className="text-ink">01 · Give each PC its account.</strong> <code>weighbridge-entry</code> or <code>weighbridge-exit</code>: client credentials, each bound to its own scale.</li>
        <li><strong className="text-ink">02 · Send weighings.</strong> The scale software posts each weighing to its scale's address, or <code>scripts/weighbridge/bridge.py</code> with <code>WB_SCALE_ID</code> does it for it.</li>
        <li><strong className="text-ink">03 · Send a heartbeat.</strong> Every 30 seconds, so the plant can tell a quiet scale from a disconnected one.</li>
        <li><strong className="text-ink">04 · Check one truck end to end.</strong> Tare at the entry PC, gross at the exit PC: one visit, weighed out and ready for the gate.</li>
      </ol>
      {[['Entry PC weighings', '/api/v1/integration/scales/entry/tickets'], ['Exit PC weighings', '/api/v1/integration/scales/exit/tickets'], ['Heartbeat', '/api/v1/integration/scales/{entry|exit}/heartbeat']].map(([label, endpoint]) => <div key={endpoint} className="rounded-xl border border-border p-3"><p className="mb-2 text-xs font-medium text-muted">{label} · POST</p><div className="flex items-center gap-2"><code className="min-w-0 flex-1 break-all text-[11px] text-ink">{endpoint}</code><Button size="sm" variant="ghost" onClick={() => copy(endpoint)} aria-label={`Copy ${label}`}><Copy /></Button></div></div>)}
      <p className="flex gap-2 rounded-xl bg-good-soft p-3 text-xs text-good"><CheckCircle2 className="size-4 shrink-0" />A connected heartbeat confirms the PC. A weighing that can't do its job yet (no slip, not released by sales) is still recorded and says why.</p>
    </div>
  </Dialog>;
}
