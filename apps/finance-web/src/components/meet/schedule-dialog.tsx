"use client";

import * as React from "react";
import { CalendarClock, CalendarPlus, Clock, FileText, Lock, Users, Video, X } from "lucide-react";
import { Button, Dialog, DialogClose, DialogDescription, DialogTitle, Input, Textarea, cn } from "@pms/ui";
import { api, useAction } from "@/lib/api";
import {
  clockTime, dayLabel, fromLocalParts, localParts, MEET, minutesLabel, nextSlot, type MeetingDetail, type Person,
} from "@/lib/meet";
import { PeoplePicker } from "./people-picker";

const LENGTHS = [15, 30, 45, 60, 90, 120];

/** Book a meeting, or change one you host. New invitees get an invitation in their My MailBox and on screen. */
export function ScheduleDialog({ open, onOpenChange, editing, onSaved }: {
  open: boolean; onOpenChange: (open: boolean) => void; editing?: MeetingDetail | null; onSaved?: (detail: MeetingDetail) => void;
}) {
  const start = React.useMemo(() => (editing ? new Date(editing.meeting.startsAt) : nextSlot()), [editing, open]); // eslint-disable-line react-hooks/exhaustive-deps
  const [title, setTitle] = React.useState("");
  const [agenda, setAgenda] = React.useState("");
  const [date, setDate] = React.useState("");
  const [time, setTime] = React.useState("");
  const [minutes, setMinutes] = React.useState(30);
  const [locked, setLocked] = React.useState(false);
  const [people, setPeople] = React.useState<Person[]>([]);
  const [tried, setTried] = React.useState(false);

  React.useEffect(() => {
    if (!open) return;
    const parts = localParts(start);
    setTitle(editing?.meeting.title ?? "");
    setAgenda(editing?.meeting.agenda ?? "");
    setDate(parts.date);
    setTime(parts.time);
    setMinutes(editing?.meeting.durationMinutes ?? 30);
    setLocked(editing?.meeting.locked ?? false);
    setPeople([]);
    setTried(false);
  }, [open, editing, start]);

  const when = fromLocalParts(date, time);
  const live = editing?.meeting.status === "LIVE";
  const past = !!when && !live && when.getTime() < Date.now() - 5 * 60_000;
  const titleMissing = !title.trim();
  const already = editing ? editing.attendees.map((a) => a.userId) : [];
  const invitedCount = (editing ? editing.attendees.filter((a) => a.response !== "DECLINED").length : 1) + people.length;

  const save = useAction(async () => {
    if (editing) {
      const code = editing.meeting.code;
      let detail = await api<MeetingDetail>(`${MEET}/meetings/${code}`, {
        method: "PATCH",
        body: { title: title.trim(), agenda, durationMinutes: minutes, locked, ...(live ? {} : { startsAt: when!.toISOString() }) },
      });
      if (people.length) detail = await api<MeetingDetail>(`${MEET}/meetings/${code}/invite`, { body: { invitees: people.map((p) => p.id) } });
      return detail;
    }
    const detail = await api<MeetingDetail>(`${MEET}/meetings`, {
      body: { title: title.trim(), agenda, startsAt: when!.toISOString(), durationMinutes: minutes, instant: false, invitees: people.map((p) => p.id) },
    });
    if (locked) return api<MeetingDetail>(`${MEET}/meetings/${detail.meeting.code}`, { method: "PATCH", body: { locked: true } });
    return detail;
  }, {
    success: (d) => (editing ? "Meeting updated" : d.attendees.length > 1 ? `Booked. ${d.attendees.length - 1} invited.` : "Meeting booked"),
    invalidate: [MEET],
    onSuccess: (d) => { onOpenChange(false); onSaved?.(d); },
  });

  const submit = (e: React.FormEvent) => {
    e.preventDefault();
    setTried(true);
    if (titleMissing || !when || past) return;
    save.mutate(undefined);
  };

  return (
    <Dialog bare open={open} onOpenChange={onOpenChange} className="order-modal emeet-modal" title={editing ? "Edit meeting" : "Schedule a meeting"}>
      <form onSubmit={submit} className="contents">
        <header className="order-review-hero emeet-modal-hero">
          <DialogClose className="order-modal-close" aria-label="Close"><X /></DialogClose>
          <p className="order-review-eyebrow"><CalendarPlus />{editing ? "Edit meeting" : "New meeting"}</p>
          <DialogTitle className="order-review-title truncate pr-10">{title.trim() || (editing ? editing.meeting.title : "Schedule a meeting")}</DialogTitle>
          <DialogDescription className="order-review-sub">
            {editing ? `Code ${editing.meeting.code}` : "Colleagues you invite get it in their My MailBox."}
          </DialogDescription>
          <dl className="order-review-figures emeet-figures">
            <div className="is-total"><dt>When</dt><dd>{when ? `${dayLabel(when)} · ${clockTime(when)}` : "—"}</dd></div>
            <div><dt>Length</dt><dd>{minutesLabel(minutes)}</dd></div>
            <div><dt>People</dt><dd className="tabular">{invitedCount}</dd></div>
            <div><dt>Access</dt><dd>{locked ? "Invited only" : "Open link"}</dd></div>
          </dl>
        </header>

        <div className="order-review-scroll emeet-modal-scroll scrollbar-thin">
          <section className="order-review-section emeet-section" style={{ "--i": 0 } as React.CSSProperties}>
            <div className="order-review-section-head"><span className="order-review-section-icon"><FileText /></span><h3>Details</h3></div>
            <label className="emeet-label" htmlFor="emeet-meeting-title">Title</label>
            <Input id="emeet-meeting-title" value={title} onChange={(e) => setTitle(e.target.value)} maxLength={120} autoFocus={!editing}
              placeholder="e.g. Month-end close review" aria-invalid={tried && titleMissing} />
            {tried && titleMissing ? <p className="emeet-error">Give the meeting a title.</p> : null}
            <label className="emeet-label mt-3" htmlFor="emeet-agenda">Agenda <span>optional</span></label>
            <Textarea id="emeet-agenda" value={agenda} onChange={(e) => setAgenda(e.target.value)} maxLength={4000} rows={3}
              placeholder={"1. Receivables\n2. Cash position"} />
          </section>

          <section className="order-review-section emeet-section" style={{ "--i": 1 } as React.CSSProperties}>
            <div className="order-review-section-head"><span className="order-review-section-icon"><CalendarClock /></span><h3>When</h3></div>
            <div className="emeet-when">
              <div>
                <label className="emeet-label" htmlFor="emeet-date">Date</label>
                <Input id="emeet-date" type="date" value={date} onChange={(e) => setDate(e.target.value)} disabled={live}
                  min={localParts(new Date()).date} aria-invalid={tried && (past || !when)} />
              </div>
              <div>
                <label className="emeet-label" htmlFor="emeet-time">Start</label>
                <Input id="emeet-time" type="time" step={300} value={time} onChange={(e) => setTime(e.target.value)} disabled={live}
                  aria-invalid={tried && (past || !when)} />
              </div>
            </div>
            {tried && past ? <p className="emeet-error">That time has passed. Choose a time from now on.</p> : null}
            {live ? <p className="emeet-hint">It's going on now, so the start can't move.</p> : null}
            <p className="emeet-label mt-3" id="emeet-length">Length</p>
            <div className="emeet-lengths" role="radiogroup" aria-labelledby="emeet-length">
              {LENGTHS.map((m) => (
                <button key={m} type="button" role="radio" aria-checked={minutes === m} className={cn("emeet-length", minutes === m && "is-on")}
                  onClick={() => setMinutes(m)}><Clock />{minutesLabel(m)}</button>
              ))}
            </div>
            {when ? <p className="emeet-hint">Ends at {clockTime(new Date(when.getTime() + minutes * 60_000))}.</p> : null}
          </section>

          <section className="order-review-section emeet-section emeet-section-people" style={{ "--i": 2 } as React.CSSProperties}>
            <div className="order-review-section-head">
              <span className="order-review-section-icon"><Users /></span>
              <h3>{editing ? "Invite more people" : "People"}</h3>
              {people.length ? <span className="emeet-count">{people.length} new</span> : null}
            </div>
            <PeoplePicker value={people} onChange={setPeople} exclude={already} />
            {editing ? (
              <p className="emeet-hint">{editing.attendees.length - 1} already invited. New people get an invitation as soon as you save.</p>
            ) : (
              <p className="emeet-hint">You can also invite people later, or share the link once it's booked.</p>
            )}
          </section>

          <section className="order-review-section emeet-section" style={{ "--i": 3 } as React.CSSProperties}>
            <label className="emeet-toggle">
              <span className="order-review-section-icon"><Lock /></span>
              <span className="min-w-0 flex-1">
                <strong>Invited people only</strong>
                <small>Off: any colleague with the link can join.</small>
              </span>
              <input type="checkbox" role="switch" checked={locked} onChange={(e) => setLocked(e.target.checked)} />
              <span className="emeet-switch" aria-hidden />
            </label>
          </section>
        </div>

        <footer className="order-modal-actions">
          <DialogClose asChild><Button type="button" variant="ghost">Cancel</Button></DialogClose>
          <Button type="submit" variant="primary" loading={save.isPending}>
            <Video />{editing ? "Save changes" : people.length ? `Book and invite ${people.length}` : "Book meeting"}
          </Button>
        </footer>
      </form>
    </Dialog>
  );
}
