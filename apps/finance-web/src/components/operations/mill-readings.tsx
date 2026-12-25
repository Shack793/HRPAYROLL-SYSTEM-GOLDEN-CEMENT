// The control room's latest mill readings for the lab and quality control: today's hours with the figures the lab checks, and a link to the full log.
"use client";

import { Badge } from "@pms/ui";
import Link from "next/link";
import { MiniTable, Section } from "@/components/toolbar";
import { useApi } from "@/lib/api";
import { hourText, MILL_LOG, type MillLogPage, trimmed } from "@/lib/mill-log";

const unit = (v: string, u: string) => `${trimmed(v)} ${u}`;

export function MillReadings() {
  const today = useApi<MillLogPage>(MILL_LOG, undefined, { refetchInterval: 60_000 });
  const rows = today.data?.entries ?? [];
  const missing = today.data?.missingHours.length ?? 0;
  return (
    <Section title="Mill log from the control room" actions={<Link href="/operations/mill-log" className="text-[12.5px] text-accent hover:underline">Open the mill log</Link>}>
      <MiniTable rows={rows} pageSize={6} empty={today.isLoading ? "Loading…" : "No hour logged today yet."} cols={[
        { h: "Hour", sort: (e) => e.hour, c: (e) => <span className="font-mono text-ink">{hourText(e.hour)}{e.correctedAt ? <Badge tone="warn" className="ml-2">Corrected</Badge> : null}</span> },
        { h: "Product", sort: (e) => e.product, c: (e) => e.product },
        { h: "Blaine", right: true, c: (e) => unit(e.blaine, "cm²/g") },
        { h: "45 µm residue", right: true, c: (e) => unit(e.residue45, "%") },
        { h: "Cement temp", right: true, c: (e) => unit(e.cementTemp, "°C") },
        { h: "Output", right: true, c: (e) => unit(e.millOutput, "t/h") },
        { h: "Clinker · gypsum · limestone · additive", c: (e) => `${[e.clinkerPct, e.gypsumPct, e.limestonePct, e.additivePct].map((v) => trimmed(v)).join(" · ")} %` },
      ]} />
      {missing ? <p className="text-[12.5px] text-warn">{missing} hour{missing > 1 ? "s" : ""} today still to log.</p> : null}
    </Section>
  );
}
