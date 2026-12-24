"use client";

import { cn, NativeSelect, Segmented } from "@pms/ui";
import { MapPin } from "lucide-react";
import * as React from "react";
import type { LoadSite, Site } from "@/lib/sales";

/** A delivery order's trucks: all to one site, or each to its own. */
export function SiteModeSwitch({ perTruck, onChange, className }: { perTruck: boolean; onChange: (perTruck: boolean) => void; className?: string }) {
  return (
    <Segmented className={className} value={perTruck ? "EACH" : "ONE"} onChange={(v) => onChange(v === "EACH")} options={[
      { value: "ONE", label: "Same site for all trucks" },
      { value: "EACH", label: "A site for each truck" },
    ]} />
  );
}

/** Whether a saved order sends its trucks to more than one site. */
export function sitesSpread(sites?: LoadSite[] | null) {
  return new Set((sites ?? []).map((s) => s.siteId)).size > 1;
}

/** The saved sites by truck ("sku:n"). */
export function siteMap(sites?: LoadSite[] | null): Record<string, string> {
  return Object.fromEntries((sites ?? []).map((s) => [`${s.sku}:${s.loadIndex}`, s.siteId]));
}

/** One site per truck, chosen from the distributor's sites. Under the list: how many sites, and their zones. */
export function TruckSiteRows({ slots, values, onChange, sites }: {
  slots: { key: string; label: string; detail?: string }[];
  values: Record<string, string>;
  onChange: (key: string, siteId: string) => void;
  sites: Site[];
}) {
  const used = [...new Set(slots.map((s) => values[s.key]).filter(Boolean))];
  const zones = [...new Set(used.map((id) => sites.find((s) => s.id === id)?.zone).filter(Boolean))];
  return (
    <div className="grid gap-2.5">
      <ul className="grid gap-2" aria-label="Delivery site for each truck">
        {slots.map((s) => {
          const value = values[s.key] ?? "";
          return (
            <li key={s.key} className="grid items-center gap-2 rounded-xl border border-border bg-surface px-3.5 py-2.5 sm:grid-cols-[minmax(0,1fr)_260px]">
              <div className="min-w-0">
                <p className="text-[13px] font-semibold text-ink">{s.label}</p>
                {s.detail ? <p className="truncate text-[12px] text-muted">{s.detail}</p> : null}
              </div>
              <NativeSelect aria-label={`Delivery site for ${s.label}`} value={value} onChange={(e) => onChange(s.key, e.target.value)}>
                {!value ? <option value="">Choose a site</option> : null}
                {sites.map((site) => <option key={site.id} value={site.id}>{site.name} · Zone {site.zone}</option>)}
              </NativeSelect>
            </li>
          );
        })}
      </ul>
      {used.length ? (
        <p className={cn("flex items-center gap-1.5 text-[12px] text-muted")}><MapPin className="size-3.5 shrink-0" />
          {used.length > 1 ? `${used.length} sites` : "One site"}{zones.length > 1 ? ` · delivery priced for zones ${zones.join(" and ")}` : zones.length ? ` · Zone ${zones[0]}` : ""}</p>
      ) : null}
    </div>
  );
}
