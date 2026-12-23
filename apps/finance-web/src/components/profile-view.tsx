"use client";

import { Badge, Button, Card, CardHeader, cn, dateTime, PageHeader, Segmented, time, toast } from "@pms/ui";
import { Building, ExternalLink, Fingerprint, Hash, KeyRound, LockKeyhole, LogOut, Mail, MonitorSmartphone, Palette, Pencil, ShieldCheck, Smartphone, UserRound } from "lucide-react";
import { usePathname, useRouter, useSearchParams } from "next/navigation";
import * as React from "react";
import { AccessLink as Link } from "@/components/access-link";
import { useTheme } from "@/components/providers";
import { NAV } from "@/components/shell/nav";
import { canAccessPage } from "@/lib/access";
import { signOut, useApi } from "@/lib/api";
import { useMe, useRetailer } from "@/lib/me";
import type { SecondFactorStatus } from "@/lib/second-factor";

import { useQueryClient } from "@tanstack/react-query";
import { AuthenticatorDisable } from "@/components/authenticator-disable";
import { AuthenticatorSetup } from "@/components/authenticator-setup";
import { authenticatorRequest, type AuthenticatorStatus } from "@/lib/authenticator";

/** What each realm role is for, in the words people use at the plant. */
const ROLES: Record<string, { label: string; purpose: string }> = {
  finance_officer: { label: "Finance officer", purpose: "Bills deliveries, records receipts and supplier bills, prepares journals." },
  cashier: { label: "Cashier", purpose: "Records distributor payments and allocates them to invoices." },
  credit_controller: { label: "Credit controller", purpose: "Runs the credit desk and collections; decides smaller credit requests." },
  finance_supervisor: { label: "Finance supervisor", purpose: "Approves credit notes, refunds and journals; closes the month." },
  finance_manager: { label: "Finance manager", purpose: "Approves the largest changes, budgets and approval rules." },
  auditor: { label: "Auditor", purpose: "Reads reports and the audit trail." },
  executive: { label: "Executive", purpose: "Follows the command centre and reports." },
  system_admin: { label: "System administrator", purpose: "Maintains settings, the chart of accounts and approval rules." },
  customer: { label: "Distributor", purpose: "Orders, pays and follows deliveries for their own account." },
  distributor: { label: "Distributor", purpose: "Orders, pays and follows deliveries for their own account." },
  sales_manager: { label: "Sales manager", purpose: "Approves distributor orders, assigns distributors, sets targets." },
  sales_officer: { label: "Sales officer", purpose: "Looks after assigned distributors and takes orders for them." },
};

type Action = "UPDATE_PROFILE" | "UPDATE_PASSWORD" | "CONFIGURE_TOTP" | "webauthn-register";
const OUTCOME: Record<Action, { success: string; cancelled: string }> = {
  UPDATE_PROFILE: { success: "Your details are updated", cancelled: "Your details were not changed" },
  UPDATE_PASSWORD: { success: "Password changed", cancelled: "Your password was not changed" },
  CONFIGURE_TOTP: { success: "Authenticator app set up", cancelled: "Authenticator app not set up" },
  "webauthn-register": { success: "Security key added", cancelled: "No security key was added" },
};

/**
 * The signed-in person's own account. Details shown come from the session; every change (name and
 * email and password) happens on Keycloak's pages; authenticator enrollment uses our secure modal.
 */
export function ProfileView({ signedInAt, sessionEndsAt, accountUrl, portal = false }: {
  signedInAt: number; sessionEndsAt: number; accountUrl: string; portal?: boolean;
}) {
  const me = useMe();
  const [setupOpen, setSetupOpen] = React.useState(false);
  const [disableOpen, setDisableOpen] = React.useState(false);
  const queryClient = useQueryClient();
  const [authenticator, setAuthenticator] = React.useState<AuthenticatorStatus | null>(null);
  const refreshAuthenticator = React.useCallback(() => { void authenticatorRequest<AuthenticatorStatus>().then(setAuthenticator).catch(() => setAuthenticator(null)); }, []);
  React.useEffect(refreshAuthenticator, [refreshAuthenticator]);
  const router = useRouter();
  const pathname = usePathname();
  const params = useSearchParams();
  const { theme, setTheme } = useTheme();
  const customer = useApi<{ customer: { code: string; name: string } }>(portal ? "/api/v1/portal/summary" : null);
  const retailer = useRetailer();
  // A distributor's 2FA: what is set up, and whether their wallet asks for it.
  const factors = useApi<SecondFactorStatus>(portal ? "/api/v1/portal/second-factor" : null).data;
  const walletAsks = portal && !retailer && !!factors?.required;
  const passkeys = factors?.passkeys ?? 0;
  const roles = (me.roles ?? []).filter((r) => ROLES[r]);
  const initials = (me.name ?? me.username ?? "?").split(/\s+/).map((p) => p[0]).slice(0, 2).join("").toUpperCase();
  const strong = Number(me.acr ?? 0) >= 2;
  const groups = portal ? [] : NAV.map((g) => ({ ...g, items: g.items.filter((i) => canAccessPage(me, i.href)) })).filter((g) => g.items.length);
  const go = (action: Action) => `/api/auth/login?action=${action}&returnTo=${encodeURIComponent(pathname)}`;

  React.useEffect(() => {
    if (params.get("setupAuthenticator") === "1") {
      setSetupOpen(true);
      const next = new URLSearchParams(params.toString());
      next.delete("setupAuthenticator");
      router.replace(`${pathname}${next.size ? `?${next}` : ""}`);
    }
  }, [params, pathname, router]);

  // Back from Keycloak: say what happened, then tidy the address.
  React.useEffect(() => {
    const status = params.get("account");
    const action = params.get("action") as Action | null;
    if (!status || !action || !OUTCOME[action]) return;
    // A fixed id: the message shows once even if this runs again before the address is tidied.
    const id = "account-action";
    if (status === "success") toast.success(OUTCOME[action].success, { id });
    else if (status === "cancelled") toast(OUTCOME[action].cancelled, { id });
    else toast.error("That change could not be completed", { id, description: "Nothing was changed. Please try again." });
    router.replace(pathname);
  }, [params, pathname, router]);

  return (
    <div className="grid gap-6">
      <PageHeader title="Profile" />
      <AuthenticatorSetup open={setupOpen} onClose={() => { setSetupOpen(false); refreshAuthenticator(); }} onComplete={() => { setSetupOpen(false); refreshAuthenticator(); router.refresh(); }} />
      <AuthenticatorDisable open={disableOpen} digits={authenticator?.digits} walletProtected={walletAsks} mfaRequired={!!me.mfaRequired && !portal}
        onClose={() => setDisableOpen(false)} onDisabled={() => {
          setDisableOpen(false); refreshAuthenticator();
          void queryClient.invalidateQueries({ queryKey: ["/api/v1/portal/second-factor"] });
          router.refresh();
        }} />

      <Card className="p-5">
        <div className="flex flex-wrap items-center gap-4">
          <span className="grid size-14 shrink-0 place-items-center rounded-full bg-accent-soft text-[18px] font-semibold text-accent-ink">{initials}</span>
          <div className="min-w-0 flex-1">
            <p className="truncate text-[20px] font-semibold leading-tight text-ink">{me.name}</p>
            <p className="mt-0.5 truncate text-[13.5px] text-muted">{me.email ?? me.username}</p>
            <div className="mt-2 flex flex-wrap gap-1.5">
              {roles.map((r) => <Badge key={r} tone="accent" dot={false}>{ROLES[r].label}</Badge>)}
              <Badge tone={strong ? "good" : "neutral"}>{strong ? "Signed in with a second factor" : "Signed in with password"}</Badge>
            </div>
          </div>
          <Button asChild><a href={go("UPDATE_PROFILE")}><Pencil />Edit details</a></Button>
        </div>
      </Card>

      <div className="grid gap-4 xl:grid-cols-2">
        <Card>
          <CardHeader title="Personal details" />
          <dl className="grid gap-x-6 gap-y-4 px-5 pb-5 sm:grid-cols-2">
            <Detail icon={<UserRound />} label="Name" value={me.name} />
            <Detail icon={<Mail />} label="Email" value={me.email ?? "—"} />
            <Detail icon={<LockKeyhole />} label="Username" value={me.username} />
            {portal ? (
              <>
                <Detail icon={<Building />} label="Distributor account" value={customer.data?.customer.name ?? "—"} />
                <Detail icon={<Hash />} label="Distributor ID" value={customer.data ? <span className="font-mono">{customer.data.customer.code}</span> : "—"} hint="Quote it when you call your sales officer." />
              </>
            ) : (
              <Detail icon={<ShieldCheck />} label="Role" value={roles.map((r) => ROLES[r].label).join(", ") || "—"} />
            )}
          </dl>
          <div className="border-t border-border px-5 py-3.5">
            <Button asChild variant="soft" size="sm"><a href={go("UPDATE_PROFILE")}><Pencil />Edit name and email</a></Button>
          </div>
        </Card>

        <Card>
          <CardHeader title="Sign-in and security" />
          <div className="grid divide-y divide-border">
            <SecurityRow icon={<KeyRound />} title="Password" text="12+ characters: upper and lower case, a number and a symbol."
              action={<Button asChild size="sm"><a href={go("UPDATE_PASSWORD")}>Change password</a></Button>} />
            <SecurityRow icon={<Smartphone />} title={<span className="flex flex-wrap items-center gap-2">Authenticator app
              {me.mfaRequired && !portal ? <Badge tone="violet" dot={false}>Required by your organisation</Badge> : null}
              {authenticator ? <Badge tone={authenticator.enabled ? "good" : "neutral"}>{authenticator.enabled ? "Enabled" : "Not set up"}</Badge> : null}
              {walletAsks ? <Badge tone="violet" dot={false}>Protects your wallet</Badge> : null}</span>}
              text={authenticator?.devices.length ? `Connected authenticators: ${authenticator.devices.map((device) => device.name).join(", ")}`
                : me.mfaRequired && !portal ? "A six-digit code at every sign-in."
                : walletAsks ? "Required when paying from your wallet." : "Six-digit codes from Google or Microsoft Authenticator."}
              action={<div className="flex flex-wrap gap-2">
                <Button size="sm" onClick={() => setSetupOpen(true)}>{authenticator?.enabled ? "Add another authenticator" : "Set up"}</Button>
                {authenticator?.enabled ? <Button size="sm" variant="ghost" className="text-bad hover:text-bad" onClick={() => setDisableOpen(true)}>Turn off</Button> : null}
              </div>} />
            <SecurityRow icon={<Fingerprint />} title={<span className="flex flex-wrap items-center gap-2">Security key or passkey
              {portal && passkeys > 0 ? <Badge tone="good">{passkeys === 1 ? "1 added" : `${passkeys} added`}</Badge> : null}</span>}
              text={walletAsks ? "Works instead of a code." : "A faster second factor."}
              action={<Button asChild size="sm"><a href={go("webauthn-register")}>Add</a></Button>} />
            <SecurityRow icon={<MonitorSmartphone />} title="Devices and sign-in methods" text="Where you are signed in."
              action={<Button asChild size="sm" variant="ghost"><a href={`${accountUrl}/account-security/device-activity`} target="_blank" rel="noopener">Open<ExternalLink /></a></Button>} />
          </div>
        </Card>
      </div>

      <div className={cn("grid gap-4", !portal && "xl:grid-cols-[minmax(0,1.6fr)_minmax(0,1fr)]")}>
        {!portal ? (
          <Card>
            <CardHeader title="What you can open" />
            <div className="grid gap-4 px-5 pb-5 sm:grid-cols-2">
              {groups.map((g) => (
                <div key={g.label} className="grid content-start gap-1">
                  <p className="text-[11.5px] font-semibold uppercase tracking-[0.12em] text-faint">{g.label}</p>
                  {g.items.map((i) => (
                    <Link key={i.href} href={i.href} className="flex items-center gap-2.5 rounded-lg px-2 py-1.5 text-[13.5px] text-fg hover:bg-surface-2 [&_svg]:size-4 [&_svg]:text-faint">
                      {i.icon}{i.label}
                    </Link>
                  ))}
                </div>
              ))}
            </div>
            {roles.length ? (
              <div className="grid gap-1 border-t border-border px-5 py-3.5 text-[12.5px] text-muted">
                {roles.map((r) => <p key={r}><span className="font-medium text-fg">{ROLES[r].label}:</span> {ROLES[r].purpose}</p>)}
              </div>
            ) : null}
          </Card>
        ) : null}

        <div className="grid content-start gap-4">
          <Card>
            <CardHeader title="This session" />
            <div className="grid gap-3 px-5 pb-5 text-[13.5px]">
              <p className="flex justify-between gap-3"><span className="text-muted">Signed in</span><span className="font-medium text-fg">{dateTime(new Date(signedInAt))}</span></p>
              <p className="flex justify-between gap-3"><span className="text-muted">Ends by</span><span className="font-medium text-fg">{time(new Date(sessionEndsAt))}</span></p>
              <p className="text-[12.5px] text-muted">Signed out after 30 idle minutes.</p>
              <Button className="justify-self-start" size="sm" onClick={signOut}><LogOut />Sign out</Button>
            </div>
          </Card>
          <Card>
            <CardHeader title="Appearance" />
            <div className="flex flex-wrap items-center justify-between gap-3 px-5 pb-5">
              <span className="flex items-center gap-2 text-[13.5px] text-muted [&_svg]:size-4"><Palette />Colour theme</span>
              <Segmented value={theme} onChange={setTheme} options={[{ value: "light", label: "Light" }, { value: "dark", label: "Dark" }, { value: "system", label: "Follow device" }]} />
            </div>
          </Card>
        </div>
      </div>
    </div>
  );
}

function Detail({ icon, label, value, hint }: { icon: React.ReactNode; label: string; value: React.ReactNode; hint?: string }) {
  return (
    <div className="flex gap-3">
      <span className="mt-0.5 grid size-8 shrink-0 place-items-center rounded-lg bg-surface-3 text-muted [&_svg]:size-4">{icon}</span>
      <div className="min-w-0">
        <dt className="text-[12px] text-muted">{label}</dt>
        <dd className="truncate text-[14px] font-medium text-fg">{value}</dd>
        {hint ? <dd className="mt-0.5 text-[12px] text-faint">{hint}</dd> : null}
      </div>
    </div>
  );
}

function SecurityRow({ icon, title, text, action }: { icon: React.ReactNode; title: React.ReactNode; text: string; action: React.ReactNode }) {
  return (
    <div className="flex flex-wrap items-center gap-4 px-5 py-4 sm:flex-nowrap">
      <span className="grid size-9 shrink-0 place-items-center rounded-lg bg-accent-soft text-accent-ink [&_svg]:size-4">{icon}</span>
      <div className="min-w-0 flex-1">
        <p className="text-[14px] font-medium text-fg">{title}</p>
        <p className="text-[12.5px] text-muted">{text}</p>
      </div>
      <div className="shrink-0">{action}</div>
    </div>
  );
}
