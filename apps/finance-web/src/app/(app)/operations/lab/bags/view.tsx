// Bag weights: the checks made at the packers, and recording a new check.
"use client";

import { Badge, Button, dateTime, Dialog, Field, Input, NativeSelect, PageHeader, Segmented, Sheet, Textarea } from "@pms/ui";
import { parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import { Facts, MiniTable, Section } from "@/components/toolbar";
import { api, useAction, useApi } from "@/lib/api";
import { type Bag, bagPreview, kgText, LAB, nowLocal, parseWeights, plural, toIso, trim } from "@/lib/lab";
import { useCan } from "@/lib/me";
import { localIn, localWithin } from "@/lib/operations";
import { Dash, invalidate, Muted, Sub, useOptions } from "../parts";

const RANGES = { "1": "Today", "7": "7 days", "30": "30 days" } as const;

export default function Bags() {
  const can = useCan();
  const [range, setRange] = useQueryState("days", parseAsString.withDefault("1"));
  const [openId, setOpenId] = useQueryState("open", parseAsString);
  const [create, setCreate] = useQueryState("new", parseAsString);
  const days = range in RANGES ? range : "1";
  const list = useApi<Bag[]>(`${LAB}/bags`, { days }, { keepPrevious: true, refetchInterval: 60_000 });
  return (
    <>
      <PageHeader eyebrow="Laboratory" title="Bag weights" description="Weight checks on filled bags at the packers."
        actions={can("QUALITY_RECORD") ? <Button variant="primary" onClick={() => setCreate("1")}>Check bags</Button> : null} />
      <Segmented className="mb-4" value={days} onChange={(v) => setRange(v === "1" ? null : v)} options={Object.entries(RANGES).map(([value, label]) => ({ value, label }))} />
      <MiniTable rows={list.data} empty={list.isLoading ? "Loading…" : "No bag checks in this time."} pageSize={25} cols={[
        { h: "Number", sort: (b) => b.checkedAt, c: (b) => <button type="button" className="font-mono text-accent hover:underline" onClick={() => setOpenId(b.id)}>{b.checkNo}</button> },
        { h: "When", sort: (b) => b.checkedAt, c: (b) => dateTime(b.checkedAt) },
        { h: "Packer / spout", sort: (b) => b.packer, c: (b) => b.spout ? `${b.packer} / ${b.spout}` : b.packer },
        { h: "Grade", sort: (b) => b.subject, c: (b) => b.subject },
        { h: "Bags", right: true, sort: (b) => b.bags, c: (b) => b.bags },
        { h: "Average kg", right: true, sort: (b) => Number(b.meanKg), c: (b) => trim(b.meanKg) },
        { h: "Lightest - heaviest", right: true, c: (b) => `${trim(b.minKg)} - ${trim(b.maxKg)}` },
        { h: "Below tolerance", right: true, sort: (b) => b.underTolerance, c: (b) => b.underTolerance || <Dash /> },
        { h: "Drop test", sort: (b) => b.dropTest ?? "", c: (b) => (b.dropTest ? <span className={b.dropTest === "FAIL" ? "text-bad" : undefined}>{DROP[b.dropTest]}</span> : <Dash />) },
        { h: "Result", sort: (b) => Number(b.passed), c: (b) => <Badge tone={b.passed ? "good" : "bad"}>{b.passed ? "Passed" : "Failed"}</Badge> },
      ]} />
      <Detail id={openId} onClose={() => setOpenId(null)} />
      <CheckDialog open={create === "1"} onClose={() => setCreate(null)} />
    </>
  );
}

const DROP: Record<"PASS" | "FAIL", string> = { PASS: "Passed", FAIL: "Failed" };

function Detail({ id, onClose }: { id: string | null; onClose: () => void }) {
  const q = useApi<{ check: Bag; weights: string[] }>(id ? `${LAB}/bags/${id}` : null);
  const c = q.data?.check;
  return (
    <Sheet open={!!id} onOpenChange={(o) => !o && onClose()} title={c?.checkNo ?? "Bag check"} subtitle={c ? `${c.packer}${c.spout ? ` / ${c.spout}` : ""} · ${c.subject}` : undefined}
      actions={c ? <Badge tone={c.passed ? "good" : "bad"}>{c.passed ? "Passed" : "Failed"}</Badge> : undefined}>
      {!c ? <Muted>{q.isError ? "This check could not be loaded." : "Loading…"}</Muted> : (
        <div className="grid gap-6">
          <Facts items={[
            ["Checked", dateTime(c.checkedAt)], ["Checked by", c.checkedName], ["Bags", c.bags],
            ["Average", `${trim(c.meanKg)} kg`], ["Lightest", `${trim(c.minKg)} kg`], ["Heaviest", `${trim(c.maxKg)} kg`],
            ["Spread (standard deviation)", c.sdKg ? `${trim(c.sdKg)} kg` : null], ["Nominal weight", `${trim(c.nominalKg)} kg`], ["Tolerance", `${trim(c.toleranceKg)} kg`],
            ["Below tolerance", c.underTolerance], ["Drop test", c.dropTest ? DROP[c.dropTest] : null], ["Note", c.note],
          ]} />
          <Section title="Weights">
            <p className="text-[13.5px] tabular text-fg">{q.data!.weights.map(trim).join("  ")}</p>
          </Section>
        </div>
      )}
    </Sheet>
  );
}

function CheckDialog({ open, onClose }: { open: boolean; onClose: () => void }) {
  const options = useOptions(open);
  const [packer, setPacker] = React.useState("");
  const [spout, setSpout] = React.useState("");
  const [grade, setGrade] = React.useState("");
  const [text, setText] = React.useState("");
  const [when, setWhen] = React.useState(nowLocal());
  const [note, setNote] = React.useState("");
  const [drop, setDrop] = React.useState<"" | "PASS" | "FAIL">("");
  React.useEffect(() => {
    if (open) { setPacker(""); setSpout(""); setGrade(""); setText(""); setWhen(nowLocal()); setNote(""); setDrop(""); }
  }, [open]);
  const settings = options.data?.settings;
  const nominal = Number(settings?.bagNominalKg ?? 0);
  const tolerance = Number(settings?.bagToleranceKg ?? 0);
  const parsed = parseWeights(text);
  const preview = bagPreview(parsed.weights, nominal, tolerance);
  const save = useAction(() => api(`${LAB}/bags`, {
    body: { packer: packer.trim(), spout: spout.trim() || undefined, subject: grade, checkedAt: toIso(when) || undefined, weights: parsed.weights, dropTest: drop, note: note.trim() || undefined },
  }), { success: "Bag check saved", invalidate, onSuccess: onClose });
  const whenOk = !when || localWithin(when, -2 * 24 * 60, 10);
  const ok = !!packer.trim() && !!grade && !!preview && preview.count <= 50 && !parsed.invalid.length && whenOk && !!drop;
  const passes = !!preview?.passed && drop !== "FAIL";
  return (
    <Dialog open={open} onOpenChange={(o) => !o && onClose()} title="Check bags" className="max-w-xl"
      description={settings ? `Passes when the average is at least ${trim(settings.bagNominalKg)} kg, no bag is below ${kgText(nominal - tolerance)} and the bags pass the drop test.` : undefined}
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" disabled={!ok} loading={save.isPending} onClick={() => save.mutate(undefined)}>Save check</Button></>}>
      <div className="grid gap-4">
        <div className="grid gap-4 sm:grid-cols-2">
          <Field label="Packer"><Input value={packer} onChange={(e) => setPacker(e.target.value)} maxLength={60} placeholder="Packer 1" /></Field>
          <Field label="Spout (optional)"><Input value={spout} onChange={(e) => setSpout(e.target.value)} maxLength={20} /></Field>
        </div>
        <Field label="Grade">
          <NativeSelect value={grade} onChange={(e) => setGrade(e.target.value)}>
            <option value="">Choose a grade</option>{(options.data?.grades ?? []).map((g) => <option key={g} value={g}>{g}</option>)}
          </NativeSelect>
        </Field>
        <Field label="Weights in kg" hint="Type 1 to 50 weights, separated by spaces, commas or new lines.">
          <Textarea rows={5} value={text} onChange={(e) => setText(e.target.value)} />
        </Field>
        {parsed.invalid.length ? <p className="text-[13px] text-bad">Cannot use: {parsed.invalid.slice(0, 5).join(", ")}. Each bag is 1 to 150 kg, with up to 2 decimals.</p> : null}
        {preview && preview.count > 50 ? <p className="text-[13px] text-bad">A check holds up to 50 bags.</p> : null}
        {preview ? (
          <div className="flex flex-wrap items-center justify-between gap-3 rounded-xl border border-border bg-surface-2 p-3 text-[13px]">
            <p className="tabular text-muted">{plural(preview.count, "bag")} · average {kgText(preview.mean)} · lightest {kgText(preview.min)} · heaviest {kgText(preview.max)}
              {preview.under ? <Sub>{preview.under} below {kgText(nominal - tolerance)}</Sub> : null}</p>
            <Badge tone={passes ? "good" : "bad"}>{passes ? "Would pass" : "Would fail"}</Badge>
          </div>
        ) : null}
        <Field label="Drop test" hint="Dropped bags that burst or leak fail the check.">
          <Segmented className="justify-self-start" value={drop} onChange={setDrop} options={[{ value: "PASS", label: "Passed" }, { value: "FAIL", label: "Failed" }]} />
        </Field>
        <Field label="Checked at" hint="Empty: now" error={whenOk ? undefined : "In the last two days."}>
          <Input type="datetime-local" value={when} min={localIn(-2 * 24 * 60)} max={localIn(10)} onChange={(e) => setWhen(e.target.value)} />
        </Field>
        <Field label="Note (optional)"><Textarea rows={2} value={note} onChange={(e) => setNote(e.target.value)} maxLength={500} /></Field>
      </div>
    </Dialog>
  );
}
