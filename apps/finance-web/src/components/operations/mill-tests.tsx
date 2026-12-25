// The lab's latest cement mill tests against their specification, for production, the control room and the general manager.
"use client";

import { dateTime } from "@pms/ui";
import { MiniTable, Section } from "@/components/toolbar";
import { useApi } from "@/lib/api";
import { MILL_TESTS, type MillResult, type MillTest, trim } from "@/lib/lab";
import { useCan } from "@/lib/me";

const READERS = ["QUALITY_VIEW", "FINISHED_GOODS_MANAGE", "RAW_MATERIALS_MANAGE", "MILL_LOG_VIEW", "MANAGEMENT_VIEW", "OPERATIONS_OVERSIGHT"];
const MILL = [
  { code: "BLAINE", label: "Blaine", unit: "cm²/g" }, { code: "RESIDUE_45", label: "Retention", unit: "45 µm, %" }, { code: "SO3", label: "SO₃", unit: "%" },
  { code: "MILL_TEMP", label: "Mill temperature", unit: "°C" },
];

function range(r: MillResult): string {
  if (r.minValue !== null && r.maxValue !== null) return `Allowed ${trim(r.minValue)} to ${trim(r.maxValue)} ${r.unit}`;
  if (r.maxValue !== null) return `Allowed up to ${trim(r.maxValue)} ${r.unit}`;
  if (r.minValue !== null) return `Allowed from ${trim(r.minValue)} ${r.unit}`;
  return "No specification set";
}

function Value({ r }: { r: MillResult | undefined }) {
  if (!r) return <span className="text-faint">—</span>;
  return <span className={r.inSpec === false ? "font-medium text-bad" : undefined} title={range(r)}>{trim(r.value)}</span>;
}

export function MillTests() {
  const can = useCan();
  const allowed = READERS.some((p) => can(p));
  const q = useApi<MillTest[]>(allowed ? MILL_TESTS : null, { days: 3 }, { refetchInterval: 60_000 });
  if (!allowed) return null;
  return (
    <Section title="Mill tests from the lab" actions={<span className="text-[12.5px] text-muted">Last 3 days · red is outside the specification</span>}>
      <MiniTable rows={q.data} empty={q.isLoading ? "Loading…" : "No cement mill samples in the last 3 days."} cols={[
        { h: "Sampled", sort: (t) => t.sampledAt, c: (t) => <span className="whitespace-nowrap">{dateTime(t.sampledAt)}<span className="block font-mono text-[11.5px] text-faint">{t.sampleNo}</span></span> },
        { h: "Grade", sort: (t) => t.subject, c: (t) => <span>{t.subject}{t.point ? <span className="block text-[11.5px] text-faint">{t.point}</span> : null}</span> },
        ...MILL.map((m) => ({ h: <span>{m.label} <span className="normal-case">({m.unit})</span></span>, right: true, c: (t: MillTest) => <Value r={t.results.find((r) => r.parameter === m.code)} /> })),
        { h: "Other tests", c: (t) => {
          const other = t.results.filter((r) => !MILL.some((m) => m.code === r.parameter));
          return other.length ? (
            <span className="text-[12.5px]">{other.map((r, i) => <span key={r.parameter}>{i ? " · " : ""}{r.label} <Value r={r} /></span>)}</span>
          ) : <span className="text-faint">—</span>;
        } },
      ]} />
    </Section>
  );
}
