"use client";

import { Badge, Button, Dialog, EmptyState, Field, Input, NativeSelect, relative, Segmented, Skeleton } from "@pms/ui";
import { TruckPhoto } from "@/components/sales/truck-photo";
import { SearchBox } from "@/components/toolbar";
import { MapPin, Phone, Pencil, Plus, Trash2, Truck as TruckIcon } from "lucide-react";
import { parseAsStringLiteral, useQueryState } from "nuqs";
import * as React from "react";
import { api, useAction, useApi } from "@/lib/api";
import type { Site, Truck } from "@/lib/sales";

const REGIONS = ["Greater Accra", "Ashanti", "Central", "Eastern", "Western", "Western North", "Volta", "Oti", "Bono", "Bono East", "Ahafo", "Northern", "Savannah", "North East", "Upper East", "Upper West"];

/** The distributor's own trucks (for loading slips) and delivery sites. Also used by sales staff for a distributor. */
export function FleetAndSites({ base, canEdit }: { base: string; canEdit: boolean }) {
  const [tab, setTab] = useQueryState("tab", parseAsStringLiteral(["trucks", "sites"] as const).withDefault("trucks"));
  const [search,setSearch] = React.useState('');
  const trucks = useApi<Truck[]>(`${base}/trucks`);
  const sites = useApi<Site[]>(`${base}/sites`);
  const [truck, setTruck] = React.useState<Partial<Truck> | null>(null);
  const [site, setSite] = React.useState<(Partial<Site> & { region?: string }) | null>(null);
  const remove = useAction((p: string) => api(p, { method: "DELETE" }), { success: "Removed", invalidate: [base] });
  const needle = search.trim().toLowerCase();
  const visibleTrucks = (trucks.data ?? []).filter(t => [t.reg_no, t.driver_name, t.driver_phone].join(' ').toLowerCase().includes(needle));
  const visibleSites = (sites.data ?? []).filter(s => [s.name, s.address, s.digital_address, s.contact_phone].join(' ').toLowerCase().includes(needle));
  const [kind, setKind] = React.useState<'ALL' | 'FLATBED' | 'TANKER'>('ALL');
  const shownTrucks = visibleTrucks.filter(t => kind === 'ALL' || t.kind === kind);
  const [deleting, setDeleting] = React.useState<{ path: string; name: string } | null>(null);
  const failed = tab === 'trucks' ? trucks.error : sites.error;
  return (
    <section className="fleet-workspace" aria-label="Trucks and delivery sites">
      <div className="board-heading"><div><h2>Trucks and sites</h2><p>Your fleet and delivery destinations, ready for your next order.</p></div>
        {canEdit ? <Button variant="primary" onClick={() => tab === 'trucks' ? setTruck({ kind: 'FLATBED' }) : setSite({ region: 'Greater Accra' })}><Plus />{tab === 'trucks' ? 'Add a truck' : 'Add a site'}</Button> : null}
      </div>
      <div className="fleet-summary">
        <button type="button" aria-pressed={tab === 'trucks'} onClick={() => setTab('trucks')}><TruckIcon /><span><strong>{trucks.data?.length ?? '—'}</strong>Saved trucks</span><small>{trucks.data?.filter(t => t.kind === 'TANKER').length ?? 0} bulk tankers</small></button>
        <button type="button" aria-pressed={tab === 'sites'} onClick={() => setTab('sites')}><MapPin /><span><strong>{sites.data?.length ?? '—'}</strong>Delivery sites</span><small>Destinations for your orders</small></button>
      </div>
      <div className="fleet-toolbar">
        <Segmented value={tab} onChange={setTab} options={[{ value: 'trucks', label: 'Trucks', count: trucks.data?.length }, { value: 'sites', label: 'Delivery sites', count: sites.data?.length }]} />
        <SearchBox value={search} onChange={setSearch} placeholder="Find a registration, driver, site or address" className="fleet-search" />
      </div>
      {tab === 'trucks' ? <div className="fleet-filter-row"><Segmented value={kind} onChange={setKind} options={[{ value: 'ALL', label: 'All types' }, { value: 'FLATBED', label: 'Flatbeds' }, { value: 'TANKER', label: 'Bulk tankers' }]} /><span>{shownTrucks.length} {shownTrucks.length === 1 ? 'truck' : 'trucks'}</span></div> : null}
      {failed ? <EmptyState title="Unable to load this view" action={<Button onClick={() => tab === 'trucks' ? trucks.refetch() : sites.refetch()}>Try again</Button>} /> : tab === 'trucks' ? (!trucks.data ? <Skeleton className="h-48" /> : !shownTrucks.length ? <EmptyState icon={<TruckIcon />} title={needle || kind !== 'ALL' ? 'No trucks match your filters' : 'No trucks yet'} action={needle || kind !== 'ALL' ? <Button onClick={() => { setSearch(''); setKind('ALL'); }}>Clear filters</Button> : undefined} /> :
        <div className="fleet-card-grid">{shownTrucks.map(t => <article key={t.id} className="fleet-card">
          <div className="fleet-card-head"><h3>{t.reg_no}</h3><Badge tone={t.kind === 'TANKER' ? 'violet' : 'accent'} dot={false}>{t.kind === 'TANKER' ? 'Bulk tanker' : 'Flatbed'}</Badge></div>
          <div className="fleet-vehicle"><TruckPhoto bulk={t.kind === 'TANKER'} registration={t.reg_no} /><span className="fleet-capacity">{Number(t.capacity_t) || '—'} t capacity</span></div>
          <dl className="fleet-details"><div><dt>Regular driver</dt><dd>{t.driver_name || 'No regular driver'}</dd></div><div><dt>Last loaded</dt><dd>{t.last_trip ? relative(t.last_trip) : 'Not loaded yet'}</dd></div></dl>
          {t.driver_phone ? <a className="fleet-phone" href={`tel:${t.driver_phone}`}><Phone />{t.driver_phone}<span>Call driver</span></a> : <p className="fleet-no-contact">No driver phone saved</p>}
          {canEdit ? <div className="fleet-actions"><Button size="sm" onClick={() => setTruck(t)}><Pencil />Edit truck</Button><Button size="sm" variant="ghost" className="text-bad hover:text-bad" onClick={() => setDeleting({ path: `${base}/trucks/${t.id}`, name: t.reg_no })}><Trash2 />Remove</Button></div> : null}
        </article>)}</div>
      ) : (!sites.data ? <Skeleton className="h-48" /> : !visibleSites.length ? <EmptyState icon={<MapPin />} title={needle ? 'No sites match your search' : 'No delivery sites yet'} action={needle ? <Button onClick={() => setSearch('')}>Clear search</Button> : undefined} /> :
        <div className="fleet-card-grid">{visibleSites.map(s => <article key={s.id} className="fleet-card fleet-site">
          <div className="fleet-site-banner"><MapPin /><Badge dot={false}>Zone {s.zone}</Badge></div>
          <h3>{s.name}</h3><p className="fleet-address">{s.address}</p>
          <dl className="fleet-details"><div><dt>GhanaPost address</dt><dd>{s.digital_address || 'Not provided'}</dd></div></dl>
          {s.contact_phone ? <a className="fleet-phone" href={`tel:${s.contact_phone}`}><Phone />{s.contact_phone}<span>Call site</span></a> : <p className="fleet-no-contact">No site phone saved</p>}
          {canEdit ? <div className="fleet-actions"><Button size="sm" onClick={() => setSite(s)}><Pencil />Edit site</Button><Button size="sm" variant="ghost" className="text-bad hover:text-bad" onClick={() => setDeleting({ path: `${base}/sites/${s.id}`, name: s.name })}><Trash2 />Remove</Button></div> : null}
        </article>)}</div>
      )}
      <Dialog children={null} open={!!deleting} onOpenChange={open => { if (!open && !remove.isPending) setDeleting(null); }} title={`Remove ${deleting?.name ?? ''}?`} description="This removes it from your saved list. Past orders remain available." footer={<><Button onClick={() => setDeleting(null)} disabled={remove.isPending}>Keep it</Button><Button variant="primary" loading={remove.isPending} onClick={() => { if (deleting) remove.mutate(deleting.path, { onSuccess: () => setDeleting(null) }); }}>Remove</Button></>} />
      <TruckDialog value={truck} onClose={() => setTruck(null)} base={base} />
      <SiteDialog value={site} onClose={() => setSite(null)} base={base} />
    </section>
  );
}

function TruckDialog({ value, onClose, base }: { value: Partial<Truck> | null; onClose: () => void; base: string }) {
  const [t, setT] = React.useState<Partial<Truck>>({});
  React.useEffect(() => { if (value) setT(value); }, [value]);
  const save = useAction(() => api(t.id ? `${base}/trucks/${t.id}` : `${base}/trucks`, {
    method: t.id ? "PUT" : "POST",
    body: { regNo: t.reg_no, kind: t.kind, capacityT: t.capacity_t ? Number(t.capacity_t) : null, driverName: t.driver_name || null, driverPhone: t.driver_phone || null },
  }), { success: "Truck saved", invalidate: [base], onSuccess: onClose });
  return (
    <Dialog open={!!value} onOpenChange={(o) => !o && onClose()} title={t.id ? `Edit ${t.reg_no}` : "Add a truck"}
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" disabled={!t.reg_no?.trim()} loading={save.isPending} onClick={() => save.mutate(undefined)}>Save</Button></>}>
      <div className="grid gap-3 sm:grid-cols-2">
        <Field label="Registration"><Input autoFocus value={t.reg_no ?? ""} placeholder="GR 4521-22" onChange={(e) => setT({ ...t, reg_no: e.target.value })} /></Field>
        <Field label="Kind"><NativeSelect value={t.kind ?? "FLATBED"} onChange={(e) => setT({ ...t, kind: e.target.value as Truck["kind"] })}><option value="FLATBED">Flatbed (bags)</option><option value="TANKER">Tanker (bulk)</option></NativeSelect></Field>
        <Field label="Capacity (t)"><Input inputMode="decimal" value={t.capacity_t ?? ""} placeholder={t.kind === "TANKER" ? "35" : "30"} onChange={(e) => setT({ ...t, capacity_t: e.target.value })} /></Field>
        <Field label="Regular driver"><Input value={t.driver_name ?? ""} onChange={(e) => setT({ ...t, driver_name: e.target.value })} /></Field>
        <Field label="Driver's phone" className="sm:col-span-2"><Input inputMode="tel" value={t.driver_phone ?? ""} placeholder="+233 24 000 0000" onChange={(e) => setT({ ...t, driver_phone: e.target.value })} /></Field>
      </div>
    </Dialog>
  );
}

function SiteDialog({ value, onClose, base }: { value: (Partial<Site> & { region?: string }) | null; onClose: () => void; base: string }) {
  const [s, setS] = React.useState<Partial<Site> & { region?: string }>({});
  React.useEffect(() => { if (value) setS(value); }, [value]);
  const staff = base.startsWith("/api/v1/sales");
  const save = useAction(() => api(s.id ? `${base}/sites/${s.id}` : `${base}/sites`, {
    method: s.id ? "PUT" : "POST",
    body: { name: s.name, address: s.address, digitalAddress: s.digital_address || null, region: s.region || null, zone: staff ? s.zone ?? null : null, contactPhone: s.contact_phone || null },
  }), { success: "Site saved", invalidate: [base], onSuccess: onClose });
  return (
    <Dialog open={!!value} onOpenChange={(o) => !o && onClose()} title={s.id ? `Edit ${s.name}` : "Add a delivery site"}
      description={staff ? undefined : "Greater Accra sites are delivery zone A; the rest are zone B."}
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" disabled={!s.name?.trim() || !s.address?.trim()} loading={save.isPending} onClick={() => save.mutate(undefined)}>Save</Button></>}>
      <div className="grid gap-3 sm:grid-cols-2">
        <Field label="Name"><Input autoFocus value={s.name ?? ""} placeholder="Main store" onChange={(e) => setS({ ...s, name: e.target.value })} /></Field>
        <Field label="Region"><NativeSelect value={s.region ?? "Greater Accra"} onChange={(e) => setS({ ...s, region: e.target.value })}>{REGIONS.map((r) => <option key={r}>{r}</option>)}</NativeSelect></Field>
        <Field label="Address" className="sm:col-span-2"><Input value={s.address ?? ""} placeholder="Street, area and town" onChange={(e) => setS({ ...s, address: e.target.value })} /></Field>
        <Field label="GhanaPost digital address"><Input value={s.digital_address ?? ""} placeholder="GA-123-4567" onChange={(e) => setS({ ...s, digital_address: e.target.value })} /></Field>
        <Field label="Phone at the site"><Input inputMode="tel" value={s.contact_phone ?? ""} onChange={(e) => setS({ ...s, contact_phone: e.target.value })} /></Field>
        {staff ? <Field label="Delivery zone"><NativeSelect value={s.zone ?? "A"} onChange={(e) => setS({ ...s, zone: e.target.value as Site["zone"] })}><option value="A">Zone A (Greater Accra)</option><option value="B">Zone B (up to 250 km)</option></NativeSelect></Field> : null}
      </div>
    </Dialog>
  );
}
