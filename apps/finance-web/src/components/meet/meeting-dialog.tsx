"use client";

import * as React from "react";
import {
  CalendarX2, Check, CircleHelp, Copy, Crown, FileText, Link2, Lock, LockOpen, PenLine, UserPlus, Users, Video, X,
} from "lucide-react";
import { Button, Dialog, DialogClose, DialogDescription, DialogTitle, Skeleton, toast } from "@pms/ui";
import { api, useAction, useApi } from "@/lib/api";
import {
  clockTime, dayLabel, endsAt, faceTone, initialsOf, joinable, MEET, meetingState, minutesLabel, roomHref, type MeetingDetail, type Person,
} from "@/lib/meet";
import { PeoplePicker } from "./people-picker";

const RESPONSE: Record<string, { label: string; icon: React.ElementType }> = {
  ACCEPTED: { label: "Coming", icon: Check },
  PENDING: { label: "Not answered", icon: CircleHelp },
  DECLINED: { label: "Can't come", icon: X },
};

/** One meeting: when, agenda, who is coming, the link. The host can invite, lock, edit or cancel from here. */
export function MeetingDialog({ code, onOpenChange, onEdit }: {
  code: string | null; onOpenChange: (open: boolean) => void; onEdit: (detail: MeetingDetail) => void;
}) {
  const q = useApi<MeetingDetail>(code ? `${MEET}/meetings/${code}` : null, undefined, { refetchInterval: 20_000 });
  const d = q.data;
  const [inviting, setInviting] = React.useState(false);
  const [people, setPeople] = React.useState<Person[]>([]);
  React.useEffect(() => { setInviting(false); setPeople([]); }, [code]);

  const respond = useAction((response: "ACCEPTED" | "DECLINED") => api(`${MEET}/meetings/${code}/respond`, { body: { response } }), {
    success: (_, r) => (r === "ACCEPTED" ? "You're down as coming" : "You've said you can't come"), invalidate: [MEET],
  });
  const invite = useAction(() => api<MeetingDetail>(`${MEET}/meetings/${code}/invite`, { body: { invitees: people.map((p) => p.id) } }), {
    success: () => `${people.length} invited`, invalidate: [MEET], onSuccess: () => { setPeople([]); setInviting(false); },
  });
  const lock = useAction((locked: boolean) => api(`${MEET}/meetings/${code}`, { method: "PATCH", body: { locked } }), {
    success: (_, l) => (l ? "Only invited people can join now" : "Anyone with the link can join"), invalidate: [MEET],
  });
  const cancel = useAction(() => api(`${MEET}/meetings/${code}/cancel`, { method: "POST" }), {
    success: "Meeting cancelled. Everyone invited has been told.", invalidate: [MEET], onSuccess: () => onOpenChange(false),
  });

  const copy = async (text: string, what: string) => {
    try { await navigator.clipboard.writeText(text); toast.success(`${what} copied`); } catch { toast.error(`Couldn't copy the ${what.toLowerCase()}`); }
  };

  const m = d?.meeting;
  const state = m ? meetingState(m) : null;
  const over = m ? m.status === "ENDED" || m.status === "CANCELLED" : false;
  const guest = m?.myRole === "GUEST";
  const coming = d ? d.attendees.filter((a) => a.response === "ACCEPTED").length : 0;

  return (
    <Dialog bare open={!!code} onOpenChange={onOpenChange} className="order-modal emeet-modal" title={m?.title ?? "Meeting"}>
      <header className="order-review-hero emeet-modal-hero">
        <DialogClose className="order-modal-close" aria-label="Close"><X /></DialogClose>
        <p className="order-review-eyebrow">
          <Video />eMeet
          {state ? <span className="emeet-state ml-2" data-tone={state.tone}>{state.tone === "live" ? <i /> : null}{state.label}</span> : null}
        </p>
        <DialogTitle className="order-review-title truncate pr-10">{m ? m.title : <Skeleton className="h-6 w-56" />}</DialogTitle>
        <DialogDescription className="order-review-sub">{m ? `Hosted by ${m.hostName}` : " "}</DialogDescription>
        <dl className="order-review-figures emeet-figures">
          <div className="is-total"><dt>{dayLabel(m?.startsAt ?? new Date())}</dt><dd>{m ? `${clockTime(m.startsAt)} – ${clockTime(endsAt(m))}` : "…"}</dd></div>
          <div><dt>Length</dt><dd>{m ? minutesLabel(m.durationMinutes) : "…"}</dd></div>
          <div><dt>Coming</dt><dd className="tabular">{d ? `${coming} of ${d.attendees.length}` : "…"}</dd></div>
          <div><dt>Code</dt><dd className="font-mono text-[13px]">{m?.code ?? "…"}</dd></div>
        </dl>
      </header>

      <div className="order-review-scroll emeet-modal-scroll scrollbar-thin">
        {guest && !over && d ? (
          <section className="emeet-rsvp" style={{ "--i": 0 } as React.CSSProperties}>
            <span>{m?.myResponse === "PENDING" ? `${m.hostName} invited you. Can you come?` : m?.myResponse === "ACCEPTED" ? "You're coming." : "You said you can't come."}</span>
            <div className="flex gap-2">
              <Button size="sm" variant={m?.myResponse === "ACCEPTED" ? "primary" : "secondary"} onClick={() => respond.mutate("ACCEPTED")}
                loading={respond.isPending && respond.variables === "ACCEPTED"}><Check />Yes</Button>
              <Button size="sm" variant={m?.myResponse === "DECLINED" ? "danger" : "secondary"} onClick={() => respond.mutate("DECLINED")}
                loading={respond.isPending && respond.variables === "DECLINED"}><X />No</Button>
            </div>
          </section>
        ) : null}

        {m?.agenda ? (
          <section className="order-review-section emeet-section" style={{ "--i": 1 } as React.CSSProperties}>
            <div className="order-review-section-head"><span className="order-review-section-icon"><FileText /></span><h3>Agenda</h3></div>
            <p className="emeet-agenda">{m.agenda}</p>
          </section>
        ) : null}

        <section className="order-review-section emeet-section emeet-section-people" style={{ "--i": 2 } as React.CSSProperties}>
          <div className="order-review-section-head">
            <span className="order-review-section-icon"><Users /></span>
            <h3>People</h3>
            {d && !over && (d.canManage || !m?.locked) && !inviting ? (
              <Button size="sm" variant="ghost" className="ml-auto" onClick={() => setInviting(true)}><UserPlus />Invite</Button>
            ) : null}
          </div>
          {inviting && d ? (
            <div className="emeet-invite-row">
              <PeoplePicker value={people} onChange={setPeople} exclude={d.attendees.map((a) => a.userId)} autoFocus />
              <div className="flex justify-end gap-2">
                <Button size="sm" variant="ghost" onClick={() => { setInviting(false); setPeople([]); }}>Cancel</Button>
                <Button size="sm" variant="primary" disabled={!people.length} loading={invite.isPending} onClick={() => invite.mutate(undefined)}>
                  Send {people.length ? people.length : ""} invitation{people.length === 1 ? "" : "s"}
                </Button>
              </div>
            </div>
          ) : null}
          <ul className="emeet-people">
            {d ? d.attendees.map((a) => {
              const r = RESPONSE[a.response];
              return (
                <li key={a.userId}>
                  <span className="emeet-face" data-tone={faceTone(a.userId)} data-live={a.inRoom || undefined} aria-hidden>{initialsOf(a.name)}</span>
                  <span className="min-w-0 flex-1">
                    <strong className="flex items-center gap-1.5 truncate">{a.name}{a.role === "HOST" ? <Crown className="emeet-crown" aria-label="Host" /> : null}</strong>
                    <small className="block truncate">{a.detail || "Staff"}{a.cameWithLink ? " · joined with the link" : ""}</small>
                  </span>
                  {a.inRoom ? <span className="emeet-pill" data-tone="live"><i />In the room</span>
                    : a.role === "HOST" ? <span className="emeet-pill" data-tone="host">Host</span>
                    : <span className="emeet-pill" data-tone={a.response.toLowerCase()}><r.icon />{r.label}</span>}
                </li>
              );
            }) : Array.from({ length: 3 }, (_, i) => <li key={i}><Skeleton className="h-9 w-full" /></li>)}
          </ul>
        </section>

        {d ? (
          <section className="order-review-section emeet-section" style={{ "--i": 3 } as React.CSSProperties}>
            <div className="order-review-section-head"><span className="order-review-section-icon"><Link2 /></span><h3>Link</h3></div>
            <div className="emeet-link">
              <span className="truncate">{d.link}</span>
              <Button size="sm" variant="secondary" onClick={() => void copy(d.link, "Link")}><Copy />Copy link</Button>
            </div>
            {d.canManage && !over ? (
              <label className="emeet-toggle mt-3">
                <span className="order-review-section-icon">{m?.locked ? <Lock /> : <LockOpen />}</span>
                <span className="min-w-0 flex-1">
                  <strong>Invited people only</strong>
                  <small>{m?.locked ? "Colleagues who weren't invited can't join." : "Any colleague with the link can join."}</small>
                </span>
                <input type="checkbox" role="switch" checked={!!m?.locked} disabled={lock.isPending} onChange={(e) => lock.mutate(e.target.checked)} />
                <span className="emeet-switch" aria-hidden />
              </label>
            ) : m?.locked ? <p className="emeet-hint mt-2"><Lock className="inline size-3.5" /> Only invited people can join.</p> : null}
          </section>
        ) : null}
      </div>

      <footer className="order-modal-actions emeet-modal-actions">
        {d?.canManage && m?.status === "SCHEDULED" ? (
          <>
            <Button variant="ghost" className="emeet-danger-ghost" loading={cancel.isPending}
              onClick={() => { if (window.confirm("Cancel this meeting? Everyone invited will be told.")) cancel.mutate(undefined); }}>
              <CalendarX2 />Cancel meeting
            </Button>
            <Button variant="secondary" onClick={() => d && onEdit(d)}><PenLine />Edit</Button>
          </>
        ) : null}
        {d?.canManage && m?.status === "LIVE" ? <Button variant="secondary" onClick={() => d && onEdit(d)}><PenLine />Edit</Button> : null}
        <span className="flex-1" />
        {m && !over ? (
          <Button asChild variant="primary" className={joinable(m) ? "emeet-join-glow" : undefined}>
            <a href={roomHref(m.code)}><Video />{m.status === "LIVE" ? "Join now" : joinable(m) ? "Join" : "Open meeting room"}</a>
          </Button>
        ) : m?.status === "ENDED" && d?.canManage ? (
          <Button asChild variant="secondary"><a href={roomHref(m.code)}><Video />Reopen</a></Button>
        ) : null}
      </footer>
    </Dialog>
  );
}
