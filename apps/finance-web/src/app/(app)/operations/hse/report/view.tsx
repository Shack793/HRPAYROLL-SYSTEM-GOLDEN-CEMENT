// Report a safety concern: a short form for any plant worker, their own past reports and the lessons from recent incidents.
"use client";

import { Badge, Button, Card, date, Field, Input, NativeSelect, PageHeader, Textarea } from "@pms/ui";
import * as React from "react";
import { FileDrop } from "@/components/file-drop";
import { MiniTable, Section, today } from "@/components/toolbar";
import { api, useAction, useApi } from "@/lib/api";
import { EVIDENCE_RULES } from "@/lib/files";
import { DEPARTMENT, INCIDENT_STATUS, type IncidentView, label, type Lesson, needsPerson, nowLocal, PERSON_TYPE, STAFF_KIND, STAFF_KINDS, toIso } from "@/lib/hse";
import { localIn, localWithin, tooShort } from "@/lib/operations";
import { LessonList } from "../parts";
import { EmergencyContacts } from "@/components/operations/emergency-contacts";

const PATH = "/api/v1/hse/reports";
const PEOPLE = ["EMPLOYEE", "CONTRACTOR", "VISITOR", "THIRD_PARTY"];
const MOST_A_DAY = 20;
const MOST_PHOTOS = 10;

export default function Report() {
  const mine = useApi<IncidentView[]>(PATH);
  const lessons = useApi<Lesson[]>(`${PATH}/lessons`);
  const blank = { kind: "", area: "", department: "", occurredAt: "", description: "", immediateAction: "", personName: "", personType: "", dangerNow: false, workStopped: false };
  const [f, setF] = React.useState(blank);
  const [sent, setSent] = React.useState<IncidentView | null>(null);
  const [photos, setPhotos] = React.useState<File[]>([]);
  const [added, setAdded] = React.useState(0);
  React.useEffect(() => { setF((x) => ({ ...x, occurredAt: x.occurredAt || nowLocal() })); }, []);
  const hurt = needsPerson(f.kind);
  const send = useAction(() => api<IncidentView>(PATH, {
    body: {
      kind: f.kind, area: f.area.trim(), department: f.department || undefined, occurredAt: toIso(f.occurredAt), description: f.description.trim(),
      immediateAction: f.immediateAction.trim() || undefined, personName: hurt ? f.personName.trim() : undefined, personType: hurt ? f.personType : undefined,
      dangerNow: f.dangerNow, workStopped: f.workStopped,
    },
  }), { success: "Report sent", invalidate: [PATH], onSuccess: (r) => { setSent(r); setPhotos([]); setAdded(0); } });
  const upload = useAction(async (list: File[]) => {
    for (const file of list) {
      const body = new FormData();
      body.append("file", file);
      await api(`${PATH}/${sent!.id}/files`, { body });
    }
  }, { success: "Photo added", invalidate: [PATH], onSuccess: (_, list) => { setPhotos([]); setAdded((n) => n + list.length); } });
  const sentToday = (mine.data ?? []).filter((r) => r.reportedAt.slice(0, 10) === today()).length;
  const whenOk = localWithin(f.occurredAt, -30 * 24 * 60, 10);
  const ok = !!f.kind && f.area.trim().length >= 2 && whenOk && f.description.trim().length >= 5 && (!hurt || (!!f.personName.trim() && !!f.personType))
    && sentToday < MOST_A_DAY;
  const again = () => { setSent(null); setF({ ...blank, occurredAt: nowLocal() }); };
  return (
    <>
      <PageHeader eyebrow="Health, safety and environment" title="Report a safety concern" description="Tell the safety team about anything unsafe, a near miss, or someone hurt. It takes a minute." />
      <EmergencyContacts path={`${PATH}/contacts`} className="mb-6" />
      <Card className="mb-8 max-w-2xl p-5">
        {sent ? (
          <div className="grid gap-4">
            <div>
              <p className="text-[15px] font-semibold text-ink">Thank you. Your report {sent.incidentNo} was sent.</p>
              <p className="mt-1 text-[13px] text-muted">The safety team will look at it. You can add a photo now.</p>
            </div>
            {added < MOST_PHOTOS ? (
              <FileDrop label="Add a photo" files={photos} onChange={setPhotos} rules={{ ...EVIDENCE_RULES, max: Math.min(EVIDENCE_RULES.max, MOST_PHOTOS - added) }}
                compact busy={upload.isPending} />
            ) : <p className="text-[13px] text-muted">A report can have up to {MOST_PHOTOS} files.</p>}
            <div className="flex gap-2">
              {photos.length ? <Button variant="primary" loading={upload.isPending} onClick={() => upload.mutate(photos)}>Send photo</Button> : null}
              <Button variant="ghost" onClick={again}>Report something else</Button>
            </div>
          </div>
        ) : (
          <div className="grid gap-4">
            <fieldset className="grid gap-2">
              <legend className="mb-1 text-[13px] font-medium text-ink">What happened</legend>
              {STAFF_KINDS.map((k) => (
                <label key={k} className="flex items-center gap-2 text-[14px] text-ink">
                  <input type="radio" name="kind" checked={f.kind === k} onChange={() => setF({ ...f, kind: k })} />{label(STAFF_KIND, k)}
                </label>
              ))}
            </fieldset>
            <fieldset className="grid gap-2">
              <legend className="mb-1 text-[13px] font-medium text-ink">Is anyone in danger now?</legend>
              <div className="flex flex-wrap gap-x-5 gap-y-2">
                {([[true, "Yes"], [false, "No"]] as const).map(([v, text]) => (
                  <label key={text} className="flex items-center gap-2 text-[14px] text-ink">
                    <input type="radio" name="danger" checked={f.dangerNow === v} onChange={() => setF({ ...f, dangerNow: v })} />{text}
                  </label>
                ))}
              </div>
              <p className="text-[12.5px] text-muted">If yes, the HSE office and the manager are told at once.</p>
            </fieldset>
            <label className="flex items-center gap-2 text-[14px] text-ink">
              <input type="checkbox" checked={f.workStopped} onChange={(e) => setF({ ...f, workStopped: e.target.checked })} />I stopped the work
            </label>
            <Field label="Where" error={tooShort(f.area, 2)}><Input value={f.area} maxLength={120} onChange={(e) => setF({ ...f, area: e.target.value })} /></Field>
            <Field label="Part of the plant (optional)">
              <NativeSelect value={f.department} onChange={(e) => setF({ ...f, department: e.target.value })}>
                <option value="">Not sure</option>
                {Object.keys(DEPARTMENT).map((k) => <option key={k} value={k}>{DEPARTMENT[k]}</option>)}
              </NativeSelect>
            </Field>
            <Field label="When" error={f.occurredAt && !whenOk ? "In the last 30 days." : undefined}>
              <Input type="datetime-local" value={f.occurredAt} min={localIn(-30 * 24 * 60)} max={localIn(10)} onChange={(e) => setF({ ...f, occurredAt: e.target.value })} />
            </Field>
            <Field label="What happened" error={tooShort(f.description, 5)}>
              <Textarea rows={4} value={f.description} maxLength={2000} onChange={(e) => setF({ ...f, description: e.target.value })} />
            </Field>
            <Field label="What was done straight away (optional)"><Textarea rows={2} value={f.immediateAction} maxLength={1000} onChange={(e) => setF({ ...f, immediateAction: e.target.value })} /></Field>
            {hurt ? (
              <>
                <Field label={f.kind === "CHEMICAL_EXPOSURE" ? "Who was exposed" : f.kind === "FATALITY" ? "Who died" : "Who was hurt"}><Input value={f.personName} maxLength={120} onChange={(e) => setF({ ...f, personName: e.target.value })} /></Field>
                <fieldset className="flex flex-wrap gap-x-5 gap-y-2">
                  <legend className="mb-1 text-[13px] font-medium text-ink">They are</legend>
                  {PEOPLE.map((p) => (
                    <label key={p} className="flex items-center gap-2 text-[14px] text-ink">
                      <input type="radio" name="person" checked={f.personType === p} onChange={() => setF({ ...f, personType: p })} />{label(PERSON_TYPE, p)}
                    </label>
                  ))}
                </fieldset>
              </>
            ) : null}
            <div className="grid justify-items-start gap-2">
              <Button variant="primary" disabled={!ok} loading={send.isPending} onClick={() => send.mutate(undefined)}>Send</Button>
              {sentToday >= MOST_A_DAY ? <p className="text-[13px] text-muted">You have sent {MOST_A_DAY} reports today. Speak to the HSE office directly.</p> : null}
            </div>
          </div>
        )}
      </Card>
      <Section title="My reports">
        <MiniTable rows={mine.data} empty={mine.isLoading ? "Loading…" : "You have not sent a report yet."} cols={[
          { h: "Number", c: (r) => <span className="font-mono">{r.incidentNo}</span> },
          { h: "Date", sort: (r) => r.occurredAt, c: (r) => date(r.occurredAt) },
          { h: "What", c: (r) => label(STAFF_KIND, r.kind) },
          { h: "Where", c: (r) => r.area },
          { h: "Status", c: (r) => <Badge tone={INCIDENT_STATUS[r.status][1]}>{INCIDENT_STATUS[r.status][0]}</Badge> },
        ]} />
      </Section>
      {lessons.data?.length ? (
        <Section title="Lessons from recent incidents" className="mt-8">
          <LessonList lessons={lessons.data} />
        </Section>
      ) : null}
    </>
  );
}
