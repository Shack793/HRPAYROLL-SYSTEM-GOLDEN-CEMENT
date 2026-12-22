import { cn, date, time } from "@pms/ui";
import { Ban, Check, ShieldAlert } from "lucide-react";
import { TruckArt } from "@/components/portal/widgets";
import { useArrived } from "./ticket-sheet";
import type { JourneyStop } from "@/lib/vehicle-progress";

/** The visit or trip as a road. kind draws the booked truck type; without it, bulk picks the tanker over the bagged truck. */
export function JourneyRoad({ id, stops, moving = false, held = false, kind, bulk = false, title }: {
  id: string; stops: JourneyStop[]; moving?: boolean; held?: boolean; kind?: string; bulk?: boolean; title: string;
}) {
  const arrived = useArrived(id);
  const current = stops.findIndex((stage) => !stage.done);
  const position = current < 0 ? 1 : Math.max(0, (current - 0.5) / Math.max(1, stops.length - 1));
  return <section aria-label={title}>
    <p className="mt-4 text-[11px] font-medium text-muted">{title}</p>
    <div className="gt-road op-journey">
      <div className="gt-road-track" aria-hidden /><div className="gt-road-fill" aria-hidden style={{ width: arrived ? `${position * 100}%` : 0 }} />
      <div className={cn("gt-road-truck", moving && !held && "is-live", held && "is-held")} aria-hidden style={{ left: arrived ? `${position * 100}%` : 0 }}><TruckArt kind={kind} bulk={bulk} /></div>
      <ol>{stops.map((stage, i) => {
        const state = stage.done ? stage.bad ? "held" : "done" : i === current ? held ? "held" : "now" : "next";
        return <li key={`${i}:${stage.label}`} aria-current={i === current ? "step" : undefined}>
          <span className="gt-stop" data-state={state}>{stage.done ? stage.bad ? <Ban /> : <Check /> : i + 1}</span>
          <span className={cn("gt-stop-label", state === "held" ? "text-bad" : state === "next" ? "text-faint" : "text-ink")}>{stage.done ? stage.label : stage.pending}</span>
          {stage.done ? <span className="gt-stop-time">{stage.at ? <><span className="block">{date(stage.at)}</span>{time(stage.at)}</> : "Time not recorded"}</span> : null}
          {stage.sub ? <span className="gt-stop-time">{stage.sub}</span> : null}
        </li>;
      })}</ol>
    </div>
  </section>;
}

export function RecordIssues({ issues }: { issues: string[] }) {
  if (!issues.length) return null;
  return <div role="note" className="flex items-start gap-2 rounded-xl border border-warn/30 bg-warn-soft p-3 text-[12.5px] text-warn"><ShieldAlert className="mt-0.5 size-4 shrink-0" /><div><p className="font-semibold">Recorded details need review</p>{issues.map((issue) => <p key={issue} className="mt-1">{issue}</p>)}</div></div>;
}
