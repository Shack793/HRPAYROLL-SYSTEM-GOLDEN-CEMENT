"use client";

import { Badge, Button, Dialog, EmptyState, Field, Input, NativeSelect, relative, Segmented, Skeleton } from "@pms/ui";
import { MapPin, Pencil, Plus, Trash2, Truck as TruckIcon } from "lucide-react";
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
  return (
    <>
      <div className="mb-4 flex flex-wrap items-center justify-between gap-3">
        <Segmented value={tab} onChange={setTab} options={[{ value: "trucks", label: "Trucks", count: trucks.data?.length }, { value: "sites", label: "Delivery sites", count: sites.data?.length }]} />
        {canEdit ? (tab === "trucks"
          ? <Button variant="primary" onClick={() => setTruck({ kind: "FLATBED" })}><Plus />Add a truck</Button>
          : <Button variant="primary" onClick={() => setSite({ region: "Greater Accra" })}><Plus />Add a site</Button>) : null}
      </div>
      <Input className="mb-4 max-w-md" aria-label="Search trucks and sites" placeholder="Find a registration, driver, site or address" value={search} onChange={e=>setSearch(e.target.value)} />
      {tab === "trucks" ? (!trucks.data ? <Skeleton className="h-48" /> : !trucks.data.length ? (
        <EmptyState icon={<TruckIcon />} title="No trucks yet" description="Add the trucks you send to the plant. Pick them when you add drivers to an order, and the gate checks each against its slip." />
      ) : (
        <div className="grid gap-3 md:grid-cols-2 xl:grid-cols-3">
          {trucks.data.filter(t=>[t.reg_no,t.driver_name,t.driver_phone].join(' ').toLowerCase().includes(search.toLowerCase())).map((t) => (
            <div key={t.id} className="grid gap-2 rounded-xl border border-border bg-surface p-4 shadow-card">
              <div className="flex items-start justify-between gap-2">
                <p className="font-mono text-[18px] font-semibold tracking-wide text-ink">{t.reg_no}</p>
                <Badge tone={t.kind === "TANKER" ? "violet" : "accent"} dot={false}>{t.kind === "TANKER" ? "Bulk tanker" : "Flatbed"} · {Number(t.capacity_t)} t</Badge>
              </div>
              <p className="text-[13px] text-fg">{t.driver_name ?? <span className="text-muted">No regular driver</span>}{t.driver_phone ? <span className="text-muted"> · {t.driver_phone}</span> : null}</p>
              <p className="text-[12px] text-faint">{t.last_trip ? `Last loaded ${relative(t.last_trip)}` : "Not loaded yet"}</p>
              {canEdit ? <div className="flex gap-1.5"><Button size="sm" variant="ghost" onClick={() => setTruck(t)}><Pencil />Edit</Button>
                <Button size="sm" variant="ghost" className="text-bad hover:text-bad" onClick={() => remove.mutate(`${base}/trucks/${t.id}`)}><Trash2 />Remove</Button></div> : null}
            </div>
          ))}
        </div>
      )) : (!sites.data ? <Skeleton className="h-48" /> : !sites.data.length ? (
        <EmptyState icon={<MapPin />} title="No delivery sites yet" description="Add the stores and sites we deliver to. The zone sets the delivery charge." />
      ) : (
        <div className="grid gap-3 md:grid-cols-2 xl:grid-cols-3">
          {sites.data.filter(s=>[s.name,s.address,s.digital_address].join(' ').toLowerCase().includes(search.toLowerCase())).map((s) => (
            <div key={s.id} className="grid gap-1.5 rounded-xl border border-border bg-surface p-4 shadow-card">
              <div className="flex items-start justify-between gap-2"><p className="font-semibold text-ink">{s.name}</p><Badge dot={false}>Zone {s.zone}</Badge></div>
              <p className="text-[13px] text-fg">{s.address}</p>
              <p className="text-[12px] text-faint">{[s.digital_address, s.contact_phone].filter(Boolean).join(" · ") || "No digital address"}</p>
              {canEdit ? <div className="flex gap-1.5"><Button size="sm" variant="ghost" onClick={() => setSite(s)}><Pencil />Edit</Button>
                <Button size="sm" variant="ghost" className="text-bad hover:text-bad" onClick={() => remove.mutate(`${base}/sites/${s.id}`)}><Trash2 />Remove</Button></div> : null}
            </div>
          ))}
        </div>
      ))}
      <TruckDialog value={truck} onClose={() => setTruck(null)} base={base} />
      <SiteDialog value={site} onClose={() => setSite(null)} base={base} />
    </>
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
