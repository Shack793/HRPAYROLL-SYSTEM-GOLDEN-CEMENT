"use client";

import { Badge, Button, Card, Dialog, EmptyState, Field, Input, NativeSelect, PageHeader, relative, Skeleton, toast } from "@pms/ui";
import { Copy, KeyRound, ShieldCheck, UserPlus, Users } from "lucide-react";
import * as React from "react";
import Link from "next/link";
import { PasswordField, passwordOk } from "@/components/portal/password-field";
import { api, useAction, useApi } from "@/lib/api";

type Person = { user_id: string; name: string; email: string; access: Access; active: boolean; created_at: string };
type Access = "OWNER" | "BUYER" | "ACCOUNTS" | "VIEWER";
type Team = { access: Access | "NONE"; me: string; people: Person[] };
type Added = { email: string; invitationSent: boolean; temporaryPassword: string | null; passwordSet?: boolean };
/** What the owner hands over once: who, where to sign in and the password they set. Never fetched again. */
type Handover = { name: string; email: string; password: string; reset: boolean };

const ACCESS: Record<Access, { label: string; what: string }> = {
  OWNER: { label: "Owner", what: "Everything, including adding and removing people" },
  BUYER: { label: "Retailer", what: "Places and changes orders, adds trucks, reports problems" },
  ACCOUNTS: { label: "Accounts", what: "Sees invoices and statements, tells us about payments" },
  VIEWER: { label: "Viewer", what: "Sees orders and deliveries; changes nothing" },
};

/** The account owner adds people from their business, each with what they may do in the portal. */
export default function PortalTeam() {
  const team = useApi<Team>("/api/v1/portal/team");
  const [invite, setInvite] = React.useState(false);
  const [created, setCreated] = React.useState<Added | null>(null);
  const [handover, setHandover] = React.useState<Handover | null>(null);
  const [resetting, setResetting] = React.useState<Person | null>(null);
  const owner = team.data?.access === "OWNER";
  const change = useAction((a: { id: string; access: Access }) => api(`/api/v1/portal/team/${a.id}/access`, { method: "PUT", body: { access: a.access } }),
    { success: "Access changed", invalidate: ["/api/v1/portal/team"] });
  const toggle = useAction((a: { id: string; active: boolean }) => api(`/api/v1/portal/team/${a.id}/${a.active ? "restore" : "remove"}`, { body: {} }),
    { success: (_o, a) => a.active ? "Access restored" : "Removed: they can no longer sign in", invalidate: ["/api/v1/portal/team"] });

  return (
    <>
      <PageHeader title="Your team" description="Give your people the access they need. Retailers can place orders for this distributor account."
        actions={owner ? <Button variant="primary" onClick={() => setInvite(true)}><UserPlus />Add someone</Button> : null} />
      <div className="mb-4 flex justify-end"><Button asChild><Link href="/portal/team/dashboard">Open team dashboard →</Link></Button></div>
      <Link href="/portal/team/orders" className="mb-6 flex flex-wrap items-center justify-between gap-4 rounded-2xl border border-accent/20 bg-accent-soft p-5 transition hover:border-accent"><div><p className="text-xs font-semibold uppercase tracking-widest text-accent">Shared ordering workspace</p><h2 className="mt-1 text-lg font-semibold text-ink">Team Orders</h2><p className="mt-1 text-sm text-muted">See who placed each order, track progress and manage the next step together.</p></div><span className="text-sm font-semibold text-accent">View team orders →</span></Link>
      <div className="grid items-start gap-6 xl:grid-cols-[minmax(0,1fr)_320px]">
        <Card className="overflow-hidden">
          {!team.data ? <Skeleton className="m-5 h-40" /> : !team.data.people.length ? (
            <EmptyState icon={<Users />} title="Just you so far"
              action={owner ? <Button variant="primary" onClick={() => setInvite(true)}><UserPlus />Add someone</Button> : undefined} />
          ) : (
            <ul className="divide-y divide-border">
              {team.data.people.map((p) => (
                <li key={p.user_id} className="flex flex-wrap items-center gap-4 px-5 py-4">
                  <span className="grid size-10 shrink-0 place-items-center rounded-full bg-accent-soft text-[13px] font-semibold text-accent-ink">
                    {p.name.split(/\s+/).map((x) => x[0]).slice(0, 2).join("").toUpperCase()}
                  </span>
                  <div className="min-w-0 flex-1">
                    <p className="font-medium text-fg">{p.name}{p.user_id === team.data!.me ? <span className="text-faint"> (you)</span> : null}</p>
                    <p className="truncate text-[12.5px] text-muted">{p.email} · added {relative(p.created_at)}</p>
                  </div>
                  {!p.active ? <Badge tone="neutral">Removed</Badge> : null}
                  {owner && p.user_id !== team.data!.me ? (
                    <div className="flex flex-wrap items-center gap-2">
                      {p.active ? (
                        <Button size="sm" variant="ghost" onClick={() => setResetting(p)} aria-label={`Set a new password for ${p.name}`}>
                          <KeyRound />Password
                        </Button>
                      ) : null}
                      <NativeSelect aria-label={`Access for ${p.name}`} className="h-8 w-36 text-[13px]" value={p.access} disabled={!p.active}
                        onChange={(e) => change.mutate({ id: p.user_id, access: e.target.value as Access })}>
                        {(Object.keys(ACCESS) as Access[]).map((a) => <option key={a} value={a}>{ACCESS[a].label}</option>)}
                      </NativeSelect>
                      <Button size="sm" variant="ghost" className={p.active ? "text-bad hover:text-bad" : ""} onClick={() => toggle.mutate({ id: p.user_id, active: !p.active })}>
                        {p.active ? "Remove" : "Restore"}
                      </Button>
                    </div>
                  ) : <Badge tone="accent" dot={false}>{ACCESS[p.access].label}</Badge>}
                </li>
              ))}
            </ul>
          )}
        </Card>
        <Card className="p-5">
          <p className="mb-3 flex items-center gap-2 text-[13px] font-semibold text-ink"><ShieldCheck className="size-4 text-accent" />Who can do what</p>
          <dl className="grid gap-3">
            {(Object.keys(ACCESS) as Access[]).map((a) => (
              <div key={a}><dt className="text-[13px] font-medium text-fg">{ACCESS[a].label}</dt><dd className="text-[12.5px] text-muted">{ACCESS[a].what}</dd></div>
            ))}
          </dl>
        </Card>
      </div>
      <InviteDialog open={invite} onClose={() => setInvite(false)}
        onDone={(r, h) => { setInvite(false); if (r.passwordSet) setHandover(h); else setCreated(r); }} />
      <SetPasswordDialog person={resetting} onClose={() => setResetting(null)} onDone={(h) => { setResetting(null); setHandover(h); }} />
      <HandoverDialog handover={handover} onClose={() => setHandover(null)} />
      <Dialog open={!!created} onOpenChange={(o) => !o && setCreated(null)} title="Added" footer={<Button variant="primary" onClick={() => setCreated(null)}>Done</Button>}>
        {created?.invitationSent ? (
          <p className="text-[13.5px] text-fg">We've emailed <span className="font-medium">{created.email}</span> a link to choose a password. The link works for 3 days.</p>
        ) : (
          <div className="grid gap-3 text-[13.5px]">
            <p>The invitation email could not be sent. Give <span className="font-medium">{created?.email}</span> this temporary password; they choose their own when they first sign in.</p>
            <p className="flex items-center gap-2 rounded-lg bg-surface-3 px-3 py-2 font-mono text-[15px]"><KeyRound className="size-4 text-faint" />{created?.temporaryPassword}</p>
          </div>
        )}
        <p className="mt-4 text-sm text-muted">After signing in, team members land on their dashboard with the actions allowed by their access.</p><Link className="mt-2 inline-block text-sm font-medium text-accent" href="/portal/team/dashboard">Open team dashboard →</Link>
      </Dialog>
    </>
  );
}

function InviteDialog({ open, onClose, onDone }: { open: boolean; onClose: () => void; onDone: (r: Added, h: Handover) => void }) {
  const blank = { firstName: "", lastName: "", email: "", access: "BUYER" as Access, password: "" };
  const [f, setF] = React.useState(blank);
  // eslint-disable-next-line react-hooks/exhaustive-deps
  React.useEffect(() => { if (open) setF(blank); }, [open]);
  const save = useAction(() => api<Added>("/api/v1/portal/team", { body: f }), {
    invalidate: ["/api/v1/portal/team"],
    onSuccess: (r) => onDone(r, { name: `${f.firstName.trim()} ${f.lastName.trim()}`, email: r.email, password: f.password, reset: false }),
  });
  const ready = !!f.firstName.trim() && !!f.lastName.trim() && f.email.includes("@") && passwordOk(f.password, f.email);
  return (
    <Dialog open={open} onOpenChange={(o) => !o && onClose()} title="Add someone from your business"
      description="Set the password they'll sign in with. They choose their own the first time they sign in."
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" disabled={!ready} loading={save.isPending} onClick={() => save.mutate(undefined)}><UserPlus />Add</Button></>}>
      <form className="grid gap-3 sm:grid-cols-2" autoComplete="off" onSubmit={(e) => { e.preventDefault(); if (ready && !save.isPending) save.mutate(undefined); }}>
        <Field label="First name"><Input autoFocus autoComplete="off" value={f.firstName} onChange={(e) => setF({ ...f, firstName: e.target.value })} /></Field>
        <Field label="Last name"><Input autoComplete="off" value={f.lastName} onChange={(e) => setF({ ...f, lastName: e.target.value })} /></Field>
        <Field label="Email" className="sm:col-span-2" hint="They sign in with this address."><Input type="email" autoComplete="off" value={f.email} onChange={(e) => setF({ ...f, email: e.target.value })} /></Field>
        <div className="sm:col-span-2">
          <PasswordField value={f.password} onChange={(password) => setF({ ...f, password })} email={f.email} />
        </div>
        <Field label="What they may do" className="sm:col-span-2" hint={ACCESS[f.access].what}>
          <NativeSelect value={f.access} onChange={(e) => setF({ ...f, access: e.target.value as Access })}>
            {(Object.keys(ACCESS) as Access[]).map((a) => <option key={a} value={a}>{ACCESS[a].label}</option>)}
          </NativeSelect>
        </Field>
        <button type="submit" hidden aria-hidden tabIndex={-1} />
      </form>
    </Dialog>
  );
}

/** While email isn't available for "forgot password", the owner gives a team member a new one. */
function SetPasswordDialog({ person, onClose, onDone }: { person: Person | null; onClose: () => void; onDone: (h: Handover) => void }) {
  const [password, setPassword] = React.useState("");
  React.useEffect(() => { if (person) setPassword(""); }, [person]);
  const first = person?.name.split(/\s+/)[0] ?? "";
  const save = useAction(() => api(`/api/v1/portal/team/${person?.user_id}/password`, { body: { password } }), {
    onSuccess: () => person && onDone({ name: person.name, email: person.email, password, reset: true }),
  });
  const ready = !!person && passwordOk(password, person.email);
  return (
    <Dialog open={!!person} onOpenChange={(o) => !o && onClose()} title={`New password for ${person?.name ?? ""}`}
      description={`${first} signs in with this next time, then chooses their own. They're signed out everywhere now.`}
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" disabled={!ready} loading={save.isPending} onClick={() => save.mutate(undefined)}><KeyRound />Set password</Button></>}>
      <form autoComplete="off" onSubmit={(e) => { e.preventDefault(); if (ready && !save.isPending) save.mutate(undefined); }}>
        <PasswordField value={password} onChange={setPassword} email={person?.email ?? ""} label="New password" />
        <button type="submit" hidden aria-hidden tabIndex={-1} />
      </form>
    </Dialog>
  );
}

/** Shown once after adding someone or setting their password: the details to hand over, with one copy for WhatsApp or SMS. */
function HandoverDialog({ handover, onClose }: { handover: Handover | null; onClose: () => void }) {
  const [origin, setOrigin] = React.useState("");
  React.useEffect(() => setOrigin(window.location.origin), []);
  if (!handover) return <Dialog open={false} onOpenChange={() => onClose()} title="">{null}</Dialog>;
  const first = handover.name.split(/\s+/)[0];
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
        The first time they sign in, they choose a password only they know. {handover.reset ? "" : "They land on their dashboard with what their access allows."}</p>
    </Dialog>
  );
}
