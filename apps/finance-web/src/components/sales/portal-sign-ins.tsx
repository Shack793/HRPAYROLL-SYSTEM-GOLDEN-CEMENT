"use client";

import { Badge, Button, Card, CardHeader, Dialog, Field, Input, Menu, Segmented, Skeleton, toast } from "@pms/ui";
import { Ellipsis, KeyRound, MailCheck, ShieldCheck, ShieldOff, UserPlus } from "lucide-react";
import * as React from "react";
import { PasswordField, passwordOk, suggestPassword } from "@/components/portal/password-field";
import { type Handover, HandoverDialog } from "@/components/portal/team/actions";
import { firstName } from "@/components/portal/team/model";
import { api, useAction, useApi } from "@/lib/api";

export type PortalSignIn = {
  id: string; username: string; name: string; email: string | null; enabled: boolean; retailer: boolean;
  secondFactors: { authenticator: boolean; passkeys: number } | null;
};

type Created = {
  userId: string; email: string; name: string; mainOwner: boolean;
  passwordSet: boolean; invitationSent: boolean; temporaryPassword: string | null;
};

const initials = (name: string) => name.split(/\s+/).map((p) => p[0]).slice(0, 2).join("").toUpperCase();
const hasTwoFactor = (s: PortalSignIn) => !!s.secondFactors && (s.secondFactors.authenticator || s.secondFactors.passkeys > 0);

/**
 * Who signs in to the portal for this distributor and whether each has 2FA. The sales manager gives the distributor
 * a sign-in (an owner's: the whole account), gives someone a new password after a call, and resets 2FA after a lost
 * or new phone. Passwords are handed over once; they choose their own the first time they sign in.
 */
export function PortalSignIns({ customerId, distributor, canManage }: { customerId: string; distributor: string; canManage: boolean }) {
  const path = `/api/v1/sales/distributors/${customerId}/sign-ins`;
  const q = useApi<PortalSignIn[]>(path);
  const [adding, setAdding] = React.useState(false);
  const [passwordFor, setPasswordFor] = React.useState<PortalSignIn | null>(null);
  const [handover, setHandover] = React.useState<Handover | null>(null);
  const [target, setTarget] = React.useState<PortalSignIn | null>(null);
  const last = React.useRef(target);
  if (target) last.current = target;
  const t = target ?? last.current;
  const reset = useAction((s: PortalSignIn) => api(`${path}/${s.id}/reset-second-factor`, { body: {} }), {
    success: (_, s) => `${s.name}'s 2FA was reset. We emailed them.`,
    invalidate: [path],
    onSuccess: () => setTarget(null),
  });

  return (
    <Card className="overflow-hidden">
      <CardHeader title="Portal sign-ins"
        actions={canManage ? <Button size="sm" onClick={() => setAdding(true)}><UserPlus />New sign-in</Button> : null} />
      {q.error ? (
        <p className="px-5 pb-5 text-[13px] text-muted">Sign-ins can&apos;t be read right now.</p>
      ) : !q.data ? (
        <div className="grid gap-2 px-5 pb-5"><Skeleton className="h-11" /><Skeleton className="h-11" /></div>
      ) : !q.data.length ? (
        <div className="px-5 pb-5">
          <p className="text-[13px] text-muted">No portal sign-ins yet.</p>
          {canManage ? (
            <Button size="sm" variant="secondary" className="mt-3" onClick={() => setAdding(true)}><UserPlus />Give {distributor} a sign-in</Button>
          ) : null}
        </div>
      ) : (
        <ul className="divide-y divide-border border-t border-border">
          {q.data.map((s) => {
            const on = hasTwoFactor(s);
            const how = s.secondFactors ? [s.secondFactors.authenticator ? "authenticator" : null,
              s.secondFactors.passkeys ? `${s.secondFactors.passkeys} passkey${s.secondFactors.passkeys === 1 ? "" : "s"}` : null].filter(Boolean).join(", ") : "";
            return (
              <li key={s.id} className="flex items-center gap-3 px-5 py-3" data-sign-in={s.username}>
                <span className="grid size-9 shrink-0 place-items-center rounded-full bg-surface-3 text-[12.5px] font-semibold text-fg">{initials(s.name)}</span>
                <div className="min-w-0 flex-1">
                  <p className="flex flex-wrap items-center gap-x-2 gap-y-0.5 text-[13.5px] font-medium text-ink">
                    <span className="truncate">{s.name}</span>
                    <Badge tone={s.retailer ? "neutral" : "accent"} dot={false}>{s.retailer ? "Retailer" : "Owner"}</Badge>
                    {!s.enabled ? <Badge tone="warn" dot={false}>Suspended</Badge> : null}
                  </p>
                  <p className="truncate text-[12.5px] text-muted">{s.email ?? s.username}</p>
                </div>
                <div className="flex shrink-0 items-center gap-1.5">
                  {on ? <span title={how}><Badge tone="good"><ShieldCheck className="size-3" />2FA on</Badge></span>
                    : <Badge tone="neutral" dot={false}>No 2FA</Badge>}
                  {canManage ? (
                    <Menu trigger={<Button size="icon-sm" variant="ghost" aria-label={`Sign-in actions for ${s.name}`}><Ellipsis /></Button>} items={[
                      { label: "New password", icon: <KeyRound />, disabled: !s.enabled, onSelect: () => setPasswordFor(s) },
                      { label: "Reset 2FA", icon: <ShieldOff />, disabled: !on, onSelect: () => setTarget(s) },
                    ]} />
                  ) : null}
                </div>
              </li>
            );
          })}
        </ul>
      )}

      <NewSignInDialog open={adding} path={path} distributor={distributor} onClose={() => setAdding(false)}
        onDone={(h) => { setAdding(false); if (h) setHandover(h); }} />
      <NewPasswordDialog person={passwordFor} path={path} onClose={() => setPasswordFor(null)}
        onDone={(h) => { setPasswordFor(null); setHandover(h); }} />
      <HandoverDialog handover={handover} onClose={() => setHandover(null)} />

      <Dialog open={!!target} onOpenChange={(open) => !open && setTarget(null)} title={t ? `Reset ${t.name}'s 2FA?` : "Reset 2FA?"} className="max-w-md"
        footer={<><Button variant="ghost" onClick={() => setTarget(null)}>Cancel</Button>
          <Button variant="danger" loading={reset.isPending} onClick={() => t && reset.mutate(t)}><ShieldOff />Reset 2FA</Button></>}>
        <div className="grid gap-2 text-[13.5px] text-fg">
          <p>Their authenticator app and passkeys are removed. They set up a new one the next time they pay from the wallet or send an order.</p>
          <p className="text-muted">Only after a call from them: we email them that it was reset.</p>
        </div>
      </Dialog>
    </Card>
  );
}

type How = "password" | "link";

/** An owner's sign-in for the distributor: a starting password to hand over (suggested, strong), or an emailed link. */
function NewSignInDialog({ open, path, distributor, onClose, onDone }: {
  open: boolean; path: string; distributor: string; onClose: () => void; onDone: (h: Handover | null) => void;
}) {
  const blank = { firstName: "", lastName: "", email: "", password: "" };
  const [f, setF] = React.useState(blank);
  const [how, setHow] = React.useState<How>("password");
  React.useEffect(() => {
    if (open) { setF({ ...blank, password: suggestPassword() }); setHow("password"); }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [open]);
  const save = useAction(() => api<Created>(path, { body: { firstName: f.firstName, lastName: f.lastName, email: f.email, password: how === "password" ? f.password : "" } }), {
    invalidate: [path],
    onSuccess: (r) => {
      const name = r.name || `${f.firstName.trim()} ${f.lastName.trim()}`;
      if (r.passwordSet) onDone({ name, email: r.email, password: f.password, reset: false });
      else if (r.temporaryPassword) onDone({ name, email: r.email, password: r.temporaryPassword, reset: false });
      else {
        toast.success(`${firstName(name)} can sign in once they choose a password`, { description: `We emailed ${r.email} a link. It works for 3 days.` });
        onDone(null);
      }
    },
  });
  const emailOk = /^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(f.email.trim());
  const ready = !!f.firstName.trim() && !!f.lastName.trim() && emailOk && (how === "link" || passwordOk(f.password, f.email));
  const submit = () => { if (ready && !save.isPending) save.mutate(undefined); };
  return (
    <Dialog open={open} onOpenChange={(o) => !o && onClose()} title="New portal sign-in"
      description={`An owner's sign-in for ${distributor}: orders, invoices, statement and wallet.`}
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button>
        <Button variant="primary" disabled={!ready} loading={save.isPending} onClick={submit}><UserPlus />Create sign-in</Button></>}>
      <form className="grid gap-3 sm:grid-cols-2" autoComplete="off" onSubmit={(e) => { e.preventDefault(); submit(); }}>
        <Field label="First name"><Input autoFocus autoComplete="off" value={f.firstName} onChange={(e) => setF({ ...f, firstName: e.target.value })} /></Field>
        <Field label="Last name"><Input autoComplete="off" value={f.lastName} onChange={(e) => setF({ ...f, lastName: e.target.value })} /></Field>
        <Field label="Email" className="sm:col-span-2" hint="They sign in with this address.">
          <Input type="email" autoComplete="off" inputMode="email" value={f.email} onChange={(e) => setF({ ...f, email: e.target.value })} />
        </Field>
        <div className="grid gap-2 sm:col-span-2">
          <p className="text-[13px] font-medium text-fg">How they get in</p>
          <Segmented<How> value={how} onChange={setHow} className="w-full [&>button]:flex-1"
            options={[{ value: "password", label: "Give a password" }, { value: "link", label: "Email a link" }]} />
        </div>
        <div className="sm:col-span-2">
          {how === "password" ? (
            <PasswordField value={f.password} onChange={(password) => setF({ ...f, password })} email={f.email} label="Starting password"
              hint="They choose their own the first time they sign in." />
          ) : (
            <p className="flex items-start gap-2.5 rounded-xl border border-border bg-surface-2 p-3 text-[12.5px] text-muted">
              <MailCheck className="mt-0.5 size-4 shrink-0 text-accent" />
              <span>We email them a link to choose a password. It works for 3 days.</span>
            </p>
          )}
        </div>
        <button type="submit" hidden aria-hidden tabIndex={-1} />
      </form>
    </Dialog>
  );
}

/** After a call from them: a new starting password to hand over. They're signed out everywhere now. */
function NewPasswordDialog({ person, path, onClose, onDone }: {
  person: PortalSignIn | null; path: string; onClose: () => void; onDone: (h: Handover) => void;
}) {
  const [password, setPassword] = React.useState("");
  React.useEffect(() => { if (person) setPassword(suggestPassword()); }, [person]);
  const last = React.useRef(person);
  if (person) last.current = person;
  const p = person ?? last.current;
  const email = p?.email ?? p?.username ?? "";
  const save = useAction(() => api(`${path}/${p?.id}/password`, { body: { password } }), {
    invalidate: [path],
    onSuccess: () => p && onDone({ name: p.name, email, password, reset: true }),
  });
  const ready = !!p && passwordOk(password, email);
  const submit = () => { if (ready && !save.isPending) save.mutate(undefined); };
  return (
    <Dialog open={!!person} onOpenChange={(o) => !o && onClose()} title={`New password for ${p?.name ?? ""}`}
      description={`${firstName(p?.name ?? "")} signs in with this once, then chooses their own. They're signed out everywhere now.`}
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button>
        <Button variant="primary" disabled={!ready} loading={save.isPending} onClick={submit}><KeyRound />Set password</Button></>}>
      <form autoComplete="off" onSubmit={(e) => { e.preventDefault(); submit(); }}>
        <PasswordField value={password} onChange={setPassword} email={email} label="New password" />
        <button type="submit" hidden aria-hidden tabIndex={-1} />
      </form>
    </Dialog>
  );
}
