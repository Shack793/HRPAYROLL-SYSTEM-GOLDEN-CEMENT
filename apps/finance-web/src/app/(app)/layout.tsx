import { redirect } from "next/navigation";
import { AppShell } from "@/components/shell/app-shell";
import { currentViewer } from "@/server/access";
import { getSession } from "@/server/session";
import { env } from "@/server/env";
import { HR_ROLES, hasHrRole } from "@/lib/modules";

export default async function AppLayout({ children }: { children: React.ReactNode }) {
  const session = await getSession();
  if (!session) redirect(`${env.appUrl}/api/auth/login`);
  const me = await currentViewer();
  const staff = (me.permissions ?? []).some((p) => p === "FINANCE_VIEW" || p === "OPERATIONS_VIEW");
  if (!staff) {
    if ((me.permissions ?? []).includes("PORTAL_SELF")) redirect(`${env.appUrl}/portal`);
    // HR & Payroll people without finance or plant work go straight into HR, which runs beside this app (/hr).
    // Not to the shared home: that is the welcome page, which would only bring them back here.
    if ((me.roles ?? []).some((role) => HR_ROLES.includes(role))) redirect(new URL("hr/portal/login", env.moduleChooserUrl).toString());
    // Nothing anywhere for this person yet: say so, with the way out.
    redirect(`${env.appUrl}/unavailable?reason=no-access`);
  }
  // HR & Payroll runs beside this app on the same host (/hr), so its link is the shared home plus hr/.
  const hrUrl = hasHrRole(me.roles) ? new URL("hr/dashboard", env.moduleChooserUrl).toString() : undefined;
  return <AppShell me={me} hrUrl={hrUrl}>{children}</AppShell>;
}
