"use client";

import { Badge, Button, Dialog, EmptyState, relative, Skeleton, time, toast } from "@pms/ui";
import { CheckCheck, CheckCircle2, Copy, PlugZap, Radio, Scale, Settings2, ShieldCheck } from "lucide-react";
import * as React from "react";
import { OperationsError, RefreshStatus } from "@/components/operations/workspace";
import { useApi } from "@/lib/api";
import { type GatewayConnection, kg, OPS } from "@/lib/operations";

const LABEL = { CONNECTED: "Receiving automatically", OFFLINE: "Gateway heartbeat overdue", SOURCE_UNAVAILABLE: "Scale feed unavailable", ATTENTION: "Connected · review needed" };

/** The weighbridge software's connection: its gateway heartbeat, and the latest tickets it sent. */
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
    {connection.error ? <OperationsError message="Connection status could not be refreshed. The displayed data may be out of date." retry={() => connection.refetch()} /> : null}
    {!data ? connection.error ? null : <Skeleton className="h-48" /> : <div className="ops-intake">
      <div className="ops-connection">
        {!data.gateways.length ? <><div className="ops-connection-label"><PlugZap className="size-4 text-muted" />Awaiting gateway connection</div>
          </> : data.gateways.map(g => {
          const state = now - new Date(g.lastSeenAt).getTime() > data.staleAfterSeconds * 1000 ? "OFFLINE" : g.state;
          return <div key={g.source} className="mb-4 last:mb-0"><div className="ops-connection-label"><span className="ops-health-dot" data-state={state} />{LABEL[state]}</div>
            <p className="mt-2 text-xs text-muted">{g.source} · Seen {relative(g.lastSeenAt)}</p>
            <div className="mt-3 flex flex-wrap gap-2"><Badge tone={g.pending ? "warn" : "neutral"}>{g.pending} queued</Badge><Badge tone={g.parked ? "bad" : "neutral"}>{g.parked} held</Badge>{g.scanErrors > 0 ? <Badge tone="warn">{g.scanErrors} source issues</Badge> : null}</div>
            {g.parked > 0 ? <p className="mt-3 text-xs leading-relaxed text-warn">Resolve the held truck in plant operations, then retry its retained record on the site gateway.</p> : null}
          </div>;
        })}
        <div className="ops-intake-reading">{latest ? Number(latest.netKg ?? latest.weightKg).toLocaleString("en-GH", { maximumFractionDigits: 1 }) : "—"}<small>kg</small></div>
        <p className="ops-intake-reading-caption">{latest ? `${latest.netKg ? "Net" : "Latest weight"} · ${latest.vehicleReg} · ${latest.ticketNo} · ${time(latest.receivedAt)}` : "No ticket from the software yet"}</p>
        <div className="mt-4 flex items-center justify-between border-t border-border pt-3 text-xs"><span className="text-muted">Tickets from the software today</span><strong className="tabular text-ink">{data.acceptedToday}</strong></div>
      </div>
      <div className="min-w-0"><div className="mb-1 flex items-center justify-between text-[11px] font-medium uppercase tracking-wider text-faint"><span>Latest tickets from the software</span><span>Weighed / received</span></div>
        {data.recent.length ? data.recent.slice(0, 4).map(r => <button key={r.clientRef} className="ops-receipt" onClick={() => onTicket(r.ticketId)} aria-label={`Open ${r.ticketNo} for ${r.vehicleReg}`}>
          <span className="ops-receipt-icon"><CheckCheck /></span><span className="ops-receipt-body"><strong>{r.vehicleReg}</strong><p className="truncate">{r.ticketNo} · {r.kind === "DISPATCH" ? "cement out" : "material in"}</p></span>
          <span className="ops-receipt-value">{kg(r.netKg ?? r.weightKg)}<p>{time(r.capturedAt)} / {time(r.receivedAt)}</p></span>
        </button>) : <EmptyState icon={<Scale />} title="No tickets from the software yet" />}
      </div>
    </div>}
    <ConnectionGuide open={setup} onClose={() => setSetup(false)} />
  </section>;
}

function ConnectionGuide({ open, onClose }: { open: boolean; onClose: () => void }) {
  const copy = async (value: string) => { try { await navigator.clipboard.writeText(value); toast.success("Copied"); } catch { toast.error("Copy unavailable. Select the endpoint to copy it."); } };
  return <Dialog open={open} onOpenChange={v => !v && onClose()} title="Connect the site weighbridge" description="Configure the gateway on the plant network. Credentials stay on that gateway." className="max-w-2xl"
    footer={<Button variant="primary" onClick={onClose}>Done</Button>}>
    <div className="grid gap-5">
      <div className="rounded-xl border border-border bg-surface-2 p-4 text-sm"><p className="font-semibold text-ink">Indicator → site gateway → Golden Cement</p><p className="mt-2 text-xs leading-relaxed text-muted">The gateway reads the weighbridge software's tickets, keeps them while the network is down, and posts each one under its own number: once with the first weight and again with the second. Keep it running as a service.</p></div>
      <ol className="grid gap-4 text-[13px] text-muted">
        <li><strong className="text-ink">01 · Connect the source.</strong> Set the vendor API URL, key, KG/tonne unit, source name, and supplier/material or loading-slip mappings in the gateway environment.</li>
        <li><strong className="text-ink">02 · Authorize the gateway.</strong> Use the dedicated weighbridge service account with <code>finance.inventory.write</code>. Set the platform API and token URLs on the gateway.</li>
        <li><strong className="text-ink">03 · Start the bridge service.</strong> Use <code>scripts/weighbridge/bridge.py</code> and the supplied service template. A heartbeat every scan confirms connectivity; no readings are generated by this screen.</li>
        <li><strong className="text-ink">04 · Check a released truck end to end.</strong> Let it in at the gate and post its tare, then post the gross under the same ticket number after loading. Check that the completed ticket is dispatched and billed before recording its gate exit.</li>
      </ol>
      {[['Tickets', '/api/v1/integration/weighbridge/tickets'], ['Gateway heartbeat', '/api/v1/integration/weighbridge/heartbeat']].map(([label, endpoint]) => <div key={endpoint} className="rounded-xl border border-border p-3"><p className="mb-2 text-xs font-medium text-muted">{label} · POST</p><div className="flex items-center gap-2"><code className="min-w-0 flex-1 break-all text-[11px] text-ink">{endpoint}</code><Button size="sm" variant="ghost" onClick={() => copy(endpoint)} aria-label={`Copy ${label}`}><Copy /></Button></div></div>)}
      <p className="flex gap-2 rounded-xl bg-good-soft p-3 text-xs text-good"><CheckCircle2 className="size-4 shrink-0" />A connected heartbeat confirms the gateway. A ticket that can't do its job yet (no slip, not released by sales) is still recorded and says why.</p>
    </div>
  </Dialog>;
}
