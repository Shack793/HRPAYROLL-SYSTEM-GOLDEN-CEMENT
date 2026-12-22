import { OFFLOAD_BAY, type Appointment, type GatePass, type LoadingSlip } from "./operations";
import type { TripLoad } from "./fleet";

/** bad: a stop reached the wrong way (a load refused), drawn in red rather than ticked. */
export type JourneyStop = { label: string; pending: string; at: string | null; done: boolean; sub?: string | null; bad?: boolean };
const positive = (n: string | null | undefined) => n != null && Number(n) > 0;

export function durationText(value: number): string {
  const minutes = Math.max(0, Math.floor(Number.isFinite(value) ? value : 0));
  const days = Math.floor(minutes / 1440), hours = Math.floor(minutes % 1440 / 60), rest = minutes % 60;
  return [days ? `${days} ${days === 1 ? "day" : "days"}` : "", hours ? `${hours} h` : "", rest || (!days && !hours) ? `${rest} min` : ""].filter(Boolean).join(" ");
}

export function gateJourney(p: GatePass, slip?: LoadingSlip): JourneyStop[] {
  const state = slip?.status ?? p.slipStatus;
  const left = p.status === "LEFT";
  const stop = (label: string, pending: string, at: string | null | undefined, done: boolean, sub?: string | null): JourneyStop => ({ label, pending, at: at ?? null, done, sub });
  let stages: JourneyStop[];
  if (p.purpose === "CEMENT_DISPATCH" && p.brokeDownAt) {
    // Broke down before loading: its slip went back to the distributor, and it leaves when it's towed or repaired.
    stages = [stop("Admitted", "Awaiting admission", p.enteredAt, true),
      { ...stop("Broke down", "", p.brokeDownAt, true, p.breakdownReason), bad: true },
      stop("Left plant", "Awaiting exit", p.exitedAt, left)];
  } else if (p.purpose === "CEMENT_DISPATCH") {
    const out = positive(p.grossKg) || state === "DISPATCHED";
    const loaded = out || state === "LOADED";
    stages = [stop("Admitted", "Awaiting admission", p.enteredAt, true),
      stop("Weighed in", "Weigh empty", p.tareAt ?? slip?.weighedInAt, positive(p.tareKg) || state === "WEIGHED_IN" || loaded),
      stop("Loaded", "Awaiting loading", loaded ? slip?.loadedAt : null, loaded),
      stop("Weighed out", "Weigh loaded", p.grossAt ?? slip?.dispatchedAt, out),
      stop("Left plant", "Awaiting exit", p.exitedAt, left)];
  } else if (p.purpose === "SUPPLIER_DELIVERY") {
    // Weighed loaded, offloaded at the warehouse, weighed empty; or, if the warehouse refuses the load, out with it.
    const loaded = stop("Weighed loaded", "Weigh loaded", p.grossAt, positive(p.grossKg));
    stages = p.refusedAt ? [stop("Admitted", "Awaiting admission", p.enteredAt, true), loaded,
      { ...stop("Load refused", "Warehouse check", p.refusedAt, true), bad: true },
      stop("Left loaded", "Leaves with its load", p.exitedAt, left)]
      : [stop("Admitted", "Awaiting admission", p.enteredAt, true), loaded,
        stop("Offloaded", "Offload at the warehouse", p.offloadedAt, !!p.offloadedAt, p.offloadBay ? OFFLOAD_BAY[p.offloadBay] : null),
        stop("Weighed empty", "Weigh empty", p.tareAt, positive(p.tareKg)),
        stop("Left plant", "Awaiting exit", p.exitedAt, left)];
  } else stages = [stop("Admitted", "Awaiting admission", p.enteredAt, true), stop("Left plant", "Awaiting exit", p.exitedAt, left)];
  for (let i = stages.length - 2; i >= 0; i--) if (stages[i + 1].done) stages[i].done = true;
  return stages;
}

export function chronologyIssues(stops: JourneyStop[]): string[] {
  const issues: string[] = [];
  let previous: JourneyStop | undefined;
  for (const stage of stops) {
    if (!stage.done || !stage.at || !Number.isFinite(Date.parse(stage.at))) continue;
    if (previous?.at && Date.parse(stage.at) < Date.parse(previous.at)) issues.push(`${stage.label} was recorded before ${previous.label.toLowerCase()}.`);
    previous = stage;
  }
  return issues;
}

export function gateRecordIssues(p: GatePass, slip?: LoadingSlip): string[] {
  const issues = chronologyIssues(gateJourney(p, slip));
  if (slip?.loadedAt && ["ISSUED", "WEIGHED_IN"].includes(slip.status)) {
    issues.push("An earlier loading time is recorded, but the current slip does not confirm loading. Ask the loading bay to check the record.");
  }
  return issues;
}

export function pickupProgress(a: Appointment, loads: TripLoad[] = []) {
  const received = loads.filter((load) => load.status === "IN");
  const done = Math.max(a.tripsDone, received.length);
  const active = [...loads].filter((load) => ["OUT", "LOADED"].includes(load.status)).sort((x, y) => y.tripNo - x.tripNo)[0];
  const ended = ["COMPLETED", "CANCELLED", "REPLACED"].includes(a.status);
  const current = active ?? (ended ? [...received].sort((x, y) => y.tripNo - x.tripNo)[0] : undefined);
  const number = current?.tripNo ?? Math.min(done + 1, Math.max(1, a.tripsPlanned));
  const weighed = received.filter((load) => load.netTonnes != null);
  const tonnes = weighed.reduce((total, load) => total + Number(load.netTonnes), 0);
  return { done, current, number, tonnes, weightKnown: done > 0 && weighed.length === done,
    weightsRecorded: weighed.length, expected: a.expectedTonnes != null ? Number(a.expectedTonnes) * a.tripsPlanned : null };
}

export function appointmentJourney(a: Appointment, loads?: TripLoad[]): JourneyStop[] {
  const booked: JourneyStop = { label: "Booked", pending: "Awaiting booking", at: a.createdAt, done: true };
  if (["CANCELLED", "REPLACED"].includes(a.status)) return [booked, { label: a.status === "CANCELLED" ? "Cancelled" : "Taken over", pending: "", at: a.cancelledAt ?? a.replacedAt, done: true }];
  if (a.purpose === "RAW_MATERIAL_PICKUP") {
    const { current, number, done } = pickupProgress(a, loads);
    if (a.status === "COMPLETED" && !current && !done) return [booked, { label: "Booking completed", pending: "", at: a.completedAt, done: true }];
    const first = number === 1;
    const departed = current?.departedAt ?? (first ? a.departedAt : null);
    const received = current?.status === "IN" || (first && a.tripsDone > 0);
    return [booked,
      { label: "Departed", pending: "Awaiting departure", at: departed, done: !!departed || !!current || received },
      { label: "Loaded at supplier", pending: "Awaiting loading", at: current?.loadedAt ?? null, done: !!current?.loadedAt || current?.status === "LOADED" || received },
      { label: "Weighed at plant", pending: "Awaiting weigh-in", at: current?.returnedAt ?? (received ? a.returnedAt : null), done: received }];
  }
  const stages = [booked, { label: "Departed", pending: "Awaiting departure", at: a.departedAt, done: !!a.departedAt }];
  if (a.purpose === "FINISHED_PRODUCT_DELIVERY") stages.push({ label: "Delivered", pending: "Awaiting delivery", at: a.deliveredAt, done: !!a.deliveredAt });
  stages.push({ label: "Returned", pending: "Awaiting return", at: a.returnedAt ?? a.completedAt, done: !!a.returnedAt || a.status === "COMPLETED" });
  for (let i = stages.length - 2; i >= 0; i--) if (stages[i + 1].done) stages[i].done = true;
  return stages;
}

export function appointmentState(a: Appointment, now = Date.now()) {
  const scheduled = a.status === "SCHEDULED";
  const away = a.status === "DEPARTED";
  const overdue = (scheduled && now > Date.parse(a.departAt)) || (away && now > Date.parse(a.returnBy));
  const label = ({ SCHEDULED: "Awaiting departure", BETWEEN_TRIPS: "Between loads", DEPARTED: "Away from plant", RETURNED: "Returned", COMPLETED: "Completed", CANCELLED: "Cancelled", REPLACED: "Taken over" } as Record<string, string>)[a.status] ?? a.status;
  return { label, overdue, delay: overdue ? durationText((now - Date.parse(scheduled ? a.departAt : a.returnBy)) / 60000) : null };
}
