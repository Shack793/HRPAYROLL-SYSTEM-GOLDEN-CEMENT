"use client";

import { Button, cn, Dialog, Field, Input, Textarea, toast } from "@pms/ui";
import { Check, Copy, Crown, KeyRound, LogOut, PauseCircle, Trash2, UserPlus } from "lucide-react";
import * as React from "react";
import { PasswordField, passwordOk } from "@/components/portal/password-field";
import { api, useAction } from "@/lib/api";
import { ACCESS, firstName, LEVELS, type Access, type Person, type Team } from "./model";

const TEAM = "/api/v1/portal/team";

export type Kind = "password" | "suspend" | "resume" | "delete" | "rename" | "promote" | "signout" | "invite";
type Ask = (kind: Kind, people?: Person[]) => void;
type Ctx = { ask: Ask; setAccess: (people: Person[], access: Access) => void; busy: boolean };

const TeamActionsContext = React.createContext<Ctx | null>(null);
export function useTeamActions() {
  const ctx = React.useContext(TeamActionsContext);
  if (!ctx) throw new Error("useTeamActions outside TeamActionsProvider");
  return ctx;
}

type Added = { email: string; invitationSent: boolean; temporaryPassword: string | null; passwordSet?: boolean };
/** What the owner hands over once: who, where to sign in and the password they set. Never fetched again. */
type Handover = { name: string; email: string; password: string; reset: boolean };
type Outcome = { done: Person[]; failed: { person: Person; why: string }[] };

/** Runs one change for each person in turn; one refusal (the main owner, say) doesn't stop the rest. */
async function each(people: Person[], fn: (p: Person) => Promise<unknown>): Promise<Outcome> {
  const out: Outcome = { done: [], failed: [] };
  for (const p of people) {
    try { await fn(p); out.done.push(p); } catch (e) {
      const err = e as { problem?: { detail?: string }; message?: string };
      out.failed.push({ person: p, why: err.problem?.detail ?? err.message ?? "Not done" });
    }
  }
  return out;
}

const who = (people: Person[]) => people.length === 1 ? people[0].name : `${people.length} people`;

function report(o: Outcome, verb: string, undo?: () => void) {
  if (o.done.length) {
    toast.success(`${who(o.done)} ${o.done.length === 1 ? "is" : "are"} ${verb}`, undo ? { action: { label: "Undo", onClick: undo }, duration: 8000 } : undefined);
  }
  if (o.failed.length) {
    toast.error(`${o.failed.length} not changed`, { description: o.failed.map((f) => `${firstName(f.person.name)}: ${f.why}`).join(" "), duration: 10_000 });
  }
}

/**
 * Every change an owner makes to their team, behind one set of dialogs, so a card, the person's drawer and the
 * bulk bar ask the same questions and give the same answers.
 */
export function TeamActionsProvider({ team, children }: { team: Team | undefined; children: React.ReactNode }) {
  const [pending, setPending] = React.useState<{ kind: Kind; people: Person[] } | null>(null);
  const [handover, setHandover] = React.useState<Handover | null>(null);
  const [legacy, setLegacy] = React.useState<Added | null>(null);
  const close = () => setPending(null);

  const access = useAction(async (a: { people: Person[]; access: Access; quiet?: boolean }) =>
    ({ o: await each(a.people, (p) => api(`${TEAM}/${p.user_id}/access`, { method: "PUT", body: { access: a.access } })), a }), {
    invalidate: [TEAM],
    onSuccess: ({ o, a }) => {
      close();
      if (a.quiet) return;
      // Undo puts each person back where they were.
      const before = new Map(a.people.map((p) => [p.user_id, p.access]));
      report(o, `now ${a.access === "OWNER" ? "an owner" : ACCESS[a.access].label.toLowerCase()}`, () => {
        for (const p of o.done) access.mutate({ people: [p], access: before.get(p.user_id)!, quiet: true });
      });
    },
  });
  const suspend = useAction(async (a: { people: Person[]; reason: string }) => each(a.people, (p) => api(`${TEAM}/${p.user_id}/suspend`, { body: { reason: a.reason } })), {
    invalidate: [TEAM], onSuccess: (o) => { close(); report(o, "suspended and signed out", () => resume.mutate(o.done)); },
  });
  const resume = useAction(async (people: Person[]) => each(people, (p) => api(`${TEAM}/${p.user_id}/resume`, { body: {} })), {
    invalidate: [TEAM], onSuccess: (o) => { close(); report(o, "back: they can sign in again"); },
  });
  const signOut = useAction(async (people: Person[]) => each(people, (p) => api(`${TEAM}/${p.user_id}/sign-out`, { body: {} })), {
    invalidate: [TEAM], onSuccess: (o) => { close(); report(o, "signed out on every device"); },
  });

  const ask: Ask = (kind, people = []) => {
    if (kind === "resume") { resume.mutate(people); return; }
    setPending({ kind, people });
  };
  const setAccess = (people: Person[], to: Access) => {
    const moving = people.filter((p) => p.access !== to);
    if (!moving.length) return;
    if (to === "OWNER") setPending({ kind: "promote", people: moving });
    else access.mutate({ people: moving, access: to });
  };
  const busy = access.isPending || suspend.isPending || resume.isPending || signOut.isPending;
  const k = pending?.kind;
  const people = pending?.people ?? [];

  return (
    <TeamActionsContext.Provider value={{ ask, setAccess, busy }}>
      {children}
      <InviteDialog open={k === "invite"} onClose={close} full={!!team?.seats && team.seats.used >= team.seats.limit}
        onDone={(r, h) => { close(); if (r.passwordSet) setHandover(h); else setLegacy(r); }} />
      <SetPasswordDialog person={k === "password" ? people[0] : null} onClose={close} onDone={(h) => { close(); setHandover(h); }} />
      <SuspendDialog people={k === "suspend" ? people : []} onClose={close} busy={suspend.isPending} onConfirm={(reason) => suspend.mutate({ people, reason })} />
      <DeleteDialog person={k === "delete" ? people[0] : null} onClose={close} onSuspendInstead={(p) => setPending({ kind: "suspend", people: [p] })} />
      <RenameDialog person={k === "rename" ? people[0] : null} onClose={close} />
      <Dialog open={k === "promote"} onOpenChange={(o) => !o && close()} title={`Make ${who(people)} ${people.length === 1 ? "an owner" : "owners"}?`}
        description="Owners run the account with you."
        footer={<><Button variant="ghost" onClick={close}>Back</Button>
          <Button variant="primary" loading={access.isPending} onClick={() => access.mutate({ people, access: "OWNER" })}><Crown />Make owner</Button></>}>
        <ul className="grid gap-2 text-[13.5px] text-fg">
          {["Add people, set their passwords, suspend and delete them", "Place orders and arrange trucks, like a retailer", "Tell us about payments and record expenses, like accounts"].map((t) => (
            <li key={t} className="flex gap-2"><Check className="mt-0.5 size-4 shrink-0 text-good" />{t}</li>
          ))}
        </ul>
        <p className="mt-3 rounded-lg bg-surface-2 px-3 py-2 text-[12.5px] text-muted">
          {team?.mainOwner ? "You stay the main owner: other owners can't suspend, delete or change you." : "The main owner stays out of every other owner's reach."}
        </p>
      </Dialog>
      <Dialog open={k === "signout"} onOpenChange={(o) => !o && close()} title={`Sign ${who(people)} out everywhere?`}
        description="Every phone and computer they're signed in on is signed out now. They can sign straight back in with their password: to stop that, suspend them."
        footer={<><Button variant="ghost" onClick={close}>Back</Button><Button variant="primary" loading={signOut.isPending} onClick={() => signOut.mutate(people)}><LogOut />Sign out</Button></>}>
        <p className="text-[13px] text-muted">Use this for a lost phone or a shared computer.</p>
      </Dialog>
      <HandoverDialog handover={handover} onClose={() => setHandover(null)} />
      <Dialog open={!!legacy} onOpenChange={(o) => !o && setLegacy(null)} title="Added" footer={<Button variant="primary" onClick={() => setLegacy(null)}>Done</Button>}>
        {legacy?.invitationSent ? (
          <p className="text-[13.5px] text-fg">We've emailed <span className="font-medium">{legacy.email}</span> a link to choose a password. The link works for 3 days.</p>
        ) : (
          <div className="grid gap-3 text-[13.5px]">
            <p>Give <span className="font-medium">{legacy?.email}</span> this temporary password; they choose their own when they first sign in.</p>
            <p className="flex items-center gap-2 rounded-lg bg-surface-3 px-3 py-2 font-mono text-[15px]"><KeyRound className="size-4 text-faint" />{legacy?.temporaryPassword}</p>
          </div>
        )}
      </Dialog>
    </TeamActionsContext.Provider>
  );
}

/* ------------------------------------------------------------------ the dialogs */

function InviteDialog({ open, full, onClose, onDone }: { open: boolean; full: boolean; onClose: () => void; onDone: (r: Added, h: Handover) => void }) {
  const blank = { firstName: "", lastName: "", email: "", access: "BUYER" as Access, password: "" };
  const [f, setF] = React.useState(blank);
  // eslint-disable-next-line react-hooks/exhaustive-deps
  React.useEffect(() => { if (open) setF(blank); }, [open]);
  const save = useAction(() => api<Added>(TEAM, { body: f }), {
    invalidate: [TEAM],
    onSuccess: (r) => onDone(r, { name: `${f.firstName.trim()} ${f.lastName.trim()}`, email: r.email, password: f.password, reset: false }),
  });
  const ready = !full && !!f.firstName.trim() && !!f.lastName.trim() && f.email.includes("@") && passwordOk(f.password, f.email);
  const submit = () => { if (ready && !save.isPending) save.mutate(undefined); };
  return (
    <Dialog open={open} onOpenChange={(o) => !o && onClose()} title="Add someone from your business"
      description="Set the password they'll sign in with. They choose their own the first time they sign in."
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" disabled={!ready} loading={save.isPending} onClick={submit}><UserPlus />Add</Button></>}>
      {full ? <p className="mb-3 rounded-lg bg-warn-soft px-3 py-2 text-[12.5px] text-warn">Your team is full. Delete someone to make room.</p> : null}
      <form className="grid gap-3 sm:grid-cols-2" autoComplete="off" onSubmit={(e) => { e.preventDefault(); submit(); }}>
        <Field label="First name"><Input autoFocus autoComplete="off" value={f.firstName} onChange={(e) => setF({ ...f, firstName: e.target.value })} /></Field>
        <Field label="Last name"><Input autoComplete="off" value={f.lastName} onChange={(e) => setF({ ...f, lastName: e.target.value })} /></Field>
        <Field label="Email" className="sm:col-span-2" hint="They sign in with this address."><Input type="email" autoComplete="off" value={f.email} onChange={(e) => setF({ ...f, email: e.target.value })} /></Field>
        <div className="sm:col-span-2"><PasswordField value={f.password} onChange={(password) => setF({ ...f, password })} email={f.email} /></div>
        <fieldset className="grid gap-1.5 sm:col-span-2">
          <legend className="mb-1.5 text-[13px] font-medium text-fg">What they may do</legend>
          <div className="grid gap-2 sm:grid-cols-2">
            {LEVELS.map((a) => {
              const m = ACCESS[a];
              const on = f.access === a;
              return (
                <label key={a} className={cn("flex cursor-pointer gap-2.5 rounded-xl border p-2.5 transition-colors", on ? "border-accent bg-accent-soft/60" : "border-border hover:border-border-strong")}>
                  <input type="radio" name="access" value={a} checked={on} onChange={() => setF({ ...f, access: a })} className="sr-only" />
                  <m.icon className={cn("mt-0.5 size-4 shrink-0", on ? "text-accent" : "text-faint")} />
                  <span className="min-w-0"><span className="block text-[13px] font-semibold text-fg">{m.label}</span><span className="block text-[12px] leading-snug text-muted">{m.what}</span></span>
                </label>
              );
            })}
          </div>
        </fieldset>
        <button type="submit" hidden aria-hidden tabIndex={-1} />
      </form>
    </Dialog>
  );
}

/** While email isn't available for "forgot password", the owner gives a team member a new one. */
function SetPasswordDialog({ person, onClose, onDone }: { person: Person | null; onClose: () => void; onDone: (h: Handover) => void }) {
  const [password, setPassword] = React.useState("");
  React.useEffect(() => { if (person) setPassword(""); }, [person]);
  const save = useAction(() => api(`${TEAM}/${person?.user_id}/password`, { body: { password } }), {
    invalidate: [TEAM], onSuccess: () => person && onDone({ name: person.name, email: person.email, password, reset: true }),
  });
  const ready = !!person && passwordOk(password, person.email);
  const submit = () => { if (ready && !save.isPending) save.mutate(undefined); };
  return (
    <Dialog open={!!person} onOpenChange={(o) => !o && onClose()} title={`New password for ${person?.name ?? ""}`}
      description={`${firstName(person?.name ?? "")} signs in with this next time, then chooses their own. They're signed out everywhere now.`}
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" disabled={!ready} loading={save.isPending} onClick={submit}><KeyRound />Set password</Button></>}>
      <form autoComplete="off" onSubmit={(e) => { e.preventDefault(); submit(); }}>
        <PasswordField value={password} onChange={setPassword} email={person?.email ?? ""} label="New password" />
        <button type="submit" hidden aria-hidden tabIndex={-1} />
      </form>
    </Dialog>
  );
}

const REASONS = ["On leave", "Left the business", "Lost their phone", "Under review"];

function SuspendDialog({ people, busy, onClose, onConfirm }: { people: Person[]; busy: boolean; onClose: () => void; onConfirm: (reason: string) => void }) {
  const [reason, setReason] = React.useState("");
  const open = people.length > 0;
  React.useEffect(() => { if (open) setReason(""); }, [open]);
  return (
    <Dialog open={open} onOpenChange={(o) => !o && onClose()} title={`Suspend ${who(people)}?`}
      description="They stay on your team but can't sign in until you resume them. They're signed out now."
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="danger" loading={busy} onClick={() => onConfirm(reason.trim())}><PauseCircle />Suspend</Button></>}>
      <Field label="Why? (optional)" hint="Only owners see this.">
        <Textarea value={reason} maxLength={300} onChange={(e) => setReason(e.target.value)} placeholder="Say why, so the other owners know" className="min-h-16" />
      </Field>
      <div className="mt-2 flex flex-wrap gap-1.5">
        {REASONS.map((r) => (
          <button key={r} type="button" onClick={() => setReason(r)}
            className={cn("rounded-full border px-2.5 py-1 text-[12px] transition-colors", reason === r ? "border-accent bg-accent-soft text-accent-ink" : "border-border text-muted hover:border-border-strong hover:text-fg")}>{r}</button>
        ))}
      </div>
    </Dialog>
  );
}

function DeleteDialog({ person, onClose, onSuspendInstead }: { person: Person | null; onClose: () => void; onSuspendInstead: (p: Person) => void }) {
  const [typed, setTyped] = React.useState("");
  React.useEffect(() => { if (person) setTyped(""); }, [person]);
  const del = useAction(() => api(`${TEAM}/${person?.user_id}/delete`, { body: { confirm: typed.trim() } }), {
    invalidate: [TEAM], success: () => `${person?.name} deleted`, onSuccess: onClose,
  });
  const match = !!person && typed.trim().toLowerCase() === person.email.toLowerCase();
  return (
    <Dialog open={!!person} onOpenChange={(o) => !o && onClose()} title={`Delete ${person?.name ?? ""}?`}
      description="Their sign-in is removed for good."
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="danger" disabled={!match} loading={del.isPending} onClick={() => del.mutate(undefined)}><Trash2 />Delete for good</Button></>}>
      <ul className="mb-4 grid gap-1.5 text-[13px] text-muted">
        <li>• They can't sign in again, and their place on your team is freed.</li>
        <li>• Orders and payment notices they made keep their name.</li>
        <li>• To have them back later, add them again.</li>
      </ul>
      {person && person.status !== "SUSPENDED" ? (
        <p className="mb-4 rounded-lg bg-surface-2 px-3 py-2 text-[12.5px] text-muted">
          Might they come back? <button type="button" className="font-semibold text-accent hover:underline" onClick={() => onSuspendInstead(person)}>Suspend them instead</button>.
        </p>
      ) : null}
      <Field label={<>Type <span className="font-mono text-[12.5px]">{person?.email}</span> to confirm</>}>
        <Input value={typed} onChange={(e) => setTyped(e.target.value)} autoComplete="off" autoCapitalize="off" spellCheck={false} aria-invalid={!!typed && !match} />
      </Field>
    </Dialog>
  );
}

function RenameDialog({ person, onClose }: { person: Person | null; onClose: () => void }) {
  const [f, setF] = React.useState({ firstName: "", lastName: "" });
  React.useEffect(() => {
    if (!person) return;
    const [first, ...rest] = person.name.trim().split(/\s+/);
    setF({ firstName: first ?? "", lastName: rest.join(" ") });
  }, [person]);
  const save = useAction(() => api(`${TEAM}/${person?.user_id}/name`, { method: "PUT", body: f }), { invalidate: [TEAM], success: "Name changed", onSuccess: onClose });
  const ready = !!f.firstName.trim() && !!f.lastName.trim() && `${f.firstName.trim()} ${f.lastName.trim()}` !== person?.name;
  return (
    <Dialog open={!!person} onOpenChange={(o) => !o && onClose()} title="Change name" description="How they appear on orders, payment notices and this page."
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" disabled={!ready} loading={save.isPending} onClick={() => save.mutate(undefined)}>Save</Button></>}>
      <form className="grid gap-3 sm:grid-cols-2" onSubmit={(e) => { e.preventDefault(); if (ready) save.mutate(undefined); }}>
        <Field label="First name"><Input autoFocus maxLength={60} value={f.firstName} onChange={(e) => setF({ ...f, firstName: e.target.value })} /></Field>
        <Field label="Last name"><Input maxLength={60} value={f.lastName} onChange={(e) => setF({ ...f, lastName: e.target.value })} /></Field>
        <button type="submit" hidden aria-hidden tabIndex={-1} />
      </form>
    </Dialog>
  );
}

/** Shown once after adding someone or setting their password: the details to hand over, with one copy for WhatsApp or SMS. */
function HandoverDialog({ handover, onClose }: { handover: Handover | null; onClose: () => void }) {
  const [origin, setOrigin] = React.useState("");
  React.useEffect(() => setOrigin(window.location.origin), []);
  if (!handover) return null;
  const first = firstName(handover.name);
  const message = `Hello ${first}, you can now sign in to the Golden Cement distributor portal.\n\nAddress: ${origin}/\nEmail: ${handover.email}\nPassword: ${handover.password}\n\nYou'll be asked to choose your own password the first time you sign in.`;
  const copy = (text: string, what: string) => navigator.clipboard?.writeText(text).then(() => toast.success(`${what} copied`), () => toast.error("Couldn't copy; select the text instead"));
  return (
    <Dialog open onOpenChange={(o) => !o && onClose()} title={handover.reset ? "Password changed" : `${first} can sign in now`}
      description="Give them these details in person, by phone or on WhatsApp. This is the only time the password is shown."
      footer={<><Button variant="ghost" onClick={onClose}>Done</Button><Button variant="primary" onClick={() => copy(message, "Sign-in details")}><Copy />Copy sign-in details</Button></>}>
      <dl className="grid gap-px overflow-hidden rounded-xl border border-border bg-border text-[13.5px]">
        {[["Sign in at", `${origin}/`], ["Email", handover.email], ["Password", handover.password]].map(([k, v]) => (
          <div key={k} className="flex items-center justify-between gap-3 bg-surface px-4 py-2.5">
            <dt className="shrink-0 text-[12.5px] text-muted">{k}</dt>
            <dd className="flex min-w-0 items-center gap-1">
              <span className={k === "Password" ? "truncate font-mono text-[15px] font-semibold tracking-wide text-ink" : "truncate font-medium text-fg"}>{v}</span>
              <Button size="icon-sm" variant="ghost" aria-label={`Copy ${k.toLowerCase()}`} onClick={() => copy(v, k === "Sign in at" ? "Address" : k)}><Copy /></Button>
            </dd>
          </div>
        ))}
      </dl>
      <p className="mt-3 flex items-start gap-2 text-[12.5px] text-muted"><KeyRound className="mt-0.5 size-3.5 shrink-0 text-faint" />
        The first time they sign in, they choose a password only they know.</p>
    </Dialog>
  );
}

/** Pick a level for one or more people: a menu of the four, each with what it allows. */
export function AccessChoices({ value, onPick, className }: { value?: Access; onPick: (a: Access) => void; className?: string }) {
  return (
    <div className={cn("grid gap-1.5", className)} role="radiogroup" aria-label="What they may do">
      {LEVELS.map((a) => {
        const m = ACCESS[a];
        const on = value === a;
        return (
          <button key={a} type="button" role="radio" aria-checked={on} onClick={() => onPick(a)}
            className={cn("flex items-start gap-2.5 rounded-xl border p-2.5 text-left transition-colors", on ? "border-accent bg-accent-soft/60" : "border-border hover:border-border-strong hover:bg-surface-2")}>
            <m.icon className={cn("mt-0.5 size-4 shrink-0", on ? "text-accent" : "text-faint")} />
            <span className="min-w-0 flex-1"><span className="block text-[13px] font-semibold text-fg">{m.label}</span><span className="block text-[12px] leading-snug text-muted">{m.what}</span></span>
            {on ? <Check className="mt-0.5 size-4 text-accent" /> : null}
          </button>
        );
      })}
    </div>
  );
}

