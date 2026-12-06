"use client";

import { Badge, Card, dateTime, EmptyState, PageHeader, time } from "@pms/ui";
import { ChevronRight, Fuel as FuelIcon, MapPinned, Truck } from "lucide-react";
import Link from "next/link";
import * as React from "react";
import { OpsBadge } from "@/components/operations/bits";
import { useApi } from "@/lib/api";
import { DRIVER, type DriverHome, ROUTE_STATUS } from "@/lib/fleet";
import { type Appointment, PURPOSE } from "@/lib/operations";

/** A company driver's day on their phone: trips out now, coming up and lately done, and their fuel requests. */
export default function MyTrips() {
  const home = useApi<DriverHome>(`${DRIVER}/me`, undefined, { refetchInterval: 30_000 });
  if (home.error?.problem.code === "NOT_LINKED") {
    return (
      <>
        <PageHeader eyebrow="Driver" title="My trips" />
        <Card className="p-5 text-[14px] text-fg">{home.error.problem.detail}</Card>
      </>
    );
  }
  const d = home.data;
  const trips = d?.trips ?? [];
  const now = trips.filter((t) => t.status === "DEPARTED" || t.status === "BETWEEN_TRIPS");
  const next = trips.filter((t) => t.status === "SCHEDULED" || t.status === "RETURNED");
  const done = trips.filter((t) => t.status === "COMPLETED" || t.status === "REPLACED");
  const openFuel = (d?.fuel ?? []).filter((f) => f.status === "PENDING" || f.status === "APPROVED");
  return (
    <div className="mx-auto max-w-xl">
      <PageHeader eyebrow="Driver" title={d ? `Hello, ${d.driver.name.split(" ")[0]}` : "My trips"}
        description={d?.driver.defaultVehicleReg ? `Your usual truck: ${d.driver.defaultVehicleReg}` : undefined} />
      {!d ? <p className="text-muted">Loading…</p> : <>
        <Group title="On the road now" trips={now} empty="No trip out now." />
        <Group title="Coming up" trips={next} empty="No trip booked for you in the next two weeks." />
        <Link href="/driver/fuel" className="mb-6 flex items-center justify-between rounded-xl border border-border bg-surface p-4 shadow-card">
          <span className="flex items-center gap-3"><FuelIcon className="size-5 text-accent" /><span><span className="block text-[14px] font-medium text-ink">Fuel</span>
            <span className="text-[12.5px] text-muted">{openFuel.length ? `${openFuel.length} request${openFuel.length > 1 ? "s" : ""} open` : "Ask for fuel for your truck"}</span></span></span>
          <ChevronRight className="size-4 text-faint" />
        </Link>
        {done.length ? <Group title="Done lately" trips={done} empty="" /> : null}
      </>}
    </div>
  );
}

function Group({ title, trips, empty }: { title: string; trips: Appointment[]; empty: string }) {
  return (
    <section className="mb-6">
      <h2 className="mb-2 text-[12.5px] font-semibold uppercase tracking-[0.08em] text-muted">{title}</h2>
      {!trips.length ? <Card><EmptyState icon={<MapPinned />} title={empty} /></Card> : (
        <div className="grid gap-2.5">
          {trips.map((t) => <TripCard key={t.id} t={t} />)}
        </div>
      )}
    </section>
  );
}

function TripCard({ t }: { t: Appointment }) {
  const going = t.purpose === "RAW_MATERIAL_PICKUP" ? `${t.supplierName ?? ""}${t.pickupLocation ? `, ${t.pickupLocation}` : ""}`
    : t.purpose === "FINISHED_PRODUCT_DELIVERY" ? `${t.customerName ?? ""}${t.destination ? `, ${t.destination}` : ""}` : t.destination ?? t.note ?? "";
  return (
    <Link href={`/driver/trips/${t.id}`} className="block rounded-xl border border-border bg-surface p-4 shadow-card transition-colors active:bg-surface-2">
      <div className="flex items-start justify-between gap-3">
        <div className="min-w-0">
          <p className="text-[15px] font-semibold text-ink">{PURPOSE[t.purpose]}</p>
          <p className="truncate text-[13px] text-fg">{t.placeName ?? going}</p>
        </div>
        <OpsBadge status={t.status} />
      </div>
      <div className="mt-2 flex flex-wrap items-center gap-x-3 gap-y-1 text-[12.5px] text-muted">
        <span className="flex items-center gap-1"><Truck className="size-3.5" />{t.vehicleReg}</span>
        <span>{t.status === "SCHEDULED" ? `Leaves ${dateTime(t.departAt)}` : `Back by ${time(t.returnBy)}`}</span>
        {t.tripsPlanned > 1 ? <span>{t.tripsDone} of {t.tripsPlanned} loads in</span> : null}
      </div>
      <div className="mt-2">
        {t.routeStatus ? <Badge tone={ROUTE_STATUS[t.routeStatus][1]}>Route {ROUTE_STATUS[t.routeStatus][0].toLowerCase()}</Badge>
          : t.status === "SCHEDULED" || t.status === "BETWEEN_TRIPS" ? <Badge tone="warn">Choose your route</Badge> : null}
      </div>
    </Link>
  );
}
