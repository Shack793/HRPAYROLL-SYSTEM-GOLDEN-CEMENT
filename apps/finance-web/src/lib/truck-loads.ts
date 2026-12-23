/**
 * How an order goes onto trucks, as the server works it out (TruckLoads.java): bags shared evenly over the fewest
 * trucks of least–most bags; bulk in the tankers chosen. Used to show the split while the order is typed.
 */
export type BagPlan =
  | { ok: true; loads: number[] }
  | { ok: false; message: string; suggestions: { bags: number; trucks: number }[] };

const n = (v: number) => v.toLocaleString("en-GH");
const bags = (v: number) => `${n(v)} ${v === 1 ? "bag" : "bags"}`;
const trucks = (v: number) => `${v} ${v === 1 ? "truck" : "trucks"}`;

export function planBags(quantity: number, least: number, most: number): BagPlan {
  const max = Math.max(1, Math.floor(most));
  const min = Math.min(max, Math.max(1, Math.floor(least)));
  const q = Math.floor(quantity);
  if (!Number.isFinite(q) || q <= 0) return { ok: true, loads: [] };
  const count = Math.max(1, Math.ceil(q / max));
  if (q < min) return { ok: false, message: `At least ${bags(min)} fill a truck.`, suggestions: [{ bags: min, trucks: 1 }] };
  if (q < min * count) {
    const fewer = max * (count - 1), more = min * count;
    return {
      ok: false,
      message: `${bags(q)} can't be shared over trucks of ${n(min)} to ${bags(max)}. Order ${bags(fewer)} (${trucks(count - 1)}) or ${bags(more)} (${trucks(count)}).`,
      suggestions: [{ bags: fewer, trucks: count - 1 }, { bags: more, trucks: count }],
    };
  }
  const base = Math.floor(q / count), extra = q % count;
  return { ok: true, loads: Array.from({ length: count }, (_, i) => base + (i < extra ? 1 : 0)) };
}

/** Tankers by size → one tonnage per tanker, largest first. */
export function tankerLoads(counts: Record<string, number>): number[] {
  return Object.entries(counts)
    .flatMap(([size, c]) => Array.from({ length: Math.max(0, Math.floor(c || 0)) }, () => Number(size)))
    .filter((t) => t > 0)
    .sort((a, b) => b - a);
}

/** "900 + 900 bags" or "834 + 833 + 833 bags"; long lists shortened: "1,000 × 5 bags". */
export function loadsText(loads: number[], unit: "bags" | "t"): string {
  if (!loads.length) return "";
  const same = loads.every((l) => l === loads[0]);
  if (same && loads.length > 2) return `${loads.length} × ${n(loads[0])} ${unit}`;
  if (loads.length > 4) return `${loads.slice(0, 3).map(n).join(" + ")} + … ${unit}`;
  return `${loads.map(n).join(" + ")} ${unit}`;
}

/** The fewest tankers (sizes in tonnes) that make {@code tonnes} exactly, by size; null when they can't. */
export function fewestTankers(tonnes: number, sizes: number[]): Record<string, number> | null {
  const s = [...new Set(sizes.filter((x) => x > 0))].sort((a, b) => a - b);
  const kg = (t: number) => Math.round(t * 1000);
  const q = kg(tonnes);
  if (!s.length || q <= 0) return null;
  const large = s[s.length - 1], small = s[0];
  if (s.length === 1) return q % kg(large) === 0 ? { [String(large)]: q / kg(large) } : null;
  let best: [number, number] | null = null;
  for (let nl = Math.floor(q / kg(large)); nl >= 0; nl--) {
    const rest = q - nl * kg(large);
    if (rest % kg(small) === 0 && (!best || nl + rest / kg(small) < best[0] + best[1])) best = [nl, rest / kg(small)];
  }
  if (!best) return null;
  const out: Record<string, number> = {};
  if (best[0]) out[String(large)] = best[0];
  if (best[1]) out[String(small)] = best[1];
  return out;
}
