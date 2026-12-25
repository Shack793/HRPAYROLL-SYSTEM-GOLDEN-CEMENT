// Report a safety concern: a short form for any staff member, their own past reports, the department head's reviews and the lessons from recent incidents.
"use client";

import { Badge, Button, Card, date, dateTime, Field, Input, NativeSelect, PageHeader, Sheet, Textarea } from "@pms/ui";
import * as React from "react";
import { FileDrop } from "@/components/file-drop";
import { Facts, MiniTable, Section, today } from "@/components/toolbar";
import { api, useAction, useApi } from "@/lib/api";
import { EVIDENCE_RULES } from "@/lib/files";
import {
  DEPARTMENT, INCIDENT_KIND, INCIDENT_STATUS, type IncidentComment, type IncidentView, label, type Lesson, needsPerson, NO_PERSON, nowLocal, PERSON_TYPE,
  personBody, personLabel, personOk, type PersonValue, STAFF_KIND, STAFF_KINDS, toggle, toIso,
} from "@/lib/hse";
import { localIn, localWithin, tooShort } from "@/lib/operations";
import { LessonList, PersonField } from "../parts";
import { EmergencyContacts } from "@/components/operations/emergency-contacts";

const PATH = "/api/v1/hse/reports";
const MOST_A_DAY = 20;
const MOST_PHOTOS = 10;

export default function Report() {
  const mine = useApi<IncidentView[]>(PATH);
  const lessons = useApi<Lesson[]>(`${PATH}/lessons`);
  const blank = { kinds: [] as string[], area: "", department: "", occurredAt: "", description: "", immediateAction: "", dangerNow: false, workStopped: false };
  const [f, setF] = React.useState(blank);
  const [sent, setSent] = React.useState<IncidentView | null>(null);
  const [photos, setPhotos] = React.useState<File[]>([]);
  const [added, setAdded] = React.useState(0);
  React.useEffect(() => { setF((x) => ({ ...x, occurredAt: x.occurredAt || nowLocal() })); }, []);
  const [person, setPerson] = React.useState<PersonValue>(NO_PERSON);
  const hurt = needsPerson(f.kinds);
  const send = useAction(() => api<IncidentView>(PATH, {
    body: {
      kinds: f.kinds, area: f.area.trim(), department: f.department, occurredAt: toIso(f.occurredAt), description: f.description.trim(),
      immediateAction: f.immediateAction.trim() || undefined, ...(hurt ? personBody(person) : {}),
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
  const ok = f.kinds.length > 0 && !!f.department && f.area.trim().length >= 2 && whenOk && f.description.trim().length >= 5 && (!hurt || personOk(person))
    && sentToday < MOST_A_DAY;
  const again = () => { setSent(null); setF({ ...blank, occurredAt: nowLocal() }); setPerson(NO_PERSON); };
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
              <legend className="mb-1 text-[13px] font-medium text-ink">What happened <span className="font-normal text-muted">(tick all that apply)</span></legend>
              {STAFF_KINDS.map((k) => (
                <label key={k} className="flex items-center gap-2 text-[14px] text-ink">
                  <input type="checkbox" checked={f.kinds.includes(k)} onChange={(e) => setF({ ...f, kinds: toggle(f.kinds, k, e.target.checked) })} />{label(STAFF_KIND, k)}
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
            <Field label="Department">
              <NativeSelect value={f.department} onChange={(e) => setF({ ...f, department: e.target.value })}>
                <option value="">Choose…</option>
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
            {hurt ? <PersonField label={personLabel(f.kinds)} value={person} onChange={setPerson} /> : null}
            <div className="grid justify-items-start gap-2">
              <Button variant="primary" disabled={!ok} loading={send.isPending} onClick={() => send.mutate(undefined)}>Send</Button>
              {sentToday >= MOST_A_DAY ? <p className="text-[13px] text-muted">You have sent {MOST_A_DAY} reports today. Speak to the HSE office directly.</p> : null}
            </div>
          </div>
        )}
      </Card>
      <DepartmentReviews />
      <Section title="My reports">
        <MiniTable rows={mine.data} empty={mine.isLoading ? "Loading…" : "You have not sent a report yet."} cols={[
          { h: "Number", c: (r) => <span className="font-mono">{r.incidentNo}</span> },
          { h: "Date", sort: (r) => r.occurredAt, c: (r) => date(r.occurredAt) },
          { h: "What", c: (r) => (r.kinds?.length ? r.kinds : [r.kind]).map((k) => label(STAFF_KIND, k)).join(", ") },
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

function kindsText(i: IncidentView): string {
  return (i.kinds?.length ? i.kinds : [i.kind]).map((k) => label(INCIDENT_KIND, k)).join(", ");
}

function DepartmentReviews() {
  const list = useApi<IncidentView[]>(`${PATH}/reviews`);
  const [openId, setOpenId] = React.useState<string | null>(null);
  if (!list.data?.length) return null;
  return (
    <Section title="Reports for your department to review" className="mb-8">
      <MiniTable rows={list.data} pageSize={10} cols={[
        { h: "Number", c: (r) => <button type="button" className="font-mono text-accent hover:underline" onClick={() => setOpenId(r.id)}>{r.incidentNo}</button> },
        { h: "Date", sort: (r) => r.occurredAt, c: (r) => date(r.occurredAt) },
        { h: "What", c: (r) => kindsText(r) },
        { h: "Where", c: (r) => <span>{r.area}<span className="block text-[11.5px] text-faint">{label(DEPARTMENT, r.department)}</span></span> },
        { h: "Your review", c: (r) => r.headReviewAt ? <Badge tone="good">Submitted</Badge> : <Badge tone="warn">To review</Badge> },
      ]} />
      <ReviewSheet id={openId} onClose={() => setOpenId(null)} />
    </Section>
  );
}

function ReviewSheet({ id, onClose }: { id: string | null; onClose: () => void }) {
  const q = useApi<{ incident: IncidentView; comments: IncidentComment[] }>(id ? `${PATH}/reviews/${id}` : null);
  const i = q.data?.incident;
  const [comment, setComment] = React.useState("");
  const [note, setNote] = React.useState("");
  React.useEffect(() => { setComment(""); setNote(""); }, [id]);
  const add = useAction(() => api<IncidentComment>(`${PATH}/reviews/${id}/comments`, { body: { body: comment.trim() } }),
    { success: "Comment added", invalidate: [PATH], onSuccess: () => setComment("") });
  const submit = useAction(() => api<IncidentView>(`${PATH}/reviews/${id}/submit`, { body: { body: note.trim() } }),
    { success: "Review submitted", invalidate: [PATH], onSuccess: () => setNote("") });
  return (
    <Sheet open={!!id} onOpenChange={(o) => !o && onClose()} title={i ? `${i.incidentNo}: ${kindsText(i)}` : "Report"}
      subtitle={i ? <Badge tone={INCIDENT_STATUS[i.status][1]}>{INCIDENT_STATUS[i.status][0]}</Badge> : undefined}>
      {!i ? <p className="text-[13px] text-muted">{q.isLoading ? "Loading…" : "Not found."}</p> : (
        <div className="grid gap-6">
          <Facts cols={2} items={[
            ["When", dateTime(i.occurredAt)], ["Where", i.area], ["Department", label(DEPARTMENT, i.department)],
            ["Reported by", i.reportedName ?? "—"], ["Person", i.personName ? `${i.personName} (${label(PERSON_TYPE, i.personType)})` : "—"],
            ["Danger now", i.dangerNow ? "Yes" : "No"],
          ]} />
          <div className="grid gap-3">
            <div className="grid gap-0.5"><p className="text-[12px] text-muted">What happened</p><p className="whitespace-pre-line break-words text-[14px] text-ink">{i.description}</p></div>
            {i.immediateAction ? <div className="grid gap-0.5"><p className="text-[12px] text-muted">What was done straight away</p><p className="whitespace-pre-line break-words text-[14px] text-ink">{i.immediateAction}</p></div> : null}
          </div>
          <Section title="Comments">
            {q.data?.comments.length ? (
              <ol className="grid gap-3">
                {q.data.comments.map((c) => (
                  <li key={c.id} className="grid gap-0.5 border-l-2 border-border pl-3">
                    <p className="text-[12px] text-muted">{c.authorName} · {c.authorRole} · {dateTime(c.createdAt)}</p>
                    <p className="whitespace-pre-line break-words text-[14px] text-ink">{c.body}</p>
                  </li>
                ))}
              </ol>
            ) : <p className="text-[13px] text-muted">No comments yet.</p>}
            <Textarea rows={2} value={comment} maxLength={2000} aria-label="Add a comment" placeholder="A comment for the HSE team" onChange={(e) => setComment(e.target.value)} />
            <div><Button size="sm" disabled={comment.trim().length < 2} loading={add.isPending} onClick={() => add.mutate(undefined)}>Add comment</Button></div>
          </Section>
          <Section title="Your review">
            {i.headReviewAt ? (
              <div className="grid gap-0.5">
                <p className="text-[12px] text-muted">{i.headReviewName}, {dateTime(i.headReviewAt)}</p>
                <p className="whitespace-pre-line break-words text-[14px] text-ink">{i.headReviewNote}</p>
              </div>
            ) : (
              <>
                <Textarea rows={3} value={note} maxLength={2000} aria-label="Your review" placeholder="What you found and what your department will do" onChange={(e) => setNote(e.target.value)} />
                <p className="text-[12.5px] text-muted">The HSE team goes ahead at the same time; your review is kept with the report.</p>
                <div><Button variant="primary" size="sm" disabled={note.trim().length < 2} loading={submit.isPending} onClick={() => submit.mutate(undefined)}>Submit review</Button></div>
              </>
            )}
          </Section>
        </div>
      )}
    </Sheet>
  );
}
