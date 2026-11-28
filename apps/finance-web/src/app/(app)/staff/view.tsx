"use client";

import {
  Badge, Button, cn, type ColumnDef, DataTable, date, dateTime, Dialog, EmptyState, Field, humanize, Input, Menu, NativeSelect, PageHeader,
  relative, Segmented, Sheet, Skeleton, StatCard, toast, type Tone,
} from "@pms/ui";
import {
  Ban, Copy, Ellipsis, Fingerprint, KeyRound, LockOpen, LogOut, MonitorSmartphone, Pencil, Plus, ShieldCheck, ShieldOff, Smartphone, Trash2,
  Download, Hourglass, UserCheck, UserPlus, UserRound, Users,
} from "lucide-react";
import { parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import { CustomerPicker, type PickedCustomer } from "@/components/customer-picker";
import { Facts, MiniTable, SearchBox, Section, Toolbar } from "@/components/toolbar";
import { api, download, useAction, useApi } from "@/lib/api";

type Member = {
  id: string; username: string; firstName: string | null; lastName: string | null; name: string; email: string | null; type: "STAFF" | "DISTRIBUTOR";
  roles: string[]; status: "ACTIVE" | "SETUP_PENDING" | "SUSPENDED" | "LOCKED"; enabled: boolean; locked: boolean; twoFactor: boolean;
  requiredActions: string[]; customerId: string | null; customerName: string | null; customerCode: string | null; createdAt: string | null;
  activeSessions: number; lastActive: string | null; you: boolean;
  lastSignIn: string | null; pendingRoles: string[]; pendingRequestNo: string | null;
};
type Created = { member: Member; temporaryPassword: string; pendingRequestNo: string | null };
type RoleInfo = { name: string; label: string; description: string; kind: "STAFF" | "DISTRIBUTOR"; permissions: string[] };
type Detail = {
  member: Member;
  credentials: { id: string; type: string; label: string | null; createdAt: string | null }[];
  sessions: { id: string; ipAddress: string | null; started: string | null; lastAccess: string | null; clients: string[] }[];
  lockout: { locked: boolean; failures: number; lastFailure: string | null; lastIp: string | null };
};

const STATUS: Record<Member["status"], [string, Tone]> = {
  ACTIVE: ["Active", "good"], SETUP_PENDING: ["Needs setup", "warn"], SUSPENDED: ["Suspended", "bad"], LOCKED: ["Locked out", "warn"],
};
const ACTION: Record<string, string> = {
  UPDATE_PASSWORD: "Set a new password", CONFIGURE_TOTP: "Set up an authenticator app", UPDATE_PROFILE: "Check their details", VERIFY_EMAIL: "Verify email",
};
const CREDENTIAL: Record<string, string> = { password: "Password", otp: "Authenticator app", webauthn: "Security key", "webauthn-passwordless": "Passkey" };
const initials = (m: { name: string }) => m.name.split(/\s+/).map((p) => p[0]).slice(0, 2).join("").toUpperCase();
const INVALIDATE = ["/api/v1/staff", "/api/v1/audit"];

export default function ManageStaffView() {
  const [type, setType] = useQueryState("type", parseAsString.withDefault("STAFF"));
  const [status, setStatus] = useQueryState("status", parseAsString.withDefault(""));
  const [role, setRole] = useQueryState("role", parseAsString.withDefault(""));
  const [q, setQ] = useQueryState("q", parseAsString.withDefault(""));
  const [open, setOpen] = useQueryState("open");
  const [form, setForm] = React.useState<null | { kind: "STAFF" | "DISTRIBUTOR"; member?: Member }>(null);
  const [dialog, setDialog] = React.useState<null | { kind: "suspend" | "delete" | "reset"; member: Member }>(null);
  const list = useApi<Member[]>("/api/v1/staff", undefined, { refetchInterval: 60_000 });
  const roles = useApi<RoleInfo[]>("/api/v1/staff/roles");
  const all = list.data ?? [];
  const staff = all.filter((m) => m.type === "STAFF");
  const label = React.useCallback((r: string) => roles.data?.find((x) => x.name === r)?.label ?? humanize(r), [roles.data]);

  const rows = all.filter((m) => (!type || m.type === type) && (!status || m.status === status) && (!role || m.roles.includes(role))
    && (!q || `${m.name} ${m.username} ${m.email ?? ""} ${m.customerName ?? ""}`.toLowerCase().includes(q.toLowerCase())));

  const quick = useAction(({ path, body }: { path: string; body?: unknown; done: string }) => api(path, { method: "POST", body }), {
    success: (_, v) => v.done, invalidate: INVALIDATE,
  });

  const columns = React.useMemo<ColumnDef<Member, unknown>[]>(() => [
    { accessorKey: "name", header: "Person", cell: ({ row: { original: m } }) => (
      <div className="flex min-w-0 items-center gap-3">
        <span className={cn("grid size-9 shrink-0 place-items-center rounded-full text-[12px] font-semibold", m.enabled ? "bg-accent-soft text-accent-ink" : "bg-surface-3 text-faint")}>{initials(m)}</span>
        <div className="min-w-0">
          <p className="flex items-center gap-1.5 truncate font-medium text-fg">{m.name}{m.you ? <Badge tone="accent" dot={false}>You</Badge> : null}</p>
          <p className="truncate text-[11.5px] text-faint">{m.email ?? "No email"}</p>
        </div>
      </div>
    ) },
    { accessorKey: "username", header: "Username", cell: ({ row: { original: m } }) => <span className="font-mono text-[12.5px] text-muted">{m.username}</span> },
    { id: "roles", header: "Roles", cell: ({ row: { original: m } }) => m.type === "DISTRIBUTOR"
      ? <div><Badge tone="violet" dot={false}>Distributor</Badge><p className="mt-0.5 truncate text-[11.5px] text-faint">{m.customerName ?? "Unlinked"}{m.customerCode ? ` · ${m.customerCode}` : ""}</p></div>
      : <div className="flex flex-wrap gap-1">{m.roles.length ? m.roles.map((r) => <Badge key={r} tone="accent" dot={false}>{label(r)}</Badge>) : m.pendingRoles.length ? null : <span className="text-[12px] text-bad">No role</span>}
          {m.pendingRoles.map((r) => <Badge key={`p-${r}`} tone="warn" dot={false}><Hourglass className="size-3" />{label(r)}: awaiting approval</Badge>)}</div> },
    { accessorKey: "status", header: "Status", cell: ({ row: { original: m } }) => <Badge tone={STATUS[m.status][1]}>{STATUS[m.status][0]}</Badge> },
    { accessorKey: "twoFactor", header: "Second factor", cell: ({ row: { original: m } }) => m.twoFactor
      ? <span className="inline-flex items-center gap-1.5 text-[12.5px] text-good"><ShieldCheck className="size-4" />On</span>
      : <span className="inline-flex items-center gap-1.5 text-[12.5px] text-faint"><ShieldOff className="size-4" />Off</span> },
    { accessorKey: "lastSignIn", header: "Last signed in", cell: ({ row: { original: m } }) => (m.lastSignIn ?? m.lastActive)
      ? <div><p className="text-fg">{relative((m.lastSignIn ?? m.lastActive)!)}</p><p className="text-[11.5px] text-faint">{m.activeSessions ? `${m.activeSessions} active session${m.activeSessions === 1 ? "" : "s"}` : "Signed out"}</p></div>
      : <span className="text-[12.5px] text-faint">Not signed in</span> },
    { id: "act", header: "", cell: ({ row: { original: m } }) => (
      <div className="flex justify-end" onClick={(e) => e.stopPropagation()}>
        <Menu trigger={<Button size="icon-sm" variant="ghost" aria-label={`Actions for ${m.name}`}><Ellipsis /></Button>} items={[
          { label: "Edit details", icon: <Pencil />, onSelect: () => setForm({ kind: m.type, member: m }) },
          { label: "Reset password", icon: <KeyRound />, onSelect: () => setDialog({ kind: "reset", member: m }) },
          ...(!m.twoFactor && !m.requiredActions.includes("CONFIGURE_TOTP") ? [{ label: "Require authenticator app", icon: <Smartphone />, onSelect: () => quick.mutate({ path: `/api/v1/staff/${m.id}/require`, body: { actions: ["CONFIGURE_TOTP"] }, done: `${m.name} will set up an authenticator at next sign-in` }) }] : []),
          ...(m.activeSessions ? [{ label: "Sign out everywhere", icon: <LogOut />, onSelect: () => quick.mutate({ path: `/api/v1/staff/${m.id}/sign-out`, done: `${m.name} is signed out everywhere` }) }] : []),
          ...(m.locked ? [{ label: "Unlock", icon: <LockOpen />, onSelect: () => quick.mutate({ path: `/api/v1/staff/${m.id}/unlock`, done: `${m.name} can sign in again` }) }] : []),
          ...(!m.you ? ["separator" as const, m.enabled
            ? { label: "Suspend", icon: <Ban />, danger: true, onSelect: () => setDialog({ kind: "suspend", member: m }) }
            : { label: "Reactivate", icon: <UserCheck />, onSelect: () => quick.mutate({ path: `/api/v1/staff/${m.id}/reactivate`, done: `${m.name} is active again` }) },
            { label: "Delete", icon: <Trash2 />, danger: true, onSelect: () => setDialog({ kind: "delete", member: m }) }] : []),
        ]} />
      </div>
    ) },
  ], [label, quick]);

  return (
    <>
      <PageHeader title="Manage Staff" actions={<>
        <Button onClick={() => download("/api/v1/staff/access-review")} title="Everyone with a sign-in, their roles and last sign-in, for the quarterly review"><Download />Access review</Button>
        <Button onClick={() => setForm({ kind: "DISTRIBUTOR" })}><UserRound />Add distributor login</Button>
        <Button variant="primary" onClick={() => setForm({ kind: "STAFF" })}><UserPlus />Add staff member</Button>
      </>} />

      <div className="mb-6 grid gap-4 sm:grid-cols-2 xl:grid-cols-4">
        <StatCard label="Staff" icon={<Users />} value={staff.length} sub={`${staff.filter((m) => m.status === "ACTIVE").length} active · ${all.length - staff.length} distributor login${all.length - staff.length === 1 ? "" : "s"}`} />
        <StatCard label="Suspended" icon={<Ban />} value={all.filter((m) => !m.enabled).length} sub="Cannot sign in until reactivated"
          href="#" onNavigate={() => { setStatus("SUSPENDED"); setType(null); }} />
        <StatCard label="Without second factor" icon={<ShieldOff />} value={staff.filter((m) => !m.twoFactor).length} sub="Staff signing in with a password only"
          href="#" onNavigate={() => { setStatus(null); setType("STAFF"); }} />
        <StatCard label="Signed in now" icon={<MonitorSmartphone />} value={all.filter((m) => m.activeSessions > 0).length}
          sub={`${all.filter((m) => m.locked).length} locked out after failed attempts`} />
      </div>

      <Toolbar>
        <SearchBox value={q} onChange={(v) => setQ(v || null)} placeholder="Name, username, email or distributor" />
        <Segmented value={type} onChange={(v) => { setType(v); setRole(null); }} options={[
          { value: "STAFF", label: "Staff", count: staff.length }, { value: "DISTRIBUTOR", label: "Distributor logins", count: all.length - staff.length }, { value: "", label: "Everyone" },
        ]} />
        <Segmented value={status} onChange={(v) => setStatus(v || null)} options={[
          { value: "", label: "Any status" }, { value: "ACTIVE", label: "Active" }, { value: "SETUP_PENDING", label: "Needs setup" },
          { value: "SUSPENDED", label: "Suspended" }, { value: "LOCKED", label: "Locked" },
        ]} />
        {type !== "DISTRIBUTOR" ? (
          <NativeSelect value={role} onChange={(e) => setRole(e.target.value || null)} className="h-9 w-52" aria-label="Role">
            <option value="">Every role</option>
            {(roles.data ?? []).filter((r) => r.kind === "STAFF").map((r) => <option key={r.name} value={r.name}>{r.label}</option>)}
          </NativeSelect>
        ) : null}
      </Toolbar>

      <DataTable columns={columns} data={rows} loading={list.isLoading} onRowClick={(m) => setOpen(m.id)} getRowId={(m) => m.id}
        rowClassName={(m) => (!m.enabled ? "opacity-70" : undefined)}
        empty={<EmptyState icon={<Users />} title={q || status || role ? "Nobody matches" : "No one here yet"} description="Change the filters, or add someone." />} />

      <MemberSheet id={open} onClose={() => setOpen(null)} label={label}
        onEdit={(m) => setForm({ kind: m.type, member: m })} onDialog={(kind, m) => setDialog({ kind, member: m })} />
      <MemberForm state={form} onClose={() => setForm(null)} roles={roles.data ?? []} onCreated={(id) => setOpen(id)} />
      <SuspendDialog member={dialog?.kind === "suspend" ? dialog.member : null} onClose={() => setDialog(null)} />
      <DeleteDialog member={dialog?.kind === "delete" ? dialog.member : null} onClose={() => setDialog(null)} onDeleted={() => setOpen(null)} />
      <ResetDialog member={dialog?.kind === "reset" ? dialog.member : null} onClose={() => setDialog(null)} />
    </>
  );
}

/* ------------------------------------------------------------------ detail */

function MemberSheet({ id, onClose, label, onEdit, onDialog }: {
  id: string | null; onClose: () => void; label: (r: string) => string; onEdit: (m: Member) => void;
  onDialog: (kind: "suspend" | "delete" | "reset", m: Member) => void;
}) {
  const { data } = useApi<Detail>(id ? `/api/v1/staff/${id}` : null);
  const roles = useApi<RoleInfo[]>(id ? "/api/v1/staff/roles" : null);
  const act = useAction(({ path, method = "POST", body }: { path: string; method?: string; body?: unknown; done: string }) => api(path, { method, body }), {
    success: (_, v) => v.done, invalidate: INVALIDATE,
  });
  const m = data?.member;
  const secondFactors = (data?.credentials ?? []).filter((c) => c.type !== "password");

  return (
    <Sheet open={!!id} onOpenChange={(o) => !o && onClose()} width="max-w-3xl"
      title={m ? <span className="flex items-center gap-2.5">{m.name} <Badge tone={STATUS[m.status][1]}>{STATUS[m.status][0]}</Badge></span> : "Person"}
      subtitle={m ? <span className="font-mono">{m.username}</span> : null}
      actions={m ? <Button size="sm" onClick={() => onEdit(m)}><Pencil />Edit</Button> : null}>
      {!data || !m ? <Skeleton className="h-72" /> : (
        <div className="grid gap-6">
          {data.lockout.locked ? (
            <div className="flex flex-wrap items-center gap-3 rounded-xl border border-warn/30 bg-warn-soft px-4 py-3 text-[13px]">
              <span className="flex-1 text-warn">Locked out after {data.lockout.failures} failed sign-in attempt{data.lockout.failures === 1 ? "" : "s"}{data.lockout.lastIp ? ` from ${data.lockout.lastIp}` : ""}{data.lockout.lastFailure ? `, ${relative(data.lockout.lastFailure)}` : ""}. It lifts by itself within 15 minutes.</span>
              <Button size="sm" loading={act.isPending} onClick={() => act.mutate({ path: `/api/v1/staff/${m.id}/unlock`, done: `${m.name} can sign in again` })}><LockOpen />Unlock now</Button>
            </div>
          ) : null}
          {m.requiredActions.length ? (
            <div className="rounded-xl border border-border bg-surface-2 px-4 py-3 text-[13px] text-muted">
              At their next sign-in they will be asked to: <span className="font-medium text-fg">{m.requiredActions.map((a) => ACTION[a] ?? humanize(a)).join(", ").toLowerCase()}</span>.
            </div>
          ) : null}

          <Facts items={[
            ["Email", m.email ?? "—"], ["Username", <span key="u" className="font-mono text-[13px]">{m.username}</span>],
            [m.type === "DISTRIBUTOR" ? "Distributor" : "Account", m.type === "DISTRIBUTOR" ? `${m.customerName ?? "Unlinked"}${m.customerCode ? ` · ${m.customerCode}` : ""}` : "Staff"],
            ["Created", m.createdAt ? date(m.createdAt) : "—"], ["Last signed in", m.lastSignIn ? dateTime(m.lastSignIn) : m.lastActive ? dateTime(m.lastActive) : "Not in the last 90 days"],
            ["Second factor", m.twoFactor || secondFactors.length ? "On" : "Off"],
          ]} />

          <Section title="Roles">
            <div className="grid gap-2">
              {m.roles.map((r) => {
                const info = roles.data?.find((x) => x.name === r);
                return (
                  <div key={r} className="flex items-start gap-3 rounded-xl border border-border bg-surface px-4 py-3">
                    <span className="mt-0.5 grid size-8 shrink-0 place-items-center rounded-lg bg-accent-soft text-accent-ink [&_svg]:size-4"><UserCheck /></span>
                    <div className="min-w-0"><p className="text-[14px] font-medium text-fg">{label(r)}</p><p className="text-[12.5px] text-muted">{info?.description}</p></div>
                  </div>
                );
              })}
              {m.you ? <p className="text-[12px] text-faint">You can't change your own roles; another administrator can.</p> : null}
            </div>
          </Section>

          <Section title="Sign-in and security">
            <div className="grid divide-y divide-border rounded-xl border border-border bg-surface">
              <Row icon={<KeyRound />} title="Password" text="Set a new temporary password. They choose their own at next sign-in, and current sessions end."
                action={<Button size="sm" onClick={() => onDialog("reset", m)}>Reset password</Button>} />
              {secondFactors.map((c) => (
                <Row key={c.id} icon={c.type === "otp" ? <Smartphone /> : <Fingerprint />} title={CREDENTIAL[c.type] ?? humanize(c.type)}
                  text={`${c.label ? `${c.label} · ` : ""}added ${c.createdAt ? date(c.createdAt) : "—"}. Remove it if the phone or key is lost.`}
                  action={<Button size="sm" variant="ghost" loading={act.isPending} onClick={() => act.mutate({ path: `/api/v1/staff/${m.id}/credentials/${c.id}`, method: "DELETE", done: `${CREDENTIAL[c.type] ?? "Sign-in method"} removed` })}>Remove</Button>} />
              ))}
              {!secondFactors.length ? (
                <Row icon={<ShieldOff />} title="No second factor" text="They sign in with a password only. Ask for an authenticator app at their next sign-in."
                  action={m.requiredActions.includes("CONFIGURE_TOTP") ? <Badge tone="warn">Requested</Badge>
                    : <Button size="sm" loading={act.isPending} onClick={() => act.mutate({ path: `/api/v1/staff/${m.id}/require`, body: { actions: ["CONFIGURE_TOTP"] }, done: `${m.name} will set up an authenticator at next sign-in` })}>Require it</Button>} />
              ) : null}
            </div>
          </Section>

          <Section title="Sessions" actions={data.sessions.length ? (
            <Button size="sm" variant="ghost" loading={act.isPending} onClick={() => act.mutate({ path: `/api/v1/staff/${m.id}/sign-out`, done: `${m.name} is signed out everywhere` })}><LogOut />Sign out everywhere</Button>
          ) : null}>
            <MiniTable rows={data.sessions} empty="Not signed in anywhere." cols={[
              { h: "Started", c: (s) => <span className="text-muted">{s.started ? dateTime(s.started) : "—"}</span> },
              { h: "Last active", c: (s) => (s.lastAccess ? relative(s.lastAccess) : "—") },
              { h: "From", c: (s) => <span className="font-mono text-[12px]">{s.ipAddress ?? "—"}</span> },
              { h: "Apps", c: (s) => <span className="text-muted">{s.clients.map((c) => (c === "finance-web" ? "Finance" : c === "account-console" ? "Account" : c)).join(", ") || "—"}</span> },
            ]} />
          </Section>

          {!m.you ? (
            <Section title="Access">
              <div className="grid gap-2 rounded-xl border border-border bg-surface p-4 sm:grid-cols-2">
                {m.enabled ? (
                  <Button variant="secondary" onClick={() => onDialog("suspend", m)}><Ban />Suspend</Button>
                ) : (
                  <Button variant="secondary" loading={act.isPending} onClick={() => act.mutate({ path: `/api/v1/staff/${m.id}/reactivate`, done: `${m.name} is active again` })}><UserCheck />Reactivate</Button>
                )}
                <Button variant="danger" onClick={() => onDialog("delete", m)}><Trash2 />Delete</Button>
                <p className="text-[12px] text-faint sm:col-span-2">Suspending stops sign-in at once and keeps everything for later. Deleting removes the sign-in for good; the audit trail keeps what they did.</p>
              </div>
            </Section>
          ) : null}
        </div>
      )}
    </Sheet>
  );
}

function Row({ icon, title, text, action }: { icon: React.ReactNode; title: string; text: string; action: React.ReactNode }) {
  return (
    <div className="flex flex-wrap items-center gap-4 px-4 py-3.5 sm:flex-nowrap">
      <span className="grid size-9 shrink-0 place-items-center rounded-lg bg-accent-soft text-accent-ink [&_svg]:size-4">{icon}</span>
      <div className="min-w-0 flex-1"><p className="text-[14px] font-medium text-fg">{title}</p><p className="text-[12.5px] text-muted">{text}</p></div>
      <div className="shrink-0">{action}</div>
    </div>
  );
}

/* ------------------------------------------------------------------ create and edit */

const suggestUsername = (first: string, last: string) =>
  `${first}.${last}`.toLowerCase().normalize("NFD").replace(/[̀-ͯ]/g, "").replace(/[^a-z0-9._-]+/g, "").replace(/^[._-]+/, "").slice(0, 40);

function MemberForm({ state, onClose, roles, onCreated }: {
  state: null | { kind: "STAFF" | "DISTRIBUTOR"; member?: Member }; onClose: () => void; roles: RoleInfo[]; onCreated: (id: string) => void;
}) {
  const editing = state?.member;
  const customer = state?.kind === "DISTRIBUTOR";
  const [f, setF] = React.useState({ firstName: "", lastName: "", email: "", username: "", roles: [] as string[], twoFactor: true });
  const [userTouched, setUserTouched] = React.useState(false);
  const [linked, setLinked] = React.useState<PickedCustomer | null>(null);
  const [created, setCreated] = React.useState<Created | null>(null);
  const roleLabel = (r: string) => roles.find((x) => x.name === r)?.label ?? humanize(r);

  React.useEffect(() => {
    if (!state) return;
    const m = state.member;
    setF({ firstName: m?.firstName ?? "", lastName: m?.lastName ?? "", email: m?.email ?? "", username: m?.username ?? "", roles: m?.roles ?? (customer ? ["distributor"] : []), twoFactor: !customer });
    setLinked(m?.customerId ? { id: m.customerId, name: m.customerName ?? "", code: m.customerCode ?? "" } : null);
    setUserTouched(false);
    setCreated(null);
  }, [state, customer]);

  const set = (k: "firstName" | "lastName" | "email" | "username") => (e: React.ChangeEvent<HTMLInputElement>) => {
    const v = e.target.value;
    setF((s) => {
      const next = { ...s, [k]: v };
      if (!editing && !userTouched && (k === "firstName" || k === "lastName")) next.username = suggestUsername(next.firstName, next.lastName);
      return next;
    });
    if (k === "username") setUserTouched(true);
  };
  const toggleRole = (r: string) => setF((s) => ({ ...s, roles: s.roles.includes(r) ? s.roles.filter((x) => x !== r) : [...s.roles, r] }));

  const save = useAction<undefined, unknown>(() => editing
    ? api<Member>(`/api/v1/staff/${editing.id}`, { method: "PATCH", body: { firstName: f.firstName, lastName: f.lastName, email: f.email, roles: editing.you ? null : f.roles, customerId: customer ? linked?.id : null } })
    : api<Created>("/api/v1/staff", { body: {
      username: f.username, firstName: f.firstName, lastName: f.lastName, email: f.email, roles: customer ? ["distributor"] : f.roles,
      customerId: customer ? linked?.id : null, requireTwoFactor: f.twoFactor } }), {
    success: () => (editing ? "Details saved" : "Account created"), invalidate: INVALIDATE,
    onSuccess: (out) => {
      if (!editing) { setCreated(out as Created); return; }
      const m = out as Member;
      if (m.pendingRoles.length) {
        toast.info(`${m.pendingRoles.map(roleLabel).join(" and ")}: awaiting approval`, {
          description: `Giving this role needs the finance manager's approval (${m.pendingRequestNo}). It is added when they approve it.`, duration: 9000,
        });
      }
      onClose();
    },
  });

  const valid = f.firstName.trim() && f.lastName.trim() && /\S+@\S+\.\S+/.test(f.email) && (editing || /^[a-z0-9][a-z0-9._-]{2,39}$/.test(f.username))
    && (customer ? !!linked : f.roles.length > 0);
  const staffRoles = roles.filter((r) => r.kind === "STAFF");

  if (created) {
    return (
      <Dialog open={!!state} onOpenChange={(o) => !o && onClose()} title={`${created.member.name} can now sign in`}
        footer={<><Button onClick={() => { onClose(); onCreated(created.member.id); }}>Open their account</Button><Button variant="primary" onClick={onClose}>Done</Button></>}>
        <div className="grid gap-4">
          {created.pendingRequestNo ? (
            <p className="flex items-start gap-2.5 rounded-xl border border-warn/25 bg-warn-soft px-3.5 py-3 text-[13px] text-fg">
              <Hourglass className="mt-0.5 size-4 shrink-0 text-warn" />
              <span><b className="font-semibold">{created.member.pendingRoles.map(roleLabel).join(" and ")}</b> waits for the finance manager&apos;s approval ({created.pendingRequestNo}). Until then they have {created.member.roles.length ? created.member.roles.map(roleLabel).join(", ") : "no role"}.</span>
            </p>
          ) : null}
          <p className="text-[13.5px] text-muted">Give them their username and this temporary password in person or by phone. It is shown only once; at first sign-in they choose their own{created.member.requiredActions.includes("CONFIGURE_TOTP") ? " and set up an authenticator app" : ""}.</p>
          <dl className="grid gap-3 rounded-xl border border-border bg-surface-2 p-4">
            <div className="flex items-center justify-between gap-3"><dt className="text-[12.5px] text-muted">Username</dt><dd className="font-mono text-[14px] text-fg">{created.member.username}</dd></div>
            <div className="flex items-center justify-between gap-3"><dt className="text-[12.5px] text-muted">Temporary password</dt>
              <dd className="flex items-center gap-2"><span className="font-mono text-[15px] font-semibold tracking-wide text-ink">{created.temporaryPassword}</span>
                <Button size="icon-sm" variant="ghost" aria-label="Copy password" onClick={() => { navigator.clipboard.writeText(created.temporaryPassword); toast.success("Copied"); }}><Copy /></Button></dd></div>
          </dl>
        </div>
      </Dialog>
    );
  }

  return (
    <Dialog open={!!state} onOpenChange={(o) => !o && onClose()} className="max-w-2xl"
      title={editing ? `Edit ${editing.name}` : customer ? "Add a distributor login" : "Add a staff member"}
      description={editing ? undefined : customer ? "A sign-in for the distributor portal, tied to one distributor account." : "They receive a temporary password and choose their own at first sign-in."}
      footer={<><Button onClick={onClose}>Cancel</Button><Button variant="primary" disabled={!valid} loading={save.isPending} onClick={() => save.mutate(undefined)}>{editing ? "Save" : "Create account"}</Button></>}>
      <div className="grid gap-4 sm:grid-cols-2">
        <Field label="First name"><Input autoFocus value={f.firstName} onChange={set("firstName")} /></Field>
        <Field label="Last name"><Input value={f.lastName} onChange={set("lastName")} /></Field>
        <Field label="Email" hint="Also used to sign in."><Input type="email" value={f.email} onChange={set("email")} /></Field>
        <Field label="Username" hint={editing ? "Usernames can't be changed." : "Lower-case letters, digits, dots or dashes."}>
          <Input value={f.username} onChange={set("username")} disabled={!!editing} className="font-mono" />
        </Field>
        {customer ? (
          <Field label="Distributor" className="sm:col-span-2" hint="They will see only this distributor's invoices, payments and statements.">
            <CustomerPicker value={linked} onChange={setLinked} />
          </Field>
        ) : (
          <fieldset className="grid gap-2 sm:col-span-2" disabled={!!editing?.you}>
            <legend className="mb-1 text-[13px] font-medium text-fg">Roles {editing?.you ? <span className="font-normal text-faint">(you can't change your own)</span> : null}</legend>
            <div className="grid gap-2 sm:grid-cols-2">
              {staffRoles.map((r) => (
                <label key={r.name} className={cn("flex cursor-pointer items-start gap-3 rounded-xl border px-3.5 py-3 transition-colors",
                  f.roles.includes(r.name) ? "border-accent bg-accent-soft/50" : "border-border bg-surface hover:border-border-strong")}>
                  <input type="checkbox" checked={f.roles.includes(r.name)} onChange={() => toggleRole(r.name)} className="mt-0.5 size-4 accent-[var(--accent)]" />
                  <span className="min-w-0"><span className="block text-[13.5px] font-medium text-fg">{r.label}</span><span className="block text-[12px] text-muted">{r.description}</span></span>
                </label>
              ))}
            </div>
          </fieldset>
        )}
        {!editing ? (
          <label className="flex items-start gap-3 text-[13.5px] sm:col-span-2">
            <input type="checkbox" checked={f.twoFactor} onChange={(e) => setF({ ...f, twoFactor: e.target.checked })} className="mt-0.5 size-4 accent-[var(--accent)]" />
            <span><span className="font-medium text-fg">Require an authenticator app</span><span className="block text-[12px] text-muted">They set it up at first sign-in. Recommended for everyone who can approve or move money.</span></span>
          </label>
        ) : null}
      </div>
    </Dialog>
  );
}

/* ------------------------------------------------------------------ suspend, delete, reset */

const REASONS = ["Left the company", "On extended leave", "Role under review", "Suspected misuse of the account"];

function SuspendDialog({ member, onClose }: { member: Member | null; onClose: () => void }) {
  const [reason, setReason] = React.useState("");
  React.useEffect(() => { if (member) setReason(""); }, [member]);
  const m = useAction(() => api(`/api/v1/staff/${member?.id}/suspend`, { body: { reason } }), {
    success: () => `${member?.name} is suspended and signed out`, invalidate: INVALIDATE, onSuccess: onClose,
  });
  return (
    <Dialog open={!!member} onOpenChange={(o) => !o && onClose()} title={`Suspend ${member?.name ?? ""}?`}
      description="They can't sign in until reactivated, and their current sessions end now. Nothing is deleted."
      footer={<><Button onClick={onClose}>Cancel</Button><Button variant="danger" disabled={reason.trim().length < 3} loading={m.isPending} onClick={() => m.mutate(undefined)}><Ban />Suspend</Button></>}>
      <div className="grid gap-3">
        <div className="flex flex-wrap gap-1.5">
          {REASONS.map((x) => <button key={x} type="button" onClick={() => setReason(x)} className="rounded-full border border-border px-2.5 py-1 text-[12px] text-muted hover:border-border-strong hover:text-fg">{x}</button>)}
        </div>
        <Field label="Reason" hint="Kept in the audit trail."><Input value={reason} onChange={(e) => setReason(e.target.value)} /></Field>
      </div>
    </Dialog>
  );
}

function DeleteDialog({ member, onClose, onDeleted }: { member: Member | null; onClose: () => void; onDeleted: () => void }) {
  const [confirm, setConfirm] = React.useState("");
  React.useEffect(() => { if (member) setConfirm(""); }, [member]);
  const m = useAction(() => api(`/api/v1/staff/${member?.id}`, { method: "DELETE", query: { confirm } }), {
    success: () => `${member?.name}'s sign-in is deleted`, invalidate: INVALIDATE, onSuccess: () => { onClose(); onDeleted(); },
  });
  return (
    <Dialog open={!!member} onOpenChange={(o) => !o && onClose()} title={`Delete ${member?.name ?? ""}?`}
      description="The sign-in is removed for good and can't be restored. Their work stays in the books and the audit trail. To keep the option of coming back, suspend instead."
      footer={<><Button onClick={onClose}>Cancel</Button><Button variant="danger" disabled={confirm.trim().toLowerCase() !== member?.username} loading={m.isPending} onClick={() => m.mutate(undefined)}><Trash2 />Delete for good</Button></>}>
      <Field label={<span>Type <span className="font-mono font-semibold">{member?.username}</span> to confirm</span>}>
        <Input autoFocus value={confirm} onChange={(e) => setConfirm(e.target.value)} className="font-mono" autoComplete="off" />
      </Field>
    </Dialog>
  );
}

function ResetDialog({ member, onClose }: { member: Member | null; onClose: () => void }) {
  const [password, setPassword] = React.useState<string | null>(null);
  React.useEffect(() => { if (member) setPassword(null); }, [member]);
  const m = useAction(() => api<{ temporaryPassword: string }>(`/api/v1/staff/${member?.id}/reset-password`, { method: "POST" }), {
    success: "Password reset; their sessions have ended", invalidate: INVALIDATE, onSuccess: (r) => setPassword(r.temporaryPassword),
  });
  return (
    <Dialog open={!!member} onOpenChange={(o) => !o && onClose()} title={password ? "New temporary password" : `Reset ${member?.name ?? ""}'s password?`}
      description={password ? "Shown only once. They choose their own at next sign-in." : "They get a temporary password, choose their own at next sign-in, and are signed out everywhere now."}
      footer={password ? <Button variant="primary" onClick={onClose}>Done</Button>
        : <><Button onClick={onClose}>Cancel</Button><Button variant="primary" loading={m.isPending} onClick={() => m.mutate(undefined)}><KeyRound />Reset password</Button></>}>
      {password ? (
        <div className="flex items-center justify-between gap-3 rounded-xl border border-border bg-surface-2 p-4">
          <span className="font-mono text-[16px] font-semibold tracking-wide text-ink">{password}</span>
          <Button size="sm" onClick={() => { navigator.clipboard.writeText(password); toast.success("Copied"); }}><Copy />Copy</Button>
        </div>
      ) : <p className="text-[13.5px] text-muted">Hand the new password over in person or by phone, never by email.</p>}
    </Dialog>
  );
}
